package com.synccloud.filesync.service;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.config.MetricsConfig;
import com.synccloud.filesync.entity.FileFilterList;
import com.synccloud.filesync.repository.DuplicateFileRepository;
import com.synccloud.filesync.repository.DuplicateGroupRepository;
import com.synccloud.filesync.repository.DuplicateTaskRepository;
import com.synccloud.filesync.repository.FileFilterListRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DuplicateFilterServiceTest {

    @Mock FileFilterListRepository filterListRepository;
    @Mock DuplicateFileRepository fileRepository;
    @Mock DuplicateGroupRepository groupRepository;
    @Mock DuplicateTaskRepository taskRepository;
    @Mock DuplicateAnalyzerService analyzerService;

    @Test
    void blacklistShouldMatchSameFilenameWhenCloudFileIdChanges() {
        DuplicateFilterService service = new DuplicateFilterService(
                filterListRepository, fileRepository, groupRepository, taskRepository, analyzerService);
        FileFilterList oldEntry = FileFilterList.builder()
                .fileId("old-cloud-id")
                .fileName(" Movie-01.MKV ")
                .listType(FileFilterList.ListType.BLACKLIST)
                .build();
        // V40 起采集作品名单与文件名单共用一张表，文件侧查询必须限定 scope=FILE
        when(filterListRepository.findFileScopedByListType(FileFilterList.ListType.BLACKLIST))
                .thenReturn(List.of(oldEntry));

        assertTrue(service.getBlacklistedFileNames(List.of("movie-01.mkv")).contains("movie-01.mkv"));
    }
}
