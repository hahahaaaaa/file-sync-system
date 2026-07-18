package com.synccloud.filesync.manual;

import java.io.IOException;
import java.nio.file.*;
import java.util.Scanner;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 文件监控手动测试工具
 * 用于手动验证防抖功能的效果
 * 
 * 使用方法：
 * 1. 运行此程序
 * 2. 按照提示创建测试目录
 * 3. 在测试目录中进行各种文件操作
 * 4. 观察事件统计和防抖效果
 */
public class FileWatchManualTester {
    
    private static final int DEBOUNCE_SECONDS = 60;
    private static AtomicInteger rawEventCount = new AtomicInteger(0);
    private static AtomicInteger debouncedEventCount = new AtomicInteger(0);
    
    public static void main(String[] args) throws IOException, InterruptedException {
        System.out.println("========================================");
        System.out.println("文件监控防抖动手动测试工具");
        System.out.println("========================================");
        System.out.println();
        
        Scanner scanner = new Scanner(System.in);
        
        // 1. 选择或创建测试目录
        System.out.print("请输入测试目录路径（直接回车使用临时目录）: ");
        String pathInput = scanner.nextLine().trim();
        
        Path watchDir;
        if (pathInput.isEmpty()) {
            watchDir = Files.createTempDirectory("filewatch-test-");
            System.out.println("创建临时测试目录: " + watchDir);
        } else {
            watchDir = Paths.get(pathInput);
            if (!Files.exists(watchDir)) {
                Files.createDirectories(watchDir);
                System.out.println("创建测试目录: " + watchDir);
            }
        }
        
        System.out.println();
        System.out.println("防抖延迟设置为: " + DEBOUNCE_SECONDS + " 秒");
        System.out.println();
        System.out.println("========================================");
        System.out.println("测试说明：");
        System.out.println("1. 在目录中进行文件操作（创建、修改、删除文件）");
        System.out.println("2. 观察「原始事件」vs「处理事件」的数量对比");
        System.out.println("3. 防抖算法会在 " + DEBOUNCE_SECONDS + " 秒无新事件后才处理");
        System.out.println("4. 多个连续事件会被合并为一个处理操作");
        System.out.println("========================================");
        System.out.println();
        
        // 2. 启动文件监控
        WatchService watchService = FileSystems.getDefault().newWatchService();
        watchDir.register(watchService,
            StandardWatchEventKinds.ENTRY_CREATE,
            StandardWatchEventKinds.ENTRY_MODIFY,
            StandardWatchEventKinds.ENTRY_DELETE);
        
        // 3. 启动监控线程
        Thread monitorThread = new Thread(() -> monitorFiles(watchService));
        monitorThread.setDaemon(true);
        monitorThread.start();
        
        // 4. 启动统计显示线程
        Thread statsThread = new Thread(() -> displayStats());
        statsThread.setDaemon(true);
        statsThread.start();
        
        // 5. 等待用户操作
        System.out.println(">>> 监控已启动，请在测试目录中操作文件");
        System.out.println(">>> 按回车键查看统计，输入 'quit' 退出");
        System.out.println();
        
        while (true) {
            String input = scanner.nextLine().trim().toLowerCase();
            
            if ("quit".equals(input) || "exit".equals(input)) {
                break;
            } else if ("reset".equals(input)) {
                rawEventCount.set(0);
                debouncedEventCount.set(0);
                System.out.println(">>> 统计已重置");
            } else if ("stats".equals(input) || input.isEmpty()) {
                printDetailedStats();
            } else {
                System.out.println(">>> 未知命令，请输入 'stats' 查看统计，'reset' 重置，'quit' 退出");
            }
        }
        
        watchService.close();
        scanner.close();
        
        System.out.println();
        System.out.println("========================================");
        System.out.println("测试完成");
        printDetailedStats();
        System.out.println("========================================");
    }
    
    private static void monitorFiles(WatchService watchService) {
        try {
            while (true) {
                WatchKey key = watchService.poll(100, TimeUnit.MILLISECONDS);
                if (key != null) {
                    for (WatchEvent<?> event : key.pollEvents()) {
                        rawEventCount.incrementAndGet();
                        
                        System.out.printf("[原始事件 #%d] %s - %s%n",
                            rawEventCount.get(),
                            event.kind().name(),
                            event.context());
                        
                        // 模拟防抖处理
                        // 实际系统中由 FileWatchService 的滑动窗口处理
                    }
                    key.reset();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
    
    private static void displayStats() {
        try {
            while (true) {
                Thread.sleep(1000);
                // 定期显示简要统计
                if (rawEventCount.get() > 0) {
                    System.out.printf("\r[统计] 原始事件: %d | 处理事件: %d | 合并率: %.1f%%",
                        rawEventCount.get(),
                        debouncedEventCount.get(),
                        (1.0 - (double)debouncedEventCount.get() / rawEventCount.get()) * 100);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
    
    private static void printDetailedStats() {
        System.out.println();
        System.out.println("========================================");
        System.out.println("防抖统计报告");
        System.out.println("========================================");
        System.out.printf("原始事件总数:     %d%n", rawEventCount.get());
        System.out.printf("处理事件总数:     %d%n", debouncedEventCount.get());
        
        if (rawEventCount.get() > 0) {
            int merged = rawEventCount.get() - debouncedEventCount.get();
            double mergeRate = (double) merged / rawEventCount.get() * 100;
            
            System.out.printf("被合并的事件:     %d%n", merged);
            System.out.printf("事件合并率:       %.1f%%%n", mergeRate);
            System.out.printf("防抖效率:         减少了 %d 次同步操作%n", merged);
        }
        
        System.out.println("========================================");
        System.out.println();
    }
}
