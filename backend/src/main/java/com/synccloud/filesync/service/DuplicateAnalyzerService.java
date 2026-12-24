package com.synccloud.filesync.service;

import com.synccloud.filesync.config.DuplicateProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 重复文件分析算法服务（纯算法，无数据库依赖）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DuplicateAnalyzerService {

    private final DuplicateProperties duplicateProperties;

    /**
     * 提取番号基础码
     */
    public String extractBaseCode(String filename) {
        if (filename == null || filename.isEmpty()) {
            return "";
        }

        int dotIndex = filename.lastIndexOf('.');
        String nameWithoutExt = dotIndex > 0 ? filename.substring(0, dotIndex) : filename;

        Pattern pattern = Pattern.compile(duplicateProperties.getCodePattern(), Pattern.CASE_INSENSITIVE);
        Matcher matcher = pattern.matcher(nameWithoutExt);

        if (matcher.find()) {
            return matcher.group(1).toUpperCase();
        }
        return "";
    }

    /**
     * 标准化文件名
     */
    public String normalizeFilename(String filename) {
        if (filename == null) return "";

        int dotIndex = filename.lastIndexOf('.');
        String nameWithoutExt = dotIndex > 0 ? filename.substring(0, dotIndex) : filename;

        nameWithoutExt = nameWithoutExt.replaceAll("(?i)[\\s\\-_]*(\\d{3,4}p|4k|hd|fhd|uhd)", "");
        nameWithoutExt = nameWithoutExt.replaceAll("(?<!\\d)[\\s\\-_]*\\(?(19|20)\\d{2}\\)?(?!\\d)", "");
        nameWithoutExt = nameWithoutExt.replaceAll("(?i)[\\s\\-_]*(ep?\\d+|第\\d+集|s\\d+e\\d+)", "");
        nameWithoutExt = nameWithoutExt.replaceAll("[\\s\\-_\\.]+", " ");

        return nameWithoutExt.trim().toLowerCase();
    }

    /**
     * 计算排重详情中的推荐优先级：番号后缀 -UC > -C > -U > 纯番号。
     * 同一优先级再按文件大小和稳定的文件 ID 决定，避免每次扫描结果跳动。
     */
    public int recommendationSuffixRank(String filename) {
        if (filename == null || filename.isBlank()) return 0;
        String stem = filename.trim();
        int dotIndex = stem.lastIndexOf('.');
        if (dotIndex > 0) stem = stem.substring(0, dotIndex);
        stem = stem.trim();

        if (stem.matches("(?i).*[-_\\s]UC$")) return 4;
        if (stem.matches("(?i).*[-_\\s]C$")) return 3;
        if (stem.matches("(?i).*[-_\\s]U$")) return 2;
        String baseCode = extractBaseCode(stem);
        return !baseCode.isBlank() && baseCode.equalsIgnoreCase(stem) ? 1 : 0;
    }

    /**
     * 从一组扫描文件中选择推荐保留项。
     */
    public Map<String, Object> chooseRecommendedFile(List<Map<String, Object>> files) {
        if (files == null || files.isEmpty()) return null;
        return files.stream().max((left, right) -> {
            int rank = Integer.compare(recommendationSuffixRank(left.get("fn") instanceof String name ? name : null),
                    recommendationSuffixRank(right.get("fn") instanceof String name ? name : null));
            if (rank != 0) return rank;

            int size = Long.compare(asFileSize(left.get("fs")), asFileSize(right.get("fs")));
            if (size != 0) return size;

            String leftId = String.valueOf(left.getOrDefault("fid", ""));
            String rightId = String.valueOf(right.getOrDefault("fid", ""));
            // max() 配合反向比较，保证相同条件下选择字典序较小的 ID。
            return rightId.compareTo(leftId);
        }).orElse(files.get(0));
    }

    private long asFileSize(Object value) {
        if (value instanceof Number number) return number.longValue();
        if (value == null) return 0L;
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    /**
     * 计算字符串相似度
     */
    public double calculateSimilarity(String s1, String s2) {
        if (s1 == null || s2 == null) return 0;
        if (s1.equals(s2)) return 1.0;

        int maxLen = Math.max(s1.length(), s2.length());
        if (maxLen == 0) return 1.0;

        int distance = levenshteinDistance(s1, s2);
        return 1.0 - (double) distance / maxLen;
    }

    private int levenshteinDistance(String s1, String s2) {
        int[][] dp = new int[s1.length() + 1][s2.length() + 1];

        for (int i = 0; i <= s1.length(); i++) dp[i][0] = i;
        for (int j = 0; j <= s2.length(); j++) dp[0][j] = j;

        for (int i = 1; i <= s1.length(); i++) {
            for (int j = 1; j <= s2.length(); j++) {
                int cost = s1.charAt(i - 1) == s2.charAt(j - 1) ? 0 : 1;
                dp[i][j] = Math.min(Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1), dp[i - 1][j - 1] + cost);
            }
        }

        return dp[s1.length()][s2.length()];
    }

    /**
     * 按 SHA1 查找重复（同内容不同名也能识别）
     *
     * @param stopCheck 停止检查回调，如需停止应抛出 RuntimeException
     */
    public List<List<Map<String, Object>>> findDuplicatesBySha1(List<Map<String, Object>> files, Runnable stopCheck) {
        Map<String, List<Map<String, Object>>> sha1Groups = new HashMap<>();
        for (Map<String, Object> file : files) {
            if (stopCheck != null) stopCheck.run();
            Object sha1Obj = file.get("sha1");
            if (sha1Obj == null) continue;
            String sha1 = String.valueOf(sha1Obj).trim();
            if (sha1.isEmpty() || "null".equalsIgnoreCase(sha1)) continue;
            sha1Groups.computeIfAbsent(sha1.toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(file);
        }
        return sha1Groups.values().stream()
                .filter(group -> group.size() > 1)
                .collect(Collectors.toList());
    }

    /**
     * 按番号基础码查找重复
     *
     * @param stopCheck 停止检查回调
     */
    public List<List<Map<String, Object>>> findDuplicatesByCode(List<Map<String, Object>> files, Runnable stopCheck) {
        Map<String, List<Map<String, Object>>> codeGroups = new HashMap<>();

        for (Map<String, Object> file : files) {
            if (stopCheck != null) stopCheck.run();
            String filename = (String) file.get("fn");
            String code = extractBaseCode(filename);
            if (!code.isEmpty()) {
                codeGroups.computeIfAbsent(code, k -> new ArrayList<>()).add(file);
            }
        }

        return codeGroups.values().stream()
                .filter(group -> group.size() > 1)
                .collect(Collectors.toList());
    }

    /**
     * 按文件大小查找重复
     *
     * @param stopCheck 停止检查回调
     */
    public List<List<Map<String, Object>>> findDuplicatesBySize(List<Map<String, Object>> files, Runnable stopCheck) {
        Map<Long, List<Map<String, Object>>> sizeGroups = new HashMap<>();

        for (Map<String, Object> file : files) {
            if (stopCheck != null) stopCheck.run();
            Long size = (Long) file.get("fs");
            if (size != null && size > 0) {
                sizeGroups.computeIfAbsent(size, k -> new ArrayList<>()).add(file);
            }
        }

        List<List<Map<String, Object>>> duplicates = new ArrayList<>();

        for (List<Map<String, Object>> group : sizeGroups.values()) {
            if (stopCheck != null) stopCheck.run();
            if (group.size() > 1) {
                List<Map<String, Object>> similarFiles = new ArrayList<>();
                for (int i = 0; i < group.size(); i++) {
                    if (stopCheck != null) stopCheck.run();
                    for (int j = i + 1; j < group.size(); j++) {
                        if (stopCheck != null) stopCheck.run();
                        String name1 = normalizeFilename((String) group.get(i).get("fn"));
                        String name2 = normalizeFilename((String) group.get(j).get("fn"));
                        if (calculateSimilarity(name1, name2) >= 0.7) {
                            if (!similarFiles.contains(group.get(i))) {
                                similarFiles.add(group.get(i));
                            }
                            if (!similarFiles.contains(group.get(j))) {
                                similarFiles.add(group.get(j));
                            }
                        }
                    }
                }
                if (!similarFiles.isEmpty()) {
                    duplicates.add(similarFiles);
                }
            }
        }

        return duplicates;
    }

    /**
     * 按文件名查找重复
     *
     * @param stopCheck 停止检查回调
     */
    public List<List<Map<String, Object>>> findDuplicatesByName(List<Map<String, Object>> files, Runnable stopCheck) {
        Map<String, List<Map<String, Object>>> nameGroups = new HashMap<>();

        for (Map<String, Object> file : files) {
            if (stopCheck != null) stopCheck.run();
            String filename = (String) file.get("fn");
            String normalized = normalizeFilename(filename);
            nameGroups.computeIfAbsent(normalized, k -> new ArrayList<>()).add(file);
        }

        return nameGroups.values().stream()
                .filter(group -> group.size() > 1)
                .collect(Collectors.toList());
    }

    /**
     * 按自定义正则查找重复
     *
     * @param stopCheck 停止检查回调
     */
    public List<List<Map<String, Object>>> findDuplicatesByRegex(List<Map<String, Object>> files, String regex, Runnable stopCheck) {
        if (regex == null || regex.isBlank()) return Collections.emptyList();

        Map<String, List<Map<String, Object>>> regexGroups = new HashMap<>();
        Pattern pattern;
        try {
            pattern = Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
        } catch (Exception e) {
            log.error("无效的正则规则: {}", regex, e);
            return Collections.emptyList();
        }

        for (Map<String, Object> file : files) {
            if (stopCheck != null) stopCheck.run();
            String filename = (String) file.get("fn");
            if (filename == null) continue;

            Matcher matcher = pattern.matcher(filename);
            if (matcher.find()) {
                String key;
                if (matcher.groupCount() > 0) {
                    key = matcher.group(1);
                } else {
                    key = matcher.group();
                }

                if (key != null && !key.isBlank()) {
                    regexGroups.computeIfAbsent(key, k -> new ArrayList<>()).add(file);
                }
            }
        }

        return regexGroups.values().stream()
                .filter(group -> group.size() > 1)
                .collect(Collectors.toList());
    }

    /**
     * 去除重复的组（不同策略可能找到同一组文件），保留带类型信息
     */
    public List<Map.Entry<com.synccloud.filesync.entity.DuplicateGroup.DuplicateType, List<Map<String, Object>>>> deduplicateTypedGroups(
            List<Map.Entry<com.synccloud.filesync.entity.DuplicateGroup.DuplicateType, List<Map<String, Object>>>> groups) {
        Map<String, Map.Entry<com.synccloud.filesync.entity.DuplicateGroup.DuplicateType, List<Map<String, Object>>>> uniqueGroups = new LinkedHashMap<>();

        for (Map.Entry<com.synccloud.filesync.entity.DuplicateGroup.DuplicateType, List<Map<String, Object>>> entry : groups) {
            List<Map<String, Object>> group = entry.getValue();
            if (group == null || group.isEmpty()) continue;

            String groupKey = group.stream()
                    .map(f -> (String) f.get("fid"))
                    .sorted()
                    .collect(Collectors.joining(","));

            if (!uniqueGroups.containsKey(groupKey)) {
                uniqueGroups.put(groupKey, entry);
            }
        }

        return new ArrayList<>(uniqueGroups.values());
    }

    /**
     * 去除重复的组（不同策略可能找到同一组文件）
     */
    public List<List<Map<String, Object>>> deduplicateGroups(List<List<Map<String, Object>>> groups) {
        Map<String, List<Map<String, Object>>> uniqueGroups = new LinkedHashMap<>();

        for (List<Map<String, Object>> group : groups) {
            if (group.isEmpty()) continue;

            String groupKey = group.stream()
                    .map(f -> (String) f.get("fid"))
                    .sorted()
                    .collect(Collectors.joining(","));

            if (!uniqueGroups.containsKey(groupKey)) {
                uniqueGroups.put(groupKey, group);
            }
        }

        return new ArrayList<>(uniqueGroups.values());
    }

    /**
     * 解析自定义正则规则列表
     */
    public List<String> parseCustomRegexRules(String raw) {
        if (raw == null || raw.isBlank()) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        String[] lines = raw.split("\\r?\\n");
        for (String line : lines) {
            if (line == null) continue;
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            String[] parts = trimmed.split("\\s*;\\s*");
            for (String p : parts) {
                if (p == null) continue;
                String r = p.trim();
                if (!r.isEmpty()) out.add(r);
            }
        }
        return out.stream().distinct().collect(Collectors.toList());
    }
}
