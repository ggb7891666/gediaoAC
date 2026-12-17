package cc.gediaoac.check;

import cc.gediaoac.GediaoACPlugin;
import cc.gediaoac.Settings;
import cc.gediaoac.data.PlayerData;
import cc.gediaoac.util.Geometry;
import cc.gediaoac.util.Reflect;
import net.minecraft.server.v1_8_R3.PacketPlayOutEntityVelocity;

/**
 * Anti-knockback without transactions: compare the server velocity packet with the movement
 * the player actually reports in the following window. Ping only extends the window, it never
 * disables the check, so cancelling/backlogging C0F packets does nothing here.
 */
public final class VelocityCheck {

    private static final int WALL_POS_X = 1;
    private static final int WALL_NEG_X = 2;
    private static final int WALL_POS_Z = 4;
    private static final int WALL_NEG_Z = 8;

    private final GediaoACPlugin plugin;
    private final Settings st;

    public VelocityCheck(GediaoACPlugin plugin, Settings st) {
        this.plugin = plugin;
        this.st = st;
    }

    /** Called from the outbound pipeline: this is exactly what the client is told to do. */
    public void begin(PlayerData d, PacketPlayOutEntityVelocity packet) {
        if (!st.velocityEnabled || d.exempt) return;
        int entityId = Reflect.velocityEntityId(packet);
        if (entityId != d.entityId) return;
        double[] v = Reflect.velocity(packet);
        if (v == null) return;

        double h = Geometry.horizontal(v[0], v[2]);
        if (h < st.velocityMinKnockback && v[1] < 0.12D) return;
        if (d.inLiquid || d.onLadder || d.inVehicle || d.allowFlight) return;
        // Hover (卡空/悬空静止) is exempt from Fly, so it is exempt from the knockback check too:
        // a client frozen in mid-air produces no displacement to compare against the S12 impulse.
        if (d.hovering) return;

        boolean wall = false;
        if (Math.abs(v[0]) >= Math.abs(v[2])) {
            int bit = v[0] > 0 ? WALL_POS_X : WALL_NEG_X;
            wall = (d.wallMask & bit) != 0;
        } else if (Math.abs(v[2]) > 0.0001D) {
            int bit = v[2] > 0 ? WALL_POS_Z : WALL_NEG_Z;
            wall = (d.wallMask & bit) != 0;
        }
        boolean ceiling = d.headBlocked && v[1] > 0.15D;

        long ping = Math.max(0L, Math.min(d.ping, st.velocityMaxPingCompensationMs));
        long windowNanos = (st.velocityWindowMs + ping) * 1_000_000L;
        d.velocity.begin(v[0], v[1], v[2], System.nanoTime(), windowNanos,
                d.lastDeltaH, wall || ceiling);
    }

    /** Main-thread tick: evaluate windows that produced no further movement packets. */
    public void tick(PlayerData d) {
        if (!st.velocityEnabled || d.exempt) {
            d.velocity.reset();
            return;
        }
        if (!d.velocity.pending) return;
        long now = System.nanoTime();
        if (!d.velocity.expired(now)) return;

        if (d.inLiquid || d.onLadder || d.inVehicle || d.allowFlight) {
            d.velocity.reset();
            return;
        }
        // Still hovering in mid-air when the window closes: same 卡空 exemption as Fly.
        if (d.hovering) {
            d.velocity.reset();
            return;
        }

        double h = Geometry.horizontal(d.velocity.vx, d.velocity.vz);
        // A wall/ceiling only eats part of the knockback, so it lowers the ratio instead of
        // skipping the whole window (back-to-wall knockback used to be a free pass). 0.60 was
        // too cheap: standing still against a wall only had to show 45% of the knockback.
        double ratio = d.velocity.wallContact ? st.velocityMinRatio * 0.80D : st.velocityMinRatio;
        if (h >= st.velocityMinKnockback) {
            // Vanilla halves the pre-knockback motion before adding the impulse, so counting
            // the full previous speed over-required on sprinting victims and let still ones by.
            double required = d.velocity.preSpeed * 0.50D + h * ratio;
            if (d.velocity.maxHorizontal < required) {
                plugin.alerts().flag(d, "Velocity", String.format("h=%.3f/%.3f", d.velocity.maxHorizontal, required));
            }
        }
        if (d.velocity.vy >= 0.18D && d.velocity.maxRise < 0.06D) {
            plugin.alerts().flag(d, "Velocity", String.format("vertical vy=%.2f rise=%.2f", d.velocity.vy, d.velocity.maxRise));
        }
        d.velocity.reset();
    }
}
