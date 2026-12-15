package cc.gediaoac.check;

import cc.gediaoac.GediaoACPlugin;
import cc.gediaoac.Settings;
import cc.gediaoac.data.PlayerData;
import cc.gediaoac.util.Geometry;
import net.minecraft.server.v1_8_R3.AxisAlignedBB;
import net.minecraft.server.v1_8_R3.Entity;
import org.bukkit.craftbukkit.v1_8_R3.entity.CraftEntity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;

/**
 * Reach on non-player targets: mobs, animals, armor stands, anything living.
 *
 * <p>The packet-level check ({@link CombatCheck}) only resolves player targets, so melee hits on
 * every other living entity are measured here from the damage event, which always runs on the
 * main thread with an up-to-date bounding box. Same {@code checks.reach.max} limit, plus a small
 * tolerance and a one-tick box history because the mob position the client aimed at lags the
 * server by roughly one tick.</p>
 */
public final class MobReachListener implements Listener {

    /** Head room on top of maxReach for target jitter between the client and server tick. */
    private static final double MOB_TOLERANCE = 0.10D;

    private final GediaoACPlugin plugin;

    public MobReachListener(GediaoACPlugin plugin) {
        this.plugin = plugin;
    }

    // Not ignoreCancelled: any plugin that cancels damage (region protection, god mode,
    // another AC) used to hide every hit from this check.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onDamage(EntityDamageByEntityEvent e) {
        Settings st = plugin.settings();
        if (!st.reachEnabled) return;
        // Player targets keep the lag-compensated packet check; never measure them twice.
        if (e.getEntity() instanceof Player) return;
        if (!(e.getEntity() instanceof LivingEntity)) return;
        if (((LivingEntity) e.getEntity()).isDead()) return;
        if (!(e.getDamager() instanceof Player)) return;

        Player attacker = (Player) e.getDamager();
        PlayerData d = plugin.data(attacker);
        // No inVehicle: sitting in a boat used to exempt every hit on a mob, so a player
        // could keep a 10 block reach on animals for as long as he stayed in the boat.
        if (d == null || d.exempt || d.dead || d.allowFlight) return;

        double eye = d.y + (d.sneaking ? Geometry.EYE_HEIGHT_SNEAK : Geometry.EYE_HEIGHT);
        double min = eyeToEntityBox(d.x, eye, d.z, e.getEntity());
        if (min == Double.MAX_VALUE) return;

        if (min > st.maxReach + MOB_TOLERANCE) {
            plugin.alerts().flag(d, "Reach", String.format("%.3f > %.2f entity", min, st.maxReach));
            // A hit another plugin already cancelled (region protection, spawn, another AC) is
            // still measured for the alert, but must not build a combat punishment.
            if (!e.isCancelled()) plugin.combatPunish().onFlag(d, "Reach");
            if (st.reachBlock) e.setCancelled(true);
        }
    }

    /** Smallest eye-to-box distance over the current and the previous tick position. */
    private static double eyeToEntityBox(double ex, double ey, double ez, org.bukkit.entity.Entity entity) {
        Entity nms;
        try {
            nms = ((CraftEntity) entity).getHandle();
        } catch (Throwable t) {
            return Double.MAX_VALUE;
        }
        AxisAlignedBB box = nms.getBoundingBox();
        double best = expanded(box, 0D, 0D, 0D, ex, ey, ez);
        best = Math.min(best, expanded(box, -nms.motX, -nms.motY, -nms.motZ, ex, ey, ez));
        return best;
    }

    private static double expanded(AxisAlignedBB b, double dx, double dy, double dz,
                                   double ex, double ey, double ez) {
        double p = Geometry.PICK_EXPAND;
        return Geometry.pointToBox(ex, ey, ez,
                b.a + dx - p, b.b + dy - p, b.c + dz - p,
                b.d + dx + p, b.e + dy + p, b.f + dz + p);
    }
}
