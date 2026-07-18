package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.FileVersion;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.FileVersionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 文件版本管理服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileVersionService {

    private final FileVersionRepository versionRepository;

    /**
     * 记录文件新版本
     */
    @Transactional
    public FileVersion recordVersion(String fileId, String fileName, String filePath,
                                     Long fileSize, String sha1, String source) {
        Integer maxVersion = versionRepository.findMaxVersionByFileIdAndSource(fileId, source);
        int nextVersion = (maxVersion != null ? maxVersion : 0) + 1;

        FileVersion version = FileVersion.builder()
                .fileId(fileId)
                .fileName(fileName)
                .filePath(filePath)
                .version(nextVersion)
                .fileSize(fileSize)
                .sha1(sha1)
                .source(source)
                .build();
        version = versionRepository.save(version);
        log.debug("记录文件版本: fileId={}, version={}, source={}", fileId, nextVersion, source);
        return version;
    }

    /**
     * 查询文件版本历史
     */
    public List<FileVersion> getVersions(String fileId, String source) {
        if (source != null && !source.isBlank()) {
            return versionRepository.findByFileIdAndSourceOrderByVersionDesc(fileId, source);
        }
        return versionRepository.findByFileIdOrderByCreatedAtDesc(fileId);
    }

    /**
     * 获取最新版本
     */
    public FileVersion getLatestVersion(String fileId, String source) {
        List<FileVersion> versions = versionRepository.findByFileIdAndSourceOrderByVersionDesc(fileId, source);
        return versions.isEmpty() ? null : versions.get(0);
    }

    /**
     * 获取指定版本
     */
    public FileVersion getVersion(String fileId, String source, Integer version) {
        return versionRepository.findByFileIdAndSourceAndVersion(fileId, source, version)
                .orElseThrow(() -> new BusinessException("版本不存在: fileId=" + fileId + ", version=" + version));
    }

    /**
     * 获取版本统计
     */
    public long getVersionCount(String fileId) {
        return versionRepository.findByFileIdOrderByCreatedAtDesc(fileId).size();
    }

    /**
     * 按ID获取版本
     */
    public java.util.Optional<FileVersion> getVersionById(Long versionId) {
        return versionRepository.findById(versionId);
    }
}
