package com.synccloud.filesync.util.io;

import java.io.IOException;
import java.io.InputStream;
import java.util.function.Consumer;

/**
 * 进度跟踪输入流（不限速，仅跟踪进度）
 */
public final class ProgressTrackingInputStream extends InputStream {
    private final InputStream delegate;
    private final Consumer<Long> progressCallback;
    private long bytesRead = 0;
    private long lastProgressTime = System.currentTimeMillis();

    public ProgressTrackingInputStream(InputStream delegate, Consumer<Long> progressCallback) {
        this.delegate = delegate;
        this.progressCallback = progressCallback;
    }

    @Override
    public int read() throws IOException {
        int b = delegate.read();
        if (b != -1) {
            bytesRead++;
            updateProgress();
        }
        return b;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        int n = delegate.read(b, off, len);
        if (n > 0) {
            bytesRead += n;
            updateProgress();
        }
        return n;
    }

    private void updateProgress() {
        if (progressCallback != null) {
            long now = System.currentTimeMillis();
            // 每100ms更新一次进度，避免回调过于频繁
            if (now - lastProgressTime >= 100) {
                progressCallback.accept(bytesRead);
                lastProgressTime = now;
            }
        }
    }

    @Override
    public void close() throws IOException {
        delegate.close();
    }
}
