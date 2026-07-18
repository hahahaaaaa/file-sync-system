mod client_ops;
mod config;
mod duplicate;
mod local_fs;
mod path_utils;
mod sync;
mod transfer;

use std::sync::atomic::{AtomicBool, Ordering};
use tauri::{
    menu::{Menu, MenuItem},
    tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent},
    AppHandle, Manager, WindowEvent,
};

const TRAY_SHOW_ID: &str = "show";
const TRAY_EXIT_ID: &str = "exit";
const MAIN_WINDOW_LABEL: &str = "main";

static EXIT_REQUESTED: AtomicBool = AtomicBool::new(false);

pub fn run() {
    tauri::Builder::default()
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_opener::init())
        .setup(|app| {
            let app_handle = app.handle().clone();
            create_tray(&app_handle)?;
            Ok(())
        })
        .on_window_event(|window, event| {
            if window.label() != MAIN_WINDOW_LABEL {
                return;
            }

            if let WindowEvent::CloseRequested { api, .. } = event {
                if EXIT_REQUESTED.load(Ordering::SeqCst) {
                    return;
                }

                let should_minimize_to_tray = config::load_config()
                    .map(|config| config.minimize_to_tray)
                    .unwrap_or(true);
                if should_minimize_to_tray {
                    api.prevent_close();
                    let _ = window.hide();
                }
            }
        })
        .invoke_handler(tauri::generate_handler![
            config::get_client_config,
            config::save_client_config,
            client_ops::get_client_runtime_info,
            client_ops::register_client_with_backend,
            client_ops::heartbeat_backend,
            client_ops::set_start_on_boot,
            client_ops::export_client_logs,
            client_ops::list_client_logs,
            local_fs::list,
            local_fs::rename,
            local_fs::mkdir,
            local_fs::delete,
            local_fs::move_paths,
            local_fs::copy_paths,
            local_fs::extract_videos,
            local_fs::rollback_extract_videos,
            local_fs::rollback_rename,
            local_fs::rollback_batch,
            local_fs::list_history,
            local_fs::open_directory_dialog,
            duplicate::scan_local_duplicates,
            duplicate::process_local_duplicate_group,
            transfer::start_download,
            transfer::start_download_task,
            transfer::pause_download,
            transfer::resume_download,
            transfer::cancel_download,
            transfer::get_download_task,
            transfer::list_download_tasks,
            transfer::clear_finished_download_tasks,
            transfer::upload_local_file,
            sync::start_client_sync_task,
            sync::preview_client_sync_task,
            sync::get_client_sync_progress,
            sync::list_client_sync_progress,
            sync::pause_client_sync_task,
            sync::resume_client_sync_task,
            sync::cancel_client_sync_task,
            sync::watch_client_sync_task,
            sync::unwatch_client_sync_task,
            sync::list_client_managed_sync_tasks,
        ])
        .run(tauri::generate_context!())
        .expect("error while running file sync windows client");
}

fn create_tray(app: &AppHandle) -> tauri::Result<()> {
    let show = MenuItem::with_id(app, TRAY_SHOW_ID, "显示主窗口", true, None::<&str>)?;
    let exit = MenuItem::with_id(app, TRAY_EXIT_ID, "退出", true, None::<&str>)?;
    let menu = Menu::with_items(app, &[&show, &exit])?;

    let mut tray = TrayIconBuilder::with_id("main")
        .tooltip("云同步 Windows 客户端")
        .menu(&menu)
        .show_menu_on_left_click(false)
        .on_menu_event(|app, event| match event.id().as_ref() {
            TRAY_SHOW_ID => show_main_window(app),
            TRAY_EXIT_ID => {
                EXIT_REQUESTED.store(true, Ordering::SeqCst);
                app.exit(0);
            }
            _ => {}
        })
        .on_tray_icon_event(|tray, event| match event {
            TrayIconEvent::Click {
                button: MouseButton::Left,
                button_state: MouseButtonState::Up,
                ..
            }
            | TrayIconEvent::DoubleClick {
                button: MouseButton::Left,
                ..
            } => show_main_window(tray.app_handle()),
            _ => {}
        });

    if let Some(icon) = app.default_window_icon() {
        tray = tray.icon(icon.clone());
    }

    tray.build(app)?;
    Ok(())
}

fn show_main_window(app: &AppHandle) {
    if let Some(window) = app.get_webview_window(MAIN_WINDOW_LABEL) {
        let _ = window.show();
        let _ = window.unminimize();
        let _ = window.set_focus();
    }
}
