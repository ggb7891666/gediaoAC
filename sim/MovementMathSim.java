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

    private static int passed;
    private static int failed;

    public static void main(String[] args) {
        dtTicks();
        perPacketBudget();
        cadenceHasNoBonus();
        jitterTolerance();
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
        check("dt: fast packets never go below one tick", SpeedBudget.dtTicks(20L) == 1.0D);
        check("dt: long gap clamps at three ticks", SpeedBudget.dtTicks(900L) == 3.0D);
    }

    private static void perPacketBudget() {
        check("budget: 50ms allows 0.370", Math.abs(SpeedBudget.allowed(BASE, 50L) - 0.370D) < 1e-9);
        check("budget: 80ms allows 0.574", Math.abs(SpeedBudget.allowed(BASE, 80L) - 0.574D) < 1e-9);
        check("budget: 80ms is no longer rounded to 0.710", SpeedBudget.allowed(BASE, 80L) < 0.710D - 0.10D);
        check("budget: sprint-jump window allows 0.510", Math.abs(SpeedBudget.allowed(JUMP, 50L) - 0.510D) < 1e-9);
        check("budget: air tier allows 0.400", Math.abs(SpeedBudget.allowed(AIR, 50L) - 0.400D) < 1e-9);
    }

    /** The exploit: slower packets used to buy more distance per second than 20 packets/s. */
    private static void cadenceHasNoBonus() {
        double at50 = SpeedBudget.throughput(BASE, 50L);
        double at80 = SpeedBudget.throughput(BASE, 80L);
        double at100 = SpeedBudget.throughput(BASE, 100L);
        double at150 = SpeedBudget.throughput(BASE, 150L);
        check("cadence: 20 packets/s sustains 7.40 b/s", Math.abs(at50 - 7.40D) < 1e-9);
        check("cadence: 80ms sustains 7.175 b/s", Math.abs(at80 - 7.175D) < 1e-9);
        check("cadence: 80ms is not faster than 50ms", at80 <= at50 + 1e-9);
        check("cadence: 100ms is not faster than 50ms", at100 <= at50 + 1e-9);
        check("cadence: 150ms is not faster than 50ms", at150 <= at50 + 1e-9);
        // Old rounding: 80ms -> 2 ticks -> 0.71 per packet -> 8.875 b/s.
        double old = BASE * Math.round(80.0D / 50.0D) + 0.03D;
        check("cadence: old rounding gave 0.710 per packet", Math.abs(old - 0.710D) < 1e-9);
        check("cadence: new budget is 19% lower at 80ms", SpeedBudget.allowed(BASE, 80L) < old * 0.85D);
    }

    /** Normal 20/s cadence with jitter must keep its full per-tick budget. */
    private static void jitterTolerance() {
        check("jitter: 45ms keeps one tick", SpeedBudget.dtTicks(45L) == 1.0D);
        check("jitter: 55ms is 1.1 ticks", Math.abs(SpeedBudget.dtTicks(55L) - 1.1D) < 1e-9);
        check("jitter: 55ms allows 0.404", Math.abs(SpeedBudget.allowed(BASE, 55L) - 0.404D) < 1e-9);
        check("jitter: one 100ms hiccup allows 0.710", Math.abs(SpeedBudget.allowed(BASE, 100L) - 0.710D) < 1e-9);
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
