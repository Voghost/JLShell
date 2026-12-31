//! Standalone loopback fixture, excluded from the release artifact.
use ironrdp::connector::DesktopSize;
use ironrdp::server::{
    BitmapUpdate, Credentials, DisplayContext, DisplayUpdate, KeyboardEvent, MouseEvent,
    PixelFormat, RdpServer, RdpServerDisplay, RdpServerDisplayUpdates, RdpServerInputHandler,
    ServerResult, TlsIdentityCtx,
};
use std::num::{NonZeroU16, NonZeroUsize};
use std::path::Path;
use tokio::net::TcpListener;
use tokio::time::{Duration, sleep};

struct Fixture;

impl RdpServerInputHandler for Fixture {
    fn keyboard(&mut self, event: KeyboardEvent) {
        match event {
            KeyboardEvent::Pressed { code: 30, .. } => println!("KEY_DOWN"),
            KeyboardEvent::Released { code: 30, .. } => println!("KEY_UP"),
            _ => {}
        }
    }

    fn mouse(&mut self, event: MouseEvent) {
        match event {
            MouseEvent::Button {
                x: 98,
                y: 44,
                pressed: true,
                ..
            } => println!("MOUSE_DOWN"),
            MouseEvent::Button {
                x: 98,
                y: 44,
                pressed: false,
                ..
            } => println!("MOUSE_UP"),
            MouseEvent::VerticalScroll { value: -120 } => println!("WHEEL"),
            _ => {}
        }
    }
}

#[async_trait::async_trait]
impl RdpServerDisplay for Fixture {
    async fn size(&mut self) -> DesktopSize {
        DesktopSize {
            width: 1920,
            height: 1080,
        }
    }

    async fn updates(
        &mut self,
        _: DisplayContext,
    ) -> ServerResult<Box<dyn RdpServerDisplayUpdates>> {
        Ok(Box::new(Fixture))
    }
}

#[async_trait::async_trait]
impl RdpServerDisplayUpdates for Fixture {
    async fn next_update(&mut self) -> ServerResult<Option<DisplayUpdate>> {
        sleep(Duration::from_millis(100)).await;
        let size = NonZeroU16::new(64).unwrap();
        Ok(Some(DisplayUpdate::Bitmap(BitmapUpdate {
            x: 0,
            y: 0,
            width: size,
            height: size,
            format: PixelFormat::BgrA32,
            data: [0x66, 0x99, 0xcc, 0xff].repeat(64 * 64).into(),
            stride: NonZeroUsize::new(64 * 4).unwrap(),
        })))
    }
}

#[tokio::main(flavor = "current_thread")]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let listener = TcpListener::bind("127.0.0.1:0").await?;
    let addr = listener.local_addr()?;
    let identity = TlsIdentityCtx::init_from_paths(Path::new("cert.pem"), Path::new("key.pem"))?;
    let mut server = RdpServer::builder()
        .with_addr(addr)
        .with_hybrid(identity.make_acceptor()?, identity.pub_key)
        .with_input_handler(Fixture)
        .with_display_handler(Fixture)
        .build();
    server.set_credentials(Some(Credentials {
        username: "rdptest".to_owned(),
        password: std::env::var("RDP_TEST_TOKEN")?,
        domain: None,
    }));
    println!("{}", addr.port());
    loop {
        let (socket, _) = listener.accept().await?;
        let _ = server.run_connection(socket).await;
    }
}
