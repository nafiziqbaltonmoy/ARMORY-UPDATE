package com.armory.downloadmanager.core;

/** Flags used to stop a running task without interrupting threads. */
public final class RunControl {
    /** Pause or cancel: leave the task unfinished. */
    public volatile boolean stop;
    /** Streams only: stop recording and keep the result. */
    public volatile boolean finish;

    public boolean halted() {
        return stop || finish;
    }

    /** Sleeps in small slices so a stop request is noticed quickly. */
    public void sleep(long millis) {
        long until = System.nanoTime() + millis * 1_000_000L;
        while (!halted()) {
            long left = (until - System.nanoTime()) / 1_000_000L;
            if (left <= 0) return;
            try {
                Thread.sleep(Math.min(left, 100));
            } catch (InterruptedException e) {
                stop = true;
                return;
            }
        }
    }
}
