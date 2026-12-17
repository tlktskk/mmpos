fn main() {
    // The POS page is loaded from the web, so the app's own commands must be granted
    // to that page explicitly (capabilities/default.json).
    tauri_build::try_build(tauri_build::Attributes::new().app_manifest(
        tauri_build::AppManifest::new().commands(&["mm_print", "mm_print_page", "mm_save", "mm_open", "mm_awake"]),
    ))
    .expect("failed to run tauri-build");
}
