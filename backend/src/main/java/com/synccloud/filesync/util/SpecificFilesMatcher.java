package com.synccloud.filesync.util;

import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

public final class SpecificFilesMatcher {
    private SpecificFilesMatcher() {}

    public static Set<String> parseRules(String specificFiles) {
        if (specificFiles == null || specificFiles.isBlank()) return Collections.emptySet();
        return new HashSet<>(Arrays.asList(specificFiles.split(",")));
    }

    public static boolean matches(String relativePath, Set<String> rules) {
        if (rules == null || rules.isEmpty()) return true;
        if (relativePath == null || relativePath.isBlank()) return false;

        String rel = normalize(relativePath);
        String fileName = Paths.get(rel).getFileName().toString();

        for (String rule : rules) {
            if (rule == null || rule.isBlank()) continue;
            String cleanRule = normalize(rule);

            if (cleanRule.equals(rel)) return true;

            if (cleanRule.equals(fileName)) return true;

            if (rel.startsWith(cleanRule + "/")) return true;

            if (cleanRule.endsWith("/") && rel.startsWith(cleanRule)) return true;
        }
        return false;
    }

    private static String normalize(String input) {
        String s = input.replace("\\", "/");
        while (s.startsWith("/")) s = s.substring(1);
        return s;
    }
}

