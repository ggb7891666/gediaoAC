package cc.gediaoac.data;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Per-attacker, per-target damage gate used by the Reach punishment.
 *
 * <p>The gate belongs to the <b>offender</b> and is keyed by the victim's entity id, so an
 * extended 20-tick i-frame only swallows the offender's own hit on that one target. Nobody
 * else's damage is touched: other players can still hit the same victim at full rate.</p>
 *
 * <p>No Bukkit types are used here, so {@code sim/CombatPunishSim.java} can drive it offline.</p>
 */
public final class TargetIframeGate {

    private final Map<Integer, Long> untilByTarget = new HashMap<Integer, Long>();

    /** Opens (or refreshes) the gate for one victim after a hit actually landed. */
    public synchronized void arm(int targetId, long nowMs, long durationMs) {
        prune(nowMs);
        untilByTarget.put(targetId, nowMs + Math.max(0L, durationMs));
    }

    /** True while the attacker's own hit on this victim must be dropped. */
    public synchronized boolean blocked(int targetId, long nowMs) {
        Long until = untilByTarget.get(targetId);
        if (until == null) return false;
        if (nowMs >= until) {
            untilByTarget.remove(targetId);
            return false;
        }
        return true;
    }

    public synchronized void clear() {
        untilByTarget.clear();
    }

    public synchronized int size() {
        return untilByTarget.size();
    }

    private void prune(long nowMs) {
        if (untilByTarget.size() < 16) return;
        Iterator<Map.Entry<Integer, Long>> it = untilByTarget.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue() <= nowMs) it.remove();
        }
    }
}