package com.synccloud.filesync.service.duplicate;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 文件哈希与指纹服务
 * <p>
 * 负责文件类型映射、扩展名解析、文件指纹相关工具
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DuplicateHashService {

    public Set<String> defaultVideoExt() {
        return new HashSet<>(Arrays.asList("mp4", "avi", "mkv", "mov", "wmv", "flv", "rmvb", "rm", "mpeg", "mpg", "m4v", "3gp", "webm", "ts"));
    }

    public Set<String> buildExtensionSet(List<String> types, List<String> suffixes) {
        Set<String> exts = new HashSet<>();
        if (types != null) {
            for (String t : types) {
                switch (t == null ? "" : t.toLowerCase()) {
                    case "video":
                        exts.addAll(defaultVideoExt());
                        break;
                    case "image":
                        exts.addAll(Arrays.asList("jpg", "jpeg", "png", "gif", "bmp", "webp", "tiff"));
                        break;
                    case "music":
                        exts.addAll(Arrays.asList("mp3", "flac", "wav", "aac", "ogg", "m4a"));
                        break;
                    case "doc":
                        exts.addAll(Arrays.asList("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md"));
                        break;
                    case "zip":
                        exts.addAll(Arrays.asList("zip", "rar", "7z", "tar", "gz"));
                        break;
                    case "app":
                        exts.addAll(Arrays.asList("exe", "msi", "apk", "dmg"));
                        break;
                    case "book":
                        exts.addAll(Arrays.asList("epub", "mobi", "azw3"));
                        break;
                    default:
                        break;
                }
            }
        }
        if (suffixes != null) {
            for (String s : suffixes) {
                if (s != null && !s.isEmpty()) {
                    exts.add(s.toLowerCase().replaceFirst("^\\.", ""));
                }
            }
        }
        return exts;
    }

    public List<String> mapTypes(List<String> types) {
        List<String> ids = new java.util.ArrayList<>();
        if (types == null) return ids;
        for (String t : types) {
            if (t == null) continue;
            switch (t.toLowerCase()) {
                case "doc": ids.add("1"); break;
                case "image": ids.add("2"); break;
                case "music": ids.add("3"); break;
                case "video": ids.add("4"); break;
                case "zip": ids.add("5"); break;
                case "app": ids.add("6"); break;
                case "book": ids.add("7"); break;
                default: break;
            }
        }
        return ids;
    }
}
