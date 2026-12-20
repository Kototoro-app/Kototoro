//! Pure-Rust Android NativeActivity entry point for Kototoro Rust.
//! Zero Kotlin or Java application code is required.

#[cfg(target_os = "android")]
extern "C" {
    fn __android_log_write(
        prio: std::ffi::c_int,
        tag: *const std::ffi::c_char,
        text: *const std::ffi::c_char,
    ) -> std::ffi::c_int;
}

#[cfg(target_os = "android")]
fn log_android(prio: std::ffi::c_int, msg: &str) {
    if let (Ok(tag), Ok(text)) = (
        std::ffi::CString::new("KototoroRust"),
        std::ffi::CString::new(msg.replace('\0', " ")),
    ) {
        unsafe {
            __android_log_write(prio, tag.as_ptr(), text.as_ptr());
        }
    }
}

#[cfg(target_os = "android")]
#[no_mangle]
pub fn android_main(app: android_activity::AndroidApp) {
    // Route Rust panics directly to `adb logcat -s KototoroRust` so issues are never silent.
    std::panic::set_hook(Box::new(|info| {
        log_android(6 /* ANDROID_LOG_ERROR */, &format!("PANIC: {info}"));
    }));

    let data_dir = app
        .internal_data_path()
        .unwrap_or_else(|| std::path::PathBuf::from("/data/local/tmp/kototoro-rust"));
    log_android(
        4, /* ANDROID_LOG_INFO */
        &format!(
            "Starting Kototoro Rust v0.2.0 (data_dir={})",
            data_dir.display()
        ),
    );

    let options = eframe::NativeOptions {
        android_app: Some(app),
        renderer: eframe::Renderer::Glow,
        ..Default::default()
    };

    if let Err(err) = eframe::run_native(
        "Kototoro",
        options,
        Box::new(move |cc| {
            let app = kototoro_app::KototoroApp::new(data_dir.clone(), cc).map_err(|e| {
                log_android(6, &format!("KototoroApp init failed: {e}"));
                e
            })?;
            Ok(Box::new(app))
        }),
    ) {
        log_android(6, &format!("eframe::run_native exited with error: {err}"));
    }
}

#[cfg(not(target_os = "android"))]
pub fn host_placeholder() -> &'static str {
    "kototoro-android builds as a NativeActivity cdylib on aarch64-linux-android"
}
