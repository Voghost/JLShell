//! Synchronous, single-session JNA bridge. No process, listening port or global session state.
//! All callbacks run on the calling worker thread, and no Java pointer outlives the call.
mod desktop;
mod transport;
mod trust;

use std::ffi::{CStr, c_char};
use std::panic::{AssertUnwindSafe, catch_unwind};
use zeroize::Zeroize;

type Poll = extern "C" fn(i32) -> i64;
type Trust = extern "C" fn(*const u8, i32) -> i32;
type Draw = extern "C" fn(*const u8, i32, i32, i32, i32, i32, i32) -> i32;

#[derive(Debug, Copy, Clone)]
#[repr(i32)]
enum Failure {
    Invalid = 1,
    Network = 2,
    Negotiation = 3,
    Certificate = 4,
    Login = 5,
    Session = 6,
    Stopped = 7,
}

type Result<T> = std::result::Result<T, Failure>;

struct Login<'a> {
    host: &'a str,
    port: u16,
    user: &'a str,
    domain: &'a str,
    password: &'a mut [u8],
}

impl Drop for Login<'_> {
    fn drop(&mut self) {
        self.password.zeroize();
    }
}

/// # Safety
/// Strings must be NUL-terminated UTF-8 and the password a unique, writable region of
/// exactly len bytes. Java owns the argument storage and callbacks for the duration.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jlshell_rdp_run(
    host: *const c_char,
    port: i32,
    user: *const c_char,
    domain: *const c_char,
    password: *mut u8,
    len: i32,
    poll: Poll,
    draw: Draw,
    confirm: Trust,
) -> i32 {
    let outcome = catch_unwind(AssertUnwindSafe(|| {
        if host.is_null()
            || user.is_null()
            || domain.is_null()
            || password.is_null()
            || !(1..=65535).contains(&port)
            || !(1..=4096).contains(&len)
        {
            return Err(Failure::Invalid);
        }
        let text = |ptr| {
            unsafe { CStr::from_ptr(ptr) }
                .to_str()
                .map_err(|_| Failure::Invalid)
        };
        let mut login = Login {
            host: text(host)?,
            port: port as u16,
            user: text(user)?,
            domain: text(domain)?,
            password: unsafe { std::slice::from_raw_parts_mut(password, len as usize) },
        };
        if login.host.is_empty()
            || login.user.is_empty()
            || [login.host, login.user, login.domain]
                .iter()
                .any(|v| v.len() > 1024 || v.chars().any(char::is_control))
            || login.password.contains(&0)
        {
            return Err(Failure::Invalid);
        }
        let (connection, stream) = transport::connect(&mut login, poll, confirm)?;
        drop(login);
        desktop::run(connection, stream, poll, draw)
    }));
    match outcome {
        Ok(Ok(())) => 0,
        Ok(Err(status)) => status as i32,
        Err(_) => Failure::Session as i32,
    }
}
