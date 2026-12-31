use crate::{Failure, Login, Poll, Result, Trust};
use ironrdp::connector::credssp::{CredsspAuth, CredsspSequence};
use ironrdp::connector::sspi::generator::GeneratorState;
use ironrdp::connector::{
    self, ClientConnector, ClientConnectorState, ConnectionResult, Credentials,
};
use ironrdp::core::WriteBuf;
use ironrdp::pdu::gcc::{ConnectionType, KeyboardType, RdpVersion};
use ironrdp::pdu::rdp::capability_sets::{MajorPlatformType, RailSupportLevel};
use ironrdp::pdu::rdp::client_info::CompressionType;
use ironrdp_blocking::Framed;
use rustls::{ClientConnection, StreamOwned};
use std::io::{self, Read, Write};
use std::net::{TcpStream, ToSocketAddrs};
use std::time::{Duration, Instant};
use x509_cert::der::Decode;
use zeroize::Zeroize;

pub type Channel = Framed<StreamOwned<ClientConnection, Socket>>;

pub struct Socket {
    tcp: TcpStream,
    poll: Poll,
    deadline: Option<Instant>,
}

impl Socket {
    pub fn setup(&mut self, active: bool) -> Result<()> {
        self.deadline = active.then(|| Instant::now() + Duration::from_secs(20));
        let wait = if active { 250 } else { 20 };
        self.tcp
            .set_read_timeout(Some(Duration::from_millis(wait)))
            .map_err(|_| Failure::Network)
    }
}

impl Read for Socket {
    fn read(&mut self, data: &mut [u8]) -> io::Result<usize> {
        loop {
            if let Some(until) = self.deadline
                && (Instant::now() > until || (self.poll)(0) < 0)
            {
                return Err(io::ErrorKind::TimedOut.into());
            }
            match self.tcp.read(data) {
                Err(e) if self.deadline.is_some() && idle(&e) => continue,
                result => return result,
            }
        }
    }
}

pub fn idle(e: &io::Error) -> bool {
    matches!(
        e.kind(),
        io::ErrorKind::WouldBlock | io::ErrorKind::TimedOut
    )
}

impl Write for Socket {
    fn write(&mut self, data: &[u8]) -> io::Result<usize> {
        self.tcp.write(data)
    }
    fn flush(&mut self) -> io::Result<()> {
        self.tcp.flush()
    }
}

#[allow(deprecated)]
fn config(login: &Login<'_>) -> connector::Config {
    // Only advertise enhanced security with CredSSP. Leave the legacy TLS-only and RC4
    // protocols disabled. Do not put the username in the pre-TLS negotiation cookie.
    connector::Config {
        credentials: Credentials::UsernamePassword {
            username: String::new(),
            password: String::new(),
        },
        domain: (!login.domain.is_empty()).then(|| login.domain.to_owned()),
        enable_credssp: true,
        enable_tls: false,
        enable_standard_rdp_security: false,
        keyboard_type: KeyboardType::IBM_ENHANCED,
        keyboard_subtype: 0,
        keyboard_layout: 0x409,
        keyboard_functional_keys_count: 12,
        connection_type: ConnectionType::Lan,
        ime_file_name: String::new(),
        dig_product_id: String::new(),
        desktop_size: connector::DesktopSize {
            width: 1440,
            height: 900,
        },
        monitor_layout: None,
        bitmap: None,
        client_build: 0,
        client_name: "JLShell".to_owned(),
        client_dir: String::new(),
        platform: if cfg!(windows) {
            MajorPlatformType::WINDOWS
        } else if cfg!(target_os = "macos") {
            MajorPlatformType::MACINTOSH
        } else {
            MajorPlatformType::UNIX
        },
        enable_server_pointer: false,
        request_data: None,
        autologon: false,
        enable_audio_playback: false,
        enable_audio_capture: false,
        redirect_multiple_audio_devices: false,
        audio_playback_mode: None,
        compression_type: Some(CompressionType::Rdp61),
        pointer_software_rendering: false,
        multitransport_flags: None,
        support_dyn_vc_gfx_protocol: false,
        rdp_version: RdpVersion::V5_PLUS,
        performance_flags: Default::default(),
        desktop_scale_factor: 0,
        desktop_physical_size: None,
        desktop_orientation: None,
        device_scale_factor: None,
        monitor_extended_layout: None,
        relative_mouse_input: false,
        hardware_id: None,
        license_cache: None,
        timezone_info: Default::default(),
        dynamic_time_zone: None,
        alternate_shell: String::new(),
        work_dir: String::new(),
        remote_application_mode: false,
        rail_support_level: RailSupportLevel::empty(),
    }
}

