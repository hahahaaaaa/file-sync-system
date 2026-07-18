use chrono::{Datelike, Local, Timelike};
use percent_encoding::{utf8_percent_encode, NON_ALPHANUMERIC};
use reqwest::header;
use serde::{Deserialize, Serialize};
use serde_json::json;
use std::{
    collections::{HashMap, HashSet},
    io::Read,
    path::{Path, PathBuf},
    sync::{
        atomic::{AtomicBool, Ordering},
        Arc, Mutex, OnceLock,
    },
    thread,
    time::{SystemTime, UNIX_EPOCH},
};
use tokio::fs;
use uuid::Uuid;
use walkdir::WalkDir;

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ClientSyncStartRequest {
    pub backend_url: String,
    pub authorization: Option<String>,
    pub task: ClientSyncTask,
}

#[derive(Debug, Clone, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ClientSyncTask {
    pub id: Option<i64>,
    pub task_name: Option<String>,
    pub local_path: String,
    pub cloud_path: String,
    pub cloud_account_type: Option<String>,
    pub cloud_account_id: Option<serde_json::Value>,
    pub sync_direction: String,
    pub sync_frequency: Option<String>,
    pub cron_expression: Option<String>,
    pub delete_sync_enabled: Option<bool>,
    pub keep_cloud_on_local_delete: Option<bool>,
    pub enabled: Option<bool>,
    pub file_type_filter: Option<Vec<String>>,
    pub custom_extensions: Option<Vec<String>>,
    pub exclude_file_type_filter: Option<Vec<String>>,
    pub exclude_custom_extensions: Option<Vec<String>>,
    pub specific_files: Option<Vec<String>>,
    pub include_patterns: Option<Vec<String>>,
    pub exclude_patterns: Option<Vec<String>>,
    pub max_file_size: Option<u64>,
    pub min_file_size: Option<u64>,
    pub upload_speed_limit: Option<u64>,
    pub conflict_strategy: Option<String>,
    pub download_threads: Option<u16>,
    pub download_mode: Option<String>,
    pub real_time_sync: Option<bool>,
    pub hash_compare_enabled: Option<bool>,
    pub category_filter_enabled: Option<bool>,
    pub category_code: Option<String>,
    pub category_filter_type: Option<String>,
    pub category_limit_value: Option<u64>,
    pub category_sort_field: Option<String>,
    pub category_sort_asc: Option<bool>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ClientSyncResult {
    pub task_id: Option<i64>,
    pub downloaded_count: usize,
    pub uploaded_count: usize,
    pub deleted_count: usize,
    pub skipped_count: usize,
    pub failed_count: usize,
    pub errors: Vec<String>,
    pub progress: ClientSyncProgress,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ClientSyncControlResult {
    pub task_id: Option<i64>,
    pub status: String,
    pub message: String,
    pub progress: Option<ClientSyncProgress>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ClientSyncProgress {
    pub task_id: Option<i64>,
    pub task_name: String,
    pub current_file: Option<String>,
    pub processed_files: usize,
    pub total_files: usize,
    pub progress_percent: f64,
    pub transfer_speed: u64,
    pub total_bytes: u64,
    pub transferred_bytes: u64,
    pub estimated_time: Option<String>,
    pub status: String,
    pub phase: String,
    pub fetched_details: usize,
    pub total_to_fetch: usize,
    pub fetch_phase: Option<String>,
    pub active_downloads: usize,
    pub download_threads: u16,
    pub deleted_files: Option<usize>,
    pub deleted_bytes: Option<u64>,
    pub file_progresses: Vec<ClientFileProgress>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ClientFileProgress {
    pub file_name: String,
    pub file_size: u64,
    pub transferred_bytes: u64,
    pub percent: f64,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ClientSyncPreview {
    pub task_id: Option<i64>,
    pub task_name: String,
    pub to_upload: Vec<PreviewFileItem>,
    pub to_download: Vec<PreviewFileItem>,
    pub to_delete: Vec<PreviewFileItem>,
    pub to_skip: Vec<PreviewFileItem>,
    pub stats: PreviewStats,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PreviewFileItem {
    pub file_name: String,
    pub file_path: String,
    pub file_size: Option<u64>,
    pub source: String,
    pub reason: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PreviewStats {
    pub upload_count: usize,
    pub download_count: usize,
    pub delete_count: usize,
    pub skip_count: usize,
    pub upload_bytes: u64,
    pub download_bytes: u64,
    pub delete_bytes: u64,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ApiResponse<T> {
    success: bool,
    message: Option<String>,
    data: Option<T>,
}

#[derive(Debug, Clone, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
struct CloudFileItem {
    #[serde(default, alias = "fid", alias = "id", alias = "key", alias = "fs_id")]
    file_id: Option<String>,
    #[serde(
        default,
        alias = "fn",
        alias = "name",
        alias = "filename",
        alias = "fileName"
    )]
    file_name: Option<String>,
    #[serde(default, alias = "fc")]
    file_category: Option<String>,
    #[serde(default, rename = "type")]
    item_type: Option<String>,
    #[serde(default, alias = "file_path", alias = "filePath")]
    path: Option<String>,
    #[serde(default, alias = "isdir", alias = "isDir")]
    is_dir: Option<bool>,
    #[serde(default, alias = "fs", alias = "size", alias = "fileSize")]
    file_size: Option<u64>,
    #[serde(default, alias = "sha", alias = "sha1", alias = "fileSha1")]
    sha1: Option<String>,
    #[serde(default, alias = "upt", alias = "mtime", alias = "modified")]
    modified: Option<u64>,
}

#[derive(Debug, Deserialize, Default)]
struct CloudListData {
    #[serde(default)]
    data: Vec<CloudFileItem>,
    #[serde(default)]
    objects: Vec<CloudFileItem>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct FilterListItem {
    file_id: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct OAuthAccountItem {
    id: Option<i64>,
    account_id: Option<String>,
}

#[derive(Debug, Clone)]
struct LocalFileEntry {
    relative_path: String,
    path: PathBuf,
    file_name: String,
    size: u64,
    sha1: Option<String>,
    modified: u64,
}

#[derive(Debug, Clone)]
struct RemoteFileEntry {
    relative_path: String,
    file_id: String,
    file_name: String,
    size: u64,
    item: CloudFileItem,
}

#[derive(Debug, Clone)]
enum SyncOp {
    Download(RemoteFileEntry),
    Upload(LocalFileEntry),
    DeleteLocal(LocalFileEntry),
    DeleteCloud(RemoteFileEntry),
}

#[derive(Debug, Clone, Copy)]
enum DownloadOutcome {
    Downloaded,
    Skipped,
}

#[derive(Debug, Default)]
struct Plan {
    ops: Vec<SyncOp>,
    skipped: Vec<PreviewFileItem>,
}

#[derive(Debug, Default)]
struct RunCounters {
    downloaded: usize,
    uploaded: usize,
    deleted: usize,
    skipped: usize,
    failed: usize,
    errors: Vec<String>,
}

struct ClientSyncState {
    cancel_requested: AtomicBool,
    pause_requested: AtomicBool,
    progress: Mutex<ClientSyncProgress>,
}

static SYNC_TASKS: OnceLock<Mutex<HashMap<i64, Arc<ClientSyncState>>>> = OnceLock::new();
static CLIENT_TASKS: OnceLock<Mutex<HashMap<i64, Arc<ClientManagedTask>>>> = OnceLock::new();

struct ClientManagedTask {
    stop_requested: Arc<AtomicBool>,
}

#[tauri::command(rename_all = "camelCase", rename = "startClientSyncTask")]
pub async fn start_client_sync_task(
    request: ClientSyncStartRequest,
) -> Result<ClientSyncControlResult, String> {
    crate::client_ops::register_with_backend(&request.backend_url).await;
    let state = register_sync_state(&request.task);
    let task_id = request.task.id;
    tokio::spawn(async move {
        if let Err(err) = run_client_sync_task(request, state.clone()).await {
            update_progress(&state, |progress| {
                progress.status = "FAILED".to_string();
                progress.phase = "ERROR".to_string();
                progress.current_file = Some(err.clone());
            });
            crate::client_ops::append_client_log("ERROR", &format!("client sync failed: {err}"));
        }
    });
    Ok(control_result(
        task_id,
        "RUNNING",
        "客户端同步任务已启动",
        get_client_sync_progress(task_id),
    ))
}

#[tauri::command(rename_all = "camelCase", rename = "previewClientSyncTask")]
pub async fn preview_client_sync_task(
    request: ClientSyncStartRequest,
) -> Result<ClientSyncPreview, String> {
    let context = SyncContext::from_request(&request).await?;
    let plan = build_plan(&context).await?;
    let mut to_upload = Vec::new();
    let mut to_download = Vec::new();
    let mut to_delete = Vec::new();
    for op in &plan.ops {
        match op {
            SyncOp::Upload(file) => to_upload.push(local_preview(file, "LOCAL", None)),
            SyncOp::Download(file) => to_download.push(remote_preview(file, "CLOUD", None)),
            SyncOp::DeleteLocal(file) => {
                to_delete.push(local_preview(file, "LOCAL", Some("云端不存在")))
            }
            SyncOp::DeleteCloud(file) => {
                to_delete.push(remote_preview(file, "CLOUD", Some("本地不存在")))
            }
        }
    }
    let upload_bytes = to_upload.iter().filter_map(|item| item.file_size).sum();
    let download_bytes = to_download.iter().filter_map(|item| item.file_size).sum();
    let delete_bytes = to_delete.iter().filter_map(|item| item.file_size).sum();
    Ok(ClientSyncPreview {
        task_id: context.task.id,
        task_name: context.task_name(),
        stats: PreviewStats {
            upload_count: to_upload.len(),
            download_count: to_download.len(),
            delete_count: to_delete.len(),
            skip_count: plan.skipped.len(),
            upload_bytes,
            download_bytes,
            delete_bytes,
        },
        to_upload,
        to_download,
        to_delete,
        to_skip: plan.skipped,
    })
}

#[tauri::command(rename_all = "camelCase", rename = "getClientSyncProgress")]
pub fn get_client_sync_progress(task_id: Option<i64>) -> Option<ClientSyncProgress> {
    let id = task_id?;
    sync_tasks()
        .lock()
        .unwrap()
        .get(&id)
        .map(|state| state.progress.lock().unwrap().clone())
}

#[tauri::command(rename_all = "camelCase", rename = "listClientSyncProgress")]
pub fn list_client_sync_progress() -> Vec<ClientSyncProgress> {
    sync_tasks()
        .lock()
        .unwrap()
        .values()
        .map(|state| state.progress.lock().unwrap().clone())
        .collect()
}

#[tauri::command(rename_all = "camelCase", rename = "pauseClientSyncTask")]
pub fn pause_client_sync_task(task_id: Option<i64>) -> ClientSyncControlResult {
    update_control_flag(task_id, true, false, "PAUSED", "客户端同步任务已暂停")
}

#[tauri::command(rename_all = "camelCase", rename = "resumeClientSyncTask")]
pub fn resume_client_sync_task(task_id: Option<i64>) -> ClientSyncControlResult {
    let Some(id) = task_id else {
        return control_result(task_id, "ERROR", "缺少任务ID", None);
    };
    let Some(state) = sync_tasks().lock().unwrap().get(&id).cloned() else {
        return control_result(task_id, "NOT_FOUND", "客户端同步任务不存在", None);
    };
    state.pause_requested.store(false, Ordering::SeqCst);
    let progress = update_progress(&state, |progress| {
        if progress.status == "PAUSED" {
            progress.status = "RUNNING".to_string();
        }
    });
    control_result(task_id, "RUNNING", "客户端同步任务已恢复", Some(progress))
}

#[tauri::command(rename_all = "camelCase", rename = "cancelClientSyncTask")]
pub fn cancel_client_sync_task(task_id: Option<i64>) -> ClientSyncControlResult {
    update_control_flag(task_id, false, true, "CANCELLED", "客户端同步任务已取消")
}

#[tauri::command(rename_all = "camelCase", rename = "watchClientSyncTask")]
pub fn watch_client_sync_task(request: ClientSyncStartRequest) -> ClientSyncControlResult {
    match install_client_sync_task(request) {
        Ok(result) => result,
        Err(err) => control_result(None, "ERROR", &err, None),
    }
}

#[tauri::command(rename_all = "camelCase", rename = "unwatchClientSyncTask")]
pub fn unwatch_client_sync_task(task_id: Option<i64>) -> ClientSyncControlResult {
    let Some(id) = task_id else {
        return control_result(task_id, "ERROR", "缺少任务ID", None);
    };
    let removed = client_tasks().lock().unwrap().remove(&id);
    if let Some(task) = removed {
        task.stop_requested.store(true, Ordering::SeqCst);
    }
    control_result(task_id, "STOPPED", "客户端同步任务已取消托管", None)
}

#[tauri::command(rename = "listClientManagedSyncTasks")]
pub fn list_client_managed_sync_tasks() -> Vec<i64> {
    client_tasks().lock().unwrap().keys().copied().collect()
}

async fn run_client_sync_task(
    request: ClientSyncStartRequest,
    state: Arc<ClientSyncState>,
) -> Result<ClientSyncResult, String> {
    let started = std::time::Instant::now();
    let context = SyncContext::from_request(&request).await?;
    activate_task_cloud_account(&context).await?;
    update_progress(&state, |progress| {
        progress.status = "RUNNING".to_string();
        progress.phase = "SCANNING".to_string();
        progress.current_file = Some("扫描客户端本机和云端文件".to_string());
    });

    let plan = build_plan(&context).await?;
    let total_bytes = plan
        .ops
        .iter()
        .map(|op| match op {
            SyncOp::Download(file) | SyncOp::DeleteCloud(file) => file.size,
            SyncOp::Upload(file) | SyncOp::DeleteLocal(file) => file.size,
        })
        .sum::<u64>();
    update_progress(&state, |progress| {
        progress.total_files = plan.ops.len();
        progress.total_bytes = total_bytes;
        progress.transferred_bytes = 0;
        progress.progress_percent = if plan.ops.is_empty() { 100.0 } else { 0.0 };
        progress.current_file = Some(format!("计划 {} 个操作", plan.ops.len()));
    });

    let mut counters = RunCounters {
        skipped: plan.skipped.len(),
        ..RunCounters::default()
    };

    execute_plan_ops(&context, plan.ops, &state, &mut counters).await;

    let final_progress = update_progress(&state, |progress| {
        if progress.status != "CANCELLED" {
            progress.status = if counters.failed > 0 {
                "FAILED".to_string()
            } else {
                "COMPLETED".to_string()
            };
            progress.phase = if counters.failed > 0 {
                "ERROR".to_string()
            } else {
                "COMPLETED".to_string()
            };
        }
        progress.progress_percent = if progress.total_files == 0 {
            100.0
        } else {
            percent(progress.processed_files, progress.total_files)
        };
        progress.transfer_speed = if started.elapsed().as_secs() > 0 {
            progress.transferred_bytes / started.elapsed().as_secs()
        } else {
            0
        };
        progress.current_file = Some(if counters.failed > 0 {
            format!(
                "失败 {} 个，完成 {} 个",
                counters.failed, progress.processed_files
            )
        } else {
            "客户端同步完成".to_string()
        });
    });

    report_sync_summary(
        &context,
        &final_progress,
        &counters,
        started.elapsed().as_millis() as u64,
    )
    .await;

    Ok(ClientSyncResult {
        task_id: context.task.id,
        downloaded_count: counters.downloaded,
        uploaded_count: counters.uploaded,
        deleted_count: counters.deleted,
        skipped_count: counters.skipped,
        failed_count: counters.failed,
        errors: counters.errors,
        progress: final_progress,
    })
}

async fn execute_plan_ops(
    context: &SyncContext,
    ops: Vec<SyncOp>,
    state: &Arc<ClientSyncState>,
    counters: &mut RunCounters,
) {
    let mut download_batch = Vec::new();
    for op in prioritize_local_delete_ops(ops) {
        match op {
            SyncOp::Download(file) => download_batch.push(file),
            other => {
                if !download_batch.is_empty() {
                    let batch = std::mem::take(&mut download_batch);
                    execute_download_batch(context, batch, state, counters).await;
                }
                if state.cancel_requested.load(Ordering::SeqCst) {
                    break;
                }
                execute_single_op(context, other, state, counters).await;
            }
        }
        if state.cancel_requested.load(Ordering::SeqCst) {
            break;
        }
    }
    if !download_batch.is_empty() && !state.cancel_requested.load(Ordering::SeqCst) {
        execute_download_batch(context, download_batch, state, counters).await;
    }
}

fn prioritize_local_delete_ops(ops: Vec<SyncOp>) -> Vec<SyncOp> {
    let mut deletes = Vec::new();
    let mut remaining = Vec::new();
    for op in ops {
        if matches!(op, SyncOp::DeleteLocal(_)) {
            deletes.push(op);
        } else {
            remaining.push(op);
        }
    }
    deletes.extend(remaining);
    deletes
}

async fn execute_single_op(
    context: &SyncContext,
    op: SyncOp,
    state: &Arc<ClientSyncState>,
    counters: &mut RunCounters,
) {
    if !wait_until_sync_can_continue(state).await {
        return;
    }

    let op_size = operation_size(&op);
    update_progress(state, |progress| {
        progress.status = "RUNNING".to_string();
        progress.phase = phase_for_operation(&op).to_string();
        progress.current_file = Some(operation_name(&op));
        progress.file_progresses = vec![ClientFileProgress {
            file_name: operation_name(&op),
            file_size: op_size,
            transferred_bytes: 0,
            percent: 0.0,
        }];
    });

    let result = execute_op(context, &op, state).await;
    match result {
        Ok(()) => match op {
            SyncOp::Download(_) => counters.downloaded += 1,
            SyncOp::Upload(_) => counters.uploaded += 1,
            SyncOp::DeleteLocal(_) | SyncOp::DeleteCloud(_) => counters.deleted += 1,
        },
        Err(err) => {
            counters.failed += 1;
            counters.errors.push(err);
        }
    }
    finish_operation_progress(state, op_size);
}

async fn execute_download_batch(
    context: &SyncContext,
    files: Vec<RemoteFileEntry>,
    state: &Arc<ClientSyncState>,
    counters: &mut RunCounters,
) {
    let thread_count = download_thread_count(&context.task) as usize;
    let total_to_fetch = files.len();
    update_progress(state, |progress| {
        progress.phase = "DOWNLOADING".to_string();
        progress.download_threads = thread_count as u16;
        progress.total_to_fetch = total_to_fetch;
        progress.fetched_details = 0;
        progress.fetch_phase = Some(format!("准备并行下载 {total_to_fetch} 个文件"));
    });

    for chunk in files.chunks(thread_count) {
        if !wait_until_sync_can_continue(state).await {
            break;
        }
        let handles = chunk
            .iter()
            .cloned()
            .map(|file| {
                let context = context.clone();
                let state = state.clone();
                tokio::spawn(async move {
                    let size = file.size;
                    let result =
                        download_remote_file_with_progress(context, file.clone(), state).await;
                    (file, size, result)
                })
            })
            .collect::<Vec<_>>();

        for handle in handles {
            match handle.await {
                Ok((file, size, result)) => {
                    match result {
                        Ok(DownloadOutcome::Downloaded) => counters.downloaded += 1,
                        Ok(DownloadOutcome::Skipped) => counters.skipped += 1,
                        Err(err) => {
                            counters.failed += 1;
                            counters.errors.push(err);
                        }
                    }
                    finish_operation_progress(state, size);
                    update_progress(state, |progress| {
                        progress.current_file = Some(format!("已完成下载: {}", file.relative_path));
                    });
                }
                Err(err) => {
                    counters.failed += 1;
                    counters.errors.push(format!("客户端下载任务失败: {err}"));
                    finish_operation_progress(state, 0);
                }
            }
        }
        if state.cancel_requested.load(Ordering::SeqCst) {
            break;
        }
    }

    update_progress(state, |progress| {
        progress.active_downloads = 0;
        progress.fetch_phase = None;
        progress.file_progresses.clear();
    });
}

async fn download_remote_file_with_progress(
    context: SyncContext,
    file: RemoteFileEntry,
    state: Arc<ClientSyncState>,
) -> Result<DownloadOutcome, String> {
    if state.cancel_requested.load(Ordering::SeqCst) {
        return Err("客户端同步已取消".to_string());
    }
    let file_name = file.relative_path.clone();
    update_progress(&state, |progress| {
        progress.status = "RUNNING".to_string();
        progress.phase = "DOWNLOADING".to_string();
        progress.current_file = Some(file_name.clone());
        progress.active_downloads = progress.active_downloads.saturating_add(1);
        progress.file_progresses.push(ClientFileProgress {
            file_name: file_name.clone(),
            file_size: file.size,
            transferred_bytes: 0,
            percent: 0.0,
        });
    });
    let result = download_remote_file(&context, &file, &state).await;
    update_progress(&state, |progress| {
        progress.active_downloads = progress.active_downloads.saturating_sub(1);
        progress.fetched_details = progress.fetched_details.saturating_add(1);
        progress.fetch_phase = Some(format!(
            "已完成下载 {}/{}",
            progress.fetched_details, progress.total_to_fetch
        ));
        progress
            .file_progresses
            .retain(|item| item.file_name != file_name);
    });
    result
}

async fn wait_until_sync_can_continue(state: &Arc<ClientSyncState>) -> bool {
    if state.cancel_requested.load(Ordering::SeqCst) {
        mark_sync_cancelled(state);
        return false;
    }
    while state.pause_requested.load(Ordering::SeqCst) {
        update_progress(state, |progress| {
            progress.status = "PAUSED".to_string();
            progress.phase = "PAUSED".to_string();
            progress.current_file = Some("客户端同步已暂停".to_string());
        });
        tokio::time::sleep(std::time::Duration::from_millis(300)).await;
        if state.cancel_requested.load(Ordering::SeqCst) {
            mark_sync_cancelled(state);
            return false;
        }
    }
    true
}

fn finish_operation_progress(state: &Arc<ClientSyncState>, op_size: u64) {
    update_progress(state, |progress| {
        progress.processed_files += 1;
        progress.transferred_bytes = progress.transferred_bytes.saturating_add(op_size);
        progress.progress_percent = percent(progress.processed_files, progress.total_files);
        if progress.active_downloads == 0 {
            progress.file_progresses.clear();
        }
    });
}

fn mark_sync_cancelled(state: &Arc<ClientSyncState>) {
    update_progress(state, |progress| {
        progress.status = "CANCELLED".to_string();
        progress.phase = "CANCELLED".to_string();
        progress.current_file = Some("客户端同步已取消".to_string());
    });
}

fn install_client_sync_task(
    request: ClientSyncStartRequest,
) -> Result<ClientSyncControlResult, String> {
    let Some(task_id) = request.task.id else {
        return Err("客户端托管同步任务需要任务ID".to_string());
    };
    if request.task.enabled == Some(false) {
        return Ok(unwatch_client_sync_task(Some(task_id)));
    }

    let stop_requested = Arc::new(AtomicBool::new(false));
    if let Some(previous) = client_tasks().lock().unwrap().remove(&task_id) {
        previous.stop_requested.store(true, Ordering::SeqCst);
    }

    let managed = Arc::new(ClientManagedTask {
        stop_requested: stop_requested.clone(),
    });
    client_tasks().lock().unwrap().insert(task_id, managed);

    if request.task.real_time_sync.unwrap_or(false) && task_allows_local_watch(&request.task) {
        spawn_realtime_watcher(request.clone(), stop_requested.clone());
    }
    spawn_schedule_runner(request.clone(), stop_requested);

    crate::client_ops::append_client_log(
        "INFO",
        &format!("managed client sync task installed: {task_id}"),
    );
    Ok(control_result(
        Some(task_id),
        "WATCHING",
        "客户端同步任务已托管到 Windows 客户端",
        get_client_sync_progress(Some(task_id)),
    ))
}

fn spawn_schedule_runner(request: ClientSyncStartRequest, stop_requested: Arc<AtomicBool>) {
    thread::spawn(move || {
        let mut last_run_key: Option<String> = None;
        loop {
            if stop_requested.load(Ordering::SeqCst) {
                break;
            }
            let now = Local::now();
            if schedule_due(&request.task, now) {
                let run_key = format!("{}-{:02}", now.format("%Y%m%d%H%M"), now.second());
                if last_run_key.as_deref() != Some(run_key.as_str()) {
                    last_run_key = Some(run_key);
                    trigger_managed_sync(request.clone(), "SCHEDULE");
                }
            }
            thread::sleep(std::time::Duration::from_secs(15));
        }
    });
}

fn spawn_realtime_watcher(request: ClientSyncStartRequest, stop_requested: Arc<AtomicBool>) {
    thread::spawn(move || {
        let Ok(root) = std::fs::canonicalize(&request.task.local_path) else {
            crate::client_ops::append_client_log(
                "WARN",
                &format!(
                    "client sync watch path missing: {}",
                    request.task.local_path
                ),
            );
            return;
        };
        let mut last_snapshot = local_watch_snapshot(&request.task, &root);
        let mut last_trigger = std::time::Instant::now()
            .checked_sub(std::time::Duration::from_secs(30))
            .unwrap_or_else(std::time::Instant::now);
        loop {
            if stop_requested.load(Ordering::SeqCst) {
                break;
            }
            thread::sleep(std::time::Duration::from_secs(5));
            let snapshot = local_watch_snapshot(&request.task, &root);
            if snapshot != last_snapshot
                && last_trigger.elapsed() >= std::time::Duration::from_secs(10)
            {
                last_snapshot = snapshot;
                last_trigger = std::time::Instant::now();
                trigger_managed_sync(request.clone(), "WATCH");
            } else {
                last_snapshot = snapshot;
            }
        }
    });
}

fn trigger_managed_sync(request: ClientSyncStartRequest, source: &'static str) {
    let Some(task_id) = request.task.id else {
        return;
    };
    if managed_task_is_running(task_id) {
        return;
    }
    crate::client_ops::append_client_log(
        "INFO",
        &format!("trigger client sync task {task_id} by {source}"),
    );
    tauri::async_runtime::spawn(async move {
        crate::client_ops::register_with_backend(&request.backend_url).await;
        let state = register_sync_state(&request.task);
        if let Err(err) = run_client_sync_task(request, state.clone()).await {
            update_progress(&state, |progress| {
                progress.status = "FAILED".to_string();
                progress.phase = "ERROR".to_string();
                progress.current_file = Some(err.clone());
            });
            crate::client_ops::append_client_log(
                "ERROR",
                &format!("managed client sync failed: {err}"),
            );
        }
    });
}

#[derive(Clone)]
struct SyncContext {
    backend_url: String,
    authorization: Option<String>,
    task: ClientSyncTask,
    cloud_account_type: String,
    local_root: PathBuf,
    client: reqwest::Client,
    blacklist_file_ids: HashSet<String>,
}

impl SyncContext {
    async fn from_request(request: &ClientSyncStartRequest) -> Result<Self, String> {
        let backend_url = request.backend_url.trim().trim_end_matches('/').to_string();
        if backend_url.is_empty() {
            return Err("后端地址不能为空".to_string());
        }
        let local_root = normalize_local_root(&request.task.local_path).await?;
        let cloud_account_type = request
            .task
            .cloud_account_type
            .as_deref()
            .unwrap_or("CLOUD115")
            .to_uppercase();
        if cloud_account_type == "CLOUD115"
            && request.task.download_mode.as_deref() == Some("FOLDER_PACK")
        {
            crate::client_ops::append_client_log(
                "WARN",
                "Windows client sync uses recursive file download for local paths",
            );
        }
        let client = crate::config::build_http_client()?;
        let blacklist_file_ids = load_task_blacklist(
            &client,
            &backend_url,
            &request.authorization,
            request.task.id,
        )
        .await?;
        Ok(Self {
            backend_url,
            authorization: request.authorization.clone(),
            task: request.task.clone(),
            cloud_account_type,
            local_root,
            client,
            blacklist_file_ids,
        })
    }

    fn task_name(&self) -> String {
        self.task.task_name.clone().unwrap_or_else(|| {
            self.task
                .id
                .map(|id| format!("客户端同步任务 {id}"))
                .unwrap_or_else(|| "客户端同步任务".to_string())
        })
    }

    fn can_upload(&self) -> bool {
        self.task.sync_direction.eq_ignore_ascii_case("UPLOAD_ONLY")
            || self
                .task
                .sync_direction
                .eq_ignore_ascii_case("BIDIRECTIONAL")
    }

    fn can_download(&self) -> bool {
        self.task
            .sync_direction
            .eq_ignore_ascii_case("DOWNLOAD_ONLY")
            || self
                .task
                .sync_direction
                .eq_ignore_ascii_case("BIDIRECTIONAL")
    }

    fn category_filter_applicable(&self) -> bool {
        self.cloud_account_type == "CLOUD115"
            && self.can_download()
            && self.task.category_filter_enabled.unwrap_or(false)
    }

    fn hash_compare_enabled(&self) -> bool {
        self.task.hash_compare_enabled.unwrap_or(false)
    }

    fn remote_file_blacklisted(&self, file: &RemoteFileEntry) -> bool {
        self.blacklist_file_ids.contains(&file.file_id)
            || file
                .item
                .file_id
                .as_ref()
                .map(|file_id| self.blacklist_file_ids.contains(file_id))
                .unwrap_or(false)
            || file
                .item
                .path
                .as_ref()
                .map(|path| self.blacklist_file_ids.contains(path))
                .unwrap_or(false)
    }
}

async fn build_plan(context: &SyncContext) -> Result<Plan, String> {
    let mut local_files = scan_local_files(context).await?;
    let remote_files = scan_remote_files(context).await?;
    let hash_compare_enabled = context.hash_compare_enabled();
    if context.category_filter_applicable() && hash_compare_enabled {
        populate_local_sha1_for_matching_names(&mut local_files, &remote_files)?;
    }
    let category_filter_mode = context.category_filter_applicable();
    let local_by_path = local_files
        .into_iter()
        .map(|file| (file.relative_path.to_lowercase(), file))
        .collect::<HashMap<_, _>>();
    let remote_by_path = remote_files
        .into_iter()
        .map(|file| (file.relative_path.to_lowercase(), file))
        .collect::<HashMap<_, _>>();
    let mut plan = Plan::default();

    if context.can_download() {
        for (key, remote) in &remote_by_path {
            if category_filter_mode {
                if local_by_path
                    .values()
                    .any(|local| local_matches_remote(local, remote, hash_compare_enabled))
                {
                    plan.skipped.push(remote_preview(
                        remote,
                        "CLOUD",
                        skip_reason(hash_compare_enabled),
                    ));
                } else {
                    plan.ops.push(SyncOp::Download(remote.clone()));
                }
                continue;
            }
            match local_by_path.get(key) {
                Some(local) if local_matches_remote(local, remote, hash_compare_enabled) => {
                    plan.skipped.push(remote_preview(
                        remote,
                        "CLOUD",
                        skip_reason(hash_compare_enabled),
                    ));
                }
                Some(_)
                    if context.task.conflict_strategy.as_deref() == Some("OVERWRITE_CLOUD")
                        && context.can_upload() => {}
                Some(_) if context.task.conflict_strategy.as_deref() == Some("KEEP_CLOUD") => {
                    plan.ops.push(SyncOp::Download(remote.clone()));
                }
                Some(_) => {
                    plan.ops.push(SyncOp::Download(remote.clone()));
                }
                None => plan.ops.push(SyncOp::Download(remote.clone())),
            }
        }
    }

    if context.can_upload() && !category_filter_mode {
        for (key, local) in &local_by_path {
            match remote_by_path.get(key) {
                Some(remote) if local_matches_remote(local, remote, hash_compare_enabled) => {
                    plan.skipped.push(local_preview(
                        local,
                        "LOCAL",
                        skip_reason(hash_compare_enabled),
                    ));
                }
                Some(_)
                    if context.task.conflict_strategy.as_deref() == Some("KEEP_CLOUD")
                        && context.can_download() => {}
                Some(_)
                    if context.task.conflict_strategy.as_deref() == Some("AUTO_RENAME")
                        && context.can_download() => {}
                Some(_) => plan.ops.push(SyncOp::Upload(local.clone())),
                None => plan.ops.push(SyncOp::Upload(local.clone())),
            }
        }
    }

    if context.task.delete_sync_enabled.unwrap_or(false) {
        if context
            .task
            .sync_direction
            .eq_ignore_ascii_case("DOWNLOAD_ONLY")
        {
            for (key, local) in &local_by_path {
                if !remote_by_path.contains_key(key) {
                    plan.ops.push(SyncOp::DeleteLocal(local.clone()));
                }
            }
        } else if context
            .task
            .sync_direction
            .eq_ignore_ascii_case("UPLOAD_ONLY")
            && !context.task.keep_cloud_on_local_delete.unwrap_or(false)
        {
            for (key, remote) in &remote_by_path {
                if !local_by_path.contains_key(key) {
                    plan.ops.push(SyncOp::DeleteCloud(remote.clone()));
                }
            }
        }
    }

    Ok(plan)
}

async fn load_task_blacklist(
    client: &reqwest::Client,
    backend_url: &str,
    authorization: &Option<String>,
    task_id: Option<i64>,
) -> Result<HashSet<String>, String> {
    let Some(task_id) = task_id else {
        return Ok(HashSet::new());
    };
    let url = format!("{backend_url}/api/sync/blacklist/task/{task_id}");
    let mut builder = client.get(url);
    if let Some(token) = authorization.as_ref().filter(|value| !value.is_empty()) {
        builder = builder.header(header::AUTHORIZATION, token);
    }
    let response: ApiResponse<Vec<FilterListItem>> = builder
        .send()
        .await
        .map_err(|err| format!("获取同步黑名单失败: {err}"))?
        .error_for_status()
        .map_err(|err| format!("获取同步黑名单失败: {err}"))?
        .json()
        .await
        .map_err(|err| format!("解析同步黑名单失败: {err}"))?;
    if !response.success {
        return Err(response
            .message
            .unwrap_or_else(|| "获取同步黑名单失败".to_string()));
    }
    Ok(response
        .data
        .unwrap_or_default()
        .into_iter()
        .filter_map(|item| item.file_id)
        .filter(|file_id| !file_id.trim().is_empty())
        .collect())
}

async fn activate_task_cloud_account(context: &SyncContext) -> Result<(), String> {
    if context.cloud_account_type != "CLOUD115" && context.cloud_account_type != "BAIDU_PAN" {
        return Ok(());
    }
    let Some(account_id) = cloud_account_id(&context.task) else {
        return Ok(());
    };
    if account_id == "0" || account_id == "-1" {
        return Ok(());
    }
    let provider = if context.cloud_account_type == "BAIDU_PAN" {
        "BAIDU_PAN"
    } else {
        "CLOUD115"
    };
    let account_id = resolve_oauth_account_id(context, provider, &account_id).await?;
    let url = format!(
        "{}/api/auth/accounts/{}/activate?provider={}",
        context.backend_url,
        encode_query_value(&account_id),
        provider
    );
    let mut builder = context.client.post(url);
    if let Some(token) = context
        .authorization
        .as_ref()
        .filter(|value| !value.is_empty())
    {
        builder = builder.header(header::AUTHORIZATION, token);
    }
    let response: ApiResponse<serde_json::Value> = builder
        .send()
        .await
        .map_err(|err| format!("激活任务云账号失败: {err}"))?
        .error_for_status()
        .map_err(|err| format!("激活任务云账号失败: {err}"))?
        .json()
        .await
        .map_err(|err| format!("解析任务云账号激活结果失败: {err}"))?;
    if response.success {
        Ok(())
    } else {
        Err(response
            .message
            .unwrap_or_else(|| "激活任务云账号失败".to_string()))
    }
}

async fn resolve_oauth_account_id(
    context: &SyncContext,
    provider: &str,
    selected_account: &str,
) -> Result<String, String> {
    let Ok(db_id) = selected_account.parse::<i64>() else {
        return Ok(selected_account.to_string());
    };
    let url = format!(
        "{}/api/auth/accounts?provider={provider}",
        context.backend_url
    );
    let mut builder = context.client.get(url);
    if let Some(token) = context
        .authorization
        .as_ref()
        .filter(|value| !value.is_empty())
    {
        builder = builder.header(header::AUTHORIZATION, token);
    }
    let response: ApiResponse<Vec<OAuthAccountItem>> = builder
        .send()
        .await
        .map_err(|err| format!("获取云账号列表失败: {err}"))?
        .error_for_status()
        .map_err(|err| format!("获取云账号列表失败: {err}"))?
        .json()
        .await
        .map_err(|err| format!("解析云账号列表失败: {err}"))?;
    if !response.success {
        return Err(response
            .message
            .unwrap_or_else(|| "获取云账号列表失败".to_string()));
    }
    response
        .data
        .unwrap_or_default()
        .into_iter()
        .find(|item| item.id == Some(db_id))
        .and_then(|item| item.account_id)
        .filter(|value| !value.trim().is_empty())
        .ok_or_else(|| format!("找不到任务选择的云账号: {selected_account}"))
}

async fn scan_local_files(context: &SyncContext) -> Result<Vec<LocalFileEntry>, String> {
    let root = context.local_root.clone();
    let task = context.task.clone();
    tokio::task::spawn_blocking(move || {
        let mut files = Vec::new();
        for entry in WalkDir::new(&root).into_iter().filter_map(Result::ok) {
            let path = entry.path();
            if !path.is_file() {
                continue;
            }
            let rel = path
                .strip_prefix(&root)
                .unwrap_or(path)
                .to_string_lossy()
                .replace('\\', "/");
            let meta = match entry.metadata() {
                Ok(meta) => meta,
                Err(_) => continue,
            };
            if !should_include_path(&task, &rel, meta.len()) {
                continue;
            }
            files.push(LocalFileEntry {
                relative_path: rel,
                path: path.to_path_buf(),
                file_name: file_name_string(path),
                size: meta.len(),
                sha1: None,
                modified: system_time_to_millis(meta.modified().ok()),
            });
        }
        Ok::<_, String>(files)
    })
    .await
    .map_err(|err| format!("扫描本机目录失败: {err}"))?
}

async fn scan_remote_files(context: &SyncContext) -> Result<Vec<RemoteFileEntry>, String> {
    if context.category_filter_applicable() {
        return scan_cloud115_category_files(context).await;
    }

    let mut queue = vec![RemoteDir {
        cloud_path: context.task.cloud_path.clone(),
        relative_dir: String::new(),
    }];
    let mut files = Vec::new();

    while let Some(dir) = queue.pop() {
        let items = list_remote_dir(context, &dir.cloud_path).await?;
        for item in items {
            let name = item
                .file_name
                .clone()
                .or_else(|| {
                    item.path
                        .as_ref()
                        .and_then(|path| file_name_from_path(path))
                })
                .unwrap_or_else(|| "file".to_string());
            let relative_path = join_relative_path(&dir.relative_dir, &name);
            if item_is_dir(&item) {
                let next_cloud_path =
                    next_cloud_path(&context.cloud_account_type, &dir.cloud_path, &item, &name);
                queue.push(RemoteDir {
                    cloud_path: next_cloud_path,
                    relative_dir: relative_path,
                });
                continue;
            }
            let Some(file_id) = item.file_id.clone().or_else(|| item.path.clone()) else {
                continue;
            };
            let size = item.file_size.unwrap_or(0);
            if !should_include_path(&context.task, &relative_path, size) {
                continue;
            }
            let remote = RemoteFileEntry {
                relative_path,
                file_id,
                file_name: name,
                size,
                item,
            };
            if context.remote_file_blacklisted(&remote) {
                continue;
            }
            files.push(remote);
        }
    }
    Ok(files)
}

async fn scan_cloud115_category_files(
    context: &SyncContext,
) -> Result<Vec<RemoteFileEntry>, String> {
    let mut cloud_dir_id = context.task.cloud_path.clone();
    if !cloud_dir_id.chars().all(|ch| ch.is_ascii_digit()) {
        cloud_dir_id = resolve_cloud115_directory_id(context, &context.task.cloud_path).await?;
    }

    let category_code = context
        .task
        .category_code
        .as_deref()
        .filter(|value| !value.trim().is_empty())
        .unwrap_or("4");
    let sort_field = context
        .task
        .category_sort_field
        .as_deref()
        .filter(|value| !value.trim().is_empty())
        .unwrap_or("user_utime");
    let desc = if context.task.category_sort_asc.unwrap_or(false) {
        0
    } else {
        1
    };
    let mut offset = 0;
    let limit = 1150;
    let mut candidates = Vec::new();

    loop {
        let url = format!(
            "{}/api/cloud/file/list?cid={}&limit={}&offset={}&type={}&order={}&desc={}&force=true",
            context.backend_url,
            encode_query_value(&cloud_dir_id),
            limit,
            offset,
            encode_query_value(category_code),
            encode_query_value(sort_field),
            desc
        );
        let mut builder = context.client.get(url);
        if let Some(token) = context
            .authorization
            .as_ref()
            .filter(|value| !value.is_empty())
        {
            builder = builder.header(header::AUTHORIZATION, token);
        }
        let response: ApiResponse<CloudListData> = builder
            .send()
            .await
            .map_err(|err| format!("获取115分类文件失败: {err}"))?
            .error_for_status()
            .map_err(|err| format!("获取115分类文件失败: {err}"))?
            .json()
            .await
            .map_err(|err| format!("解析115分类文件失败: {err}"))?;
        if !response.success {
            return Err(response
                .message
                .unwrap_or_else(|| "获取115分类文件失败".to_string()));
        }
        let Some(data) = response.data else {
            break;
        };
        let mut page = data.data;
        page.extend(data.objects);
        if page.is_empty() {
            break;
        }
        let page_len = page.len();
        candidates.extend(page);
        if page_len < limit {
            break;
        }
        offset += limit;
    }

    let mut remote_files = candidates
        .into_iter()
        .filter(|item| !item_is_dir(item))
        .filter_map(|item| {
            let name = item.file_name.clone().or_else(|| {
                item.path
                    .as_ref()
                    .and_then(|path| file_name_from_path(path))
            })?;
            let file_id = item.file_id.clone().or_else(|| item.path.clone())?;
            let size = item.file_size.unwrap_or(0);
            if !should_include_path(&context.task, &name, size) {
                return None;
            }
            let remote = RemoteFileEntry {
                relative_path: sanitize_path_segment(&name),
                file_id,
                file_name: name,
                size,
                item,
            };
            (!context.remote_file_blacklisted(&remote)).then_some(remote)
        })
        .collect::<Vec<_>>();

    sort_category_files(
        &mut remote_files,
        sort_field,
        context.task.category_sort_asc.unwrap_or(false),
    );
    apply_category_limit(&mut remote_files, &context.task);
    Ok(remote_files)
}

async fn execute_op(
    context: &SyncContext,
    op: &SyncOp,
    state: &Arc<ClientSyncState>,
) -> Result<(), String> {
    match op {
        SyncOp::Download(file) => download_remote_file(context, file, state).await.map(|_| ()),
        SyncOp::Upload(file) => upload_local_file(context, file, state).await,
        SyncOp::DeleteLocal(file) => delete_local_file(context, file).await,
        SyncOp::DeleteCloud(file) => delete_remote_file(context, file).await,
    }
}

async fn download_remote_file(
    context: &SyncContext,
    file: &RemoteFileEntry,
    state: &Arc<ClientSyncState>,
) -> Result<DownloadOutcome, String> {
    let endpoint = download_endpoint(&context.cloud_account_type, &context.task, &file.item)
        .ok_or_else(|| format!("缺少下载标识: {}", file.file_name))?;
    let target_dir = context
        .local_root
        .join(relative_parent(&file.relative_path).unwrap_or_default());
    fs::create_dir_all(&target_dir)
        .await
        .map_err(|err| format!("创建下载目录失败: {err}"))?;
    let file_name = Path::new(&file.relative_path)
        .file_name()
        .map(|value| value.to_string_lossy().to_string())
        .unwrap_or_else(|| file.file_name.clone());
    let sanitized_file_name = crate::transfer::sanitize_file_name(&file_name);
    let target_path = target_dir.join(&sanitized_file_name);
    if local_file_matches_remote(&target_path, file, context.hash_compare_enabled()).await {
        update_download_file_progress(
            state,
            &file.relative_path,
            &sanitized_file_name,
            file.size,
            file.size,
            file.size,
            0,
        );
        update_progress(state, |progress| {
            progress.current_file = Some(format!("本地已存在，跳过下载: {}", file.relative_path));
        });
        return Ok(DownloadOutcome::Skipped);
    }
    let conflict_strategy = if context.category_filter_applicable() {
        crate::transfer::ConflictStrategy::Overwrite
    } else {
        download_conflict_strategy(context)
    };

    let state_for_progress = state.clone();
    let relative_path_for_progress = file.relative_path.clone();
    let expected_size = file.size;
    let progress_callback: crate::transfer::DownloadProgressCallback =
        Arc::new(move |update: crate::transfer::DownloadProgressUpdate| {
            let total = update.total_bytes.unwrap_or(expected_size);
            update_download_file_progress(
                &state_for_progress,
                &relative_path_for_progress,
                &update.file_name,
                expected_size,
                total,
                update.downloaded_bytes,
                update.speed_bytes_per_sec,
            );
        });

    let result = crate::transfer::start_download_with_progress(
        crate::transfer::DownloadRequest {
            backend_url: context.backend_url.clone(),
            endpoint,
            method: if context.cloud_account_type == "BAIDU_PAN" {
                Some("POST".to_string())
            } else {
                Some("GET".to_string())
            },
            body: baidu_download_body(&context.cloud_account_type, &file.item),
            target_dir: target_dir.to_string_lossy().to_string(),
            file_name: Some(file_name),
            conflict_strategy: Some(conflict_strategy),
            authorization: context.authorization.clone(),
            task_id: context.task.id,
            direct_url: context.cloud_account_type == "CLOUD115",
        },
        progress_callback,
    )
    .await?;
    let transferred = if result.skipped {
        0
    } else {
        result.downloaded_bytes
    };
    update_download_file_progress(
        state,
        &file.relative_path,
        &result.file_name,
        file.size,
        result.total_bytes.unwrap_or(file.size),
        transferred,
        0,
    );
    Ok(if result.skipped {
        DownloadOutcome::Skipped
    } else {
        DownloadOutcome::Downloaded
    })
}

async fn local_file_matches_remote(
    target_path: &Path,
    remote: &RemoteFileEntry,
    require_hash: bool,
) -> bool {
    let Ok(metadata) = fs::metadata(target_path).await else {
        return false;
    };
    if !metadata.is_file() {
        return false;
    }
    if metadata.len() != remote.size {
        return false;
    }
    if !require_hash {
        return true;
    }
    let Some(cloud_sha1) = cloud_sha1(remote).filter(|value| !value.is_empty()) else {
        return false;
    };
    tokio::task::spawn_blocking({
        let path = target_path.to_path_buf();
        move || calculate_file_hash(&path)
    })
    .await
    .ok()
    .and_then(Result::ok)
    .map(|local_sha1| local_sha1.eq_ignore_ascii_case(&cloud_sha1))
    .unwrap_or(false)
}

fn update_download_file_progress(
    state: &Arc<ClientSyncState>,
    relative_path: &str,
    download_file_name: &str,
    expected_size: u64,
    total_bytes: u64,
    transferred_bytes: u64,
    speed_bytes_per_sec: u64,
) {
    update_progress(state, |progress| {
        let file_size = if expected_size > 0 {
            expected_size
        } else {
            total_bytes
        };
        let percent = if file_size == 0 {
            100.0
        } else {
            (transferred_bytes as f64 * 100.0 / file_size as f64).min(100.0)
        };
        if speed_bytes_per_sec > 0 {
            progress.transfer_speed = speed_bytes_per_sec;
        }
        if let Some(item) = progress
            .file_progresses
            .iter_mut()
            .find(|item| item.file_name == relative_path || item.file_name == download_file_name)
        {
            item.file_size = file_size;
            item.transferred_bytes = transferred_bytes;
            item.percent = percent;
        } else {
            progress.file_progresses.push(ClientFileProgress {
                file_name: relative_path.to_string(),
                file_size,
                transferred_bytes,
                percent,
            });
        }
    });
}

async fn upload_local_file(
    context: &SyncContext,
    file: &LocalFileEntry,
    state: &Arc<ClientSyncState>,
) -> Result<(), String> {
    let (endpoint, form_fields) = upload_endpoint(context, file).await?;
    let mut fields = form_fields;
    if let Some(limit) = context.task.upload_speed_limit.filter(|value| *value > 0) {
        fields.insert("speedLimitKBps".to_string(), limit.to_string());
    }
    let result = crate::transfer::upload_local_file(crate::transfer::UploadRequest {
        backend_url: context.backend_url.clone(),
        endpoint,
        file_path: file.path.to_string_lossy().to_string(),
        file_name: Some(file.file_name.clone()),
        form_fields: Some(fields),
        authorization: context.authorization.clone(),
    })
    .await?;
    update_progress(state, |progress| {
        progress.file_progresses = vec![ClientFileProgress {
            file_name: file.file_name.clone(),
            file_size: file.size,
            transferred_bytes: result.total_bytes,
            percent: 100.0,
        }];
    });
    Ok(())
}

async fn delete_local_file(context: &SyncContext, file: &LocalFileEntry) -> Result<(), String> {
    let target = file.path.clone();
    if !target.starts_with(&context.local_root) {
        return Err("删除目标不在同步目录内".to_string());
    }
    tokio::task::spawn_blocking(move || {
        std::fs::remove_file(&target).map_err(|err| format!("永久删除本地文件失败: {err}"))
    })
    .await
    .map_err(|err| format!("删除本地文件失败: {err}"))?
}

async fn delete_remote_file(context: &SyncContext, file: &RemoteFileEntry) -> Result<(), String> {
    let endpoint = delete_endpoint(context, file)?;
    let mut builder = context.client.delete(endpoint);
    if let Some(token) = context
        .authorization
        .as_ref()
        .filter(|value| !value.is_empty())
    {
        builder = builder.header(header::AUTHORIZATION, token);
    }
    let response: ApiResponse<serde_json::Value> = builder
        .send()
        .await
        .map_err(|err| format!("删除云端文件失败: {err}"))?
        .error_for_status()
        .map_err(|err| format!("删除云端文件失败: {err}"))?
        .json()
        .await
        .map_err(|err| format!("解析删除结果失败: {err}"))?;
    if response.success {
        Ok(())
    } else {
        Err(response
            .message
            .unwrap_or_else(|| "删除云端文件失败".to_string()))
    }
}

async fn list_remote_dir(
    context: &SyncContext,
    cloud_path: &str,
) -> Result<Vec<CloudFileItem>, String> {
    let url = if context.cloud_account_type == "BAIDU_PAN" {
        format!(
            "{}/api/baidu-pan/file/list?cid={}&limit=1000",
            context.backend_url,
            encode_query_value(cloud_path)
        )
    } else if context.cloud_account_type == "OBJECT_STORAGE" {
        let account_id = cloud_account_id(&context.task)
            .ok_or_else(|| "对象存储客户端同步需要选择账号".to_string())?;
        let prefix = normalize_object_prefix(cloud_path);
        format!(
            "{}/api/storage/accounts/{account_id}/list?prefix={}&delimiter=%2F&limit=1000",
            context.backend_url,
            encode_query_value(&prefix)
        )
    } else {
        let account_param = cloud_account_id(&context.task)
            .map(|id| format!("&cloudAccountId={}", encode_query_value(&id)))
            .unwrap_or_default();
        format!(
            "{}/api/sync/folder/files?cloudPath={}{}",
            context.backend_url,
            encode_query_value(cloud_path),
            account_param
        )
    };

    let mut builder = context.client.get(url);
    if let Some(token) = context
        .authorization
        .as_ref()
        .filter(|value| !value.is_empty())
    {
        builder = builder.header(header::AUTHORIZATION, token);
    }

    let response: ApiResponse<serde_json::Value> = builder
        .send()
        .await
        .map_err(|err| format!("获取云端目录失败: {err}"))?
        .error_for_status()
        .map_err(|err| format!("获取云端目录失败: {err}"))?
        .json()
        .await
        .map_err(|err| format!("解析云端目录失败: {err}"))?;

    if !response.success {
        return Err(response
            .message
            .unwrap_or_else(|| "获取云端目录失败".to_string()));
    }

    let Some(data) = response.data else {
        return Ok(Vec::new());
    };

    if context.cloud_account_type == "OBJECT_STORAGE" {
        let list: CloudListData =
            serde_json::from_value(data).map_err(|err| format!("解析对象存储目录失败: {err}"))?;
        let mut items = list.data;
        items.extend(list.objects);
        return Ok(items);
    }

    if let Some(items) = data.as_array() {
        return serde_json::from_value(serde_json::Value::Array(items.clone()))
            .map_err(|err| format!("解析云端目录失败: {err}"));
    }

    if let Some(items) = data.get("data") {
        return serde_json::from_value(items.clone())
            .map_err(|err| format!("解析云端目录失败: {err}"));
    }

    Ok(Vec::new())
}

fn register_sync_state(task: &ClientSyncTask) -> Arc<ClientSyncState> {
    let id = task.id.unwrap_or_else(|| now_millis_u64() as i64);
    let state = Arc::new(ClientSyncState {
        cancel_requested: AtomicBool::new(false),
        pause_requested: AtomicBool::new(false),
        progress: Mutex::new(initial_progress(task)),
    });
    sync_tasks().lock().unwrap().insert(id, state.clone());
    state
}

fn initial_progress(task: &ClientSyncTask) -> ClientSyncProgress {
    ClientSyncProgress {
        task_id: task.id,
        task_name: task.task_name.clone().unwrap_or_else(|| {
            task.id
                .map(|id| format!("客户端同步任务 {id}"))
                .unwrap_or_else(|| "客户端同步任务".to_string())
        }),
        current_file: None,
        processed_files: 0,
        total_files: 0,
        progress_percent: 0.0,
        transfer_speed: 0,
        total_bytes: 0,
        transferred_bytes: 0,
        estimated_time: None,
        status: "RUNNING".to_string(),
        phase: "SCANNING".to_string(),
        fetched_details: 0,
        total_to_fetch: 0,
        fetch_phase: None,
        active_downloads: 0,
        download_threads: download_thread_count(task),
        deleted_files: None,
        deleted_bytes: None,
        file_progresses: Vec::new(),
    }
}

fn sync_tasks() -> &'static Mutex<HashMap<i64, Arc<ClientSyncState>>> {
    SYNC_TASKS.get_or_init(|| Mutex::new(HashMap::new()))
}

fn client_tasks() -> &'static Mutex<HashMap<i64, Arc<ClientManagedTask>>> {
    CLIENT_TASKS.get_or_init(|| Mutex::new(HashMap::new()))
}

fn managed_task_is_running(task_id: i64) -> bool {
    sync_tasks()
        .lock()
        .unwrap()
        .get(&task_id)
        .map(|state| {
            let status = state.progress.lock().unwrap().status.clone();
            status == "RUNNING" || status == "PAUSED"
        })
        .unwrap_or(false)
}

fn update_control_flag(
    task_id: Option<i64>,
    pause: bool,
    cancel: bool,
    status: &str,
    message: &str,
) -> ClientSyncControlResult {
    let Some(id) = task_id else {
        return control_result(task_id, "ERROR", "缺少任务ID", None);
    };
    let Some(state) = sync_tasks().lock().unwrap().get(&id).cloned() else {
        return control_result(task_id, "NOT_FOUND", "客户端同步任务不存在", None);
    };
    state.pause_requested.store(pause, Ordering::SeqCst);
    state.cancel_requested.store(cancel, Ordering::SeqCst);
    let progress = update_progress(&state, |progress| {
        progress.status = status.to_string();
        progress.phase = status.to_string();
    });
    control_result(task_id, status, message, Some(progress))
}

fn control_result(
    task_id: Option<i64>,
    status: &str,
    message: &str,
    progress: Option<ClientSyncProgress>,
) -> ClientSyncControlResult {
    ClientSyncControlResult {
        task_id,
        status: status.to_string(),
        message: message.to_string(),
        progress,
    }
}

fn update_progress(
    state: &Arc<ClientSyncState>,
    update: impl FnOnce(&mut ClientSyncProgress),
) -> ClientSyncProgress {
    let mut progress = state.progress.lock().unwrap();
    update(&mut progress);
    progress.clone()
}

fn download_thread_count(task: &ClientSyncTask) -> u16 {
    task.download_threads.unwrap_or(1).clamp(1, 10)
}

fn task_allows_local_watch(task: &ClientSyncTask) -> bool {
    task.sync_direction.eq_ignore_ascii_case("UPLOAD_ONLY")
        || task.sync_direction.eq_ignore_ascii_case("BIDIRECTIONAL")
}

fn local_watch_snapshot(task: &ClientSyncTask, root: &Path) -> HashSet<String> {
    WalkDir::new(root)
        .into_iter()
        .filter_map(Result::ok)
        .filter(|entry| entry.path().is_file())
        .filter_map(|entry| {
            let path = entry.path();
            let rel = path
                .strip_prefix(root)
                .ok()?
                .to_string_lossy()
                .replace('\\', "/");
            let meta = entry.metadata().ok()?;
            if !should_include_path(task, &rel, meta.len()) {
                return None;
            }
            Some(format!(
                "{}:{}:{}",
                rel.to_lowercase(),
                meta.len(),
                system_time_to_millis(meta.modified().ok())
            ))
        })
        .collect()
}

fn schedule_due(task: &ClientSyncTask, now: chrono::DateTime<Local>) -> bool {
    if task.enabled == Some(false) {
        return false;
    }
    let frequency = task
        .sync_frequency
        .as_deref()
        .unwrap_or("DAILY")
        .to_uppercase();
    let cron = task.cron_expression.as_deref().unwrap_or("").trim();

    if frequency == "CUSTOM" && !cron.is_empty() {
        return cron_due(cron, now);
    }
    if !cron.is_empty() && cron_due(cron, now) {
        return true;
    }

    match frequency.as_str() {
        "INTERVAL" => now.second() < 15 && now.minute() % 30 == 0,
        "HOURLY" => now.minute() == 0 && now.second() < 15,
        "WEEKLY" => {
            now.weekday().number_from_sunday() == 1
                && now.hour() == 2
                && now.minute() == 0
                && now.second() < 15
        }
        "DAILY" | _ => now.hour() == 2 && now.minute() == 0 && now.second() < 15,
    }
}

fn cron_due(cron: &str, now: chrono::DateTime<Local>) -> bool {
    let parts = cron.split_whitespace().collect::<Vec<_>>();
    if parts.len() != 6 {
        return false;
    }
    matches_cron_second(parts[0], now.second())
        && matches_cron_field(parts[1], now.minute(), 0, 59)
        && matches_cron_field(parts[2], now.hour(), 0, 23)
        && matches_cron_field(parts[3], now.day(), 1, 31)
        && matches_cron_field(parts[4], now.month(), 1, 12)
        && matches_cron_week(parts[5], now.weekday().number_from_sunday())
}

fn matches_cron_second(field: &str, value: u32) -> bool {
    if field.trim() == "0" {
        return value < 15;
    }
    matches_cron_field(field, value, 0, 59)
}

fn matches_cron_week(field: &str, value: u32) -> bool {
    if matches_cron_field(field, value, 1, 7) {
        return true;
    }
    let upper = field.to_uppercase();
    let numeric = match upper.as_str() {
        "SUN" => Some(1),
        "MON" => Some(2),
        "TUE" => Some(3),
        "WED" => Some(4),
        "THU" => Some(5),
        "FRI" => Some(6),
        "SAT" => Some(7),
        _ => None,
    };
    numeric == Some(value)
}

fn matches_cron_field(field: &str, value: u32, min: u32, max: u32) -> bool {
    let field = field.trim();
    if field == "*" || field == "?" {
        return true;
    }
    for part in field.split(',') {
        let part = part.trim();
        if part.is_empty() {
            continue;
        }
        if let Some(step) = part.strip_prefix("*/") {
            if let Ok(step) = step.parse::<u32>() {
                if step > 0 && value % step == 0 {
                    return true;
                }
            }
            continue;
        }
        if let Some((start, step)) = part.split_once('/') {
            if let (Ok(start), Ok(step)) = (start.parse::<u32>(), step.parse::<u32>()) {
                if step > 0 && value >= start && (value - start) % step == 0 {
                    return true;
                }
            }
            continue;
        }
        if let Some((start, end)) = part.split_once('-') {
            if let (Ok(start), Ok(end)) = (start.parse::<u32>(), end.parse::<u32>()) {
                if value >= start.max(min) && value <= end.min(max) {
                    return true;
                }
            }
            continue;
        }
        if part.parse::<u32>().ok() == Some(value) {
            return true;
        }
    }
    false
}

async fn normalize_local_root(path: &str) -> Result<PathBuf, String> {
    if path.trim().is_empty() {
        return Err("本地路径不能为空".to_string());
    }
    let root = PathBuf::from(crate::path_utils::strip_windows_verbatim_prefix(path));
    fs::create_dir_all(&root)
        .await
        .map_err(|err| format!("创建本地目录失败: {err}"))?;
    Ok(root)
}

fn should_include_path(task: &ClientSyncTask, relative_path: &str, size: u64) -> bool {
    let ext = Path::new(relative_path)
        .extension()
        .map(|value| value.to_string_lossy().to_lowercase());
    let allowed = normalize_extensions(
        task.file_type_filter
            .clone()
            .unwrap_or_default()
            .into_iter()
            .chain(task.custom_extensions.clone().unwrap_or_default())
            .collect(),
    );
    if !allowed.is_empty()
        && ext
            .as_ref()
            .map(|value| !allowed.contains(value))
            .unwrap_or(true)
    {
        return false;
    }
    let excluded = normalize_extensions(
        task.exclude_file_type_filter
            .clone()
            .unwrap_or_default()
            .into_iter()
            .chain(task.exclude_custom_extensions.clone().unwrap_or_default())
            .collect(),
    );
    if ext
        .as_ref()
        .map(|value| excluded.contains(value))
        .unwrap_or(false)
    {
        return false;
    }
    if let Some(max_mb) = task.max_file_size {
        if size > max_mb.saturating_mul(1024 * 1024) {
            return false;
        }
    }
    if let Some(min_kb) = task.min_file_size {
        if size < min_kb.saturating_mul(1024) {
            return false;
        }
    }
    if !matches_specific_files(relative_path, task.specific_files.as_deref().unwrap_or(&[])) {
        return false;
    }
    if !matches_include_exclude_patterns(
        relative_path,
        task.include_patterns.as_deref().unwrap_or(&[]),
        task.exclude_patterns.as_deref().unwrap_or(&[]),
    ) {
        return false;
    }
    true
}

fn normalize_extensions(items: Vec<String>) -> HashSet<String> {
    let mut normalized = items
        .into_iter()
        .flat_map(|value| {
            value
                .split([',', '，', ' ', '\n', '\t'])
                .map(str::trim)
                .map(|item| item.trim_start_matches('.').to_lowercase())
                .filter(|item| !item.is_empty())
                .collect::<Vec<_>>()
        })
        .collect::<HashSet<_>>();
    if [
        "mp4", "mkv", "avi", "mov", "wmv", "flv", "rmvb", "ts", "webm",
    ]
    .iter()
    .any(|item| normalized.contains(*item))
    {
        normalized.insert("strm".to_string());
    }
    normalized
}

fn matches_specific_files(relative_path: &str, rules: &[String]) -> bool {
    let normalized = relative_path.replace('\\', "/");
    let rules = rules
        .iter()
        .map(|rule| rule.trim().replace('\\', "/"))
        .filter(|rule| !rule.is_empty())
        .collect::<Vec<_>>();
    if rules.is_empty() {
        return true;
    }
    rules.iter().any(|rule| {
        normalized.eq_ignore_ascii_case(rule)
            || normalized
                .to_lowercase()
                .starts_with(&format!("{}/", rule.trim_matches('/').to_lowercase()))
            || wildcard_match(&normalized.to_lowercase(), &rule.to_lowercase())
    })
}

fn matches_include_exclude_patterns(
    relative_path: &str,
    includes: &[String],
    excludes: &[String],
) -> bool {
    let normalized = relative_path.replace('\\', "/").to_lowercase();
    let exclude_hit = excludes
        .iter()
        .map(|item| item.trim().to_lowercase())
        .filter(|item| !item.is_empty())
        .any(|pattern| wildcard_match(&normalized, &pattern));
    if exclude_hit {
        return false;
    }
    let include_patterns = includes
        .iter()
        .map(|item| item.trim().to_lowercase())
        .filter(|item| !item.is_empty())
        .collect::<Vec<_>>();
    include_patterns.is_empty()
        || include_patterns
            .iter()
            .any(|pattern| wildcard_match(&normalized, pattern))
}

fn wildcard_match(value: &str, pattern: &str) -> bool {
    if pattern == "*" || pattern == "**" {
        return true;
    }
    if !pattern.contains('*') && !pattern.contains('?') {
        return value == pattern || value.contains(pattern);
    }
    wildcard_match_bytes(value.as_bytes(), pattern.as_bytes())
}

fn wildcard_match_bytes(value: &[u8], pattern: &[u8]) -> bool {
    let (mut vi, mut pi) = (0usize, 0usize);
    let mut star = None;
    let mut match_i = 0usize;
    while vi < value.len() {
        if pi < pattern.len() && (pattern[pi] == b'?' || pattern[pi] == value[vi]) {
            vi += 1;
            pi += 1;
        } else if pi < pattern.len() && pattern[pi] == b'*' {
            star = Some(pi);
            match_i = vi;
            pi += 1;
        } else if let Some(star_i) = star {
            pi = star_i + 1;
            match_i += 1;
            vi = match_i;
        } else {
            return false;
        }
    }
    while pi < pattern.len() && pattern[pi] == b'*' {
        pi += 1;
    }
    pi == pattern.len()
}

fn cloud_account_id(task: &ClientSyncTask) -> Option<String> {
    task.cloud_account_id.as_ref().and_then(|value| {
        if value.is_null() {
            None
        } else if let Some(text) = value.as_str() {
            (!text.is_empty()).then(|| text.to_string())
        } else if let Some(number) = value.as_i64() {
            Some(number.to_string())
        } else {
            None
        }
    })
}

fn item_is_dir(item: &CloudFileItem) -> bool {
    item.is_dir.unwrap_or(false)
        || item.file_category.as_deref() == Some("0")
        || item
            .item_type
            .as_deref()
            .map(|value| {
                value.eq_ignore_ascii_case("DIRECTORY")
                    || value.eq_ignore_ascii_case("COMMON_PREFIX")
            })
            .unwrap_or(false)
}

fn next_cloud_path(
    cloud_account_type: &str,
    current_cloud_path: &str,
    item: &CloudFileItem,
    name: &str,
) -> String {
    if cloud_account_type == "BAIDU_PAN" {
        return item
            .path
            .clone()
            .unwrap_or_else(|| join_remote_path(current_cloud_path, name));
    }
    if cloud_account_type == "OBJECT_STORAGE" {
        return item
            .file_id
            .clone()
            .or_else(|| item.path.clone())
            .unwrap_or_else(|| join_remote_path(current_cloud_path, name));
    }
    item.file_id
        .clone()
        .unwrap_or_else(|| join_remote_path(current_cloud_path, name))
}

fn download_endpoint(
    cloud_account_type: &str,
    task: &ClientSyncTask,
    item: &CloudFileItem,
) -> Option<String> {
    let file_id = item.file_id.as_ref().or(item.path.as_ref())?;
    if cloud_account_type == "BAIDU_PAN" {
        Some("/api/baidu-pan/file/download".to_string())
    } else if cloud_account_type == "OBJECT_STORAGE" {
        let account_id = cloud_account_id(task)?;
        Some(format!(
            "/api/storage/accounts/{account_id}/download?key={}",
            encode_query_value(file_id)
        ))
    } else {
        Some(format!(
            "/api/cloud/file/download?file_id={}",
            encode_query_value(file_id)
        ))
    }
}

async fn upload_endpoint(
    context: &SyncContext,
    file: &LocalFileEntry,
) -> Result<(String, HashMap<String, String>), String> {
    let mut fields = HashMap::new();
    if context.cloud_account_type == "BAIDU_PAN" {
        fields.insert(
            "cid".to_string(),
            join_remote_path(
                &context.task.cloud_path,
                relative_parent(&file.relative_path)
                    .unwrap_or_default()
                    .as_str(),
            ),
        );
        fields.insert("filename".to_string(), file.file_name.clone());
        return Ok(("/api/baidu-pan/file/upload".to_string(), fields));
    }
    if context.cloud_account_type == "OBJECT_STORAGE" {
        let account_id = cloud_account_id(&context.task)
            .ok_or_else(|| "对象存储客户端同步需要选择账号".to_string())?;
        let key = join_object_key(&context.task.cloud_path, &file.relative_path);
        fields.insert("key".to_string(), key);
        return Ok((format!("/api/storage/accounts/{account_id}/upload"), fields));
    }
    let cid = resolve_cloud115_directory_id(context, &context.task.cloud_path).await?;
    fields.insert("cid".to_string(), cid);
    fields.insert("filename".to_string(), file.file_name.clone());
    Ok(("/api/cloud/file/upload".to_string(), fields))
}

async fn resolve_cloud115_directory_id(
    context: &SyncContext,
    cloud_path: &str,
) -> Result<String, String> {
    if !cloud_path.starts_with('/') && cloud_path.chars().all(|ch| ch.is_ascii_digit()) {
        return Ok(cloud_path.to_string());
    }
    let url = format!(
        "{}/api/sync/folder/info?cloudPath={}",
        context.backend_url,
        encode_query_value(cloud_path)
    );
    let mut builder = context.client.get(url);
    if let Some(token) = context
        .authorization
        .as_ref()
        .filter(|value| !value.is_empty())
    {
        builder = builder.header(header::AUTHORIZATION, token);
    }
    let response: ApiResponse<serde_json::Value> = builder
        .send()
        .await
        .map_err(|err| format!("解析115目录失败: {err}"))?
        .error_for_status()
        .map_err(|err| format!("解析115目录失败: {err}"))?
        .json()
        .await
        .map_err(|err| format!("解析115目录失败: {err}"))?;
    if !response.success {
        return Err(response
            .message
            .unwrap_or_else(|| "解析115目录失败".to_string()));
    }
    let data = response
        .data
        .ok_or_else(|| "解析115目录失败: 响应为空".to_string())?;
    data.get("fid")
        .or_else(|| data.get("id"))
        .or_else(|| data.get("file_id"))
        .and_then(|value| {
            value
                .as_str()
                .map(ToString::to_string)
                .or_else(|| value.as_i64().map(|id| id.to_string()))
        })
        .ok_or_else(|| "解析115目录失败: 缺少目录ID".to_string())
}

fn delete_endpoint(context: &SyncContext, file: &RemoteFileEntry) -> Result<String, String> {
    if context.cloud_account_type == "OBJECT_STORAGE" {
        let account_id = cloud_account_id(&context.task)
            .ok_or_else(|| "对象存储客户端同步需要选择账号".to_string())?;
        return Ok(format!(
            "{}/api/storage/accounts/{account_id}?keys={}",
            context.backend_url,
            encode_query_value(&file.file_id)
        ));
    }
    Err("当前云类型暂不支持客户端删除云端文件".to_string())
}

fn baidu_download_body(
    cloud_account_type: &str,
    item: &CloudFileItem,
) -> Option<serde_json::Value> {
    if cloud_account_type != "BAIDU_PAN" {
        return None;
    }
    item.file_id
        .as_ref()
        .map(|file_id| json!({ "file_id": file_id }))
}

fn download_conflict_strategy(context: &SyncContext) -> crate::transfer::ConflictStrategy {
    match context.task.conflict_strategy.as_deref() {
        Some("KEEP_CLOUD") => crate::transfer::ConflictStrategy::Overwrite,
        Some("OVERWRITE_CLOUD") => crate::transfer::ConflictStrategy::Skip,
        _ => crate::transfer::ConflictStrategy::AutoRename,
    }
}

fn local_preview(file: &LocalFileEntry, source: &str, reason: Option<&str>) -> PreviewFileItem {
    PreviewFileItem {
        file_name: file.file_name.clone(),
        file_path: file.relative_path.clone(),
        file_size: Some(file.size),
        source: source.to_string(),
        reason: reason.map(ToString::to_string),
    }
}

fn remote_preview(file: &RemoteFileEntry, source: &str, reason: Option<&str>) -> PreviewFileItem {
    PreviewFileItem {
        file_name: file.file_name.clone(),
        file_path: file.relative_path.clone(),
        file_size: Some(file.size),
        source: source.to_string(),
        reason: reason.map(ToString::to_string),
    }
}

struct RemoteDir {
    cloud_path: String,
    relative_dir: String,
}

fn operation_name(op: &SyncOp) -> String {
    match op {
        SyncOp::Download(file) | SyncOp::DeleteCloud(file) => file.relative_path.clone(),
        SyncOp::Upload(file) | SyncOp::DeleteLocal(file) => file.relative_path.clone(),
    }
}

fn operation_size(op: &SyncOp) -> u64 {
    match op {
        SyncOp::Download(file) | SyncOp::DeleteCloud(file) => file.size,
        SyncOp::Upload(file) | SyncOp::DeleteLocal(file) => file.size,
    }
}

fn phase_for_operation(op: &SyncOp) -> &'static str {
    match op {
        SyncOp::Download(_) => "DOWNLOADING",
        SyncOp::Upload(_) => "UPLOADING",
        SyncOp::DeleteLocal(_) | SyncOp::DeleteCloud(_) => "DELETING",
    }
}

fn percent(processed: usize, total: usize) -> f64 {
    if total == 0 {
        100.0
    } else {
        ((processed as f64 * 100.0) / total as f64).min(100.0)
    }
}

fn populate_local_sha1_for_matching_names(
    local_files: &mut [LocalFileEntry],
    remote_files: &[RemoteFileEntry],
) -> Result<(), String> {
    let remote_names = remote_files
        .iter()
        .filter_map(|remote| cloud_sha1(remote).map(|_| remote.file_name.to_lowercase()))
        .collect::<HashSet<_>>();
    if remote_names.is_empty() {
        return Ok(());
    }
    for local in local_files
        .iter_mut()
        .filter(|file| remote_names.contains(&file.file_name.to_lowercase()))
    {
        local.sha1 = Some(calculate_file_hash(&local.path)?);
    }
    Ok(())
}

fn skip_reason(hash_compare_enabled: bool) -> Option<&'static str> {
    if hash_compare_enabled {
        Some("本地已存在且Hash一致")
    } else {
        Some("本地已存在且大小一致")
    }
}

fn local_matches_remote(
    local: &LocalFileEntry,
    remote: &RemoteFileEntry,
    require_hash: bool,
) -> bool {
    if !local.file_name.eq_ignore_ascii_case(&remote.file_name) || local.size != remote.size {
        return false;
    }
    if !require_hash {
        return true;
    }
    let Some(cloud_sha1) = cloud_sha1(remote).filter(|value| !value.is_empty()) else {
        return false;
    };
    local
        .sha1
        .as_deref()
        .map(|local_sha1| local_sha1.eq_ignore_ascii_case(&cloud_sha1))
        .unwrap_or(false)
}

fn cloud_sha1(remote: &RemoteFileEntry) -> Option<String> {
    remote
        .item
        .sha1
        .as_deref()
        .map(str::trim)
        .filter(|value| !value.is_empty() && !value.eq_ignore_ascii_case("null"))
        .map(ToString::to_string)
}

fn calculate_file_hash(path: &Path) -> Result<String, String> {
    let mut file =
        std::fs::File::open(path).map_err(|err| format!("打开本地文件计算Hash失败: {err}"))?;
    let mut sha1 = Sha1State::new();
    let mut buffer = [0_u8; 1024 * 1024];
    loop {
        let len = file
            .read(&mut buffer)
            .map_err(|err| format!("读取本地文件计算Hash失败: {err}"))?;
        if len == 0 {
            break;
        }
        sha1.update(&buffer[..len]);
    }
    Ok(sha1.finalize_hex())
}

struct Sha1State {
    h: [u32; 5],
    len_bytes: u64,
    buffer: Vec<u8>,
}

impl Sha1State {
    fn new() -> Self {
        Self {
            h: [0x67452301, 0xEFCDAB89, 0x98BADCFE, 0x10325476, 0xC3D2E1F0],
            len_bytes: 0,
            buffer: Vec::with_capacity(64),
        }
    }

    fn update(&mut self, mut input: &[u8]) {
        self.len_bytes = self.len_bytes.saturating_add(input.len() as u64);
        if !self.buffer.is_empty() {
            let take = (64 - self.buffer.len()).min(input.len());
            self.buffer.extend_from_slice(&input[..take]);
            input = &input[take..];
            if self.buffer.len() == 64 {
                let mut block = [0_u8; 64];
                block.copy_from_slice(&self.buffer);
                self.process_block(&block);
                self.buffer.clear();
            }
        }
        while input.len() >= 64 {
            let mut block = [0_u8; 64];
            block.copy_from_slice(&input[..64]);
            self.process_block(&block);
            input = &input[64..];
        }
        if !input.is_empty() {
            self.buffer.extend_from_slice(input);
        }
    }

    fn finalize_hex(mut self) -> String {
        let bit_len = self.len_bytes.saturating_mul(8);
        self.buffer.push(0x80);
        while self.buffer.len() % 64 != 56 {
            self.buffer.push(0);
        }
        self.buffer.extend_from_slice(&bit_len.to_be_bytes());
        let blocks = self
            .buffer
            .chunks(64)
            .map(|chunk| {
                let mut block = [0_u8; 64];
                block.copy_from_slice(chunk);
                block
            })
            .collect::<Vec<_>>();
        for block in blocks {
            self.process_block(&block);
        }
        format!(
            "{:08x}{:08x}{:08x}{:08x}{:08x}",
            self.h[0], self.h[1], self.h[2], self.h[3], self.h[4]
        )
    }

    fn process_block(&mut self, block: &[u8; 64]) {
        let mut w = [0_u32; 80];
        for i in 0..16 {
            let start = i * 4;
            w[i] = u32::from_be_bytes([
                block[start],
                block[start + 1],
                block[start + 2],
                block[start + 3],
            ]);
        }
        for i in 16..80 {
            w[i] = (w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16]).rotate_left(1);
        }

        let mut a = self.h[0];
        let mut b = self.h[1];
        let mut c = self.h[2];
        let mut d = self.h[3];
        let mut e = self.h[4];

        for i in 0..80 {
            let (f, k) = match i {
                0..=19 => ((b & c) | ((!b) & d), 0x5A827999),
                20..=39 => (b ^ c ^ d, 0x6ED9EBA1),
                40..=59 => ((b & c) | (b & d) | (c & d), 0x8F1BBCDC),
                _ => (b ^ c ^ d, 0xCA62C1D6),
            };
            let temp = a
                .rotate_left(5)
                .wrapping_add(f)
                .wrapping_add(e)
                .wrapping_add(k)
                .wrapping_add(w[i]);
            e = d;
            d = c;
            c = b.rotate_left(30);
            b = a;
            a = temp;
        }

        self.h[0] = self.h[0].wrapping_add(a);
        self.h[1] = self.h[1].wrapping_add(b);
        self.h[2] = self.h[2].wrapping_add(c);
        self.h[3] = self.h[3].wrapping_add(d);
        self.h[4] = self.h[4].wrapping_add(e);
    }
}

fn sort_category_files(files: &mut [RemoteFileEntry], sort_field: &str, asc: bool) {
    files.sort_by(|a, b| {
        let order = if sort_field == "file_name" {
            a.file_name.to_lowercase().cmp(&b.file_name.to_lowercase())
        } else if sort_field == "file_size" {
            a.size.cmp(&b.size)
        } else {
            a.item
                .modified
                .unwrap_or_default()
                .cmp(&b.item.modified.unwrap_or_default())
        };
        if asc {
            order
        } else {
            order.reverse()
        }
    });
}

fn apply_category_limit(files: &mut Vec<RemoteFileEntry>, task: &ClientSyncTask) {
    let Some(limit_value) = task.category_limit_value else {
        return;
    };
    match task.category_filter_type.as_deref() {
        Some("COUNT") => {
            files.truncate(limit_value as usize);
        }
        Some("SIZE") => {
            let limit_bytes = limit_value.saturating_mul(1024 * 1024 * 1024);
            let mut total = 0_u64;
            let mut selected = Vec::new();
            for file in files.drain(..) {
                if total > 0 && total.saturating_add(file.size) > limit_bytes {
                    continue;
                }
                total = total.saturating_add(file.size);
                selected.push(file);
                if total >= limit_bytes {
                    break;
                }
            }
            *files = selected;
        }
        _ => {}
    }
}

fn join_relative_path(base: &str, name: &str) -> String {
    if base.trim().is_empty() {
        sanitize_path_segment(name)
    } else {
        format!("{}/{}", base.trim_matches('/'), sanitize_path_segment(name))
    }
}

fn join_remote_path(base: &str, name: &str) -> String {
    let base = base.trim_end_matches('/');
    if base.is_empty() || base == "/" {
        format!("/{name}")
    } else {
        format!("{base}/{name}")
    }
}

fn join_object_key(prefix: &str, relative: &str) -> String {
    let prefix = normalize_object_prefix(prefix);
    if prefix.is_empty() {
        relative.trim_matches('/').to_string()
    } else {
        format!(
            "{}/{}",
            prefix.trim_end_matches('/'),
            relative.trim_matches('/')
        )
    }
}

fn normalize_object_prefix(value: &str) -> String {
    value.trim_matches('/').to_string()
}

fn relative_parent(relative_path: &str) -> Option<String> {
    Path::new(relative_path)
        .parent()
        .map(|path| path.to_string_lossy().replace('\\', "/"))
        .filter(|value| !value.is_empty())
}

fn file_name_from_path(path: &str) -> Option<String> {
    Path::new(path)
        .file_name()
        .map(|value| value.to_string_lossy().to_string())
}

fn file_name_string(path: &Path) -> String {
    path.file_name()
        .map(|name| name.to_string_lossy().to_string())
        .unwrap_or_else(|| path.to_string_lossy().to_string())
}

fn sanitize_path_segment(value: &str) -> String {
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
        "folder".to_string()
    } else {
        trimmed
    }
}

fn encode_query_value(value: &str) -> String {
    utf8_percent_encode(value, NON_ALPHANUMERIC).to_string()
}

fn system_time_to_millis(time: Option<SystemTime>) -> u64 {
    time.and_then(|value| value.duration_since(UNIX_EPOCH).ok())
        .map(|duration| duration.as_millis() as u64)
        .unwrap_or_default()
}

fn now_millis_u64() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|duration| duration.as_millis() as u64)
        .unwrap_or_default()
}

