package cc.gediaoac.data;

/**
 * Pure combat-punishment state machine for the CPS and Reach checks.
 *
 * <p>Rules per player:</p>
 * <ul>
 *   <li>Every credited detection is one strike. Each check can only add one strike per
 *       {@code strikeCooldownMs}, so a single burst of packets cannot fill the counter instantly.</li>
 *   <li>The first punishment needs 5 strikes, the second 3, every later one 2.</li>
 *   <li>A punishment opens a 60 s window: a CPS punishment halves the player's outgoing melee
 *       damage, a Reach punishment gives the victim 20 ticks of damage immunity.</li>
 * </ul>
 *
 * <p>No Bukkit types are used here, so {@code sim/CombatPunishSim.java} can drive it offline.</p>
 */
public final class CombatPunishState {

    public enum Kind { CPS, REACH }

    public enum Outcome { NONE, STRIKE, PUNISH }

    private int strikesFirst = 5;
    private int strikesSecond = 3;
    private int strikesOthers = 2;
    private long strikeCooldownMs = 1_000L;
    private long durationMs = 60_000L;

    private int strikes;
    private int level;
    private long halfUntilMs;
    private long iframeUntilMs;
    private long lastStrikeCpsMs;
    private long lastStrikeReachMs;

    /** Applies config values; current progress is kept. */
    public synchronized void configure(int first, int second, int others, long cooldownMs, long durationMs) {
        this.strikesFirst = Math.max(1, first);
        this.strikesSecond = Math.max(1, second);
        this.strikesOthers = Math.max(1, others);
        this.strikeCooldownMs = Math.max(0L, cooldownMs);
        this.durationMs = Math.max(1_000L, durationMs);
    }

    /** Records one detection. Returns whether it was ignored, credited, or completed a punishment. */
    public synchronized Outcome strike(Kind kind, long nowMs) {
        long last = kind == Kind.CPS ? lastStrikeCpsMs : lastStrikeReachMs;
        if (last != 0L && nowMs - last < strikeCooldownMs) return Outcome.NONE;
        if (kind == Kind.CPS) lastStrikeCpsMs = nowMs; else lastStrikeReachMs = nowMs;

        strikes++;
        if (strikes < thresholdLocked()) return Outcome.STRIKE;

        strikes = 0;
        level++;
        if (kind == Kind.CPS) halfUntilMs = nowMs + durationMs;
        else iframeUntilMs = nowMs + durationMs;
        return Outcome.PUNISH;
    }

    /** Strikes required for the next punishment, given how many punishments were already issued. */
    public synchronized int threshold() {
        return thresholdLocked();
    }

    private int thresholdLocked() {
        if (level <= 0) return strikesFirst;
        if (level == 1) return strikesSecond;
        return strikesOthers;
    }

    public synchronized boolean damageHalved(long nowMs) {
        return nowMs < halfUntilMs;
    }

    public synchronized boolean iframesActive(long nowMs) {
        return nowMs < iframeUntilMs;
    }

    public synchronized long halfRemainingMs(long nowMs) {
        return Math.max(0L, halfUntilMs - nowMs);
    }

    public synchronized long iframeRemainingMs(long nowMs) {
        return Math.max(0L, iframeUntilMs - nowMs);
    }

    public synchronized int level() {
        return level;
    }

    public synchronized int strikes() {
        return strikes;
    }

    /** Restores a persisted punishment level; an optional saved strike count keeps mid-cycle progress. */
    public synchronized void restore(int savedLevel, int savedStrikes) {
        this.level = Math.max(0, savedLevel);
        this.strikes = Math.max(0, Math.min(savedStrikes, Math.max(0, thresholdLocked() - 1)));
    }

    /** Keeps an already running punishment alive across a relog. */
    public synchronized void restoreWindows(long savedHalfUntilMs, long savedIframeUntilMs) {
        this.halfUntilMs = Math.max(this.halfUntilMs, savedHalfUntilMs);
        this.iframeUntilMs = Math.max(this.iframeUntilMs, savedIframeUntilMs);
    }

    public synchronized long halfUntilMs() {
        return halfUntilMs;
    }

    public synchronized long iframeUntilMs() {
        return iframeUntilMs;
    }

    public synchronized void reset() {
        strikes = 0;
        level = 0;
        halfUntilMs = 0L;
        iframeUntilMs = 0L;
        lastStrikeCpsMs = 0L;
        lastStrikeReachMs = 0L;
    }

    /** 1.8 runs at 20 TPS; 20 ticks = 1000 ms. */
    public static long ticksToMs(int ticks) {
        return Math.max(1, ticks) * 50L;
    }
}