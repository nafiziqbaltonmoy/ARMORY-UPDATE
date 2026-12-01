package com.armory.downloadmanager.core;

/** One byte range of a file. Guarded by the owning Task's monitor. */
public final class Segment {
    public final long start;
    public long end;          // inclusive
    public long done;
    public boolean taken;     // runtime only: a worker owns it

    public Segment(long start, long end, long done) {
        this.start = start;
        this.end = end;
        this.done = done;
    }

    public long length() {
        return end - start + 1;
    }

    public boolean complete() {
        return done >= length();
    }
}