async fn report_sync_summary(
    context: &SyncContext,
    progress: &ClientSyncProgress,
    counters: &RunCounters,
    duration_ms: u64,
) {
    let file_name = context.task_name();
    let status = if progress.status == "COMPLETED" {
        "SUCCESS"
    } else if progress.status == "CANCELLED" {
        "CANCELLED"
    } else {
        "FAILED"
    };
    let error_message = if counters.errors.is_empty() {
        None
    } else {
        Some(counters.errors.join("; "))
    };
    crate::client_ops::report_history(
        &context.backend_url,
        context.task.id,
        "CLIENT_SYNC",
        "SYNC",
        &file_name,
        Some(&context.task.local_path),
        Some(&context.task.cloud_path),
        Some(progress.transferred_bytes),
        status,
        error_message.as_deref(),
        Some(duration_ms),
    )
    .await;
    crate::client_ops::report_transfer_progress(
        &context.backend_url,
        &Uuid::new_v4().to_string(),
        "SYNC",
        progress.status.as_str(),
        &file_name,
        Some(&context.task.local_path),
        Some(&context.task.cloud_path),
        Some(progress.total_bytes),
        Some(progress.transferred_bytes),
        Some(progress.transfer_speed),
        error_message.as_deref(),
    )
    .await;
}

