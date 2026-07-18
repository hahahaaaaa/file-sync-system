use serde::{Deserialize, Serialize};
use std::{
    collections::HashSet,
    fs,
    path::{Component, Path, PathBuf},
    sync::atomic::{AtomicI64, Ordering},
    time::{SystemTime, UNIX_EPOCH},
};
use tauri::AppHandle;
use tauri_plugin_dialog::DialogExt;
use walkdir::WalkDir;

static HISTORY_ID: AtomicI64 = AtomicI64::new(1);

const VIDEO_EXTENSIONS: &[&str] = &[
    "mp4", "avi", "mkv", "mov", "wmv", "flv", "rmvb", "rm", "mpeg", "mpg", "m4v", "3gp", "3g2",
    "webm", "vob", "ogv", "ts", "m2ts", "mts", "f4v", "swf", "asf", "divx", "xvid",
];

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LocalFileItem {
    name: String,
    path: String,
    is_dir: bool,
    size: u64,
    updated: u64,
    created: Option<u64>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LocalListResponse {
    total: usize,
    data: Vec<LocalFileItem>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ExtractVideosResponse {
    total_found: usize,
    moved_count: usize,
    skipped_count: usize,
    deleted_dirs: usize,
    history_ids: Vec<i64>,
    duration_ms: u128,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RollbackResponse {
    success: usize,
    failed: usize,
}

#[derive(Debug, Clone, serde::Deserialize, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LocalHistoryEntry {
    id: i64,
    sync_task_id: i64,
    operation_type: String,
    file_name: String,
    local_path: String,
    cloud_path: Option<String>,
    status: String,
    error_message: Option<String>,
    old_path: Option<String>,
    operation_time: u64,
}

#[derive(Debug, Deserialize)]
#[serde(untagged)]
pub enum PathListInput {
    Many(Vec<String>),
    LegacyString(String),
}

#[tauri::command(rename_all = "camelCase")]
pub fn list(
    path: Option<String>,
    limit: Option<usize>,
    offset: Option<usize>,
) -> Result<LocalListResponse, String> {
    let limit = limit.unwrap_or(100).clamp(1, 10_000);
    let offset = offset.unwrap_or(0);
    let path = path.unwrap_or_default();

    let mut items = if is_root_path(&path) {
        list_roots()
    } else {
        list_directory(&path)?
    };

    let total = items.len();
    let data = items.drain(offset.min(total)..).take(limit).collect();
    Ok(LocalListResponse { total, data })
}

#[tauri::command(rename_all = "camelCase")]
pub fn rename(path: String, new_name: String) -> Result<bool, String> {
    validate_file_name(&new_name)?;
    let source = require_existing_path(&path)?;
    ensure_safe_operation_target(&source, OperationSafety::Modify)?;
    let target = source
        .parent()
        .ok_or_else(|| "无法重命名根目录".to_string())?
        .join(&new_name);
    ensure_same_parent_child(&source, &target)?;

    if target.exists() {
        return Err("目标文件名已存在".to_string());
    }

    fs::rename(&source, &target).map_err(|err| format!("重命名失败: {err}"))?;
    append_history("RENAME", &new_name, &target, Some(&source))?;
    Ok(true)
}

#[tauri::command(rename_all = "camelCase")]
pub fn mkdir(path: String, name: String) -> Result<bool, String> {
    validate_file_name(&name)?;
    let base = normalize_directory_path(&path)?;
    let target = base.join(name);
    if target.exists() {
        return Err("文件夹已存在".to_string());
    }
    fs::create_dir_all(target).map_err(|err| format!("创建文件夹失败: {err}"))?;
    Ok(true)
}

#[tauri::command(rename_all = "camelCase")]
pub fn delete(paths: PathListInput, use_recycle_bin: Option<bool>) -> Result<bool, String> {
    for path in normalize_paths(paths)? {
        let target = require_existing_path(&path)?;
        ensure_safe_operation_target(
            &target,
            if use_recycle_bin.unwrap_or(true) {
                OperationSafety::RecycleDelete
            } else {
                OperationSafety::PermanentDelete
            },
        )?;
        if use_recycle_bin.unwrap_or(true) {
            delete_to_recycle_bin(&target)?;
        } else if target.is_dir() {
            fs::remove_dir_all(&target).map_err(|err| format!("删除目录失败: {err}"))?;
        } else {
            fs::remove_file(&target).map_err(|err| format!("删除文件失败: {err}"))?;
        }
        let file_name = file_name_string(&target);
        append_history("DELETE_LOCAL", &file_name, &target, None)?;
    }
    Ok(true)
}

#[tauri::command(rename_all = "camelCase", rename = "movePaths")]
pub fn move_paths(paths: PathListInput, target_dir: String) -> Result<bool, String> {
    let target_dir = normalize_directory_path(&target_dir)?;
    ensure_safe_destination_dir(&target_dir)?;
    fs::create_dir_all(&target_dir).map_err(|err| format!("创建目标目录失败: {err}"))?;

    for path in normalize_paths(paths)? {
        let source = require_existing_path(&path)?;
        ensure_safe_operation_target(&source, OperationSafety::Move)?;
        ensure_not_nested_target(&source, &target_dir)?;
        let target =
            unique_target_path(&target_dir, source.file_name().ok_or("源路径缺少文件名")?)?;
        fs::rename(&source, &target)
            .or_else(|_| {
                copy_path(&source, &target)?;
                remove_path_permanently(&source)
            })
            .map_err(|err| format!("移动失败: {err}"))?;
        let file_name = file_name_string(&target);
        append_history("MOVE", &file_name, &target, Some(&source))?;
    }
    Ok(true)
}

#[tauri::command(rename_all = "camelCase", rename = "copyPaths")]
pub fn copy_paths(paths: PathListInput, target_dir: String) -> Result<bool, String> {
    let target_dir = normalize_directory_path(&target_dir)?;
    ensure_safe_destination_dir(&target_dir)?;
    fs::create_dir_all(&target_dir).map_err(|err| format!("创建目标目录失败: {err}"))?;

    for path in normalize_paths(paths)? {
        let source = require_existing_path(&path)?;
        ensure_safe_operation_target(&source, OperationSafety::Copy)?;
        ensure_not_nested_target(&source, &target_dir)?;
        let target =
            unique_target_path(&target_dir, source.file_name().ok_or("源路径缺少文件名")?)?;
        copy_path(&source, &target).map_err(|err| format!("复制失败: {err}"))?;
        let file_name = file_name_string(&target);
        append_history("COPY", &file_name, &target, Some(&source))?;
    }
    Ok(true)
}

#[tauri::command(rename_all = "camelCase", rename = "extractVideos")]
pub fn extract_videos(
    path: String,
    delete_empty_dirs: Option<bool>,
) -> Result<ExtractVideosResponse, String> {
    let start = std::time::Instant::now();
    let target_dir = normalize_directory_path(&path)?;
    let mut video_files = Vec::new();

    for entry in WalkDir::new(&target_dir).into_iter().filter_map(Result::ok) {
        let file_path = entry.path();
        if !file_path.is_file() || file_path.parent() == Some(target_dir.as_path()) {
            continue;
        }
        if is_video_file(file_path) {
            video_files.push(file_path.to_path_buf());
        }
    }

    let mut used_names = existing_file_names(&target_dir)?;
    let mut moved_count = 0;
    let mut skipped_count = 0;
    let mut history_ids = Vec::new();

    for video_file in &video_files {
        match move_video_to_root(video_file, &target_dir, &mut used_names) {
            Ok((target, history_id)) => {
                moved_count += 1;
                history_ids.push(history_id);
                let _ = target;
            }
            Err(_) => skipped_count += 1,
        }
    }

    let deleted_dirs = if delete_empty_dirs.unwrap_or(true) {
        delete_empty_directories(&target_dir)
    } else {
        0
    };

    Ok(ExtractVideosResponse {
        total_found: video_files.len(),
        moved_count,
        skipped_count,
        deleted_dirs,
        history_ids,
        duration_ms: start.elapsed().as_millis(),
    })
}

#[tauri::command(rename_all = "camelCase", rename = "rollbackExtractVideos")]
pub fn rollback_extract_videos(history_ids: Vec<i64>) -> Result<RollbackResponse, String> {
    rollback_history(history_ids, Some("MOVE"))
}

#[tauri::command(rename_all = "camelCase", rename = "rollbackRename")]
pub fn rollback_rename(path: String) -> Result<bool, String> {
    let histories = load_history()?;
    let entry = histories
        .into_iter()
        .rev()
        .find(|item| {
            item.operation_type == "RENAME" && item.local_path == path && item.old_path.is_some()
        })
        .ok_or_else(|| "未找到可回滚记录".to_string())?;
    rollback_entry(&entry)?;
    Ok(true)
}

#[tauri::command(rename_all = "camelCase", rename = "rollbackBatch")]
pub fn rollback_batch(history_ids: Vec<i64>) -> Result<RollbackResponse, String> {
    rollback_history(history_ids, Some("RENAME"))
}

#[tauri::command(rename_all = "camelCase", rename = "listHistory")]
pub fn list_history() -> Result<Vec<LocalHistoryEntry>, String> {
    load_history()
}

#[tauri::command(rename = "openDirectoryDialog")]
pub fn open_directory_dialog(app: AppHandle) -> Result<Option<String>, String> {
    let folder = app.dialog().file().blocking_pick_folder();
    Ok(folder.map(|path| crate::path_utils::strip_windows_verbatim_prefix(&path.to_string())))
}

fn list_roots() -> Vec<LocalFileItem> {
    #[cfg(windows)]
    {
        ('A'..='Z')
            .filter_map(|drive| {
                let path = format!("{drive}:\\");
                let meta = fs::metadata(&path).ok()?;
                Some(LocalFileItem {
                    name: path.clone(),
                    path,
                    is_dir: true,
                    size: 0,
                    updated: system_time_to_millis(meta.modified().ok()),
                    created: meta
                        .created()
                        .ok()
                        .map(|time| system_time_to_millis(Some(time))),
                })
            })
            .collect()
    }

    #[cfg(not(windows))]
    {
        vec![LocalFileItem {
            name: "/".to_string(),
            path: "/".to_string(),
            is_dir: true,
            size: 0,
            updated: 0,
            created: None,
        }]
    }
}

fn list_directory(path: &str) -> Result<Vec<LocalFileItem>, String> {
    let dir = normalize_directory_path(path)?;
    let entries = fs::read_dir(&dir).map_err(|err| format!("读取目录失败: {err}"))?;
    let mut items = Vec::new();

    for entry in entries.flatten() {
        let path = entry.path();
        let metadata = match entry.metadata() {
            Ok(metadata) => metadata,
            Err(_) => continue,
        };
        items.push(LocalFileItem {
            name: entry.file_name().to_string_lossy().to_string(),
            path: crate::path_utils::display_path(&path),
            is_dir: metadata.is_dir(),
            size: if metadata.is_dir() { 0 } else { metadata.len() },
            updated: system_time_to_millis(metadata.modified().ok()),
            created: metadata
                .created()
                .ok()
                .map(|time| system_time_to_millis(Some(time))),
        });
    }

    items.sort_by(|a, b| match (a.is_dir, b.is_dir) {
        (true, false) => std::cmp::Ordering::Less,
        (false, true) => std::cmp::Ordering::Greater,
        _ => a.name.to_lowercase().cmp(&b.name.to_lowercase()),
    });
    Ok(items)
}

fn is_root_path(path: &str) -> bool {
    let trimmed = path.trim();
    trimmed.is_empty() || trimmed.eq_ignore_ascii_case("root")
}

fn normalize_directory_path(path: &str) -> Result<PathBuf, String> {
    if is_root_path(path) {
        return Err("根目录不能作为文件操作目标".to_string());
    }
    let p = PathBuf::from(path);
    if !p.exists() {
        return Err(format!("目录不存在: {path}"));
    }
    if !p.is_dir() {
        return Err(format!("路径不是目录: {path}"));
    }
    p.canonicalize()
        .map_err(|err| format!("解析目录失败: {err}"))
}

fn require_existing_path(path: &str) -> Result<PathBuf, String> {
    let p = PathBuf::from(path);
    if !p.exists() {
        return Err(format!("路径不存在: {path}"));
    }
    p.canonicalize()
        .map_err(|err| format!("解析路径失败: {err}"))
}

fn normalize_paths(paths: PathListInput) -> Result<Vec<String>, String> {
    let values = match paths {
        PathListInput::Many(paths) => paths,
        PathListInput::LegacyString(path) => vec![path],
    };
    let paths = values
        .into_iter()
        .map(|item| item.trim().to_string())
        .filter(|item| !item.is_empty())
        .collect::<Vec<_>>();
    if paths.is_empty() {
        return Err("请选择要操作的路径".to_string());
    }
    Ok(paths)
}

fn split_legacy_paths(paths: &str) -> Vec<String> {
    paths
        .split(',')
        .map(str::trim)
        .filter(|item| !item.is_empty())
        .map(ToString::to_string)
        .collect()
}

#[derive(Clone, Copy)]
enum OperationSafety {
    Modify,
    Move,
    Copy,
    RecycleDelete,
    PermanentDelete,
}

fn ensure_safe_operation_target(path: &Path, operation: OperationSafety) -> Result<(), String> {
    if is_filesystem_root(path) {
        return Err("禁止直接操作磁盘根目录".to_string());
    }
    if is_protected_system_path(path) {
        return Err("禁止直接操作系统关键目录".to_string());
    }
    if matches!(operation, OperationSafety::PermanentDelete) && path.is_dir() {
        return Err("禁止永久删除目录，请使用回收站删除".to_string());
    }
    if has_reparse_point(path) {
        return Err("暂不支持直接操作符号链接或重解析点".to_string());
    }
    Ok(())
}

fn ensure_safe_destination_dir(path: &Path) -> Result<(), String> {
    if is_filesystem_root(path) || is_protected_system_path(path) {
        return Err("目标目录不能是磁盘根目录或系统关键目录".to_string());
    }
    if has_reparse_point(path) {
        return Err("目标目录不能是符号链接或重解析点".to_string());
    }
    Ok(())
}

fn ensure_same_parent_child(source: &Path, target: &Path) -> Result<(), String> {
    if target.parent() != source.parent() {
        return Err("目标路径必须位于源路径同级目录".to_string());
    }
    Ok(())
}

fn ensure_not_nested_target(source: &Path, target_dir: &Path) -> Result<(), String> {
    if source.is_dir() && target_dir.starts_with(source) {
        return Err("目标目录不能位于源目录内部".to_string());
    }
    Ok(())
}

fn is_filesystem_root(path: &Path) -> bool {
    path.parent().is_none()
        || path
            .components()
            .all(|component| matches!(component, Component::Prefix(_) | Component::RootDir))
}

fn is_protected_system_path(path: &Path) -> bool {
    let normalized = path.to_string_lossy().replace('/', "\\").to_lowercase();
    let protected = [
        "\\windows",
        "\\program files",
        "\\program files (x86)",
        "\\programdata",
        "\\users\\default",
        "\\users\\public",
    ];
    protected.iter().any(|item| normalized.ends_with(item))
}

fn has_reparse_point(path: &Path) -> bool {
    fs::symlink_metadata(path)
        .map(|metadata| metadata.file_type().is_symlink())
        .unwrap_or(false)
}

fn validate_file_name(name: &str) -> Result<(), String> {
    let trimmed = name.trim();
    if trimmed.is_empty() || trimmed == "." || trimmed == ".." {
        return Err("文件名无效".to_string());
    }
    if trimmed.contains(['\\', '/', ':', '*', '?', '"', '<', '>', '|']) {
        return Err("文件名包含 Windows 非法字符".to_string());
    }
    Ok(())
}

fn unique_target_path(target_dir: &Path, file_name: &std::ffi::OsStr) -> Result<PathBuf, String> {
    let mut target = target_dir.join(file_name);
    if !target.exists() {
        return Ok(target);
    }

    let path = Path::new(file_name);
    let stem = path
        .file_stem()
        .map(|value| value.to_string_lossy().to_string())
        .unwrap_or_else(|| "file".to_string());
    let extension = path
        .extension()
        .map(|value| format!(".{}", value.to_string_lossy()))
        .unwrap_or_default();

    for index in 1..10_000 {
        target = target_dir.join(format!("{stem}_{index}{extension}"));
        if !target.exists() {
            return Ok(target);
        }
    }
    Err("无法生成不冲突的目标文件名".to_string())
}

fn copy_path(source: &Path, target: &Path) -> std::io::Result<()> {
    if source.is_dir() {
        copy_dir_recursive(source, target)
    } else {
        fs::copy(source, target).map(|_| ())
    }
}

fn copy_dir_recursive(source: &Path, target: &Path) -> std::io::Result<()> {
    fs::create_dir_all(target)?;
    for entry in fs::read_dir(source)? {
        let entry = entry?;
        let source_path = entry.path();
        let target_path = target.join(entry.file_name());
        if source_path.is_dir() {
            copy_dir_recursive(&source_path, &target_path)?;
        } else {
            fs::copy(&source_path, &target_path)?;
        }
    }
    Ok(())
}

fn remove_path_permanently(path: &Path) -> std::io::Result<()> {
    if path.is_dir() {
        fs::remove_dir_all(path)
    } else {
        fs::remove_file(path)
    }
}

fn delete_to_recycle_bin(path: &Path) -> Result<(), String> {
    #[cfg(windows)]
    {
        trash::delete(path).map_err(|err| format!("移入回收站失败: {err}"))
    }

    #[cfg(not(windows))]
    {
        remove_path_permanently(path).map_err(|err| format!("删除失败: {err}"))
    }
}

fn is_video_file(path: &Path) -> bool {
    path.extension()
        .and_then(|ext| ext.to_str())
        .map(|ext| {
            VIDEO_EXTENSIONS
                .iter()
                .any(|candidate| candidate.eq_ignore_ascii_case(ext))
        })
        .unwrap_or(false)
}

fn existing_file_names(target_dir: &Path) -> Result<HashSet<String>, String> {
    let mut names = HashSet::new();
    for entry in fs::read_dir(target_dir).map_err(|err| format!("读取目录失败: {err}"))? {
        let entry = entry.map_err(|err| format!("读取目录项失败: {err}"))?;
        if entry.path().is_file() {
            names.insert(entry.file_name().to_string_lossy().to_lowercase());
        }
    }
    Ok(names)
}

fn move_video_to_root(
    video_file: &Path,
    target_dir: &Path,
    used_names: &mut HashSet<String>,
) -> Result<(PathBuf, i64), String> {
    let parent_name = video_file
        .parent()
        .and_then(Path::file_name)
        .map(|value| value.to_string_lossy().to_string())
        .ok_or_else(|| "视频文件缺少父目录".to_string())?;
    let extension = video_file
        .extension()
        .map(|value| format!(".{}", value.to_string_lossy()))
        .unwrap_or_default();

    let mut final_name = format!("{parent_name}{extension}");
    let mut counter = 1;
    while used_names.contains(&final_name.to_lowercase()) {
        final_name = format!("{parent_name}_{counter}{extension}");
        counter += 1;
    }
    used_names.insert(final_name.to_lowercase());

    let destination = target_dir.join(&final_name);
    fs::rename(video_file, &destination).map_err(|err| format!("移动视频文件失败: {err}"))?;
    let history_id = append_history("MOVE", &final_name, &destination, Some(video_file))?;
    Ok((destination, history_id))
}

fn delete_empty_directories(root: &Path) -> usize {
    let mut dirs: Vec<PathBuf> = WalkDir::new(root)
        .min_depth(1)
        .into_iter()
        .filter_map(Result::ok)
        .filter(|entry| entry.path().is_dir())
        .map(|entry| entry.path().to_path_buf())
        .collect();
    dirs.sort_by_key(|path| std::cmp::Reverse(path.components().count()));

    let mut count = 0;
    for dir in dirs {
        if fs::read_dir(&dir)
            .map(|mut entries| entries.next().is_none())
            .unwrap_or(false)
            && fs::remove_dir(&dir).is_ok()
        {
            count += 1;
        }
    }
    count
}

fn rollback_history(
    history_ids: Vec<i64>,
    operation_type: Option<&str>,
) -> Result<RollbackResponse, String> {
    let histories = load_history()?;
    let mut selected: Vec<LocalHistoryEntry> = histories
        .into_iter()
        .filter(|entry| history_ids.contains(&entry.id))
        .filter(|entry| {
            operation_type
                .map(|op| op == entry.operation_type)
                .unwrap_or(true)
        })
        .collect();
    selected.sort_by_key(|entry| std::cmp::Reverse(entry.operation_time));

    let mut success = 0;
    let mut failed = 0;
    for entry in selected {
        match rollback_entry(&entry) {
            Ok(()) => success += 1,
            Err(_) => failed += 1,
        }
    }

    Ok(RollbackResponse { success, failed })
}

fn rollback_entry(entry: &LocalHistoryEntry) -> Result<(), String> {
    let old_path = entry
        .old_path
        .as_ref()
        .ok_or_else(|| "历史记录缺少旧路径".to_string())?;
    let source = PathBuf::from(&entry.local_path);
    let target = PathBuf::from(old_path);
    if !source.exists() {
        return Err("当前路径不存在".to_string());
    }
    if let Some(parent) = target.parent() {
        fs::create_dir_all(parent).map_err(|err| format!("创建回滚目录失败: {err}"))?;
    }
    fs::rename(&source, &target).map_err(|err| format!("回滚失败: {err}"))?;
    let file_name = file_name_string(&target);
    append_history("ROLLBACK", &file_name, &target, Some(&source))?;
    Ok(())
}

fn history_path() -> Result<PathBuf, String> {
    let base_dir = dirs::data_local_dir()
        .or_else(dirs::data_dir)
        .unwrap_or_else(|| std::env::current_dir().unwrap_or_else(|_| PathBuf::from(".")));
    let dir = base_dir.join("file-sync-system");
    fs::create_dir_all(&dir).map_err(|err| format!("创建历史目录失败: {err}"))?;
    Ok(dir.join("local-history.json"))
}

fn load_history() -> Result<Vec<LocalHistoryEntry>, String> {
    let path = history_path()?;
    if !path.exists() {
        return Ok(Vec::new());
    }
    let raw = fs::read_to_string(path).map_err(|err| format!("读取历史失败: {err}"))?;
    if raw.trim().is_empty() {
        return Ok(Vec::new());
    }
    serde_json::from_str(&raw).map_err(|err| format!("解析历史失败: {err}"))
}

fn save_history(entries: &[LocalHistoryEntry]) -> Result<(), String> {
    let path = history_path()?;
    let raw =
        serde_json::to_string_pretty(entries).map_err(|err| format!("序列化历史失败: {err}"))?;
    fs::write(path, raw).map_err(|err| format!("写入历史失败: {err}"))
}

pub(crate) fn append_history(
    operation_type: &str,
    file_name: &str,
    local_path: &Path,
    old_path: Option<&Path>,
) -> Result<i64, String> {
    let mut entries = load_history()?;
    let next_id = entries
        .iter()
        .map(|entry| entry.id)
        .max()
        .unwrap_or_else(|| HISTORY_ID.load(Ordering::SeqCst))
        + 1;
    HISTORY_ID.store(next_id, Ordering::SeqCst);
    entries.push(LocalHistoryEntry {
        id: next_id,
        sync_task_id: 0,
        operation_type: operation_type.to_string(),
        file_name: file_name.to_string(),
        local_path: local_path.to_string_lossy().to_string(),
        cloud_path: None,
        status: "SUCCESS".to_string(),
        error_message: old_path.map(|path| format!("oldPath={}", path.to_string_lossy())),
        old_path: old_path.map(|path| path.to_string_lossy().to_string()),
        operation_time: now_millis(),
    });
    if entries.len() > 1_000 {
        let start = entries.len() - 1_000;
        entries = entries.split_off(start);
    }
    save_history(&entries)?;
    Ok(next_id)
}

fn file_name_string(path: &Path) -> String {
    path.file_name()
        .map(|name| name.to_string_lossy().to_string())
        .unwrap_or_else(|| path.to_string_lossy().to_string())
}

fn system_time_to_millis(time: Option<SystemTime>) -> u64 {
    time.and_then(|value| value.duration_since(UNIX_EPOCH).ok())
        .map(|duration| duration.as_millis() as u64)
        .unwrap_or(0)
}

fn now_millis() -> u64 {
    system_time_to_millis(Some(SystemTime::now()))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::env;

    fn temp_dir(name: &str) -> PathBuf {
        let dir = env::temp_dir().join(format!(
            "file-sync-local-fs-{name}-{}",
            uuid::Uuid::new_v4()
        ));
        fs::create_dir_all(&dir).expect("create temp dir");
        dir
    }

    #[test]
    fn normalize_paths_should_trim_and_drop_empty_entries() {
        let result = normalize_paths(PathListInput::Many(vec![
            "  first  ".to_string(),
            "".to_string(),
            "   ".to_string(),
            "second".to_string(),
        ]))
        .expect("normalize paths");

        assert_eq!(result, vec!["first".to_string(), "second".to_string()]);
        assert_eq!(
            normalize_paths(PathListInput::LegacyString("  legacy  ".to_string()))
                .expect("legacy path"),
            vec!["legacy".to_string()]
        );
    }

    #[test]
    fn normalize_paths_should_reject_empty_input() {
        let err = normalize_paths(PathListInput::Many(vec!["".to_string(), "   ".to_string()]))
            .expect_err("expected empty input to fail");

        assert_eq!(err, "请选择要操作的路径");
    }

    #[test]
    fn ensure_safe_operation_target_should_allow_regular_directory() {
        let dir = temp_dir("safe-target");
        let result = ensure_safe_operation_target(dir.as_path(), OperationSafety::Modify);
        let _ = fs::remove_dir_all(&dir);

        assert!(result.is_ok());
    }

    #[cfg(windows)]
    #[test]
    fn ensure_safe_operation_target_should_reject_drive_root() {
        assert!(ensure_safe_operation_target(Path::new("C:\\"), OperationSafety::Modify).is_err());
    }

    #[cfg(not(windows))]
    #[test]
    fn ensure_safe_operation_target_should_reject_filesystem_root() {
        assert!(ensure_safe_operation_target(Path::new("/"), OperationSafety::Modify).is_err());
    }

    #[test]
    fn ensure_not_nested_target_should_reject_target_inside_source_directory() {
        let source = temp_dir("nested-source");
        let target = source.join("child");

        let result = ensure_not_nested_target(&source, &target);
        let _ = fs::remove_dir_all(&source);

        assert!(result.is_err());
    }
}
