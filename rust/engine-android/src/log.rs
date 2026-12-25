use std::ffi::{c_char, c_int, CString};

const ANDROID_LOG_WARN: c_int = 5;

#[link(name = "log")]
extern "C" {
    fn __android_log_write(priority: c_int, tag: *const c_char, text: *const c_char) -> c_int;
}

/// logcat に書く。メモリを確保するので、音声コールバックから呼ばないこと。
pub fn warn(message: &str) {
    if let Ok(text) = CString::new(message) {
        // SAFETY: どちらも NUL 終端の有効な文字列。
        unsafe { __android_log_write(ANDROID_LOG_WARN, c"Kledotron".as_ptr(), text.as_ptr()) };
    }
}
