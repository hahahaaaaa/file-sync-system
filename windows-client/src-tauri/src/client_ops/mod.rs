use serde::{Deserialize, Serialize};
use serde_json::json;
use std::{
    fs,
    path::PathBuf,
    time::{SystemTime, UNIX_EPOCH},
};

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ClientRuntimeInfo {
    pub client_id: String,
    pub version: String,
    pub os: String,
    pub arch: String,
    pub hostname: String,
    pub config_path: String,
    pub log_path: String,
    pub start_on_boot_supported: bool,
}

#[derive(Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ClientLogEntry {
    pub id: u64,
    pub level: String,
    pub message: String,
    pub timestamp: u64,
}

#[tauri::command(rename = "getClientRuntimeInfo")]
pub fn get_client_runtime_info() -> Result<ClientRuntimeInfo, String> {
    let config_path = crate::config::config_path().map_err(|err| err.to_string())?;
    let log_path = client_log_path()?;
    Ok(ClientRuntimeInfo {
        client_id: client_id()?,
        version: env!("CARGO_PKG_VERSION").to_string(),
        os: std::env::consts::OS.to_string(),
        arch: std::env::consts::ARCH.to_string(),
        hostname: hostname(),
        config_path: config_path.to_string_lossy().to_string(),
        log_path: log_path.to_string_lossy().to_string(),
        start_on_boot_supported: cfg!(windows),
    })
}

#[tauri::command(rename = "registerClientWithBackend")]
pub async fn register_client_with_backend(backend_url: String) -> Result<bool, String> {
    register_with_backend(&backend_url).await;
    Ok(true)
}

#[tauri::command(rename = "heartbeatBackend")]
pub async fn heartbeat_backend(backend_url: String) -> Result<bool, String> {
    let runtime = get_client_runtime_info()?;
    let url = api_url(
        &backend_url,
        &format!("/clients/{}/heartbeat", runtime.client_id),
    );
    let payload = json!({
        "hostname": runtime.hostname,
        "os": runtime.os,
        "arch": runtime.arch,
        "version": runtime.version,
        "backendUrl": normalize_backend_origin(&backend_url),
        "metadata": {
            "configPath": runtime.config_path,
            "logPath": runtime.log_path,
            "startOnBootSupported": runtime.start_on_boot_supported
        }
    });
    post_json(url, payload).await;
    Ok(true)
}

#[tauri::command(rename = "setStartOnBoot")]
pub fn set_start_on_boot(enabled: bool) -> Result<bool, String> {
    set_start_on_boot_inner(enabled)?;
    append_client_log(
        "INFO",
        &format!(
            "start_on_boot={}",
            if enabled { "enabled" } else { "disabled" }
        ),
    );
    Ok(enabled)
}

#[tauri::command(rename = "listClientLogs")]
pub fn list_client_logs() -> Result<Vec<ClientLogEntry>, String> {
    load_client_logs()
}

#[tauri::command(rename = "exportClientLogs")]
pub fn export_client_logs(target_dir: String) -> Result<String, String> {
    let dir = PathBuf::from(target_dir);
    fs::create_dir_all(&dir).map_err(|err| format!("创建导出目录失败: {err}"))?;
    let target = dir.join(format!("windows-client-logs-{}.json", now_millis()));
    let source = client_log_path()?;
    if source.exists() {
        fs::copy(&source, &target).map_err(|err| format!("导出日志失败: {err}"))?;
    } else {
        fs::write(&target, "[]").map_err(|err| format!("导出日志失败: {err}"))?;
    }
    Ok(target.to_string_lossy().to_string())
}

pub(crate) fn append_client_log(level: &str, message: &str) {
    let Ok(mut entries) = load_client_logs() else {
        return;
    };
    let next_id = entries.iter().map(|entry| entry.id).max().unwrap_or(0) + 1;
    entries.push(ClientLogEntry {
        id: next_id,
        level: level.to_string(),
        message: message.to_string(),
        timestamp: now_millis(),
    });
    if entries.len() > 2_000 {
        let start = entries.len() - 2_000;
        entries = entries.split_off(start);
    }
    if let Ok(path) = client_log_path() {
        if let Ok(raw) = serde_json::to_string_pretty(&entries) {
            let _ = fs::write(path, raw);
        }
    }
}

fn client_id() -> Result<String, String> {
    let path = data_dir()?.join("client-id.txt");
    if path.exists() {
        let raw = fs::read_to_string(&path).map_err(|err| format!("读取客户端ID失败: {err}"))?;
        let id = raw.trim();
        if !id.is_empty() {
            return Ok(id.to_string());
        }
    }
    let id = uuid::Uuid::new_v4().to_string();
    fs::write(path, &id).map_err(|err| format!("写入客户端ID失败: {err}"))?;
    Ok(id)
}

pub(crate) fn current_client_id() -> Result<String, String> {
    client_id()
}

pub(crate) async fn register_with_backend(backend_url: &str) {
    let Ok(runtime) = get_client_runtime_info() else {
        return;
    };
    let url = api_url(backend_url, "/clients/register");
    let payload = json!({
        "clientId": runtime.client_id,
        "name": runtime.hostname,
        "hostname": runtime.hostname,
        "os": runtime.os,
        "arch": runtime.arch,
        "version": runtime.version,
        "backendUrl": normalize_backend_origin(backend_url),
        "metadata": {
            "configPath": runtime.config_path,
            "logPath": runtime.log_path,
            "startOnBootSupported": runtime.start_on_boot_supported
        }
    });
    post_json(url, payload).await;
}

