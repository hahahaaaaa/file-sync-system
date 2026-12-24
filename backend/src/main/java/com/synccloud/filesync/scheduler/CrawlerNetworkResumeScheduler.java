package com.synccloud.filesync.scheduler;

import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.repository.CrawlerTaskRepository;
import com.synccloud.filesync.service.CrawlerTaskService;
import com.synccloud.filesync.service.NetworkStatusService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 断网暂停任务的自动恢复。
 *
 * <p>worker 检测到外网不可用（后端 NetworkStatusService 判定离线，或请求直接报
 * 拨号/超时/域名解析失败）时会以 {@code NETWORK_OFFLINE} 暂停任务，而不是把条目记失败
 * 后继续下一本（2026-11-29 反馈）。网络恢复后由本调度按 30 秒轮询把任务重新入队，
 * worker 从 checkpoint 的当前位置继续。</p>
 *
 * <p>只恢复 pauseReason 精确等于 NETWORK_OFFLINE 的任务：人工暂停、验证暂停、
 * 额度暂停都不动。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CrawlerNetworkResumeScheduler {

    private final CrawlerTaskRepository taskRepository;
    private final CrawlerTaskService taskService;
    private final NetworkStatusService networkStatusService;

    @Scheduled(fixedDelay = 30000L, initialDelay = 30000L)
    public void resumeNetworkPausedTasks() {
        // 用缓存结果（NetworkStatusService 每 5 秒探测一次），不在这里重复发探测请求
        if (!networkStatusService.isOnline(false)) {
            return;
        }
        List<CrawlerTask> tasks = taskRepository.findByStatusAndPauseReason(
                CrawlerTask.Status.PAUSED, CrawlerTaskService.PAUSE_REASON_NETWORK_OFFLINE);
        if (tasks.isEmpty()) {
            return;
        }
        for (CrawlerTask task : tasks) {
            try {
                taskService.resume(task.getId());
                log.info("网络已恢复，已恢复断网暂停的采集任务 taskId={}", task.getId());
            } catch (Exception e) {
                log.warn("恢复断网暂停任务失败 taskId={}: {}", task.getId(), e.getMessage());
            }
        }
    }
}
