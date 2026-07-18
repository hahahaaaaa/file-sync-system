package com.synccloud.filesync.service;

import org.springframework.stereotype.Service;

import java.util.concurrent.ConcurrentHashMap;

@Service
public class VideoStrmProbeStateService {
    private final ConcurrentHashMap<Long, Boolean> running = new ConcurrentHashMap<>();

    public boolean tryStart(Long taskId) {
        return running.putIfAbsent(taskId, Boolean.TRUE) == null;
    }

    public void finish(Long taskId) {
        if (taskId == null) return;
        running.remove(taskId);
    }
}