pub(crate) async fn report_history(
    backend_url: &str,
    task_id: Option<i64>,
    source: &str,
    operation_type: &str,
    file_name: &str,
    local_path: Option<&str>,
    cloud_path: Option<&str>,
    file_size: Option<u64>,
    status: &str,
    error_message: Option<&str>,
    duration_ms: Option<u64>,
) {
    let Ok(client_id) = current_client_id() else {
        return;
    };
    let url = api_url(backend_url, &format!("/clients/{client_id}/history"));
    let payload = json!({
        "taskId": task_id,
        "source": source,
        "operationType": operation_type,
        "fileName": file_name,
        "localPath": local_path,
        "cloudPath": cloud_path,
        "fileSize": file_size,
        "status": status,
        "errorMessage": error_message,
        "durationMs": duration_ms,
        "operationTime": now_millis()
    });
    post_json(url, payload).await;
}

pub(crate) async fn report_transfer_progress(
    backend_url: &str,
    transfer_id: &str,
    transfer_type: &str,
    status: &str,
    file_name: &str,
    local_path: Option<&str>,
    remote_path: Option<&str>,
    total_bytes: Option<u64>,
    transferred_bytes: Option<u64>,
    speed_bytes_per_sec: Option<u64>,
    error_message: Option<&str>,
) {
    let Ok(client_id) = current_client_id() else {
        return;
    };
    let completed_at =
        matches!(status, "COMPLETED" | "FAILED" | "CANCELLED" | "SKIPPED").then(now_millis);
    let url = api_url(
        backend_url,
        &format!("/clients/{client_id}/transfer-progress"),
    );
    let payload = json!({
        "transferId": transfer_id,
        "transferType": transfer_type,
        "status": status,
        "fileName": file_name,
        "localPath": local_path,
        "remotePath": remote_path,
        "totalBytes": total_bytes,
        "transferredBytes": transferred_bytes,
        "speedBytesPerSec": speed_bytes_per_sec,
        "errorMessage": error_message,
        "completedAt": completed_at
    });
    post_json(url, payload).await;
}

fn api_url(backend_url: &str, path: &str) -> String {
    let base = normalize_backend_origin(backend_url);
    let path = path.trim_start_matches('/');
    format!("{base}/api/{path}")
}

fn normalize_backend_origin(backend_url: &str) -> String {
    let trimmed = backend_url.trim().trim_end_matches('/');
    trimmed
        .strip_suffix("/api")
        .unwrap_or(trimmed)
        .trim_end_matches('/')
        .to_string()
}

async fn post_json(url: String, payload: serde_json::Value) {
    let result = reqwest::Client::new().post(url).json(&payload).send().await;
    if let Err(err) = result {
        append_client_log("WARN", &format!("client report failed: {err}"));
    }
}

fn client_log_path() -> Result<PathBuf, String> {
    Ok(data_dir()?.join("client-log.json"))
}

fn data_dir() -> Result<PathBuf, String> {
    let base = dirs::data_local_dir()
        .or_else(dirs::data_dir)
        .unwrap_or_else(|| std::env::current_dir().unwrap_or_else(|_| PathBuf::from(".")));
    let dir = base.join("file-sync-system");
    fs::create_dir_all(&dir).map_err(|err| format!("创建客户端数据目录失败: {err}"))?;
    Ok(dir)
}

fn load_client_logs() -> Result<Vec<ClientLogEntry>, String> {
    let path = client_log_path()?;
    if !path.exists() {
        return Ok(Vec::new());
    }
    let raw = fs::read_to_string(path).map_err(|err| format!("读取客户端日志失败: {err}"))?;
    if raw.trim().is_empty() {
        return Ok(Vec::new());
    }
    serde_json::from_str(&raw).map_err(|err| format!("解析客户端日志失败: {err}"))
}

fn hostname() -> String {
    std::env::var("COMPUTERNAME")
        .or_else(|_| std::env::var("HOSTNAME"))
        .unwrap_or_else(|_| "unknown".to_string())
}

fn now_millis() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|duration| duration.as_millis() as u64)
        .unwrap_or_default()
}

#[cfg(windows)]
fn set_start_on_boot_inner(enabled: bool) -> Result<(), String> {
    use winreg::{enums::HKEY_CURRENT_USER, RegKey};

    let hkcu = RegKey::predef(HKEY_CURRENT_USER);
    let (run_key, _) = hkcu
        .create_subkey("Software\\Microsoft\\Windows\\CurrentVersion\\Run")
        .map_err(|err| format!("打开开机启动注册表失败: {err}"))?;
    let value_name = "FileSyncWindowsClient";
    if enabled {
        let exe = std::env::current_exe().map_err(|err| format!("获取客户端路径失败: {err}"))?;
        run_key
            .set_value(value_name, &format!("\"{}\"", exe.to_string_lossy()))
            .map_err(|err| format!("写入开机启动失败: {err}"))?;
    } else {
        let _ = run_key.delete_value(value_name);
    }
    Ok(())
}

#[cfg(not(windows))]
fn set_start_on_boot_inner(_enabled: bool) -> Result<(), String> {
    Err("当前平台不支持开机启动配置".to_string())
}
