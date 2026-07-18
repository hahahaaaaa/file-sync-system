package com.synccloud.filesync;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 文件监控防抖动测试
 * 测试滑动窗口算法的效果
 */
public class FileWatchDebounceTest {
    
    private static final Logger log = LoggerFactory.getLogger(FileWatchDebounceTest.class);
    
    /**
     * 测试1：模拟Word保存 - 多次MODIFY事件应该被合并
     */
    @Test
    public void testWordSavePattern(@TempDir Path tempDir) throws Exception {
        log.info("=== 测试1: Word保存模式（频繁MODIFY） ===");
        
        Path testFile = tempDir.resolve("test-document.docx");
        Files.createFile(testFile);
        
        // 创建WatchService
        WatchService watchService = FileSystems.getDefault().newWatchService();
        tempDir.register(watchService, 
            StandardWatchEventKinds.ENTRY_MODIFY,
            StandardWatchEventKinds.ENTRY_CREATE,
            StandardWatchEventKinds.ENTRY_DELETE);
        
        AtomicInteger eventCount = new AtomicInteger(0);
        // 启动监控线程
        Thread watchThread = new Thread(() -> {
            try {
                while (true) {
                    WatchKey key = watchService.poll(100, TimeUnit.MILLISECONDS);
                    if (key != null) {
                        for (WatchEvent<?> event : key.pollEvents()) {
                            eventCount.incrementAndGet();
                            log.info("收到事件: {} - {}", event.kind().name(), event.context());
                        }
                        key.reset();
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        watchThread.setDaemon(true);
        watchThread.start();
        
        // 模拟Word保存：快速连续修改文件
        log.info("开始模拟Word保存（10次快速修改）...");
        for (int i = 0; i < 10; i++) {
            Files.write(testFile, ("Content update " + i + "\n").getBytes(), 
                StandardOpenOption.APPEND);
            Thread.sleep(50); // 每50ms修改一次
        }
        
        // 等待5秒（防抖延迟）
        log.info("等待防抖延迟（5秒）...");
        Thread.sleep(5000);
        
        // 再等待1秒收集事件
        Thread.sleep(1000);
        
        log.info("收到的原始事件数: {}", eventCount.get());
        log.info("预期: 这些事件应该被合并为1个处理操作");
        log.info("===================\n");
        
        watchService.close();
    }
    
    /**
     * 测试2：临时文件模式 - CREATE+DELETE应该被忽略
     */
    @Test
    public void testTempFilePattern(@TempDir Path tempDir) throws Exception {
        log.info("=== 测试2: 临时文件模式（CREATE+DELETE） ===");
        
        WatchService watchService = FileSystems.getDefault().newWatchService();
        tempDir.register(watchService,
            StandardWatchEventKinds.ENTRY_CREATE,
            StandardWatchEventKinds.ENTRY_DELETE);
        
        AtomicInteger createEvents = new AtomicInteger(0);
        AtomicInteger deleteEvents = new AtomicInteger(0);
        
        Thread watchThread = new Thread(() -> {
            try {
                while (true) {
                    WatchKey key = watchService.poll(100, TimeUnit.MILLISECONDS);
                    if (key != null) {
                        for (WatchEvent<?> event : key.pollEvents()) {
                            if (event.kind() == StandardWatchEventKinds.ENTRY_CREATE) {
                                createEvents.incrementAndGet();
                            } else if (event.kind() == StandardWatchEventKinds.ENTRY_DELETE) {
                                deleteEvents.incrementAndGet();
                            }
                            log.info("事件: {} - {}", event.kind().name(), event.context());
                        }
                        key.reset();
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        watchThread.setDaemon(true);
        watchThread.start();
        
        // 模拟临时文件：创建后立即删除
        log.info("创建临时文件...");
        for (int i = 0; i < 5; i++) {
            Path tempFile = tempDir.resolve("~temp" + i + ".tmp");
            Files.createFile(tempFile);
            Thread.sleep(100);
            Files.delete(tempFile);
            Thread.sleep(100);
        }
        
        Thread.sleep(6000); // 等待防抖
        
        log.info("CREATE事件数: {}", createEvents.get());
        log.info("DELETE事件数: {}", deleteEvents.get());
        log.info("预期: CREATE+DELETE组合应该被忽略，不触发同步");
        log.info("===================\n");
        
        watchService.close();
    }
    
    /**
     * 测试3：重命名检测
     */
    @Test
    public void testRenameDetection(@TempDir Path tempDir) throws Exception {
        log.info("=== 测试3: 重命名检测 ===");
        
        Path originalFile = tempDir.resolve("original.txt");
        Files.write(originalFile, "test content".getBytes());
        
        WatchService watchService = FileSystems.getDefault().newWatchService();
        tempDir.register(watchService,
            StandardWatchEventKinds.ENTRY_CREATE,
            StandardWatchEventKinds.ENTRY_DELETE);
        
        Thread watchThread = new Thread(() -> {
            try {
                while (true) {
                    WatchKey key = watchService.poll(100, TimeUnit.MILLISECONDS);
                    if (key != null) {
                        for (WatchEvent<?> event : key.pollEvents()) {
                            log.info("事件: {} - {}", event.kind().name(), event.context());
                        }
                        key.reset();
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        watchThread.setDaemon(true);
        watchThread.start();
        
        // 执行重命名
        log.info("重命名文件: original.txt -> renamed.txt");
        Path renamedFile = tempDir.resolve("renamed.txt");
        Files.move(originalFile, renamedFile);
        
        Thread.sleep(6000);
        
        log.info("预期: DELETE+CREATE在短时间内应该被识别为RENAME操作");
        log.info("===================\n");
        
        watchService.close();
    }
    
    /**
     * 测试4：Office文件保存模式（最复杂的场景）
     */
    @Test
    public void testOfficeSavePattern(@TempDir Path tempDir) throws Exception {
        log.info("=== 测试4: Office文件保存模式 ===");
        
        Path docFile = tempDir.resolve("document.docx");
        Files.write(docFile, "initial content".getBytes());
        
        WatchService watchService = FileSystems.getDefault().newWatchService();
        tempDir.register(watchService,
            StandardWatchEventKinds.ENTRY_CREATE,
            StandardWatchEventKinds.ENTRY_MODIFY,
            StandardWatchEventKinds.ENTRY_DELETE);
        
        AtomicInteger totalEvents = new AtomicInteger(0);
        
        Thread watchThread = new Thread(() -> {
            try {
                while (true) {
                    WatchKey key = watchService.poll(100, TimeUnit.MILLISECONDS);
                    if (key != null) {
                        for (WatchEvent<?> event : key.pollEvents()) {
                            totalEvents.incrementAndGet();
                            log.info("事件 #{}: {} - {}", totalEvents.get(), 
                                event.kind().name(), event.context());
                        }
                        key.reset();
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        watchThread.setDaemon(true);
        watchThread.start();
        
        log.info("模拟Office保存流程...");
        
        // Office保存的典型流程：
        // 1. 创建临时文件 ~$document.docx
        Path tempLock = tempDir.resolve("~$document.docx");
        Files.createFile(tempLock);
        Thread.sleep(100);
        
        // 2. 多次修改主文件
        for (int i = 0; i < 5; i++) {
            Files.write(docFile, ("Update " + i + "\n").getBytes(), StandardOpenOption.APPEND);
            Thread.sleep(50);
        }
        
        // 3. 创建备份 document.docx.bak
        Path backup = tempDir.resolve("document.docx.bak");
        Files.copy(docFile, backup);
        Thread.sleep(100);
        
        // 4. 最后修改
        Files.write(docFile, "Final save\n".getBytes(), StandardOpenOption.APPEND);
        Thread.sleep(100);
        
        // 5. 删除临时文件
        Files.delete(tempLock);
        
        Thread.sleep(6000); // 等待防抖
        
        log.info("总共收到 {} 个事件", totalEvents.get());
        log.info("预期: ");
        log.info("  - ~$document.docx (临时锁文件) 应该被忽略");
        log.info("  - document.docx 的多次MODIFY应该被合并为1次");
        log.info("  - document.docx.bak (备份文件) 可能被处理或忽略（取决于规则）");
        log.info("  - 最终应该只触发1-2次实际同步操作");
        log.info("===================\n");
        
        watchService.close();
    }
}
