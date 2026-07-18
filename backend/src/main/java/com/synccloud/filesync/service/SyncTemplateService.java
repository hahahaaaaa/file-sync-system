package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.SyncTemplateDTO;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.entity.SyncTemplate;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.SyncTaskRepository;
import com.synccloud.filesync.repository.SyncTemplateRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 同步模板服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncTemplateService {

    private final SyncTemplateRepository templateRepository;
    private final SyncTaskRepository taskRepository;

    public List<SyncTemplateDTO> listAll() {
        return templateRepository.findAllByOrderByCreatedAtDesc().stream()
                .map(this::toDTO)
                .toList();
    }

    @Transactional
    public SyncTemplateDTO createTemplate(SyncTemplateDTO dto) {
        if (templateRepository.existsByTemplateName(dto.getTemplateName())) {
            throw new BusinessException("模板名称已存在: " + dto.getTemplateName());
        }
        SyncTemplate template = fromDTO(dto);
        template = templateRepository.save(template);
        log.info("创建同步模板: {}", template.getTemplateName());
        return toDTO(template);
    }

    @Transactional
    public SyncTemplateDTO createFromTask(Long taskId) {
        SyncTask task = taskRepository.findById(taskId)
                .orElseThrow(() -> new BusinessException("任务不存在: " + taskId));
        SyncTemplate template = SyncTemplate.builder()
                .templateName(task.getTaskName() + " (模板)")
                .description("从任务 " + task.getId() + " 创建")
                .localPath(task.getLocalPath())
                .cloudPath(task.getCloudPath())
                .cloudAccountId(task.getCloudAccountId())
                .cloudAccountType(task.getCloudAccountType())
                .syncDirection(task.getSyncDirection())
                .syncFrequency(task.getSyncFrequency())
                .cronExpression(task.getCronExpression())
                .deleteSyncEnabled(task.isDeleteSyncEnabled())
                .keepCloudOnLocalDelete(task.isKeepCloudOnLocalDelete())
                .fileTypeFilter(task.getFileTypeFilter())
                .customExtensions(task.getCustomExtensions())
                .excludeFileTypeFilter(task.getExcludeFileTypeFilter())
                .excludeCustomExtensions(task.getExcludeCustomExtensions())
                .includePatterns(task.getIncludePatterns())
                .excludePatterns(task.getExcludePatterns())
                .downloadThreads(task.getDownloadThreads())
                .downloadMode(task.getDownloadMode())
                .realTimeSync(task.getRealTimeSync())
                .hashCompareEnabled(task.getHashCompareEnabled())
                .maxFileSize(task.getMaxFileSize())
                .minFileSize(task.getMinFileSize())
                .uploadSpeedLimit(task.getUploadSpeedLimit())
                .specificFiles(task.getSpecificFiles())
                .conflictStrategy(task.getConflictStrategy())
                .build();
        template = templateRepository.save(template);
        log.info("从任务 {} 创建模板: {}", taskId, template.getTemplateName());
        return toDTO(template);
    }

    @Transactional
    public SyncTask createTaskFromTemplate(Long templateId, Map<String, String> variables) {
        SyncTemplate template = templateRepository.findById(templateId)
                .orElseThrow(() -> new BusinessException("模板不存在: " + templateId));

        String taskName = applyVariables(template.getTemplateName() + " (实例)", variables);

        SyncTask task = SyncTask.builder()
                .taskName(taskName)
                .localPath(applyVariables(template.getLocalPath(), variables))
                .cloudPath(applyVariables(template.getCloudPath(), variables))
                .cloudAccountId(template.getCloudAccountId())
                .cloudAccountType(template.getCloudAccountType())
                .syncDirection(template.getSyncDirection())
                .syncFrequency(template.getSyncFrequency())
                .cronExpression(template.getCronExpression())
                .deleteSyncEnabled(template.isDeleteSyncEnabled())
                .keepCloudOnLocalDelete(template.isKeepCloudOnLocalDelete())
                .enabled(false)
                .fileTypeFilter(template.getFileTypeFilter())
                .customExtensions(template.getCustomExtensions())
                .excludeFileTypeFilter(template.getExcludeFileTypeFilter())
                .excludeCustomExtensions(template.getExcludeCustomExtensions())
                .includePatterns(template.getIncludePatterns())
                .excludePatterns(template.getExcludePatterns())
                .downloadThreads(template.getDownloadThreads())
                .downloadMode(template.getDownloadMode())
                .realTimeSync(template.getRealTimeSync())
                .hashCompareEnabled(template.getHashCompareEnabled())
                .maxFileSize(template.getMaxFileSize())
                .minFileSize(template.getMinFileSize())
                .uploadSpeedLimit(template.getUploadSpeedLimit())
                .specificFiles(template.getSpecificFiles())
                .conflictStrategy(template.getConflictStrategy())
                .status(SyncTask.TaskStatus.PENDING)
                .build();
        task = taskRepository.save(task);
        log.info("从模板 {} 创建任务: {}", templateId, task.getTaskName());
        return task;
    }

    @Transactional
    public void deleteTemplate(Long id) {
        if (!templateRepository.existsById(id)) {
            throw new BusinessException("模板不存在: " + id);
        }
        templateRepository.deleteById(id);
        log.info("删除同步模板: {}", id);
    }

    private SyncTemplateDTO toDTO(SyncTemplate t) {
        return SyncTemplateDTO.builder()
                .id(t.getId())
                .templateName(t.getTemplateName())
                .description(t.getDescription())
                .localPath(t.getLocalPath())
                .cloudPath(t.getCloudPath())
                .cloudAccountId(t.getCloudAccountId())
                .cloudAccountType(t.getCloudAccountType())
                .syncDirection(t.getSyncDirection())
                .syncFrequency(t.getSyncFrequency())
                .cronExpression(t.getCronExpression())
                .deleteSyncEnabled(t.isDeleteSyncEnabled())
                .keepCloudOnLocalDelete(t.isKeepCloudOnLocalDelete())
                .fileTypeFilter(toList(t.getFileTypeFilter()))
                .customExtensions(toList(t.getCustomExtensions()))
                .excludeFileTypeFilter(toList(t.getExcludeFileTypeFilter()))
                .excludeCustomExtensions(toList(t.getExcludeCustomExtensions()))
                .includePatterns(toList(t.getIncludePatterns()))
                .excludePatterns(toList(t.getExcludePatterns()))
                .downloadThreads(t.getDownloadThreads())
                .downloadMode(t.getDownloadMode())
                .realTimeSync(t.getRealTimeSync())
                .hashCompareEnabled(t.getHashCompareEnabled())
                .maxFileSize(t.getMaxFileSize())
                .minFileSize(t.getMinFileSize())
                .uploadSpeedLimit(t.getUploadSpeedLimit())
                .specificFiles(toList(t.getSpecificFiles()))
                .conflictStrategy(t.getConflictStrategy())
                .createdAt(t.getCreatedAt())
                .build();
    }

    private SyncTemplate fromDTO(SyncTemplateDTO dto) {
        return SyncTemplate.builder()
                .id(dto.getId())
                .templateName(dto.getTemplateName())
                .description(dto.getDescription())
                .localPath(dto.getLocalPath())
                .cloudPath(dto.getCloudPath())
                .cloudAccountId(dto.getCloudAccountId())
                .cloudAccountType(dto.getCloudAccountType())
                .syncDirection(dto.getSyncDirection())
                .syncFrequency(dto.getSyncFrequency())
                .cronExpression(dto.getCronExpression())
                .deleteSyncEnabled(dto.isDeleteSyncEnabled())
                .keepCloudOnLocalDelete(dto.isKeepCloudOnLocalDelete())
                .fileTypeFilter(joinList(dto.getFileTypeFilter()))
                .customExtensions(joinList(dto.getCustomExtensions()))
                .excludeFileTypeFilter(joinList(dto.getExcludeFileTypeFilter()))
                .excludeCustomExtensions(joinList(dto.getExcludeCustomExtensions()))
                .includePatterns(joinList(dto.getIncludePatterns()))
                .excludePatterns(joinList(dto.getExcludePatterns()))
                .downloadThreads(dto.getDownloadThreads())
                .downloadMode(dto.getDownloadMode())
                .realTimeSync(dto.getRealTimeSync())
                .hashCompareEnabled(dto.getHashCompareEnabled() != null ? dto.getHashCompareEnabled() : false)
                .maxFileSize(dto.getMaxFileSize())
                .minFileSize(dto.getMinFileSize())
                .uploadSpeedLimit(dto.getUploadSpeedLimit())
                .specificFiles(joinList(dto.getSpecificFiles()))
                .conflictStrategy(dto.getConflictStrategy())
                .build();
    }

    private List<String> toList(String str) {
        if (str == null || str.isBlank()) return List.of();
        return Arrays.asList(str.split(","));
    }

    private String joinList(List<String> list) {
        if (list == null || list.isEmpty()) return null;
        return String.join(",", list);
    }

    private String applyVariables(String template, Map<String, String> variables) {
        if (template == null || variables == null || variables.isEmpty()) return template;
        String result = template;
        for (Map.Entry<String, String> entry : variables.entrySet()) {
            result = result.replace("${" + entry.getKey() + "}", entry.getValue());
            result = result.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        return result;
    }
}
