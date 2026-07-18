use serde::{Deserialize, Serialize};
use std::{fs, path::PathBuf};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ClientConfig {
    pub backend_url: String,
    #[serde(default)]
    pub backend_configured: bool,
    pub default_download_dir: Option<String>,
    pub sync_work_dir: Option<String>,
    pub download_concurrency: u16,
    pub per_task_threads: u16,
    pub proxy_mode: String,
    pub proxy_url: Option<String>,
    pub start_on_boot: bool,
    pub minimize_to_tray: bool,
}

impl Default for ClientConfig {
    fn default() -> Self {
        Self {
            backend_url: "http://localhost:8080".to_string(),
            backend_configured: false,
            default_download_dir: dirs::download_dir().map(path_to_string),
            sync_work_dir: dirs::download_dir().map(path_to_string),
            download_concurrency: 3,
            per_task_threads: 1,
            proxy_mode: "system".to_string(),
            proxy_url: None,
            start_on_boot: false,
            minimize_to_tray: true,
        }
    }
}

#[tauri::command(rename = "getClientConfig")]
pub fn get_client_config() -> Result<ClientConfig, String> {
    load_config().map_err(|err| err.to_string())
}

#[tauri::command(rename = "saveClientConfig")]
pub fn save_client_config(config: ClientConfig) -> Result<ClientConfig, String> {
    let normalized = normalize_config(config);
    save_config_to_disk(&normalized).map_err(|err| err.to_string())?;
    Ok(normalized)
}

pub fn config_path() -> Result<PathBuf, std::io::Error> {
    let base_dir = dirs::config_dir()
        .unwrap_or_else(|| std::env::current_dir().unwrap_or_else(|_| PathBuf::from(".")));
    let dir = base_dir.join("file-sync-system");
    fs::create_dir_all(&dir)?;
    Ok(dir.join("windows-client.json"))
}

pub fn load_config() -> Result<ClientConfig, Box<dyn std::error::Error + Send + Sync>> {
    let path = config_path()?;
    if !path.exists() {
        let default_config = ClientConfig::default();
        save_config_to_disk(&default_config)?;
        return Ok(default_config);
    }

    let raw = fs::read_to_string(path)?;
    let config: ClientConfig = serde_json::from_str(&raw)?;
    Ok(normalize_config(config))
}

pub(crate) fn build_http_client() -> Result<reqwest::Client, String> {
    let config = load_config().unwrap_or_default();
    let mut builder = reqwest::Client::builder();

    match config.proxy_mode.as_str() {
        "none" => {
            builder = builder.no_proxy();
        }
        "manual" => {
            let proxy_url = config.proxy_url.unwrap_or_default();
            if proxy_url.trim().is_empty() {
                builder = builder.no_proxy();
            } else {
                let proxy = reqwest::Proxy::all(proxy_url.trim())
                    .map_err(|err| format!("代理配置无效: {err}"))?;
                builder = builder.proxy(proxy);
            }
        }
        _ => {}
    }

    builder
        .build()
        .map_err(|err| format!("创建 HTTP 客户端失败: {err}"))
}

fn save_config_to_disk(
    config: &ClientConfig,
) -> Result<(), Box<dyn std::error::Error + Send + Sync>> {
    let path = config_path()?;
    let raw = serde_json::to_string_pretty(config)?;
    fs::write(path, raw)?;
    Ok(())
}

fn normalize_config(mut config: ClientConfig) -> ClientConfig {
    let trimmed = config.backend_url.trim().trim_end_matches('/').to_string();
    let default_backend_url = ClientConfig::default().backend_url;
    let backend_configured =
        config.backend_configured || (!trimmed.is_empty() && trimmed != default_backend_url);
    config.backend_url = if trimmed.is_empty() {
        default_backend_url
    } else {
        trimmed
    };
    config.backend_configured = backend_configured;

    config.download_concurrency = config.download_concurrency.clamp(1, 16);
    config.per_task_threads = config.per_task_threads.clamp(1, 16);
    if !matches!(config.proxy_mode.as_str(), "system" | "none" | "manual") {
        config.proxy_mode = "system".to_string();
    }
    config
}

fn path_to_string(path: PathBuf) -> String {
    path.to_string_lossy().to_string()
}
