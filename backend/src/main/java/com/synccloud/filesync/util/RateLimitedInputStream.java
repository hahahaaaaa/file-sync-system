package com.synccloud.filesync.util;

import java.io.IOException;
import java.io.InputStream;
import java.util.function.Consumer;

public final class RateLimitedInputStream extends InputStream {
    private final InputStream delegate;
    private final long bytesPerSecond;
    private final Consumer<Long> progressCallback;
    private long bytesRead = 0;
    private final long startTime = System.currentTimeMillis();
    private long lastProgressTime = startTime;

    public RateLimitedInputStream(InputStream delegate, long bytesPerSecond, Consumer<Long> progressCallback) {
        if (delegate == null) throw new IllegalArgumentException("delegate不能为空");
        if (bytesPerSecond <= 0) throw new IllegalArgumentException("bytesPerSecond必须大于0");
        this.delegate = delegate;
        this.bytesPerSecond = bytesPerSecond;
        this.progressCallback = progressCallback;
    }

    @Override
    public int read() throws IOException {
        int b = delegate.read();
        if (b != -1) {
            bytesRead++;
            throttle();
            updateProgress();
        }
        return b;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        int n = delegate.read(b, off, len);
        if (n > 0) {
            bytesRead += n;
            throttle();
            updateProgress();
        }
        return n;
    }

    private void throttle() {
        long elapsed = System.currentTimeMillis() - startTime;
        long expectedTime = (bytesRead * 1000) / bytesPerSecond;
        long sleepTime = expectedTime - elapsed;
        if (sleepTime > 0) {
            try {
                Thread.sleep(sleepTime);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void updateProgress() {
        if (progressCallback == null) return;
        long now = System.currentTimeMillis();
        if (now - lastProgressTime >= 100) {
            progressCallback.accept(bytesRead);
            lastProgressTime = now;
        }
    }

    @Override
    public void close() throws IOException {
        delegate.close();
    }
}

