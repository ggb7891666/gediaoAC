package cc.gediaoac.util;

/**
 * Speed budget math, kept out of the check so it can be simulated offline.
 *
 * <p>The budget must scale with the time the packet covers. Rounding 80 ms up to two whole
 * ticks gave every such packet a full extra tick, which made a 12.5 packets/s client faster
 * than a 20 packets/s one; fractional ticks remove that incentive without tightening the
 * legitimate 20 packets/s case.
 */
public final class SpeedBudget {

    private SpeedBudget() {
    }

    /** Ticks covered by a movement packet, clamped to [1, 3] like a normal 50 ms tick. */
    public static double dtTicks(long dtMs) {
        return Math.max(1.0D, Math.min(3.0D, dtMs / 50.0D));
    }

    /** Per-packet horizontal allowance for a per-tick base speed. */
    public static double allowed(double base, long dtMs) {
        return base * dtTicks(dtMs) + 0.03D;
    }

    /** Effective blocks per second a client could sustain by sending packets this often. */
    public static double throughput(double base, long dtMs) {
        return allowed(base, dtMs) * (1000.0D / (double) Math.max(1L, dtMs));
    }
}
