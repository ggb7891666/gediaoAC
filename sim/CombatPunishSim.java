import cc.gediaoac.data.CombatPunishState;

/**
 * Offline simulation of the combat punishment rules. No server, no Bukkit: this only drives
 * CombatPunishState the same way CombatCheck/CombatPunishService do and checks the numbers.
 *
 * Run: javac -d /tmp/gdsim sim/CombatPunishSim.java src/main/java/cc/gediaoac/data/CombatPunishState.java
 *      java -cp /tmp/gdsim CombatPunishSim
 */
public final class CombatPunishSim {

    private static int passed;
    private static int failed;

    public static void main(String[] args) {
        escalation();
        cooldown();
        durationWindow();
        reachIframes();
        iframeWindow();
        mixedStrikes();
        restoreKeepsLevel();
        halveMath();
        System.out.println();
        System.out.println("passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }

    // 5 -> 3 -> 2 -> 2 thresholds, CPS punishes with damage halving.
    private static void escalation() {
        CombatPunishState s = newState();
        long t = 1_000_000L;
        for (int i = 0; i < 4; i++) {
            check("5-first: strike " + (i + 1) + " is credited", s.strike(CombatPunishState.Kind.CPS, t) == CombatPunishState.Outcome.STRIKE);
            t += 1000L;
        }
        check("5-first: no punishment before 5 strikes", s.level() == 0 && !s.damageHalved(t));
        check("5-first: 5th strike punishes", s.strike(CombatPunishState.Kind.CPS, t) == CombatPunishState.Outcome.PUNISH);
        check("5-first: level is 1", s.level() == 1);
        check("5-first: damage halved after CPS punish", s.damageHalved(t));
        check("5-first: strikes reset", s.strikes() == 0);

        t += 1000L;
        for (int i = 0; i < 2; i++) {
            check("3-second: strike " + (i + 1) + "/2 credited", s.strike(CombatPunishState.Kind.CPS, t) == CombatPunishState.Outcome.STRIKE);
            t += 1000L;
        }
        check("3-second: 3rd strike punishes", s.strike(CombatPunishState.Kind.CPS, t) == CombatPunishState.Outcome.PUNISH);
        check("3-second: level is 2", s.level() == 2);
        check("3-second: next threshold is 2", s.threshold() == 2);

        t += 1000L;
        check("2-others: 1st strike credited", s.strike(CombatPunishState.Kind.CPS, t) == CombatPunishState.Outcome.STRIKE);
        t += 1000L;
        check("2-others: 2nd strike punishes", s.strike(CombatPunishState.Kind.CPS, t) == CombatPunishState.Outcome.PUNISH);
        check("2-others: level is 3", s.level() == 3);
        check("2-others: threshold stays 2", s.threshold() == 2);
    }

    // A burst of packets inside one second must count as a single strike.
    private static void cooldown() {
        CombatPunishState s = newState();
        long t = 5_000_000L;
        int credited = 0;
        for (int i = 0; i < 10; i++) {
            if (s.strike(CombatPunishState.Kind.CPS, t + i * 50L) == CombatPunishState.Outcome.STRIKE) credited++;
        }
        check("cooldown: 10 attacks in 450ms = 1 strike", credited == 1 && s.strikes() == 1);
        check("cooldown: reach has its own cooldown", s.strike(CombatPunishState.Kind.REACH, t + 500L) == CombatPunishState.Outcome.STRIKE);
        check("cooldown: mixed burst reaches 2 strikes", s.strikes() == 2);
        check("cooldown: CPS blocked again at +990ms", s.strike(CombatPunishState.Kind.CPS, t + 990L) == CombatPunishState.Outcome.NONE);
        check("cooldown: CPS credited again at +1000ms", s.strike(CombatPunishState.Kind.CPS, t + 1000L) == CombatPunishState.Outcome.STRIKE);
    }

    // Punishment lasts exactly 60 s, no longer.
    private static void durationWindow() {
        CombatPunishState s = newState();
        long t = 10_000_000L;
        for (int i = 0; i < 4; i++) s.strike(CombatPunishState.Kind.CPS, t + i * 1000L);
        long punishAt = t + 4000L;
        check("duration: punish fires", s.strike(CombatPunishState.Kind.CPS, punishAt) == CombatPunishState.Outcome.PUNISH);
        check("duration: active at +59.999s", s.damageHalved(punishAt + 59_999L));
        check("duration: expired at +60s", !s.damageHalved(punishAt + 60_000L));
        check("duration: remaining reports 0 after expiry", s.halfRemainingMs(punishAt + 120_000L) == 0L);
    }

    // Reach punishment opens the i-frame window and must not halve damage.
    private static void reachIframes() {
        CombatPunishState s = newState();
        long t = 20_000_000L;
        for (int i = 0; i < 4; i++) s.strike(CombatPunishState.Kind.REACH, t + i * 1000L);
        long punishAt = t + 4000L;
        check("reach: punish fires", s.strike(CombatPunishState.Kind.REACH, punishAt) == CombatPunishState.Outcome.PUNISH);
        check("reach: i-frames active", s.iframesActive(punishAt));
        check("reach: damage halving untouched", !s.damageHalved(punishAt));
        check("reach: i-frames expire after 60s", !s.iframesActive(punishAt + 60_000L));
    }

    // 20 ticks = 1000 ms; the gate must let hits through exactly at the boundary.
    private static void iframeWindow() {
        check("iframes: 20 ticks = 1000 ms", CombatPunishState.ticksToMs(20) == 1000L);
        check("iframes: 0 ticks clamps to 50 ms", CombatPunishState.ticksToMs(0) == 50L);
        long hitAt = 40_000_000L;
        long until = hitAt + CombatPunishState.ticksToMs(20);
        check("iframes: blocked at +19 ticks", hitAt + 950L < until);
        check("iframes: free at +20 ticks", hitAt + 1000L >= until);
    }

    // CPS and Reach detections share one counter.
    private static void mixedStrikes() {
        CombatPunishState s = newState();
        long t = 30_000_000L;
        s.strike(CombatPunishState.Kind.CPS, t);
        s.strike(CombatPunishState.Kind.REACH, t + 1000L);
        s.strike(CombatPunishState.Kind.CPS, t + 2000L);
        s.strike(CombatPunishState.Kind.REACH, t + 3000L);
        check("mixed: 4 strikes no punish", s.level() == 0 && s.strikes() == 4);
        check("mixed: 5th (reach) punishes", s.strike(CombatPunishState.Kind.REACH, t + 4000L) == CombatPunishState.Outcome.PUNISH);
        check("mixed: effect follows trigger (i-frames)", s.iframesActive(t + 4000L) && !s.damageHalved(t + 4000L));
    }

    // Relog cannot reset the escalation level.
    private static void restoreKeepsLevel() {
        CombatPunishState s = newState();
        s.restore(3, 1);
        check("restore: level kept", s.level() == 3);
        check("restore: threshold for level 3 is 2", s.threshold() == 2);
        check("restore: strikes clamped below threshold", s.strikes() <= 1);
        s.restore(0, 99);
        check("restore: level 0 threshold is 5", s.threshold() == 5);
        check("restore: strikes clamped to 4", s.strikes() == 4);
    }

    // Mirrors CombatPunishService.halve(): BASE is reduced so the FINAL damage is exactly x0.5.
    private static void halveMath() {
        double base = 10.0D;       // raw diamond sword hit
        double armor = -6.0D;      // armor/resistance modifiers
        double before = base + armor;   // 4.0 final
        double factor = 0.5D;
        double newBase = Math.max(0.0D, base - before * (1.0D - factor));
        double after = newBase + armor;
        check("halve: 4.0 final becomes 2.0", Math.abs(after - before * factor) < 1e-9);

        double base2 = 8.0D, armor2 = -7.5D;   // 0.5 final, heavy armor
        double before2 = base2 + armor2;
        double newBase2 = Math.max(0.0D, base2 - before2 * (1.0D - factor));
        double after2 = newBase2 + armor2;
        check("halve: 0.5 final becomes 0.25", Math.abs(after2 - before2 * factor) < 1e-9);
    }

    private static CombatPunishState newState() {
        CombatPunishState s = new CombatPunishState();
        s.configure(5, 3, 2, 1000L, 60_000L);
        return s;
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
