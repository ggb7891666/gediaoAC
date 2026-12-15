package cc.gediaoac.check;

import cc.gediaoac.GediaoACPlugin;
import cc.gediaoac.Settings;
import cc.gediaoac.data.PlayerData;
import cc.gediaoac.util.Geometry;

/**
 * Reach (3.1 max, eye to expanded 1.8 player box) and CPS (15 max) built from C02 attack
 * packets. Only attacks, never arm swings, are counted, so cancelling C0A does not help.
 */
public final class CombatCheck {

    private final GediaoACPlugin plugin;
    private final Settings st;

    public CombatCheck(GediaoACPlugin plugin, Settings st) {
        this.plugin = plugin;
        this.st = st;
    }

    /** @return true when the attack packet must be cancelled. */
    public boolean handleAttack(PlayerData d, int targetEntityId) {
        if (d.exempt || d.dead) return false;
        long now = System.nanoTime();

        boolean cancel = false;

        if (st.cpsEnabled && d.allowFlight) {
            // Creative/staff flight is not judged, but the window must not survive the landing:
            // clicks made in the air used to fire the moment allow-flight dropped.
            d.attackTimes.clear();
        } else if (st.cpsEnabled) {
            d.attackTimes.addLast(now);
            while (true) {
                Long head = d.attackTimes.peekFirst();
                if (head == null || now - head < 1_000_000_000L) break;
                d.attackTimes.pollFirst();
            }
            if (d.attackTimes.size() > st.maxCps) {
                plugin.alerts().flag(d, "CPS", d.attackTimes.size() + " attacks/1s");
                plugin.combatPunish().onFlag(d, "CPS");
                if (st.cpsBlock) cancel = true;
            }
        }

        if (st.reachEnabled && !d.allowFlight) {
            PlayerData target = plugin.dataByEntityId(targetEntityId);
            if (target != null && !target.exempt && !target.dead && target.history.size() > 0) {
                // Lag compensation only for players that actually have lag: on a clean
                // connection the newest position is used, so nobody can aim at where the
                // target stood one tick ago and get a free 0.28 blocks. The threshold is
                // 100 ms, not 60: `ping` comes from the keep-alive the client answers, so a
                // cheater can inflate it at will, and paying 100 ms of input delay is a real
                // cost while 60 ms was not.
                int count = d.ping < 100 ? 1 : Math.max(1, st.reachLagCompTicks + 1);
                double[] xs = new double[count];
                double[] ys = new double[count];
                double[] zs = new double[count];
                int n = target.history.copyNewest(count, xs, ys, zs);

                double eye = d.y + (d.sneaking ? Geometry.EYE_HEIGHT_SNEAK : Geometry.EYE_HEIGHT);
                double min = Double.MAX_VALUE;
                for (int i = 0; i < n; i++) {
                    double dist = Geometry.eyeToPlayerBox(d.x, eye, d.z, xs[i], ys[i], zs[i]);
                    if (dist < min) min = dist;
                }
                if (min > st.maxReach + 0.01D) {
                    plugin.alerts().flag(d, "Reach", String.format("%.3f > %.2f", min, st.maxReach));
                    plugin.combatPunish().onFlag(d, "Reach");
                    if (st.reachBlock) cancel = true;
                }
            }
        }
        return cancel;
    }
}
