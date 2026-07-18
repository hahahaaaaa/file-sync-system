package com.synccloud.filesync.service.sync;

import com.synccloud.filesync.config.SyncProperties;
import com.synccloud.filesync.dto.SyncTaskDTO;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.repository.FileMetadataCacheRepository;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import com.synccloud.filesync.repository.SyncTaskRepository;
import com.synccloud.filesync.service.CloudAccountService;
import com.synccloud.filesync.storage.StorageClientFactory;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SyncTaskServiceTest {
    @Mock
    private SyncTaskRepository taskRepository;
    @Mock
    private CloudAccountService cloudAccountService;
    @Mock
    private SyncProperties syncProperties;
    @Mock
    private StorageClientFactory storageClientFactory;
    @Mock
    private FileMetadataCacheRepository metadataCacheRepository;
    @Mock
    private SyncHistoryRepository historyRepository;
    @Mock
    private SyncProgressService syncProgressService;
    @Mock
    private SyncConcurrencyService syncConcurrencyService;

    @InjectMocks
    private SyncTaskService syncTaskService;

    @Captor
    private ArgumentCaptor<SyncTask> taskCaptor;

    @Test
    void updateShouldPreserveClientExecutionModeWhenBlank() {
        SyncTask existing = SyncTask.builder()
                .id(7L)
                .taskName("old")
                .localPath("C:/old")
                .cloudPath("/cloud")
                .cloudAccountId(1L)
                .cloudAccountType("CLOUD115")
                .executionMode(SyncTask.ExecutionMode.CLIENT)
                .syncDirection(SyncTask.SyncDirection.UPLOAD_ONLY)
                .syncFrequency(SyncTask.SyncFrequency.DAILY)
                .deleteSyncEnabled(false)
                .keepCloudOnLocalDelete(false)
                .enabled(true)
                .status(SyncTask.TaskStatus.PENDING)
                .build();

        when(taskRepository.findById(7L)).thenReturn(Optional.of(existing));
        when(taskRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        SyncTaskDTO dto = SyncTaskDTO.builder()
                .taskName("new")
                .localPath("C:/new")
                .cloudPath("/cloud/new")
                .cloudAccountId(2L)
                .cloudAccountType("CLOUD115")
                .syncDirection(SyncTask.SyncDirection.DOWNLOAD_ONLY)
                .syncFrequency(SyncTask.SyncFrequency.WEEKLY)
                .deleteSyncEnabled(true)
                .keepCloudOnLocalDelete(true)
                .enabled(false)
                .build();

        SyncTask saved = syncTaskService.updateSyncTask(7L, dto);

        verify(taskRepository).save(taskCaptor.capture());
        Assertions.assertEquals("new", taskCaptor.getValue().getTaskName());
        Assertions.assertEquals(SyncTask.ExecutionMode.CLIENT, taskCaptor.getValue().getExecutionMode());
        Assertions.assertSame(taskCaptor.getValue(), saved);
    }
}
