package cc.gediaoac.data;

/**
 * Small ring of server-side positions, used only by the reach check. The newest entry is
 * the tick that just ran, so lag compensation can look at the last N ticks.
 */
public final class PositionHistory {

    private final double[] xs;
    private final double[] ys;
    private final double[] zs;
    private final long[] times;
    private int cursor;
    private int size;

    public PositionHistory(int capacity) {
        this.xs = new double[capacity];
        this.ys = new double[capacity];
        this.zs = new double[capacity];
        this.times = new long[capacity];
    }

    public synchronized void record(double x, double y, double z, long nanos) {
        xs[cursor] = x;
        ys[cursor] = y;
        zs[cursor] = z;
        times[cursor] = nanos;
        cursor = (cursor + 1) % xs.length;
        if (size < xs.length) size++;
    }

    public synchronized long newestTime() {
        if (size == 0) return 0L;
        int idx = (cursor - 1 + xs.length) % xs.length;
        return times[idx];
    }

    /**
     * Copies up to {@code count} newest entries into the provided arrays.
     * Index 0 is the newest.
     */
    public synchronized int copyNewest(int count, double[] outX, double[] outY, double[] outZ) {
        int n = Math.min(count, size);
        for (int i = 0; i < n; i++) {
            int idx = (cursor - 1 - i + xs.length * 2) % xs.length;
            outX[i] = xs[idx];
            outY[i] = ys[idx];
            outZ[i] = zs[idx];
        }
        return n;
    }

    public synchronized int size() {
        return size;
    }
}
