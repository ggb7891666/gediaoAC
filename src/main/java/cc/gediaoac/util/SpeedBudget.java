package cc.gediaoac.util;

/**
 * Speed budget math, kept out of the check so it can be simulated offline.
 *
 * <p>The budget scales with the time a packet covers, and the per-packet budget is spent from a
 * credit that refills at a fixed rate per second. Both halves matter: a per-tick constant that is
 * not scaled (0.03 per packet) made every packet worth a full tick, so 25 ms or 10 ms packets
 * could move several times faster than 50 ms ones; keeping a credit means a lag burst is paid for
 * by the time it covers instead of being charged as cheating.</p>
 */
public final class SpeedBudget {

    /** Extra allowance per tick for jump/step edges. Scaled by time, never per packet. */
    public static final double SLACK_PER_TICK = 0.03D;

    /** Shortest span credited to one packet. A 1 ms packet earns 1 ms, not 2.5 ms. */
    public static final double MIN_DT_TICKS = 0.002D;

    /**
     * Longest span a packet is credited for. A client that froze for 600 ms delivers that much
     * real distance in one burst, so the refill has to cover the whole stall, not a single tick.
     */
    public static final double MAX_DT_TICKS = 12.0D;

    /** Spend limit covers at most three ticks of time plus one, so a long gap cannot be a blink. */
    public static final double MAX_SPEND_TICKS = 3.0D;

    /** Credit ceiling in ticks: absorbs a ~600 ms lag burst, too small to fund sustained speed. */
    public static final double CREDIT_TICKS = 12.0D;

    /** Ticks of budget one packet may spend on top of the time it covers. */
    public static final double SPEND_TICKS = 1.0D;

    private SpeedBudget() {
    }

    /** Ticks covered by a movement packet, as a fraction. */
    public static double dtTicks(long dtMs) {
        return Math.max(MIN_DT_TICKS, Math.min(MAX_DT_TICKS, dtMs / 50.0D));
    }

    /** Credit a single packet adds: per-tick budget times the time it covers. */
    public static double refill(double base, long dtMs) {
        return (base + SLACK_PER_TICK) * dtTicks(dtMs);
    }

    /** Per-packet allowance at this cadence; identical to {@link #refill} and kept for callers. */
    public static double allowed(double base, long dtMs) {
        return refill(base, dtMs);
    }

    /**
     * Instantaneous spend limit for one packet: the budget for the time it covers plus one tick,
     * never a fixed per-packet amount. A per-packet cap let two packets 100 ms apart move 4.68
     * blocks while both the speed and the 3.0 teleport check passed, which is a blink.
     */
    public static double spendCap(double base, long dtMs) {
        return base * (Math.min(dtTicks(dtMs), MAX_SPEND_TICKS) + SPEND_TICKS);
    }

    /** Ceiling of stored credit, so a burst cannot bank more than a short lag spike. */
    public static double creditCap(double base) {
        return (base + SLACK_PER_TICK) * CREDIT_TICKS;
    }

    /**
     * Blocks per second a client could sustain by sending packets this often. It is constant:
     * sending faster no longer buys distance, which is the whole point of the credit model.
     */
    public static double throughput(double base, long dtMs) {
        return refill(base, dtMs) * (1000.0D / (double) Math.max(1L, dtMs));
    }
}
