use std::path::Path;

pub fn display_path(path: &Path) -> String {
    strip_windows_verbatim_prefix(&path.to_string_lossy())
}

pub fn strip_windows_verbatim_prefix(value: &str) -> String {
    #[cfg(windows)]
    {
        let normalized = value.replace('/', "\\");
        if let Some(rest) = normalized.strip_prefix(r"\\?\UNC\") {
            return format!(r"\\{rest}");
        }
        if let Some(rest) = normalized.strip_prefix(r"\\?\") {
            return rest.to_string();
        }
    }
    value.to_string()
}
