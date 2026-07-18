package com.synccloud.filesync.model.videostrm;

public record ProbeOutcome(Long mappingId, String fileName, boolean playable, boolean needsRefresh) {}
