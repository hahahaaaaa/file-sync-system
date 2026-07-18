package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.entity.EmbyLibraryMapping;
import com.synccloud.filesync.repository.EmbyLibraryMappingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping({"/emby-library-mappings", "/api/emby-library-mappings"})
@RequiredArgsConstructor
public class EmbyLibraryMappingController {
    private final EmbyLibraryMappingRepository repository;

    @GetMapping
    public ApiResponse<List<EmbyLibraryMapping>> list(
            @RequestParam(required = false) Long embyAccountId,
            @RequestParam(required = false, name = "qbittorrentAccountId") Long qbittorrentAccountId
    ) {
        if (qbittorrentAccountId != null) {
            return ApiResponse.success(repository.findByQbittorrentAccountId(qbittorrentAccountId));
        }
        if (embyAccountId != null) {
            return ApiResponse.success(repository.findByEmbyAccountId(embyAccountId));
        }
        return ApiResponse.success(repository.findAll());
    }

    @PostMapping
    public ApiResponse<EmbyLibraryMapping> create(@RequestBody EmbyLibraryMapping body) {
        if (body == null) return ApiResponse.error("参数为空");
        if (body.getEmbyAccountId() == null) return ApiResponse.error("缺少embyAccountId");
        if (body.getQbittorrentAccountId() == null) return ApiResponse.error("缺少qbittorrentAccountId");
        if (body.getLibraryId() == null || body.getLibraryId().isBlank()) return ApiResponse.error("缺少libraryId");
        if (body.getLibraryName() == null || body.getLibraryName().isBlank()) return ApiResponse.error("缺少libraryName");
        boolean hasCategory = body.getQbCategory() != null && !body.getQbCategory().isBlank();
        boolean hasDownloadPath = body.getDownloadPath() != null && !body.getDownloadPath().isBlank();
        if (!hasCategory && !hasDownloadPath) return ApiResponse.error("缺少downloadPath或qbCategory");
        if (!hasDownloadPath) body.setDownloadPath("/");
        if (body.getAutoRefresh() == null) body.setAutoRefresh(true);
        if (body.getSyncDelete() == null) body.setSyncDelete(true);
        body.setId(null);
        return ApiResponse.success(repository.save(body));
    }

    @PutMapping("/{id}")
    public ApiResponse<EmbyLibraryMapping> update(@PathVariable Long id, @RequestBody EmbyLibraryMapping body) {
        return repository.findById(id).map(existing -> {
            if (body.getEmbyAccountId() != null) existing.setEmbyAccountId(body.getEmbyAccountId());
            if (body.getQbittorrentAccountId() != null) existing.setQbittorrentAccountId(body.getQbittorrentAccountId());
            if (body.getLibraryId() != null) existing.setLibraryId(body.getLibraryId());
            if (body.getLibraryName() != null) existing.setLibraryName(body.getLibraryName());
            if (body.getDownloadPath() != null) existing.setDownloadPath(body.getDownloadPath());
            if (body.getQbCategory() != null) existing.setQbCategory(body.getQbCategory());
            if (body.getAutoRefresh() != null) existing.setAutoRefresh(body.getAutoRefresh());
            if (body.getSyncDelete() != null) existing.setSyncDelete(body.getSyncDelete());
            boolean hasCategory = existing.getQbCategory() != null && !existing.getQbCategory().isBlank();
            boolean hasDownloadPath = existing.getDownloadPath() != null && !existing.getDownloadPath().isBlank();
            if (!hasCategory && !hasDownloadPath) {
                existing.setDownloadPath("/");
            }
            return ApiResponse.success(repository.save(existing));
        }).orElse(ApiResponse.error("映射不存在"));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Boolean> delete(@PathVariable Long id) {
        if (!repository.existsById(id)) return ApiResponse.error("映射不存在");
        repository.deleteById(id);
        return ApiResponse.success(true);
    }
}
