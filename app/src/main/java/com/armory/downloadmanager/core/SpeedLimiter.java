package com.armory.downloadmanager.core;

/** Shared bandwidth limit across all connections. 0 means unlimited. */
public final class SpeedLimiter {
    private volatile long bytesPerSecond;
    private long nextFree;

    public void setLimit(long limit) {
        bytesPerSecond = Math.max(0, limit);
    }

    public void acquire(int bytes, RunControl control) {
        long rate = bytesPerSecond;
        if (rate <= 0) return;
        long waitNanos;
        synchronized (this) {
            long now = System.nanoTime();
            if (nextFree == 0 || nextFree < now) nextFree = now;
            waitNanos = nextFree - now;
            nextFree += bytes * 1_000_000_000L / rate;
        }
        if (waitNanos > 1_000_000L) control.sleep(waitNanos / 1_000_000L);
    }
}