#[cfg(test)]
mod tests {
    use super::*;

    fn local_file(name: &str, size: u64, sha1: Option<&str>) -> LocalFileEntry {
        LocalFileEntry {
            relative_path: name.to_string(),
            path: PathBuf::from(name),
            file_name: name.to_string(),
            size,
            sha1: sha1.map(ToString::to_string),
            modified: 0,
        }
    }

    fn remote_file(name: &str, size: u64, sha1: Option<&str>) -> RemoteFileEntry {
        RemoteFileEntry {
            relative_path: name.to_string(),
            file_id: "fid".to_string(),
            file_name: name.to_string(),
            size,
            item: CloudFileItem {
                file_id: Some("fid".to_string()),
                file_name: Some(name.to_string()),
                file_category: Some("1".to_string()),
                item_type: None,
                path: None,
                is_dir: Some(false),
                file_size: Some(size),
                sha1: sha1.map(ToString::to_string),
                modified: None,
            },
        }
    }

    #[test]
    fn local_matches_remote_requires_same_name_size_and_sha1_when_available() {
        let local = local_file("movie.mkv", 10, Some("abc123"));
        assert!(local_matches_remote(
            &local,
            &remote_file("movie.mkv", 10, Some("def456")),
            false
        ));
        assert!(local_matches_remote(
            &local,
            &remote_file("movie.mkv", 10, Some("ABC123")),
            true
        ));
        assert!(!local_matches_remote(
            &local,
            &remote_file("movie.mkv", 10, Some("def456")),
            true
        ));
        assert!(!local_matches_remote(
            &local,
            &remote_file("movie.mkv", 11, Some("abc123")),
            false
        ));
        assert!(!local_matches_remote(
            &local,
            &remote_file("other.mkv", 10, Some("abc123")),
            true
        ));
    }

    #[test]
    fn local_delete_ops_are_prioritized_before_downloads() {
        let ops = prioritize_local_delete_ops(vec![
            SyncOp::Download(remote_file("new.mp4", 10, None)),
            SyncOp::DeleteCloud(remote_file("remote-old.mp4", 5, None)),
            SyncOp::DeleteLocal(local_file("old-a.mp4", 20, None)),
            SyncOp::Upload(local_file("upload.mp4", 7, None)),
            SyncOp::DeleteLocal(local_file("old-b.mp4", 30, None)),
        ]);

        assert!(matches!(ops[0], SyncOp::DeleteLocal(_)));
        assert!(matches!(ops[1], SyncOp::DeleteLocal(_)));
        assert!(matches!(ops[2], SyncOp::Download(_)));
        assert!(matches!(ops[3], SyncOp::DeleteCloud(_)));
        assert!(matches!(ops[4], SyncOp::Upload(_)));
    }

    #[test]
    fn sha1_state_matches_known_vector() {
        let mut sha1 = Sha1State::new();
        sha1.update(b"abc");
        assert_eq!(
            sha1.finalize_hex(),
            "a9993e364706816aba3e25717850c26c9cd0d89d"
        );
    }
}
