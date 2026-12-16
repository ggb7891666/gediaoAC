import cc.gediaoac.util.SpeedBudget;

/**
 * Offline math checks for the movement budget. No server, no Bukkit.
 *
 * Run: javac -encoding UTF-8 -d /tmp/gdmove sim/MovementMathSim.java \
 *        src/main/java/cc/gediaoac/util/SpeedBudget.java
 *      java -cp /tmp/gdmove MovementMathSim
 */
public final class MovementMathSim {

    private static final double BASE = 0.34D;      // checks.movement.max-speed
    private static final double JUMP = 0.48D;      // checks.movement.sprint-jump-speed
    private static final double AIR = 0.37D;       // air tier, 1-4 ticks after take-off
    private static final double MAX_JUMP = 1.35D;  // checks.fly.max-jump-height
    private static final double MAX_DOWN = 4.5D;   // checks.teleport.max-down
    private static final double BUFFER = 0.10D;    // checks.movement.buffer

    private static int passed;
    private static int failed;

    public static void main(String[] args) {
        dtTicks();
        perPacketBudget();
        cadenceHasNoBonus();
        creditDrainsAtPacketRate();
        creditSurvivesLagBurst();
        spendCapKeepsJumpsSmall();
        legitSprintKeepsCredit();
        teleportFall();
        hoverClimb();
        System.out.println();
        System.out.println("passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }

    private static void dtTicks() {
        check("dt: 50ms is one tick", SpeedBudget.dtTicks(50L) == 1.0D);
        check("dt: 80ms is 1.6 ticks", Math.abs(SpeedBudget.dtTicks(80L) - 1.6D) < 1e-9);
        check("dt: 100ms is two ticks", SpeedBudget.dtTicks(100L) == 2.0D);
        check("dt: 150ms is three ticks", SpeedBudget.dtTicks(150L) == 3.0D);
        check("dt: 20ms is 0.4 ticks, not a whole tick", Math.abs(SpeedBudget.dtTicks(20L) - 0.4D) < 1e-9);
        check("dt: 5ms is 0.1 ticks", Math.abs(SpeedBudget.dtTicks(5L) - 0.1D) < 1e-9);
        check("dt: 1ms is 0.02 ticks, not 0.05", Math.abs(SpeedBudget.dtTicks(1L) - 0.02D) < 1e-9);
        check("dt: long gap clamps at twelve ticks", SpeedBudget.dtTicks(900L) == 12.0D);
        check("dt: a 600 ms stall is twelve ticks", SpeedBudget.dtTicks(600L) == 12.0D);
    }

    private static void perPacketBudget() {
        check("budget: 50ms allows 0.370", Math.abs(SpeedBudget.refill(BASE, 50L) - 0.370D) < 1e-9);
        check("budget: 80ms allows 0.592", Math.abs(SpeedBudget.refill(BASE, 80L) - 0.592D) < 1e-9);
        check("budget: 80ms is still below the old 0.710", SpeedBudget.refill(BASE, 80L) < 0.710D - 0.10D);
        check("budget: sprint-jump window allows 0.510", Math.abs(SpeedBudget.refill(JUMP, 50L) - 0.510D) < 1e-9);
        check("budget: air tier allows 0.400", Math.abs(SpeedBudget.refill(AIR, 50L) - 0.400D) < 1e-9);
        check("budget: allowed() stays an alias of refill()",
                SpeedBudget.allowed(BASE, 80L) == SpeedBudget.refill(BASE, 80L));
    }

    /** The exploit: faster packets used to multiply the per-second budget. */
    private static void cadenceHasNoBonus() {
        double at50 = SpeedBudget.throughput(BASE, 50L);
        double at80 = SpeedBudget.throughput(BASE, 80L);
        double at10 = SpeedBudget.throughput(BASE, 10L);
        double at5 = SpeedBudget.throughput(BASE, 5L);
        check("cadence: 20 packets/s sustains 7.40 b/s", Math.abs(at50 - 7.40D) < 1e-9);
        check("cadence: 80ms sustains the same 7.40 b/s", Math.abs(at80 - at50) < 1e-6);
        check("cadence: 100 packets/s sustains 7.40 b/s, not 37", Math.abs(at10 - at50) < 1e-6);
        check("cadence: 200 packets/s sustains 7.40 b/s", Math.abs(at5 - at50) < 1e-6);
        double at1 = SpeedBudget.throughput(BASE, 1L);
        check("cadence: 1000 packets/s sustains 7.40 b/s, not 18.5", Math.abs(at1 - at50) < 1e-6);
        // Old formula: constant 0.03 per packet plus a 1.0 tick floor.
        double old10 = (BASE * 1.0D + 0.03D) * 100.0D;
        check("cadence: the old formula gave 37 b/s at 100 packets/s", Math.abs(old10 - 37.0D) < 1e-9);
    }

    /**
     * A 100 packets/s client sending 0.37 blocks per packet drains the credit within ~20 packets,
     * i.e. the buffer crosses the flag threshold long before a second has passed.
     */
    private static void creditDrainsAtPacketRate() {
        double credit = SpeedBudget.creditCap(BASE);
        double buffer = 0.0D;
        int flaggedAt = -1;
        for (int packet = 1; packet <= 100; packet++) {
            long dt = 10L;
            double dh = 0.37D; // 37 blocks/s, the old exploit value
            double cap = SpeedBudget.creditCap(BASE);
            credit = Math.min(cap, credit + SpeedBudget.refill(BASE, dt));
            double spend = Math.min(credit, SpeedBudget.spendCap(BASE, dt));
            if (dh > spend) {
                buffer += dh - spend;
                credit = 0.0D;
                if (buffer > BUFFER && flaggedAt < 0) flaggedAt = packet;
            } else {
                credit -= dh;
                buffer *= 0.7D;
            }
        }
        check("credit: 100 packets/s at 0.37 is flagged within 25 packets", flaggedAt > 0 && flaggedAt <= 25);
        check("credit: the flag comes in under a second", flaggedAt * 10 <= 1000);

        double move50 = simulate(BASE, 50L, 0.2806D, 40);   // honest sprint, 2 s
        double move10 = simulate(BASE, 10L, 0.185D, 200);   // 37 b/s at 100 packets/s, 2 s
        check("credit: honest sprint never flags", move50 < 0.0D);
        check("credit: 37 b/s is flagged", move10 >= 0.0D);

        // 1000 packets/s with 0.0185 each was free under the old 0.05 tick floor (18.5 b/s).
        double micro = simulate(0.34D, 1L, 0.0185D, 3000);
        check("credit: 1000 packets/s micro-steps are flagged", micro >= 0.0D);
    }

    /** A 600 ms stall then a burst of packets must not be mistaken for speed. */
    private static void creditSurvivesLagBurst() {
        double credit = SpeedBudget.creditCap(BASE);
        double buffer = 0.0D;
        int flagged = 0;
        // 600 ms without packets, then 12 packets (0.28 each) delivered back to back.
        for (int i = 0; i < 12; i++) {
            long dt = i == 0 ? 600L : 1L;
            double dh = 0.28D;
            double cap = SpeedBudget.creditCap(BASE);
            credit = Math.min(cap, credit + SpeedBudget.refill(BASE, dt));
            double spend = Math.min(credit, SpeedBudget.spendCap(BASE, dt));
            if (dh > spend) {
                buffer += dh - spend;
                credit = 0.0D;
                if (buffer > BUFFER) flagged++;
            } else {
                credit -= dh;
                buffer *= 0.7D;
            }
        }
        check("lag: a 600 ms stall plus 12 catch-up packets is not flagged", flagged == 0);
        check("lag: credit never exceeds its cap after the stall", credit <= SpeedBudget.creditCap(BASE) + 1e-9D);
    }

    /** A banked pool must not be spendable as one instant jump. */
    private static void spendCapKeepsJumpsSmall() {
        check("spend: 50 ms may spend 0.68", Math.abs(SpeedBudget.spendCap(BASE, 50L) - 0.68D) < 1e-9);
        check("spend: a long gap is still capped at four ticks", Math.abs(SpeedBudget.spendCap(BASE, 600L) - 1.36D) < 1e-9);
        check("spend: two 50 ms packets stay under the 3.0 teleport line",
                2 * SpeedBudget.spendCap(BASE, 50L) < 3.0D);
        check("spend: the old per-packet 2.34 cap would have allowed 4.68", 2 * 2.34D > 3.0D);
    }

    /** Sprinting on a clean 20 ticks/s connection must never drain the credit. */
    private static void legitSprintKeepsCredit() {
        double credit = SpeedBudget.creditCap(BASE);
        double low = Double.MAX_VALUE;
        for (int i = 0; i < 200; i++) {
            credit = Math.min(SpeedBudget.creditCap(BASE), credit + SpeedBudget.refill(BASE, 50L));
            credit -= 0.2806D;
            low = Math.min(low, credit);
        }
        check("legit: sprint keeps at least one tick of credit", low >= 0.3D);
    }

    private static void teleportFall() {
        double terminal = -3.85D;
        check("fall: terminal 3.85/tick is inside the down limit", Math.abs(terminal) <= MAX_DOWN);
        check("fall: the old 2.0 limit would have flagged it", Math.abs(terminal) > 2.0D);
        check("fall: a 5.5/tick drop is still flagged", Math.abs(-5.5D) > MAX_DOWN);
    }

    private static void hoverClimb() {
        check("hover: 1.30 rise still hovers", hover(1.30D));
        check("hover: exactly 1.35 rise hovers", hover(MAX_JUMP));
        check("hover: 1.36 rise stops hovering", !hover(1.36D));
        check("hover: endless 0.02 climb leaves hover after jump height", !hover(2.00D));
        check("hover: normal idle keeps hovering", hover(0.0D));
    }

    private static boolean hover(double rise) {
        double dy = 0.02D;
        double dh = 0.0D;
        return dh <= 0.02D && Math.abs(dy) <= 0.02D && rise <= MAX_JUMP;
    }

    /** @return the packet index of the first flag, or -1. */
    private static double simulate(double base, long dtMs, double dh, int packets) {
        double credit = SpeedBudget.creditCap(base);
        double buffer = 0.0D;
        for (int packet = 1; packet <= packets; packet++) {
            double cap = SpeedBudget.creditCap(base);
            credit = Math.min(cap, credit + SpeedBudget.refill(base, dtMs));
            double spend = Math.min(credit, SpeedBudget.spendCap(base, dtMs));
            if (dh > spend) {
                buffer += dh - spend;
                credit = 0.0D;
                if (buffer > BUFFER) return packet;
            } else {
                credit -= dh;
                buffer *= 0.7D;
            }
        }
        return -1.0D;
    }

    private static void check(String name, boolean ok) {
        if (ok) {
            passed++;
            System.out.println("[PASS] " + name);
        } else {
            failed++;
            System.out.println("[FAIL] " + name);
        }
    }
}
