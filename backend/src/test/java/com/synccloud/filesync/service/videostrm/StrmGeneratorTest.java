package com.synccloud.filesync.service.videostrm;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.config.VideoStrmProperties;
import com.synccloud.filesync.entity.VideoStrmMapping;
import com.synccloud.filesync.entity.VideoStrmTask;
import com.synccloud.filesync.model.videostrm.RunSummary;
import com.synccloud.filesync.model.videostrm.ScannedVideo;
import com.synccloud.filesync.repository.VideoStrmMappingRepository;
import com.synccloud.filesync.repository.VideoStrmTaskRepository;
import com.synccloud.filesync.service.Cloud115AccountIssueService;
import com.synccloud.filesync.service.MediaLibraryRefreshService;
import com.synccloud.filesync.service.VideoStrmProgressService;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StrmGeneratorTest {
    @Mock
    private Cloud115ApiClient apiClient;
    @Mock
    private VideoStrmTaskRepository taskRepository;
    @Mock
    private VideoStrmMappingRepository mappingRepository;
    @Mock
    private ObjectProvider<MediaLibraryRefreshService> mediaLibraryRefreshServiceProvider;
    @Mock
    private VideoStrmProgressService progressService;
    @Mock
    private Cloud115AccountIssueService cloud115AccountIssueService;
    @Mock
    private StrmScanner strmScanner;
    @Mock
    private StrmProbeService strmProbeService;
    @Mock
    private StrmHistoryService historyService;

    private StrmGenerator strmGenerator;

    @BeforeEach
    void setUp() {
        strmGenerator = new StrmGenerator(
                apiClient,
                taskRepository,
                mappingRepository,
                new VideoStrmProperties(),
                mediaLibraryRefreshServiceProvider,
                progressService,
                cloud115AccountIssueService,
                strmScanner,
                strmProbeService,
                historyService);
    }

    @Test
    void runTaskShouldPrefixHttpWhenRedirectBaseUrlHasNoScheme(@org.junit.jupiter.api.io.TempDir Path tempDir) throws Exception {
        Long taskId = 1L;

        VideoStrmTask task = VideoStrmTask.builder()
                .id(taskId)
                .taskName("movie")
                .rootPath("/videos")
                .outputBasePath(tempDir.toString())
                .recursive(false)
                .concurrency(1)
                .generateMode("FULL")
                .refreshMode("FAILED_ONLY")
                .redirectEnabled(true)
                .redirectBaseUrl("localhost")
                .deleteStrmWhenCloudMissing(false)
                .build();

        ScannedVideo scannedVideo = new ScannedVideo();
        scannedVideo.fileId = "file-1";
        scannedVideo.fileName = "Movie.mp4";
        scannedVideo.pickCode = "pick-1";
        scannedVideo.sha1 = "sha1";
        scannedVideo.cid = "cid";
        scannedVideo.relativePath = "";

        when(taskRepository.findById(taskId)).thenReturn(Optional.of(task));
        when(mappingRepository.findByTaskId(taskId)).thenReturn(List.of());
        when(mappingRepository.save(any(VideoStrmMapping.class))).thenAnswer(invocation -> {
            VideoStrmMapping mapping = invocation.getArgument(0);
            if (mapping.getId() == null) {
                mapping.setId(6372L);
            }
            return mapping;
        });
        when(strmScanner.resolveRootCid(task)).thenReturn("0");
        when(strmScanner.scanDirectory(eq(taskId), eq("0"), eq(""), eq(false), eq(true), eq(true), isNull()))
                .thenReturn(List.of(scannedVideo));

        RunSummary summary = strmGenerator.runTask(taskId, "manual");

        Path strmPath = tempDir.resolve("Movie.strm");
        Assertions.assertEquals(1, summary.generatedCount);
        Assertions.assertEquals("http://localhost/api/strm/redirect/6372\n",
                Files.readString(strmPath, StandardCharsets.UTF_8));
    }

    @Test
    void runTaskShouldNotRefreshExpiredRedirectUrlWhenRefreshModeFailedOnly(@org.junit.jupiter.api.io.TempDir Path tempDir) throws Exception {
        Long taskId = 1L;
        Path strmPath = tempDir.resolve("Movie.strm");
        String originalContent = "http://localhost/api/strm/redirect/10\n";
        Files.writeString(strmPath, originalContent, StandardCharsets.UTF_8);

        VideoStrmTask task = VideoStrmTask.builder()
                .id(taskId)
                .taskName("movie")
                .rootPath("/videos")
                .outputBasePath(tempDir.toString())
                .recursive(false)
                .concurrency(1)
                .generateMode("FULL")
                .refreshMode("FAILED_ONLY")
                .redirectEnabled(true)
                .redirectBaseUrl("http://localhost")
                .urlExpiryHours(1)
                .deleteStrmWhenCloudMissing(false)
                .build();

        VideoStrmMapping mapping = VideoStrmMapping.builder()
                .id(10L)
                .taskId(taskId)
                .fileId("file-1")
                .pickCode("pick-1")
                .sha1("sha1")
                .videoName("Movie.mp4")
                .videoCid("cid")
                .videoRelativePath("")
                .strmPath(strmPath.toString())
                .lastPlayUrlHash("old-hash")
                .lastGeneratedAt(LocalDateTime.now().minusHours(3))
                .status(VideoStrmMapping.Status.ACTIVE)
                .build();

        ScannedVideo scannedVideo = new ScannedVideo();
        scannedVideo.fileId = "file-1";
        scannedVideo.fileName = "Movie.mp4";
        scannedVideo.pickCode = "pick-1";
        scannedVideo.sha1 = "sha1";
        scannedVideo.cid = "cid";
        scannedVideo.relativePath = "";

        when(taskRepository.findById(taskId)).thenReturn(Optional.of(task));
        when(mappingRepository.findByTaskId(taskId)).thenReturn(List.of(mapping));
        when(strmScanner.resolveRootCid(task)).thenReturn("0");
        when(strmScanner.scanDirectory(eq(taskId), eq("0"), eq(""), eq(false), eq(true), eq(true), isNull()))
                .thenReturn(List.of(scannedVideo));

        RunSummary summary = strmGenerator.runTask(taskId, "scheduler");

        Assertions.assertEquals(0, summary.generatedCount);
        Assertions.assertEquals(0, summary.refreshedCount);
        Assertions.assertEquals(0, summary.failedCount);
        Assertions.assertEquals(1, summary.skippedCount);
        Assertions.assertEquals(originalContent, Files.readString(strmPath, StandardCharsets.UTF_8));
        verify(strmProbeService, never()).fetchPlayUrl(anyString(), any());
        verify(mappingRepository, never()).save(any());
    }
}
