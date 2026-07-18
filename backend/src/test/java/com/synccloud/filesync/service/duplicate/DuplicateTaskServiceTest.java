package com.synccloud.filesync.service.duplicate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.dto.DuplicateTaskDTO;
import com.synccloud.filesync.entity.DuplicateTask;
import com.synccloud.filesync.repository.DuplicateFileRepository;
import com.synccloud.filesync.repository.DuplicateGroupRepository;
import com.synccloud.filesync.repository.DuplicateTaskRepository;
import com.synccloud.filesync.scheduler.DuplicateSchedulerService;
import com.synccloud.filesync.service.Cloud115AccountIssueService;
import com.synccloud.filesync.service.CloudAccountService;
import com.synccloud.filesync.service.DirectoryCacheService;
import com.synccloud.filesync.service.OAuthService;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DuplicateTaskServiceTest {
    @Mock
    private DuplicateTaskRepository taskRepository;
    @Mock
    private DuplicateGroupRepository groupRepository;
    @Mock
    private DuplicateFileRepository fileRepository;
    @Mock
    private Cloud115ApiClient apiClient;
    @Mock
    private OAuthService oAuthService;
    @Mock
    private CloudAccountService cloudAccountService;
    @Mock
    private Cloud115AccountIssueService cloud115AccountIssueService;
    @Mock
    private DirectoryCacheService directoryCacheService;
    @Mock
    private DuplicateSchedulerService duplicateSchedulerService;
    @Mock
    private DuplicateScanOrchestrator scanOrchestrator;
    @Mock
    private DuplicateHistoryService historyService;

    @InjectMocks
    private DuplicateTaskService duplicateTaskService;

    @Captor
    private ArgumentCaptor<DuplicateTask> taskCaptor;

    @Test
    void updateShouldPreserveClientExecutionModeWhenBlank() {
        DuplicateTask existing = DuplicateTask.builder()
                .id(9L)
                .taskName("old")
                .description("desc")
                .cloudDirectories("[]")
                .cloudAccountType("CLOUD115")
                .cloudAccountId("acc")
                .executionMode(DuplicateTask.ExecutionMode.CLIENT)
                .localDirectories("[]")
                .includeTypes("[]")
                .includeSuffixes("[]")
                .checkByCode(true)
                .checkBySize(true)
                .checkByName(false)
                .fetchFileDetails(false)
                .scheduleEnabled(false)
                .status(DuplicateTask.TaskStatus.IDLE)
                .build();

        when(taskRepository.findById(9L)).thenReturn(Optional.of(existing));
        when(taskRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        DuplicateTaskDTO dto = DuplicateTaskDTO.builder()
                .id(9L)
                .taskName("new")
                .description("new-desc")
                .cloudDirectories(List.of())
                .cloudAccountType("CLOUD115")
                .cloudAccountId("acc")
                .localDirectories(List.of("C:/local"))
                .includeTypes(List.of())
                .includeSuffixes(List.of())
                .checkByCode(true)
                .checkBySize(true)
                .checkByName(false)
                .fetchFileDetails(false)
                .scheduleEnabled(false)
                .build();

        DuplicateTaskDTO saved = duplicateTaskService.updateTask(dto);

        verify(taskRepository).save(taskCaptor.capture());
        Assertions.assertEquals("new", taskCaptor.getValue().getTaskName());
        Assertions.assertEquals(DuplicateTask.ExecutionMode.CLIENT, taskCaptor.getValue().getExecutionMode());
        Assertions.assertEquals(saved.getExecutionMode(), DuplicateTask.ExecutionMode.CLIENT.name());
    }
}
