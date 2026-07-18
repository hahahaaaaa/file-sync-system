use futures_util::StreamExt;
use percent_encoding::percent_decode_str;
use reqwest::{header, Method, StatusCode};
use serde::{Deserialize, Serialize};
use std::{
    collections::HashMap,
    fs as std_fs,
    path::{Path, PathBuf},
    sync::{
        atomic::{AtomicBool, AtomicUsize, Ordering},
        Arc, Mutex, OnceLock,
    },
    time::{SystemTime, UNIX_EPOCH},
};
use tokio::{fs, io::AsyncWriteExt};
use uuid::Uuid;

#[derive(Debug, Clone, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DownloadRequest {
    pub backend_url: String,
    pub endpoint: String,
    pub method: Option<String>,
    pub body: Option<serde_json::Value>,
    pub target_dir: String,
    pub file_name: Option<String>,
    pub conflict_strategy: Option<ConflictStrategy>,
    pub authorization: Option<String>,
    #[serde(default)]
    pub task_id: Option<i64>,
    #[serde(default)]
    pub direct_url: bool,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
struct DirectDownloadInfo {
    file_name: Option<String>,
    file_size: Option<u64>,
    download_url: String,
    method: Option<String>,
    headers: Option<HashMap<String, String>>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ApiResponseData<T> {
    success: bool,
    message: Option<String>,
    data: Option<T>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UploadRequest {
    pub backend_url: String,
    pub endpoint: String,
    pub file_path: String,
    pub file_name: Option<String>,
    pub form_fields: Option<HashMap<String, String>>,
    pub authorization: Option<String>,
}

#[derive(Debug, Clone, Copy, Deserialize, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum ConflictStrategy {
    Overwrite,
    Skip,
    AutoRename,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DownloadResult {
    pub download_id: String,
    pub file_path: String,
    pub file_name: String,
    pub total_bytes: Option<u64>,
    pub downloaded_bytes: u64,
    pub skipped: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DownloadTaskStatus {
    pub download_id: String,
    pub file_name: String,
    pub file_path: Option<String>,
    pub target_dir: String,
    pub status: String,
    pub total_bytes: Option<u64>,
    pub downloaded_bytes: u64,
    pub speed_bytes_per_sec: u64,
    pub resumable: bool,
    pub skipped: bool,
    pub error: Option<String>,
    pub created_at: u64,
    pub updated_at: u64,
}

#[derive(Debug, Clone)]
pub(crate) struct DownloadProgressUpdate {
    pub file_name: String,
    pub total_bytes: Option<u64>,
    pub downloaded_bytes: u64,
    pub speed_bytes_per_sec: u64,
}

pub(crate) type DownloadProgressCallback = Arc<dyn Fn(DownloadProgressUpdate) + Send + Sync>;

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UploadResult {
    pub upload_id: String,
    pub file_path: String,
    pub file_name: String,
    pub total_bytes: u64,
    pub success: bool,
}

struct DownloadControl {
    pause_requested: AtomicBool,
    cancel_requested: AtomicBool,
}

struct DownloadTask {
    request: Mutex<DownloadRequest>,
    control: Arc<DownloadControl>,
    status: Mutex<DownloadTaskStatus>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct DownloadTaskRecord {
    request: DownloadRequest,
    status: DownloadTaskStatus,
}

enum DownloadTaskOutcome {
    Finished(DownloadResult),
    Paused,
    Cancelled,
}

static DOWNLOAD_TASKS: OnceLock<Mutex<HashMap<String, Arc<DownloadTask>>>> = OnceLock::new();
static ACTIVE_DOWNLOADS: OnceLock<AtomicUsize> = OnceLock::new();
static DOWNLOAD_TASKS_LOADED: AtomicBool = AtomicBool::new(false);
static DOWNLOAD_TASKS_PERSISTING: AtomicBool = AtomicBool::new(false);

#[tauri::command(rename_all = "camelCase", rename = "startDownload")]
pub async fn start_download(request: DownloadRequest) -> Result<DownloadResult, String> {
    crate::client_ops::register_with_backend(&request.backend_url).await;
    let result = perform_download(request, None, None, None).await?;
    match result {
        DownloadTaskOutcome::Finished(result) => Ok(result),
        DownloadTaskOutcome::Paused => Err("下载已暂停".to_string()),
        DownloadTaskOutcome::Cancelled => Err("下载已取消".to_string()),
    }
}

pub(crate) async fn start_download_with_progress(
    request: DownloadRequest,
    progress_callback: DownloadProgressCallback,
) -> Result<DownloadResult, String> {
    crate::client_ops::register_with_backend(&request.backend_url).await;
    let result = perform_download(request, None, None, Some(progress_callback)).await?;
    match result {
        DownloadTaskOutcome::Finished(result) => Ok(result),
        DownloadTaskOutcome::Paused => Err("下载已暂停".to_string()),
        DownloadTaskOutcome::Cancelled => Err("下载已取消".to_string()),
    }
}

#[tauri::command(rename_all = "camelCase", rename = "startDownloadTask")]
pub async fn start_download_task(request: DownloadRequest) -> Result<DownloadTaskStatus, String> {
    crate::client_ops::register_with_backend(&request.backend_url).await;
    let download_id = Uuid::new_v4().to_string();
    let status = DownloadTaskStatus {
        download_id: download_id.clone(),
        file_name: request
            .file_name
            .clone()
            .unwrap_or_else(|| "download".to_string()),
        file_path: None,
        target_dir: request.target_dir.clone(),
        status: "QUEUED".to_string(),
        total_bytes: None,
        downloaded_bytes: 0,
        speed_bytes_per_sec: 0,
        resumable: true,
        skipped: false,
        error: None,
        created_at: now_millis_u64(),
        updated_at: now_millis_u64(),
    };

    let task = Arc::new(DownloadTask {
        request: Mutex::new(request),
        control: Arc::new(DownloadControl {
            pause_requested: AtomicBool::new(false),
            cancel_requested: AtomicBool::new(false),
        }),
        status: Mutex::new(status),
    });
    tasks()
        .lock()
        .unwrap()
        .insert(download_id.clone(), task.clone());
    persist_download_tasks();
    spawn_download_task(download_id.clone(), task);
    get_download_task(download_id).ok_or_else(|| "下载任务创建失败".to_string())
}

#[tauri::command(rename = "clearFinishedDownloadTasks")]
pub fn clear_finished_download_tasks() -> Vec<DownloadTaskStatus> {
    ensure_download_tasks_loaded();
    let mut guard = tasks().lock().unwrap();
    guard.retain(|_, task| {
        !matches!(
            status_clone(task).status.as_str(),
            "COMPLETED" | "SKIPPED" | "FAILED" | "CANCELLED"
        )
    });
    let mut items = guard
        .values()
        .map(|task| status_clone(task))
        .collect::<Vec<_>>();
    items.sort_by_key(|item| std::cmp::Reverse(item.created_at));
    persist_download_tasks_snapshot(&guard);
    items
}

#[tauri::command(rename_all = "camelCase", rename = "pauseDownload")]
pub fn pause_download(download_id: String) -> Result<DownloadTaskStatus, String> {
    let task = task_by_id(&download_id)?;
    task.control.pause_requested.store(true, Ordering::SeqCst);
    update_task_status(&task, |status| {
        if status.status == "RUNNING" || status.status == "QUEUED" {
            status.status = "PAUSING".to_string();
        }
    });
    Ok(status_clone(&task))
}

#[tauri::command(rename_all = "camelCase", rename = "resumeDownload")]
pub fn resume_download(download_id: String) -> Result<DownloadTaskStatus, String> {
    let task = task_by_id(&download_id)?;
    let current = status_clone(&task);
    if current.status == "RUNNING" || current.status == "QUEUED" || current.status == "PAUSING" {
        return Ok(current);
    }
    if current.status == "COMPLETED" || current.status == "CANCELLED" {
        return Err("当前任务状态不能继续".to_string());
    }

    task.control.pause_requested.store(false, Ordering::SeqCst);
    task.control.cancel_requested.store(false, Ordering::SeqCst);
    update_task_status(&task, |status| {
        status.status = "QUEUED".to_string();
        status.error = None;
    });
    spawn_download_task(download_id.clone(), task);
    get_download_task(download_id).ok_or_else(|| "下载任务不存在".to_string())
}

#[tauri::command(rename_all = "camelCase", rename = "cancelDownload")]
pub fn cancel_download(download_id: String) -> Result<DownloadTaskStatus, String> {
    let task = task_by_id(&download_id)?;
    task.control.cancel_requested.store(true, Ordering::SeqCst);
    update_task_status(&task, |status| {
        status.status = "CANCELLED".to_string();
        status.updated_at = now_millis_u64();
    });
    Ok(status_clone(&task))
}

#[tauri::command(rename_all = "camelCase", rename = "getDownloadTask")]
pub fn get_download_task(download_id: String) -> Option<DownloadTaskStatus> {
    ensure_download_tasks_loaded();
    tasks()
        .lock()
        .unwrap()
        .get(&download_id)
        .map(|task| status_clone(task))
}

#[tauri::command(rename = "listDownloadTasks")]
pub fn list_download_tasks() -> Vec<DownloadTaskStatus> {
    ensure_download_tasks_loaded();
    let mut items = tasks()
        .lock()
        .unwrap()
        .values()
        .map(|task| status_clone(task))
        .collect::<Vec<_>>();
    items.sort_by_key(|item| std::cmp::Reverse(item.created_at));
    items
}

#[tauri::command(rename_all = "camelCase", rename = "uploadLocalFile")]
pub async fn upload_local_file(request: UploadRequest) -> Result<UploadResult, String> {
    crate::client_ops::register_with_backend(&request.backend_url).await;
    let backend_url = normalize_backend_url(&request.backend_url)?;
    let source = require_file(&request.file_path).await?;
    let file_name = request
        .file_name
        .clone()
        .unwrap_or_else(|| file_name_string(&source));
    let total_bytes = fs::metadata(&source)
        .await
        .map_err(|err| format!("读取上传文件失败: {err}"))?
        .len();
    let url = format!("{}{}", backend_url, normalize_endpoint(&request.endpoint));
    let mut form = reqwest::multipart::Form::new();
    for (key, value) in request.form_fields.clone().unwrap_or_default() {
        form = form.text(key, value);
    }
    form = form
        .file("file", &source)
        .await
        .map_err(|err| format!("读取上传文件失败: {err}"))?;

    let client = crate::config::build_http_client()?;
    let mut builder = client.post(url).multipart(form);
    if let Some(token) = request
        .authorization
        .as_ref()
        .filter(|value| !value.is_empty())
    {
        builder = builder.header(header::AUTHORIZATION, token.as_str());
    }

    let response: serde_json::Value = builder
        .send()
        .await
        .map_err(|err| format!("上传请求失败: {err}"))?
        .error_for_status()
        .map_err(|err| format!("后端上传失败: {err}"))?
        .json()
        .await
        .map_err(|err| format!("解析上传结果失败: {err}"))?;

    if response
        .get("success")
        .and_then(|value| value.as_bool())
        .unwrap_or(true)
        == false
    {
        let message = response
            .get("message")
            .and_then(|value| value.as_str())
            .unwrap_or("上传失败");
        return Err(message.to_string());
    }

    let _ = crate::local_fs::append_history("UPLOAD", &file_name, &source, None);
    crate::client_ops::append_client_log("INFO", &format!("uploaded {}", source.to_string_lossy()));
    let result = UploadResult {
        upload_id: Uuid::new_v4().to_string(),
        file_path: source.to_string_lossy().to_string(),
        file_name: file_name.clone(),
        total_bytes,
        success: true,
    };
    let result_file_path = result.file_path.clone();
    crate::client_ops::report_history(
        &request.backend_url,
        None,
        "CLIENT_UPLOAD",
        "UPLOAD",
        &file_name,
        Some(&result_file_path),
        Some(&request.endpoint),
        Some(total_bytes),
        "SUCCESS",
        None,
        None,
    )
    .await;
    crate::client_ops::report_transfer_progress(
        &request.backend_url,
        &result.upload_id,
        "UPLOAD",
        "COMPLETED",
        &file_name,
        Some(&result_file_path),
        Some(&request.endpoint),
        Some(total_bytes),
        Some(total_bytes),
        Some(0),
        None,
    )
    .await;
    Ok(result)
}

fn spawn_download_task(_download_id: String, task: Arc<DownloadTask>) {
    tokio::spawn(async move {
        update_task_status(&task, |status| {
            status.status = "QUEUED".to_string();
            status.updated_at = now_millis_u64();
        });
        let slot_acquired = acquire_download_slot(&task).await;
        if task.control.cancel_requested.load(Ordering::SeqCst) {
            update_task_status(&task, |status| {
                status.status = "CANCELLED".to_string();
                status.speed_bytes_per_sec = 0;
            });
            if slot_acquired {
                release_download_slot();
            }
            return;
        }
        if task.control.pause_requested.load(Ordering::SeqCst) {
            update_task_status(&task, |status| {
                status.status = "PAUSED".to_string();
                status.speed_bytes_per_sec = 0;
            });
            if slot_acquired {
                release_download_slot();
            }
            return;
        }
        update_task_status(&task, |status| {
            status.status = "RUNNING".to_string();
            status.updated_at = now_millis_u64();
        });

        let mut request = task.request.lock().unwrap().clone();
        let known_file_name = status_clone(&task).file_name;
        if request.file_name.is_none() && known_file_name != "download" {
            request.file_name = Some(known_file_name);
        }
        let outcome = perform_download(
            request.clone(),
            Some(task.control.clone()),
            Some(task.clone()),
            None,
        )
        .await;

        match outcome {
            Ok(DownloadTaskOutcome::Finished(result)) => {
                update_task_status(&task, |status| {
                    status.status = if result.skipped {
                        "SKIPPED".to_string()
                    } else {
                        "COMPLETED".to_string()
                    };
                    status.file_name = result.file_name.clone();
                    status.file_path = Some(result.file_path.clone());
                    status.total_bytes = result.total_bytes;
                    status.downloaded_bytes = result.downloaded_bytes;
                    status.speed_bytes_per_sec = 0;
                    status.skipped = result.skipped;
                    status.error = None;
                    status.updated_at = now_millis_u64();
                });
                let status = if result.skipped {
                    "SKIPPED"
                } else {
                    "COMPLETED"
                };
                crate::client_ops::report_transfer_progress(
                    &request.backend_url,
                    &result.download_id,
                    "DOWNLOAD",
                    status,
                    &result.file_name,
                    Some(&result.file_path),
                    Some(&request.endpoint),
                    result.total_bytes,
                    Some(result.downloaded_bytes),
                    Some(0),
                    None,
                )
                .await;
            }
            Ok(DownloadTaskOutcome::Paused) => {
                update_task_status(&task, |status| {
                    status.status = "PAUSED".to_string();
                    status.speed_bytes_per_sec = 0;
                    status.updated_at = now_millis_u64();
                });
            }
            Ok(DownloadTaskOutcome::Cancelled) => {
                update_task_status(&task, |status| {
                    status.status = "CANCELLED".to_string();
                    status.speed_bytes_per_sec = 0;
                    status.updated_at = now_millis_u64();
                });
            }
            Err(err) => {
                let status_snapshot = status_clone(&task);
                crate::client_ops::report_transfer_progress(
                    &request.backend_url,
                    &status_snapshot.download_id,
                    "DOWNLOAD",
                    "FAILED",
                    &status_snapshot.file_name,
                    status_snapshot.file_path.as_deref(),
                    Some(&request.endpoint),
                    status_snapshot.total_bytes,
                    Some(status_snapshot.downloaded_bytes),
                    Some(0),
                    Some(&err),
                )
                .await;
                update_task_status(&task, |status| {
                    if status.status != "CANCELLED" {
                        status.status = "FAILED".to_string();
                        status.error = Some(err);
                    }
                    status.speed_bytes_per_sec = 0;
                    status.updated_at = now_millis_u64();
                });
            }
        }
        if slot_acquired {
            release_download_slot();
        }
    });
}

async fn perform_download(
    request: DownloadRequest,
    control: Option<Arc<DownloadControl>>,
    task: Option<Arc<DownloadTask>>,
    progress_callback: Option<DownloadProgressCallback>,
) -> Result<DownloadTaskOutcome, String> {
    let backend_url = normalize_backend_url(&request.backend_url)?;
    let target_dir = normalize_download_dir(&request.target_dir).await?;
    let client = crate::config::build_http_client()?;
    let conflict_strategy = request
        .conflict_strategy
        .unwrap_or(ConflictStrategy::AutoRename);
    let mut file_name = request
        .file_name
        .clone()
        .unwrap_or_else(|| "download".to_string());
    let mut target_path = target_dir.join(sanitize_file_name(&file_name));
    let mut part_path = part_path_for(&target_path);
    let mut resume_from = part_file_size(&part_path).await.unwrap_or(0);
    let mut direct_info = if request.direct_url {
        Some(fetch_direct_download_info(&client, &backend_url, &request).await?)
    } else {
        None
    };

    if request.file_name.is_none() {
        let raw_file_name = direct_info
            .as_ref()
            .and_then(|info| info.file_name.as_deref())
            .unwrap_or("download");
        file_name = sanitize_file_name(raw_file_name);
        target_path = resolve_target_path(&target_dir, &file_name, conflict_strategy).await?;
        part_path = part_path_for(&target_path);
        resume_from = part_file_size(&part_path).await.unwrap_or(0);
    } else {
        file_name = sanitize_file_name(&file_name);
        target_path = resolve_target_path(&target_dir, &file_name, conflict_strategy).await?;
        part_path = part_path_for(&target_path);
    }

    if target_path.exists() && matches!(conflict_strategy, ConflictStrategy::Skip) {
        let total = direct_info
            .as_ref()
            .and_then(|info| info.file_size)
            .or_else(|| {
                std::fs::metadata(&target_path)
                    .ok()
                    .map(|metadata| metadata.len())
            });
        notify_download_progress(&progress_callback, &file_name, total, 0, 0);
        let result = DownloadResult {
            download_id: task
                .as_ref()
                .map(|item| status_clone(item).download_id)
                .unwrap_or_else(|| Uuid::new_v4().to_string()),
            file_path: target_path.to_string_lossy().to_string(),
            file_name,
            total_bytes: total,
            downloaded_bytes: 0,
            skipped: true,
        };
        return Ok(DownloadTaskOutcome::Finished(result));
    }

    let mut response = open_download_response(
        &client,
        &backend_url,
        &request,
        direct_info.as_ref(),
        resume_from,
    )
    .await?;
    if request.direct_url && should_refresh_direct_url(response.status()) {
        direct_info = Some(fetch_direct_download_info(&client, &backend_url, &request).await?);
        response = open_download_response(
            &client,
            &backend_url,
            &request,
            direct_info.as_ref(),
            resume_from,
        )
        .await?;
    }
    let status = response.status();
    let response = response
        .error_for_status()
        .map_err(|err| format!("下载失败: {err}"))?;

    if request.file_name.is_none() && direct_info.is_none() {
        file_name = sanitize_file_name(
            response_filename(&response)
                .as_deref()
                .unwrap_or("download"),
        );
        target_path = resolve_target_path(&target_dir, &file_name, conflict_strategy).await?;
        part_path = part_path_for(&target_path);
        resume_from = part_file_size(&part_path).await.unwrap_or(0);
    }

    let append = status == StatusCode::PARTIAL_CONTENT && resume_from > 0;
    if !append {
        resume_from = 0;
    }
    let total_bytes = direct_info
        .as_ref()
        .and_then(|info| info.file_size)
        .or_else(|| response.content_length().map(|len| len + resume_from));
    update_optional_task(&task, |status| {
        status.file_name = file_name.clone();
        status.file_path = Some(target_path.to_string_lossy().to_string());
        status.total_bytes = total_bytes;
        status.downloaded_bytes = resume_from;
        status.resumable = true;
    });
    notify_download_progress(&progress_callback, &file_name, total_bytes, resume_from, 0);

    let mut file = fs::OpenOptions::new()
        .create(true)
        .write(true)
        .append(append)
        .truncate(!append)
        .open(&part_path)
        .await
        .map_err(|err| format!("创建临时文件失败: {err}"))?;
    let mut downloaded_bytes = resume_from;
    let mut stream = response.bytes_stream();
    let started_at = now_millis_u64();
    let mut last_tick = started_at;
    let mut last_bytes = downloaded_bytes;

    while let Some(chunk) = stream.next().await {
        if control
            .as_ref()
            .map(|item| item.cancel_requested.load(Ordering::SeqCst))
            .unwrap_or(false)
        {
            file.flush()
                .await
                .map_err(|err| format!("刷新文件失败: {err}"))?;
            return Ok(DownloadTaskOutcome::Cancelled);
        }
        if control
            .as_ref()
            .map(|item| item.pause_requested.load(Ordering::SeqCst))
            .unwrap_or(false)
        {
            file.flush()
                .await
                .map_err(|err| format!("刷新文件失败: {err}"))?;
            return Ok(DownloadTaskOutcome::Paused);
        }

        let chunk = chunk.map_err(|err| format!("读取下载流失败: {err}"))?;
        file.write_all(&chunk)
            .await
            .map_err(|err| format!("写入文件失败: {err}"))?;
        downloaded_bytes += chunk.len() as u64;
        let now = now_millis_u64();
        if now.saturating_sub(last_tick) >= 500 {
            let elapsed = now.saturating_sub(last_tick).max(1);
            let speed = downloaded_bytes.saturating_sub(last_bytes) * 1000 / elapsed;
            update_optional_task(&task, |status| {
                status.downloaded_bytes = downloaded_bytes;
                status.speed_bytes_per_sec = speed;
                status.updated_at = now;
            });
            notify_download_progress(
                &progress_callback,
                &file_name,
                total_bytes,
                downloaded_bytes,
                speed,
            );
            last_tick = now;
            last_bytes = downloaded_bytes;
        }
    }
    file.flush()
        .await
        .map_err(|err| format!("刷新文件失败: {err}"))?;
    drop(file);

    complete_download_file(&part_path, &target_path, conflict_strategy).await?;

    let result = DownloadResult {
        download_id: task
            .as_ref()
            .map(|item| status_clone(item).download_id)
            .unwrap_or_else(|| Uuid::new_v4().to_string()),
        file_path: target_path.to_string_lossy().to_string(),
        file_name: file_name.clone(),
        total_bytes,
        downloaded_bytes,
        skipped: false,
    };
    notify_download_progress(
        &progress_callback,
        &file_name,
        total_bytes,
        downloaded_bytes,
        0,
    );
    let _ = crate::local_fs::append_history("DOWNLOAD", &file_name, &target_path, None);
    let target_path_string = target_path.to_string_lossy().to_string();
    crate::client_ops::append_client_log("INFO", &format!("downloaded {}", target_path_string));
    crate::client_ops::report_history(
        &request.backend_url,
        request.task_id,
        "CLIENT_DOWNLOAD",
        "DOWNLOAD",
        &file_name,
        Some(&target_path_string),
        Some(&request.endpoint),
        total_bytes,
        "SUCCESS",
        None,
        None,
    )
    .await;
    crate::client_ops::report_transfer_progress(
        &request.backend_url,
        &result.download_id,
        "DOWNLOAD",
        "COMPLETED",
        &file_name,
        Some(&target_path_string),
        Some(&request.endpoint),
        total_bytes,
        Some(downloaded_bytes),
        Some(0),
        None,
    )
    .await;
    Ok(DownloadTaskOutcome::Finished(result))
}

async fn fetch_direct_download_info(
    client: &reqwest::Client,
    backend_url: &str,
    request: &DownloadRequest,
) -> Result<DirectDownloadInfo, String> {
    let endpoint = direct_download_info_endpoint(&request.endpoint)?;
    let url = format!("{}{}", backend_url, normalize_endpoint(&endpoint));
    let mut builder = client.get(url);
    if let Some(token) = request
        .authorization
        .as_ref()
        .filter(|value| !value.is_empty())
    {
        builder = builder.header(header::AUTHORIZATION, token);
    }

    let response: ApiResponseData<DirectDownloadInfo> = builder
        .send()
        .await
        .map_err(|err| format!("请求直链下载地址失败: {err}"))?
        .error_for_status()
        .map_err(|err| format!("后端签发直链失败: {err}"))?
        .json()
        .await
        .map_err(|err| format!("解析直链下载地址失败: {err}"))?;

    if !response.success {
        return Err(response
            .message
            .unwrap_or_else(|| "获取直链下载地址失败".to_string()));
    }

    let info = response
        .data
        .ok_or_else(|| "后端未返回直链下载地址".to_string())?;
    if info.download_url.trim().is_empty() {
        return Err("后端返回的直链下载地址为空".to_string());
    }
    Ok(info)
}

async fn open_download_response(
    client: &reqwest::Client,
    backend_url: &str,
    request: &DownloadRequest,
    direct_info: Option<&DirectDownloadInfo>,
    resume_from: u64,
) -> Result<reqwest::Response, String> {
    let (method, url) = if let Some(info) = direct_info {
        let method = info
            .method
            .as_deref()
            .unwrap_or("GET")
            .parse::<Method>()
            .map_err(|err| format!("直链下载方法无效: {err}"))?;
        (method, info.download_url.clone())
    } else {
        let method = request
            .method
            .as_deref()
            .unwrap_or("GET")
            .parse::<Method>()
            .map_err(|err| format!("下载方法无效: {err}"))?;
        (
            method,
            format!("{}{}", backend_url, normalize_endpoint(&request.endpoint)),
        )
    };

    let mut builder = client.request(method.clone(), url);
    if let Some(info) = direct_info {
        for (key, value) in info.headers.as_ref().into_iter().flatten() {
            if value.is_empty() {
                continue;
            }
            let name = header::HeaderName::from_bytes(key.as_bytes())
                .map_err(|err| format!("直链请求头无效: {key}: {err}"))?;
            let value = header::HeaderValue::from_str(value)
                .map_err(|err| format!("直链请求头值无效: {key}: {err}"))?;
            builder = builder.header(name, value);
        }
    } else if let Some(token) = request
        .authorization
        .as_ref()
        .filter(|value| !value.is_empty())
    {
        builder = builder.header(header::AUTHORIZATION, token);
    }

    if method == Method::GET && resume_from > 0 {
        builder = builder.header(header::RANGE, format!("bytes={resume_from}-"));
    }
    if direct_info.is_none() && method != Method::GET {
        if let Some(body) = request.body.as_ref() {
            builder = builder.json(body);
        }
    }

    builder
        .send()
        .await
        .map_err(|err| format!("请求下载失败: {err}"))
}

fn direct_download_info_endpoint(endpoint: &str) -> Result<String, String> {
    if endpoint.contains("/cloud/file/download-url") {
        return Ok(endpoint.to_string());
    }
    if endpoint.contains("/cloud/file/download") {
        return Ok(endpoint.replacen("/cloud/file/download", "/cloud/file/download-url", 1));
    }
    Err("当前下载接口不支持直链签发".to_string())
}

fn should_refresh_direct_url(status: StatusCode) -> bool {
    matches!(
        status,
        StatusCode::UNAUTHORIZED
            | StatusCode::FORBIDDEN
            | StatusCode::NOT_FOUND
            | StatusCode::RANGE_NOT_SATISFIABLE
    )
}

fn tasks() -> &'static Mutex<HashMap<String, Arc<DownloadTask>>> {
    DOWNLOAD_TASKS.get_or_init(|| Mutex::new(HashMap::new()))
}

async fn acquire_download_slot(task: &DownloadTask) -> bool {
    loop {
        if task.control.cancel_requested.load(Ordering::SeqCst)
            || task.control.pause_requested.load(Ordering::SeqCst)
        {
            return false;
        }

        let limit = crate::config::load_config()
            .map(|config| usize::from(config.download_concurrency.clamp(1, 16)))
            .unwrap_or(3);
        let active = active_downloads();
        let current = active.load(Ordering::SeqCst);
        if current < limit
            && active
                .compare_exchange(current, current + 1, Ordering::SeqCst, Ordering::SeqCst)
                .is_ok()
        {
            return true;
        }

        tokio::time::sleep(std::time::Duration::from_millis(300)).await;
    }
}

fn release_download_slot() {
    let active = active_downloads();
    let mut current = active.load(Ordering::SeqCst);
    while current > 0 {
        match active.compare_exchange(current, current - 1, Ordering::SeqCst, Ordering::SeqCst) {
            Ok(_) => return,
            Err(next) => current = next,
        }
    }
}

fn active_downloads() -> &'static AtomicUsize {
    ACTIVE_DOWNLOADS.get_or_init(|| AtomicUsize::new(0))
}

fn task_by_id(download_id: &str) -> Result<Arc<DownloadTask>, String> {
    ensure_download_tasks_loaded();
    tasks()
        .lock()
        .unwrap()
        .get(download_id)
        .cloned()
        .ok_or_else(|| "下载任务不存在".to_string())
}

fn status_clone(task: &DownloadTask) -> DownloadTaskStatus {
    task.status.lock().unwrap().clone()
}

fn update_task_status(task: &DownloadTask, update: impl FnOnce(&mut DownloadTaskStatus)) {
    {
        let mut status = task.status.lock().unwrap();
        update(&mut status);
        status.updated_at = now_millis_u64();
    }
    persist_download_tasks();
}

fn update_optional_task(
    task: &Option<Arc<DownloadTask>>,
    update: impl FnOnce(&mut DownloadTaskStatus),
) {
    if let Some(task) = task {
        update_task_status(task, update);
    }
}

fn ensure_download_tasks_loaded() {
    if DOWNLOAD_TASKS_LOADED
        .compare_exchange(false, true, Ordering::SeqCst, Ordering::SeqCst)
        .is_err()
    {
        return;
    }
    let Ok(records) = load_download_task_records() else {
        return;
    };
    let mut guard = tasks().lock().unwrap();
    for record in records {
        let mut status = record.status;
        if matches!(status.status.as_str(), "RUNNING" | "QUEUED" | "PAUSING") {
            status.status = "PAUSED".to_string();
            status.speed_bytes_per_sec = 0;
            status.updated_at = now_millis_u64();
        }
        guard.insert(
            status.download_id.clone(),
            Arc::new(DownloadTask {
                request: Mutex::new(record.request),
                control: Arc::new(DownloadControl {
                    pause_requested: AtomicBool::new(false),
                    cancel_requested: AtomicBool::new(false),
                }),
                status: Mutex::new(status),
            }),
        );
    }
}

fn persist_download_tasks() {
    if !DOWNLOAD_TASKS_LOADED.load(Ordering::SeqCst) {
        return;
    }
    if DOWNLOAD_TASKS_PERSISTING
        .compare_exchange(false, true, Ordering::SeqCst, Ordering::SeqCst)
        .is_err()
    {
        return;
    }
    let guard = tasks().lock().unwrap();
    persist_download_tasks_snapshot(&guard);
    DOWNLOAD_TASKS_PERSISTING.store(false, Ordering::SeqCst);
}

fn persist_download_tasks_snapshot(guard: &HashMap<String, Arc<DownloadTask>>) {
    let records = guard
        .values()
        .map(|task| DownloadTaskRecord {
            request: task.request.lock().unwrap().clone(),
            status: status_clone(task),
        })
        .collect::<Vec<_>>();
    if let Ok(path) = download_tasks_path() {
        if let Ok(raw) = serde_json::to_string_pretty(&records) {
            let _ = std_fs::write(path, raw);
        }
    }
}

fn load_download_task_records() -> Result<Vec<DownloadTaskRecord>, String> {
    let path = download_tasks_path()?;
    if !path.exists() {
        return Ok(Vec::new());
    }
    let raw = std_fs::read_to_string(path).map_err(|err| format!("读取下载队列失败: {err}"))?;
    if raw.trim().is_empty() {
        return Ok(Vec::new());
    }
    serde_json::from_str(&raw).map_err(|err| format!("解析下载队列失败: {err}"))
}

fn download_tasks_path() -> Result<PathBuf, String> {
    let base = dirs::data_local_dir()
        .or_else(dirs::data_dir)
        .unwrap_or_else(|| std::env::current_dir().unwrap_or_else(|_| PathBuf::from(".")));
    let dir = base.join("file-sync-system");
    std_fs::create_dir_all(&dir).map_err(|err| format!("创建下载队列目录失败: {err}"))?;
    Ok(dir.join("download-tasks.json"))
}

fn notify_download_progress(
    callback: &Option<DownloadProgressCallback>,
    file_name: &str,
    total_bytes: Option<u64>,
    downloaded_bytes: u64,
    speed_bytes_per_sec: u64,
) {
    if let Some(callback) = callback {
        callback(DownloadProgressUpdate {
            file_name: file_name.to_string(),
            total_bytes,
            downloaded_bytes,
            speed_bytes_per_sec,
        });
    }
}

fn normalize_backend_url(value: &str) -> Result<String, String> {
    let trimmed = value.trim().trim_end_matches('/');
    let backend_url = trimmed
        .strip_suffix("/api")
        .unwrap_or(trimmed)
        .trim_end_matches('/')
        .to_string();
    if backend_url.is_empty() {
        Err("后端地址不能为空".to_string())
    } else {
        Ok(backend_url)
    }
}

fn normalize_endpoint(endpoint: &str) -> String {
    if endpoint.starts_with('/') {
        endpoint.to_string()
    } else {
        format!("/{endpoint}")
    }
}

async fn normalize_download_dir(path: &str) -> Result<PathBuf, String> {
    if path.trim().is_empty() {
        return Err("下载目录不能为空".to_string());
    }
    let target_dir = PathBuf::from(crate::path_utils::strip_windows_verbatim_prefix(path));
    fs::create_dir_all(&target_dir)
        .await
        .map_err(|err| format!("创建下载目录失败: {err}"))?;
    Ok(target_dir)
}

async fn require_file(path: &str) -> Result<PathBuf, String> {
    if path.trim().is_empty() {
        return Err("文件路径不能为空".to_string());
    }
    let file = PathBuf::from(path);
    if !file.exists() || !file.is_file() {
        return Err("上传文件不存在".to_string());
    }
    file.canonicalize()
        .map_err(|err| format!("解析上传文件失败: {err}"))
}

async fn resolve_target_path(
    target_dir: &Path,
    file_name: &str,
    conflict_strategy: ConflictStrategy,
) -> Result<PathBuf, String> {
    let target = target_dir.join(file_name);
    if !target.exists()
        || matches!(
            conflict_strategy,
            ConflictStrategy::Overwrite | ConflictStrategy::Skip
        )
    {
        return Ok(target);
    }

    let source = Path::new(file_name);
    let stem = source
        .file_stem()
        .map(|value| value.to_string_lossy().to_string())
        .unwrap_or_else(|| "download".to_string());
    let extension = source
        .extension()
        .map(|value| format!(".{}", value.to_string_lossy()))
        .unwrap_or_default();

    for index in 1..10_000 {
        let candidate = target_dir.join(format!("{stem}_{index}{extension}"));
        if !candidate.exists() {
            return Ok(candidate);
        }
    }
    Err("无法生成不冲突的下载文件名".to_string())
}

async fn complete_download_file(
    part_path: &Path,
    target_path: &Path,
    conflict_strategy: ConflictStrategy,
) -> Result<(), String> {
    if matches!(conflict_strategy, ConflictStrategy::Overwrite) && target_path.exists() {
        fs::remove_file(target_path)
            .await
            .map_err(|err| format!("覆盖已有文件失败: {err}"))?;
    }
    fs::rename(part_path, target_path)
        .await
        .map_err(|err| format!("完成下载文件失败: {err}"))
}

async fn part_file_size(path: &Path) -> Option<u64> {
    fs::metadata(path).await.ok().map(|metadata| metadata.len())
}

fn part_path_for(target_path: &Path) -> PathBuf {
    target_path.with_extension(format!(
        "{}part",
        target_path
            .extension()
            .map(|value| format!("{}.", value.to_string_lossy()))
            .unwrap_or_default()
    ))
}

fn response_filename(response: &reqwest::Response) -> Option<String> {
    let header_value = response
        .headers()
        .get(header::CONTENT_DISPOSITION)?
        .to_str()
        .ok()?;
    parse_content_disposition_filename(header_value)
}

fn parse_content_disposition_filename(value: &str) -> Option<String> {
    for part in value.split(';').map(str::trim) {
        if let Some(encoded) = part.strip_prefix("filename*=UTF-8''") {
            return percent_decode_str(encoded)
                .decode_utf8()
                .ok()
                .map(|value| value.to_string());
        }
        if let Some(file_name) = part.strip_prefix("filename=") {
            return Some(file_name.trim_matches('"').to_string());
        }
    }
    None
}

pub(crate) fn sanitize_file_name(value: &str) -> String {
    let cleaned: String = value
        .chars()
        .map(|ch| match ch {
            '<' | '>' | ':' | '"' | '/' | '\\' | '|' | '?' | '*' => '_',
            ch if ch.is_control() => '_',
            ch => ch,
        })
        .collect();
    let trimmed = cleaned.trim().trim_matches('.').to_string();
    if trimmed.is_empty() {
        format!("download-{}", now_millis())
    } else {
        trimmed
    }
}

fn file_name_string(path: &Path) -> String {
    path.file_name()
        .map(|name| name.to_string_lossy().to_string())
        .unwrap_or_else(|| path.to_string_lossy().to_string())
}

fn now_millis() -> u128 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|duration| duration.as_millis())
        .unwrap_or_default()
}

fn now_millis_u64() -> u64 {
    now_millis() as u64
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn complete_download_file_overwrites_existing_target() {
        let dir = std::env::temp_dir().join(format!("file-sync-transfer-test-{}", Uuid::new_v4()));
        fs::create_dir_all(&dir).await.unwrap();
        let target = dir.join("video.mp4");
        let part = dir.join("video.mp4.part");
        fs::write(&target, b"old").await.unwrap();
        fs::write(&part, b"new").await.unwrap();

        complete_download_file(&part, &target, ConflictStrategy::Overwrite)
            .await
            .unwrap();

        assert_eq!(fs::read(&target).await.unwrap(), b"new");
        assert!(!part.exists());
        let _ = fs::remove_dir_all(&dir).await;
    }
}