fn tls(socket: Socket, host: &str, confirm: Trust) -> Option<(Channel, Vec<u8>)> {
    let config = crate::trust::config(confirm).ok()?;
    let connection = ClientConnection::new(config.into(), host.to_owned().try_into().ok()?).ok()?;
    let mut stream = StreamOwned::new(connection, socket);
    while stream.conn.is_handshaking() {
        stream.conn.complete_io(&mut stream.sock).ok()?;
    }
    stream.sock.setup(true).ok()?;
    // Bind the CredSSP exchange to the authenticated certificate of this exact TLS session.
    let cert = x509_cert::Certificate::from_der(stream.conn.peer_certificates()?.first()?).ok()?;
    let key = cert
        .tbs_certificate()
        .subject_public_key_info()
        .subject_public_key
        .as_bytes()?
        .to_vec();
    Some((Framed::new(stream), key))
}

fn authenticate(
    login: &mut Login<'_>,
    connector: &mut ClientConnector,
    io: &mut Channel,
    key: Vec<u8>,
) -> Option<()> {
    let ClientConnectorState::Credssp { selected_protocol } = connector.state else {
        return None;
    };
    let secret = std::str::from_utf8(login.password).ok()?.to_owned();
    login.password.zeroize();
    // Only the NLA exchange receives the password. The activation factory retains a clone of
    // the connector config, so it must never include the password.
    let credentials = Credentials::UsernamePassword {
        username: login.user.to_owned(),
        password: secret,
    };
    let (mut exchange, mut request) = CredsspSequence::init(
        credentials,
        connector.config.domain.as_deref(),
        selected_protocol,
        login.host.to_owned().into(),
        key,
        CredsspAuth::Ntlm,
    )
    .ok()?;
    let mut out = WriteBuf::new();
    loop {
        let result = {
            let mut step = exchange.process_ts_request(request);
            match step.start() {
                GeneratorState::Completed(result) => result.ok()?,
                // This NTLM session never follows requests to contact a third-party server.
                GeneratorState::Suspended(_) => return None,
            }
        };
        out.clear();
        if exchange
            .handle_process_result(result, &mut out)
            .ok()?
            .size()
            .is_some()
        {
            io.write_all(out.filled()).ok()?;
        }
        let Some(hint) = exchange.next_pdu_hint() else {
            break;
        };
        let packet = io.read_by_hint(hint).ok()?;
        let Some(next) = exchange.decode_server_message(&packet).ok()? else {
            break;
        };
        request = next;
    }
    connector.complete_credssp(exchange).ok()?;
    connector.config.credentials = Credentials::UsernamePassword {
        username: login.user.to_owned(),
        password: String::new(),
    };
    Some(())
}

pub fn connect(
    login: &mut Login<'_>,
    poll: Poll,
    confirm: Trust,
) -> Result<(ConnectionResult, Channel)> {
    if poll(0) < 0 {
        return Err(Failure::Stopped);
    }
    let mut addresses = (login.host, login.port)
        .to_socket_addrs()
        .map_err(|_| Failure::Network)?;
    let tcp = addresses
        .by_ref()
        .take(4)
        .find_map(|addr| {
            if poll(0) < 0 {
                return None;
            }
            TcpStream::connect_timeout(&addr, Duration::from_secs(4)).ok()
        })
        .ok_or(Failure::Network)?;
    tcp.set_nodelay(true).map_err(|_| Failure::Network)?;
    tcp.set_write_timeout(Some(Duration::from_secs(5)))
        .map_err(|_| Failure::Network)?;
    let local = tcp.local_addr().map_err(|_| Failure::Network)?;
    let mut socket = Socket {
        tcp,
        poll,
        deadline: None,
    };
    socket.setup(true)?;
    let mut setup = Framed::new(socket);
    let mut connector = ClientConnector::new(config(login), local);
    let upgrade = ironrdp_blocking::connect_begin(&mut setup, &mut connector)
        .map_err(|_| Failure::Negotiation)?;
    let (socket, leftover) = setup.into_inner();
    if !leftover.is_empty() {
        return Err(Failure::Negotiation);
    }
    if poll(1) < 0 {
        return Err(Failure::Stopped);
    }
    let (mut io, key) = tls(socket, login.host, confirm).ok_or(Failure::Certificate)?;
    ironrdp_blocking::mark_as_upgraded(upgrade, &mut connector);
    if !connector.should_perform_credssp() {
        return Err(Failure::Negotiation);
    }
    if poll(2) < 0 {
        return Err(Failure::Stopped);
    }
    authenticate(login, &mut connector, &mut io, key).ok_or(Failure::Login)?;
    let mut buffer = WriteBuf::new();
    loop {
        ironrdp_blocking::single_sequence_step(&mut io, &mut connector, &mut buffer)
            .map_err(|_| Failure::Login)?;
        if let Some(outcome) = connector.state.take_outcome() {
            let active = outcome.into_connected().map_err(|_| Failure::Session)?;
            io.get_inner_mut().0.sock.setup(false)?;
            return Ok((active, io));
        }
    }
}
