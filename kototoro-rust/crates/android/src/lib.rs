//! Pure-Rust Android NativeActivity entry point for Kototoro Rust.
//! Zero Kotlin or Java application code is required.

#[cfg(target_os = "android")]
#[no_mangle]
pub fn android_main(app: android_activity::AndroidApp) {
    let data_dir = app
        .internal_data_path()
        .unwrap_or_else(|| std::path::PathBuf::from("/data/local/tmp/kototoro-rust"));

    let options = eframe::NativeOptions {
        android_app: Some(app),
        renderer: eframe::Renderer::Glow,
        ..Default::default()
    };

    let _ = eframe::run_native(
        "Kototoro Rust",
        options,
        Box::new(move |cc| {
            let app = kototoro_app::KototoroApp::new(data_dir.clone(), cc)
                .expect("failed to initialize KototoroApp");
            Ok(Box::new(app))
        }),
    );
}

#[cfg(not(target_os = "android"))]
pub fn host_placeholder() -> &'static str {
    "kototoro-android builds as a NativeActivity cdylib on aarch64-linux-android"
}
