package com.synccloud.filesync.service.emby;

import com.synccloud.filesync.config.DuplicateProperties;
import com.synccloud.filesync.dto.EmbyDuplicateGroupDTO;
import com.synccloud.filesync.dto.EmbyItemDTO;
import com.synccloud.filesync.entity.FileFilterList;
import com.synccloud.filesync.repository.FileFilterListRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Emby 重复检测服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmbyDuplicateService {

    private final EmbyLibraryService embyLibraryService;
    private final FileFilterListRepository filterListRepository;
    private final DuplicateProperties duplicateProperties;

    public Page<EmbyDuplicateGroupDTO> findDuplicates(String serverUrl,
                                                      String apiKey,
                                                      String userId,
                                                      String libraryId,
                                                      String includeItemTypes,
                                                      String excludePathContains,
                                                      int page,
                                                      int size) throws Exception {
        log.info("[重复检测] 开始拉取Emby条目: serverUrl={}, userId={}, libraryId={}, types={}, excludePath={}",
                serverUrl, userId, libraryId, includeItemTypes, excludePathContains);
        List<EmbyItemDTO> items = embyLibraryService.fetchAllItems(serverUrl, apiKey, userId, libraryId, includeItemTypes, excludePathContains);
        log.info("[重复检测] 拉取完成，共 {} 条，开始分析重复", items.size());
        Map<String, List<EmbyItemDTO>> nameToItems = new LinkedHashMap<>();
        for (EmbyItemDTO it : items) {
            if (it.getName() == null || it.getName().isBlank()) continue;
            nameToItems.computeIfAbsent(it.getName(), k -> new ArrayList<>()).add(it);
        }
        List<EmbyDuplicateGroupDTO> groups = new ArrayList<>();
        for (Map.Entry<String, List<EmbyItemDTO>> e : nameToItems.entrySet()) {
            if (e.getValue().size() <= 1) continue;
            String baseCode = extractBaseCode(e.getKey());
            if (isWhitelistedByBaseCode(baseCode)) {
                continue;
            }
            groups.add(EmbyDuplicateGroupDTO.builder()
                    .name(e.getKey())
                    .count(e.getValue().size())
                    .items(e.getValue())
                    .build());
        }
        groups.sort(Comparator.comparingInt(EmbyDuplicateGroupDTO::getCount).reversed().thenComparing(EmbyDuplicateGroupDTO::getName));
        log.info("[重复检测] 分析完成，共发现 {} 组重复（白名单过滤后）", groups.size());
        PageRequest pr = PageRequest.of(Math.max(0, page), Math.max(1, size));
        int from = (int) pr.getOffset();
        int to = Math.min(from + pr.getPageSize(), groups.size());
        List<EmbyDuplicateGroupDTO> content = from >= groups.size() ? List.of() : groups.subList(from, to);
        return new PageImpl<>(content, pr, groups.size());
    }

    private String extractBaseCode(String name) {
        if (name == null || name.isEmpty()) {
            return "";
        }
        int dotIndex = name.lastIndexOf('.');
        String nameWithoutExt = dotIndex > 0 ? name.substring(0, dotIndex) : name;
        Pattern pattern = Pattern.compile(duplicateProperties.getCodePattern(), Pattern.CASE_INSENSITIVE);
        Matcher matcher = pattern.matcher(nameWithoutExt);
        if (matcher.find()) {
            return matcher.group(1).toUpperCase();
        }
        return "";
    }

    private boolean isWhitelistedByBaseCode(String baseCode) {
        if (baseCode == null || baseCode.isEmpty()) return false;
        // 限定 scope=FILE：采集作品名单（V40）与文件名单共用一张表，不能互相命中
        return filterListRepository
                .findFileScopedByListTypeAndBaseCodeIn(FileFilterList.ListType.WHITELIST, List.of(baseCode))
                .stream()
                .anyMatch(item -> baseCode.equals(item.getBaseCode()));
    }
}
