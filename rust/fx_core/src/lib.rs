// `deny` en lugar de `forbid`: desde rustc 1.95 el lint `unsafe_code` también se activa con
// `#[no_mangle]` (incluso como `#[unsafe(no_mangle)]`), y `forbid` no puede sobreescribirse.
// Los tres símbolos JNI exportados llevan `#[allow(unsafe_code)]` de forma explícita abajo.
#![deny(unsafe_code)]

pub mod cache;
pub mod client;
pub mod decimal;
pub mod error;
pub mod jni_bridge;
