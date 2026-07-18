use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::{
    collections::HashMap,
    fs,
    io::{BufReader, Read},
    path::{Component, Path, PathBuf},
    time::{SystemTime, UNIX_EPOCH},
};
use walkdir::WalkDir;

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LocalDuplicateScanConfig {
    pub local_directories: Vec<String>,
    pub include_suffixes: Option<Vec<String>>,
    pub check_by_size: Option<bool>,
    pub check_by_name: Option<bool>,
    pub cloud_files: Option<Vec<CloudDuplicateFileInput>>,
    pub backend_url: Option<String>,
    pub task_id: Option<i64>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LocalDuplicateScanResult {
    pub groups: Vec<LocalDuplicateGroup>,
    pub total_files: usize,
    pub scanned_files: usize,
    pub duplicate_groups: usize,
    pub duplicate_files: usize,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LocalDuplicateGroup {
    pub id: String,
    pub group_key: String,
    pub duplicate_type: String,
    pub base_code: Option<String>,
    pub file_count: usize,
    pub recommended_keep_file_id: String,
    pub files: Vec<LocalDuplicateFile>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LocalDuplicateFile {
    pub id: String,
    pub file_id: String,
    pub file_name: String,
    pub file_size: u64,
    pub file_path: String,
    pub local_path: String,
    pub source: String,
    pub hash: String,
    pub recommended: bool,
    pub modified: u64,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CloudDuplicateFileInput {
    pub file_id: String,
    pub file_name: String,
    pub file_size: u64,
    pub file_path: Option<String>,
    pub local_path: Option<String>,
    pub source: Option<String>,
    pub hash: Option<String>,
    pub modified: Option<u64>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProcessLocalDuplicateRequest {
    pub keep_file_ids: Vec<String>,
    pub delete_file_ids: Vec<String>,
    pub use_recycle_bin: Option<bool>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ProcessLocalDuplicateResult {
    pub deleted_count: usize,
    pub skipped_count: usize,
    pub failed_count: usize,
}

#[derive(Debug, Clone)]
struct ScanFile {
    path: PathBuf,
    name: String,
    size: u64,
    modified: u64,
}

#[tauri::command(rename_all = "camelCase", rename = "scanLocalDuplicates")]
pub fn scan_local_duplicates(
    config: LocalDuplicateScanConfig,
) -> Result<LocalDuplicateScanResult, String> {
    let backend_url = config.backend_url.clone();
    let task_id = config.task_id;
    let suffixes = normalize_suffixes(config.include_suffixes.unwrap_or_default());
    let check_by_size = config.check_by_size.unwrap_or(true);
    let check_by_name = config.check_by_name.unwrap_or(false);

    let mut files = Vec::new();
    for dir in &config.local_directories {
        let root = require_directory(dir)?;
        for entry in WalkDir::new(root).into_iter().filter_map(Result::ok) {
            let path = entry.path();
            if !path.is_file() || !matches_suffix(path, &suffixes) {
                continue;
            }
            let metadata = match entry.metadata() {
                Ok(metadata) => metadata,
                Err(_) => continue,
            };
            files.push(ScanFile {
                path: path.to_path_buf(),
                name: file_name_string(path),
                size: metadata.len(),
                modified: system_time_to_millis(metadata.modified().ok()),
            });
        }
    }

    let total_files = files.len();
    let scanned_local_files = files.clone();
    let mut buckets: HashMap<String, Vec<ScanFile>> = HashMap::new();
    for file in files {
        let mut key = String::new();
        if check_by_size {
            key.push_str(&format!("size:{}", file.size));
        }
        if check_by_name {
            if !key.is_empty() {
                key.push('|');
            }
            key.push_str(&format!("name:{}", file.name.to_lowercase()));
        }
        if key.is_empty() {
            key = format!("size:{}", file.size);
        }
        buckets.entry(key).or_default().push(file);
    }

    let mut groups = Vec::new();
    for candidates in buckets.into_values().filter(|items| items.len() > 1) {
        let mut hash_buckets: HashMap<String, Vec<ScanFile>> = HashMap::new();
        for file in candidates {
            let hash = hash_file(&file.path)?;
            hash_buckets.entry(hash).or_default().push(file);
        }

        for (hash, mut duplicate_files) in hash_buckets
            .into_iter()
            .filter(|(_, items)| items.len() > 1)
        {
            duplicate_files.sort_by(|a, b| b.modified.cmp(&a.modified).then(a.name.cmp(&b.name)));
            let recommended_path = duplicate_files[0].path.to_string_lossy().to_string();
            let recommended_file_id = local_file_id(&recommended_path);
            let group_id = format!(
                "local-{}-{}",
                hash.chars().take(16).collect::<String>(),
                duplicate_files[0].size
            );
            let files = duplicate_files
                .into_iter()
                .map(|file| {
                    let local_path = file.path.to_string_lossy().to_string();
                    let file_id = local_file_id(&local_path);
                    let recommended = file_id == recommended_file_id;
                    LocalDuplicateFile {
                        id: file_id.clone(),
                        file_id,
                        file_name: file.name,
                        file_size: file.size,
                        file_path: local_path.clone(),
                        local_path,
                        source: "LOCAL".to_string(),
                        hash: hash.clone(),
                        recommended,
                        modified: file.modified,
                    }
                })
                .collect::<Vec<_>>();

            groups.push(LocalDuplicateGroup {
                id: group_id,
                group_key: hash.clone(),
                duplicate_type: "HASH".to_string(),
                base_code: None,
                file_count: files.len(),
                recommended_keep_file_id: recommended_file_id,
                files,
            });
        }
    }

    let mut local_files_by_mixed_key = HashMap::<String, Vec<LocalDuplicateFile>>::new();
    for file in scanned_local_files {
        let key = mixed_key_for_local(&file, check_by_name);
        let local_path = file.path.to_string_lossy().to_string();
        let file_id = local_file_id(&local_path);
        local_files_by_mixed_key
            .entry(key.clone())
            .or_default()
            .push(LocalDuplicateFile {
                id: file_id.clone(),
                file_id,
                file_name: file.name,
                file_size: file.size,
                file_path: local_path.clone(),
                local_path,
                source: "LOCAL".to_string(),
                hash: key,
                recommended: false,
                modified: file.modified,
            });
    }

    for (key, cloud_files) in
        group_cloud_files(config.cloud_files.unwrap_or_default(), check_by_name)
    {
        let local_matches = if let Some(local_files) = local_files_by_mixed_key.get(&key) {
            local_files.clone()
        } else {
            Vec::new()
        };
        if local_matches.is_empty() && cloud_files.len() < 2 {
            continue;
        }

        let mut files = Vec::new();
        files.extend(local_matches);
        files.extend(cloud_files.into_iter().map(cloud_to_duplicate_file));
        if files.len() < 2 {
            continue;
        }
        files.sort_by(|a, b| {
            b.file_size
                .cmp(&a.file_size)
                .then(b.modified.cmp(&a.modified))
                .then(a.file_name.cmp(&b.file_name))
        });
        let recommended_keep_file_id = files
            .iter()
            .find(|file| file.source == "CLOUD")
            .or_else(|| files.first())
            .map(|file| file.file_id.clone())
            .unwrap_or_default();
        for file in &mut files {
            file.recommended = file.file_id == recommended_keep_file_id;
        }
        let file_count = files.len();
        groups.push(LocalDuplicateGroup {
            id: format!("mixed-{}", stable_group_suffix(&key)),
            group_key: key,
            duplicate_type: "MIXED".to_string(),
            base_code: None,
            file_count,
            recommended_keep_file_id,
            files,
        });
    }

    groups.sort_by(|a, b| b.file_count.cmp(&a.file_count).then(a.id.cmp(&b.id)));
    let duplicate_groups = groups.len();
    let duplicate_files = groups.iter().map(|group| group.file_count).sum();

    let result = LocalDuplicateScanResult {
        groups,
        total_files,
        scanned_files: total_files,
        duplicate_groups,
        duplicate_files,
    };
    if let Some(backend_url) = backend_url.filter(|value| !value.trim().is_empty()) {
        let file_name = "客户端排重扫描".to_string();
        let file_size = result.scanned_files as u64;
        let error_message = format!(
            "duplicateGroups={}, duplicateFiles={}",
            result.duplicate_groups, result.duplicate_files
        );
        tauri::async_runtime::spawn(async move {
            crate::client_ops::report_history(
                &backend_url,
                task_id,
                "CLIENT_DUPLICATE",
                "SCAN",
                &file_name,
                None,
                None,
                Some(file_size),
                "SUCCESS",
                Some(&error_message),
                None,
            )
            .await;
        });
    }

    Ok(result)
}

#[tauri::command(rename_all = "camelCase", rename = "processLocalDuplicateGroup")]
pub fn process_local_duplicate_group(
    request: ProcessLocalDuplicateRequest,
) -> Result<ProcessLocalDuplicateResult, String> {
    let keep = request
        .keep_file_ids
        .into_iter()
        .collect::<std::collections::HashSet<_>>();
    let mut deleted_count = 0;
    let mut skipped_count = 0;
    let mut failed_count = 0;

    for file_id in request.delete_file_ids {
        if keep.contains(&file_id) {
            skipped_count += 1;
            continue;
        }
        let path = match local_path_from_file_id(&file_id) {
            Some(path) => path,
            None => {
                failed_count += 1;
                continue;
            }
        };
        if !path.exists() || path.is_dir() {
            skipped_count += 1;
            continue;
        }
        if !is_safe_delete_target(&path) {
            failed_count += 1;
            continue;
        }

        let deleted = if request.use_recycle_bin.unwrap_or(true) {
            delete_to_recycle_bin(&path)
        } else {
            fs::remove_file(&path).map_err(|err| format!("删除文件失败: {err}"))
        };

        match deleted {
            Ok(()) => {
                let file_name = file_name_string(&path);
                let _ = crate::local_fs::append_history("DELETE_LOCAL", &file_name, &path, None);
                if let Ok(config) = crate::config::load_config() {
                    if config.backend_configured {
                        let backend_url = config.backend_url;
                        let local_path = path.to_string_lossy().to_string();
                        tauri::async_runtime::spawn(async move {
                            crate::client_ops::report_history(
                                &backend_url,
                                None,
                                "CLIENT_DUPLICATE",
                                "DELETE_LOCAL",
                                &file_name,
                                Some(&local_path),
                                None,
                                None,
                                "SUCCESS",
                                None,
                                None,
                            )
                            .await;
                        });
                    }
                }
                deleted_count += 1;
            }
            Err(_) => failed_count += 1,
        }
    }

    Ok(ProcessLocalDuplicateResult {
        deleted_count,
        skipped_count,
        failed_count,
    })
}

fn group_cloud_files(
    files: Vec<CloudDuplicateFileInput>,
    check_by_name: bool,
) -> HashMap<String, Vec<CloudDuplicateFileInput>> {
    let mut buckets = HashMap::<String, Vec<CloudDuplicateFileInput>>::new();
    for file in files {
        let key = if check_by_name {
            format!(
                "name:{}|size:{}",
                file.file_name.to_lowercase(),
                file.file_size
            )
        } else {
            format!("size:{}", file.file_size)
        };
        buckets.entry(key).or_default().push(file);
    }
    buckets
}

fn mixed_key_for_local(file: &ScanFile, check_by_name: bool) -> String {
    if check_by_name {
        format!("name:{}|size:{}", file.name.to_lowercase(), file.size)
    } else {
        format!("size:{}", file.size)
    }
}

fn cloud_to_duplicate_file(file: CloudDuplicateFileInput) -> LocalDuplicateFile {
    let path = file.file_path.unwrap_or_default();
    LocalDuplicateFile {
        id: file.file_id.clone(),
        file_id: file.file_id,
        file_name: file.file_name,
        file_size: file.file_size,
        file_path: path.clone(),
        local_path: file.local_path.unwrap_or_default(),
        source: file.source.unwrap_or_else(|| "CLOUD".to_string()),
        hash: file
            .hash
            .unwrap_or_else(|| format!("size:{}", file.file_size))
            .to_lowercase(),
        recommended: false,
        modified: file.modified.unwrap_or(0),
    }
}

fn stable_group_suffix(value: &str) -> String {
    let mut hasher = Sha256::new();
    hasher.update(value.as_bytes());
    format!("{:x}", hasher.finalize())
        .chars()
        .take(16)
        .collect()
}

fn require_directory(path: &str) -> Result<PathBuf, String> {
    let path = PathBuf::from(path);
    if !path.exists() {
        return Err("目录不存在".to_string());
    }
    if !path.is_dir() {
        return Err("路径不是目录".to_string());
    }
    path.canonicalize()
        .map_err(|err| format!("解析目录失败: {err}"))
}

fn normalize_suffixes(suffixes: Vec<String>) -> Vec<String> {
    suffixes
        .into_iter()
        .flat_map(|value| {
            value
                .split([',', '，', ' ', '\n', '\t'])
                .map(str::trim)
                .map(|item| item.trim_start_matches('.').to_lowercase())
                .filter(|item| !item.is_empty())
                .collect::<Vec<_>>()
        })
        .collect()
}

fn matches_suffix(path: &Path, suffixes: &[String]) -> bool {
    if suffixes.is_empty() {
        return true;
    }
    path.extension()
        .and_then(|value| value.to_str())
        .map(|ext| {
            suffixes
                .iter()
                .any(|suffix| suffix.eq_ignore_ascii_case(ext))
        })
        .unwrap_or(false)
}

fn hash_file(path: &Path) -> Result<String, String> {
    let file = fs::File::open(path).map_err(|err| format!("打开文件失败: {err}"))?;
    let mut reader = BufReader::new(file);
    let mut hasher = Sha256::new();
    let mut buffer = [0_u8; 1024 * 128];

    loop {
        let len = reader
            .read(&mut buffer)
            .map_err(|err| format!("读取文件失败: {err}"))?;
        if len == 0 {
            break;
        }
        hasher.update(&buffer[..len]);
    }

    Ok(format!("{:x}", hasher.finalize()))
}

fn local_file_id(path: &str) -> String {
    format!("local:{path}")
}

fn local_path_from_file_id(file_id: &str) -> Option<PathBuf> {
    file_id.strip_prefix("local:").map(PathBuf::from)
}

fn is_safe_delete_target(path: &Path) -> bool {
    !is_filesystem_root(path) && !is_protected_system_path(path) && !has_reparse_point(path)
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

fn delete_to_recycle_bin(path: &Path) -> Result<(), String> {
    #[cfg(windows)]
    {
        trash::delete(path).map_err(|err| format!("移入回收站失败: {err}"))
    }

    #[cfg(not(windows))]
    {
        fs::remove_file(path).map_err(|err| format!("删除文件失败: {err}"))
    }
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
