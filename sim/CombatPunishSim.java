import cc.gediaoac.data.CombatPunishState;
import cc.gediaoac.data.TargetIframeGate;
import cc.gediaoac.util.Geometry;

/**
 * Offline simulation of the combat punishment rules. No server, no Bukkit: this only drives
 * CombatPunishState the same way CombatCheck/CombatPunishService do and checks the numbers.
 *
 * Run: javac -encoding UTF-8 -d /tmp/gdsim sim/CombatPunishSim.java \
 *        src/main/java/cc/gediaoac/data/CombatPunishState.java \
 *        src/main/java/cc/gediaoac/data/TargetIframeGate.java \
 *        src/main/java/cc/gediaoac/util/Geometry.java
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
        restoreKeepsStrikes();
        halveMath();
        reachGateScoped();
        mobBoxMath();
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

    // Reach punishment opens the attack-interval window and must not halve damage.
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

    // Relog must not clear the 2/3 or 4/5 progress either: the service now saves strikes.
    private static void restoreKeepsStrikes() {
        CombatPunishState s = newState();
        s.restore(1, 2); // second punishment needs 3 strikes
        check("restore-progress: level 1 kept", s.level() == 1);
        check("restore-progress: 2 saved strikes kept", s.strikes() == 2);
        check("restore-progress: one more strike punishes", s.strike(CombatPunishState.Kind.CPS, 2_000_000L) == CombatPunishState.Outcome.PUNISH);
        check("restore-progress: level becomes 2", s.level() == 2);
        check("restore-progress: strikes reset after punish", s.strikes() == 0);

        CombatPunishState f = newState();
        f.restore(0, 4); // first punishment needs 5 strikes
        check("restore-progress: 4/5 kept on first cycle", f.strikes() == 4);
        check("restore-progress: 5th strike punishes", f.strike(CombatPunishState.Kind.CPS, 2_000_000L) == CombatPunishState.Outcome.PUNISH);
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

    // The 20-tick gate belongs to the offender and is keyed by victim: only his own hit is
    // swallowed, other players keep hitting the same victim, and blocked swings must not re-arm.
    private static void reachGateScoped() {
        TargetIframeGate a = new TargetIframeGate();
        TargetIframeGate other = new TargetIframeGate();
        long t = 50_000_000L;
        a.arm(7, t, 1000L);
        check("gate: same attacker same victim blocked at +1ms", a.blocked(7, t + 1L));
        check("gate: same attacker same victim blocked at +999ms", a.blocked(7, t + 999L));
        check("gate: freed at exactly +1000ms", !a.blocked(7, t + 1000L));
        check("gate: other victim not blocked", !a.blocked(8, t + 1L));
        check("gate: another player's gate is independent", !other.blocked(7, t + 1L));

        // Blocked swings are swallowed without re-arming, so the offender lands 1 hit per second.
        long landed = 0L;
        TargetIframeGate g = new TargetIframeGate();
        long last = t;
        for (long ms = t; ms <= t + 3000L; ms += 100L) {
            if (!g.blocked(7, ms)) {
                landed++;
                last = ms;
                g.arm(7, ms, 1000L);
            }
        }
        check("gate: 31 swings in 3s land 4 times (100ms cadence)", landed == 4L);
        check("gate: last landed hit is 3000ms", last == t + 3000L);
        check("gate: expired entries pruned when map grows", pruneCheck());

        // Sanity: without any gate every swing lands, which is what other players still get.
        TargetIframeGate idle = new TargetIframeGate();
        long free = 0L;
        for (long ms = t; ms <= t + 3000L; ms += 100L) if (!idle.blocked(7, ms)) free++;
        check("gate: ungated attacker still lands 31/31", free == 31L);
    }

    private static boolean pruneCheck() {
        TargetIframeGate g = new TargetIframeGate();
        long t = 60_000_000L;
        for (int i = 0; i < 20; i++) g.arm(i, t, 1000L);
        boolean allBlocked = true;
        for (int i = 0; i < 20; i++) if (!g.blocked(i, t + 500L)) allBlocked = false;
        g.arm(100, t + 5000L, 1000L);
        return allBlocked && g.size() <= 1;
    }

    // Reach on mobs: same 3.10 limit plus 0.10 tolerance, measured against the expanded box and
    // against the previous tick position (client aims at the older box).
    private static void mobBoxMath() {
        check("box: straight-line distance", Math.abs(Geometry.pointToBox(0, 0, 0, 4, -1, -1, 5, 1, 1) - 4.0D) < 1e-9);
        check("box: inside is 0", Geometry.pointToBox(0, 0, 0, -1, -1, -1, 1, 1, 1) == 0.0D);
        check("box: player at 3.0 measures 2.6", Math.abs(Geometry.eyeToPlayerBox(0, 1.62, 0, 3.0, 0, 0) - 2.6D) < 1e-9);
        check("box: player at 3.5 measures 3.1 (not flagged)", !(Geometry.eyeToPlayerBox(0, 1.62, 0, 3.5, 0, 0) > 3.10 + 0.01));

        // Chicken-sized box 0.4 wide / 0.7 tall, centred 3.3 blocks away, expanded by 0.1.
        double minX = 3.0D, maxX = 3.6D, minY = -0.1D, maxY = 0.8D, minZ = -0.3D, maxZ = 0.3D;
        double now = Geometry.pointToBox(0, 1.62, 0, minX, minY, minZ, maxX, maxY, maxZ);
        check("mob: 3.3 centre measures ~3.11", Math.abs(now - 3.11D) < 0.02D);
        check("mob: inside the 0.10 tolerance", !(now > 3.10D + 0.10D));

        // Mob walking away 0.3/tick: the previous box is closer, so the smaller value wins.
        double older = Geometry.pointToBox(0, 1.62, 0, minX - 0.3D, minY, minZ, maxX - 0.3D, maxY, maxZ);
        check("mob: one-tick history lowers the distance", older < now && Math.abs(Math.min(now, older) - older) < 1e-9);
        check("mob: history keeps a 3.6 hit inside tolerance", !(Math.min(now, older) > 3.20D));

        // A real 4-block reach hit is still flagged after both allowances.
        double cheat = Geometry.pointToBox(0, 1.62, 0, 3.7D, minY, minZ, 4.3D, maxY, maxZ);
        check("mob: 4.0 centre measures ~3.79 and is flagged", cheat > 3.20D && Math.abs(cheat - 3.79D) < 0.02D);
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
