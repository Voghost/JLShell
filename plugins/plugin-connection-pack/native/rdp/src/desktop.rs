use crate::transport::{Channel, idle};
use crate::{Draw, Failure, Poll, Result};
use ironrdp::connector::{
    ConnectionResult, DesktopSize, Sequence,
    connection_activation::{ConnectionActivationFactory, ConnectionActivationState},
};
use ironrdp::core::WriteBuf;
use ironrdp::graphics::image_processing::PixelFormat;
use ironrdp::input::{Database, MouseButton, MousePosition, Operation, Scancode};
use ironrdp::pdu::rdp::capability_sets::InputFlags;
use ironrdp::session::{
    ActiveStage, ActiveStageBuilder, ActiveStageOutput as Output, image::DecodedImage,
};

fn screen(size: DesktopSize, flags: InputFlags) -> Result<DecodedImage> {
    if !flags.intersects(InputFlags::FASTPATH_INPUT | InputFlags::FASTPATH_INPUT_2)
        || size.width == 0
        || size.height == 0
        || u32::from(size.width) * u32::from(size.height) > 16_777_216
    {
        return Err(Failure::Session);
    }
    Ok(DecodedImage::new(
        PixelFormat::BgrA32,
        size.width,
        size.height,
    ))
}

fn reactivate(
    factory: &ConnectionActivationFactory,
    stage: &mut ActiveStage,
    io: &mut Channel,
) -> Result<DecodedImage> {
    io.get_inner_mut().0.sock.setup(true)?;
    let mut sequence = factory.create();
    let mut output = WriteBuf::new();
    loop {
        match sequence.connection_activation_state() {
            ConnectionActivationState::Finalized {
                desktop_size,
                share_id,
                input_flags,
                enable_server_pointer,
                pointer_software_rendering,
                static_channel_chunk_size,
                ..
            } => {
                if !stage.reactivate(
                    factory.io_channel_id(),
                    factory.user_channel_id(),
                    share_id,
                    enable_server_pointer,
                    pointer_software_rendering,
                    static_channel_chunk_size,
                ) {
                    return Err(Failure::Session);
                }
                io.get_inner_mut().0.sock.setup(false)?;
                return screen(desktop_size, input_flags);
            }
            ConnectionActivationState::Redirected { .. } => return Err(Failure::Session),
            _ => {}
        }
        output.clear();
        let written = if let Some(hint) = sequence.next_pdu_hint() {
            let bytes = io.read_by_hint(hint).map_err(|_| Failure::Network)?;
            sequence.step(&bytes, io.last_read_at(), &mut output)
        } else {
            sequence.step_no_input(&mut output)
        }
        .map_err(|_| Failure::Session)?;
        if written.size().is_some() {
            io.write_all(output.filled())
                .map_err(|_| Failure::Network)?;
        }
    }
}

// [event:16][value:16][x:16][y:16], with a full Unicode scalar in the low 32 bits for text.
fn event(
    word: i64,
    db: &mut Database,
    stage: &mut ActiveStage,
    image: &mut DecodedImage,
) -> Result<Vec<Output>> {
    use Operation::*;
    let kind = word >> 48;
    let value = (word >> 32) as u16;
    let position = MousePosition {
        x: (word >> 16) as u16,
        y: word as u16,
    };
    let events = match kind {
        1 => db.apply([MouseMove(position)]),
        2 | 3 => {
            let button = MouseButton::from_native_button(value).ok_or(Failure::Invalid)?;
            db.apply([
                MouseMove(position),
                if kind == 2 {
                    MouseButtonPressed(button)
                } else {
                    MouseButtonReleased(button)
                },
            ])
        }
        4 => db.apply([
            MouseMove(position),
            Operation::WheelRotations(ironrdp::input::WheelRotations {
                is_vertical: true,
                rotation_units: value as i16,
            }),
        ]),
        5 => db.apply([KeyPressed(Scancode::from_u16(value))]),
        6 => db.apply([KeyReleased(Scancode::from_u16(value))]),
        7 => db.release_all(),
        8 => {
            let ch = char::from_u32(word as u32).ok_or(Failure::Invalid)?;
            db.apply([UnicodeKeyPressed(ch), UnicodeKeyReleased(ch)])
        }
        _ => return Err(Failure::Invalid),
    };
    stage
        .process_fastpath_input(image, &events)
        .map_err(|_| Failure::Session)
}

pub fn run(connection: ConnectionResult, mut io: Channel, poll: Poll, draw: Draw) -> Result<()> {
    let mut image = screen(connection.desktop_size, connection.input_flags)?;
    let mut stage = ActiveStageBuilder {
        static_channels: connection.static_channels,
        user_channel_id: connection.user_channel_id,
        io_channel_id: connection.io_channel_id,
        message_channel_id: connection.message_channel_id,
        share_id: connection.share_id,
        compression_type: connection.compression_type,
        enable_server_pointer: connection.enable_server_pointer,
        pointer_software_rendering: connection.pointer_software_rendering,
    }
    .build();
    let mut keys = Database::new();
    loop {
        for _ in 0..64 {
            let word = poll(3);
            if word == 0 {
                break;
            }
            if word < 0 {
                if let Ok(outputs) = stage.graceful_shutdown() {
                    for reply in outputs {
                        if let Output::ResponseFrame(frame) = reply {
                            let _ = io.write_all(&frame);
                        }
                    }
                }
                return Ok(());
            }
            for output in event(word, &mut keys, &mut stage, &mut image)? {
                if let Output::ResponseFrame(frame) = output {
                    io.write_all(&frame).map_err(|_| Failure::Network)?;
                }
            }
        }
        let (action, bytes) = match io.read_pdu() {
            Ok(frame) => frame,
            Err(e) if idle(&e) => continue,
            Err(_) => return Err(Failure::Network),
        };
        let outputs = stage
            .process(&mut image, action, &bytes, io.last_read_at())
            .map_err(|_| Failure::Session)?;
        for output in outputs {
            match output {
                Output::ResponseFrame(frame) => {
                    io.write_all(&frame).map_err(|_| Failure::Network)?
                }
                Output::GraphicsUpdate(rect) => {
                    if draw(
                        image.data().as_ptr(),
                        image.width().into(),
                        image.height().into(),
                        rect.left.into(),
                        rect.top.into(),
                        rect.right.into(),
                        rect.bottom.into(),
                    ) != 0
                    {
                        return Err(Failure::Stopped);
                    }
                }
                Output::DeactivateAll => {
                    image = reactivate(&connection.activation_factory, &mut stage, &mut io)?;
                    keys = Database::new();
                }
                Output::Terminate(_) => return Ok(()),
                Output::ServerRedirection(_) => return Err(Failure::Session),
                _ => {}
            }
        }
    }
}
