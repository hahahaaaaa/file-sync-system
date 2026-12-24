package com.synccloud.filesync.reader.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.reader.dto.BookSourceDTO;
import com.synccloud.filesync.reader.service.BookSourceImportService;
import com.synccloud.filesync.reader.spi.BookSourceStore;
import com.synccloud.filesync.reader.spi.PgBookSourceStore;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** G02/G10/G18: 书源管理与按源灰度开关；按 A8 不做鉴权，仅内网使用。 */
@RestController
@RequestMapping("/reader/book-sources")
@RequiredArgsConstructor
public class ReaderBookSourceController {

    private final BookSourceStore store;
    private final PgBookSourceStore dtoMapper;
    private final BookSourceImportService importService;

    @GetMapping
    public ApiResponse<List<BookSourceDTO>> list() {
        return ApiResponse.success(store.listAll().stream().map(dtoMapper::toDTO).toList());
    }

    /** A9: path 默认 .tmp/bookSource.json，ops 在环境重建时重新放置文件后调用。 */
    @PostMapping("/import")
    public ApiResponse<BookSourceImportService.ImportReport> importSources(
            @RequestParam(required = false) String path) {
        return ApiResponse.success("导入完成", importService.importFrom(path));
    }

    @PutMapping("/{id}/enabled")
    public ApiResponse<Void> setEnabled(@PathVariable Long id, @RequestParam boolean enabled) {
        store.setEnabledForReader(id, enabled);
        return ApiResponse.success(null);
    }
}
