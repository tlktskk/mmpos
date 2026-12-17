// mmPOS desktop: the live web app (tlktskk.github.io/mmpos) in a window, plus native printing.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use base64::Engine;
use std::io::Write;
use std::net::{IpAddr, SocketAddr, TcpStream};
use std::time::Duration;
use tauri::{Manager, WebviewUrl, WebviewWindowBuilder};

const HOME: &str = "https://tlktskk.github.io/mmpos/";
const BRIDGE: &str = include_str!("../../../shared/bridge.js");

/// Receipt printers must be on the shop's own network (same rule as the Windows print helper).
fn lan(ip: &IpAddr) -> bool {
    match ip {
        IpAddr::V4(v) => v.is_private(),
        IpAddr::V6(_) => false,
    }
}

/// ESC/POS bytes straight to a network receipt printer (port 9100).
#[tauri::command]
async fn mm_print(ip: String, port: u16, data: String) -> Result<(), String> {
    tauri::async_runtime::spawn_blocking(move || {
        let addr: IpAddr = ip.trim().parse().map_err(|_| format!("IP เครื่องพิมพ์ไม่ถูกต้อง ({ip})"))?;
        if !lan(&addr) {
            return Err(format!("IP เครื่องพิมพ์ต้องเป็นเครือข่ายในร้าน ({ip})"));
        }
        let port = if port == 0 { 9100 } else { port };
        let bytes = base64::engine::general_purpose::STANDARD.decode(data.as_bytes()).map_err(|e| e.to_string())?;
        let mut s = TcpStream::connect_timeout(&SocketAddr::new(addr, port), Duration::from_secs(3))
            .map_err(|_| format!("ติดต่อเครื่องพิมพ์ {ip}:{port} ไม่ได้"))?;
        s.set_write_timeout(Some(Duration::from_secs(10))).ok();
        s.write_all(&bytes).map_err(|e| e.to_string())?;
        s.flush().ok();
        std::thread::sleep(Duration::from_millis(300));
        Ok(())
    })
    .await
    .map_err(|e| e.to_string())?
}

/// window.print() for WebKit on macOS, which has no print dialog of its own.
#[tauri::command]
fn mm_print_page(window: tauri::WebviewWindow) -> Result<(), String> {
    window.print().map_err(|e| e.to_string())
}

/// Downloads (CSV, backups) go to Downloads/mmPOS.
#[tauri::command]
fn mm_save(app: tauri::AppHandle, name: String, data: String) -> Result<String, String> {
    let clean: String = name.chars().map(|c| if "\\/:*?\"<>|".contains(c) { '_' } else { c }).collect();
    let dir = app.path().download_dir().map_err(|e| e.to_string())?.join("mmPOS");
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let bytes = base64::engine::general_purpose::STANDARD.decode(data.as_bytes()).map_err(|e| e.to_string())?;
    let path = dir.join(&clean);
    std::fs::write(&path, bytes).map_err(|e| e.to_string())?;
    let _ = open::that_detached(&dir);
    Ok(path.display().to_string())
}

/// Links that leave the POS (maps, rider page, online order page) open in the normal browser.
#[tauri::command]
fn mm_open(url: String) -> Result<(), String> {
    let ok = ["https://", "http://", "tel:", "mailto:"].iter().any(|p| url.starts_with(p));
    if !ok {
        return Err("link not allowed".into());
    }
    open::that_detached(&url).map_err(|e| e.to_string())
}

/// The screen-saver is left to the computer's own settings.
#[tauri::command]
fn mm_awake() {}

fn main() {
    tauri::Builder::default()
        .invoke_handler(tauri::generate_handler![mm_print, mm_print_page, mm_save, mm_open, mm_awake])
        .setup(|app| {
            WebviewWindowBuilder::new(app, "main", WebviewUrl::External(HOME.parse().unwrap()))
                .title("mmPOS")
                .inner_size(1280.0, 800.0)
                .min_inner_size(400.0, 500.0)
                .initialization_script(BRIDGE)
                .build()?;
            Ok(())
        })
        .run(tauri::generate_context!())
        .expect("error while running mmPOS");
}
