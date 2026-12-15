package cc.gediaoac.check;

import cc.gediaoac.GediaoACPlugin;
import cc.gediaoac.Settings;
import cc.gediaoac.data.PlayerData;
import cc.gediaoac.util.Geometry;
import cc.gediaoac.util.Reflect;
import net.minecraft.server.v1_8_R3.BlockPosition;
import net.minecraft.server.v1_8_R3.PacketPlayInAbilities;
import net.minecraft.server.v1_8_R3.PacketPlayInBlockPlace;
import net.minecraft.server.v1_8_R3.PacketPlayInHeldItemSlot;
import net.minecraft.server.v1_8_R3.PacketPlayInSteerVehicle;
import net.minecraft.server.v1_8_R3.PacketPlayInUseEntity;

/**
 * Non-movement malformed packets. Deliberately narrow: only values that a vanilla 1.8.8
 * client can never produce are rejected.
 */
public final class MiscPacketCheck {

    /** Eye-to-box limit for right-clicking an entity. */
    private static final double INTERACT_RANGE = 4.0D;

    private final GediaoACPlugin plugin;
    private final Settings st;

    public MiscPacketCheck(GediaoACPlugin plugin, Settings st) {
        this.plugin = plugin;
        this.st = st;
    }

    public boolean onUseEntity(PlayerData d, PacketPlayInUseEntity p) {
        if (!st.badPacketsEnabled || d.exempt) return false;
        int id = Reflect.useEntityId(p);
        if (id == Integer.MIN_VALUE || id == d.entityId) {
            plugin.alerts().flag(d, "BadPackets", id == d.entityId ? "attacked self" : "invalid entity id");
            return true;
        }
        // ATTACK is measured by reach; right-clicks were unchecked. Measure them against the
        // per-tick entity snapshot: resolving the id in World.entityList here would be a Netty
        // thread read of live Bukkit state.
        if (p.a() == PacketPlayInUseEntity.EnumEntityUseAction.ATTACK) return false;
        return interactTooFar(d, id);
    }

    /** @return true when the client right-clicked an entity it cannot reach. */
    private boolean interactTooFar(PlayerData d, int entityId) {
        double[] pos = plugin.entitySnapshot().get(entityId);
        if (pos == null) return false;
        double eye = d.y + (d.sneaking ? Geometry.EYE_HEIGHT_SNEAK : Geometry.EYE_HEIGHT);
        double pad = Geometry.PICK_EXPAND;
        double dist = Geometry.pointToBox(d.x, eye, d.z,
                pos[0] - pos[3] - pad, pos[1] - pad, pos[2] - pos[3] - pad,
                pos[0] + pos[3] + pad, pos[1] + pos[4] + pad, pos[2] + pos[3] + pad);
        if (dist > INTERACT_RANGE) {
            plugin.alerts().flag(d, "BadPackets", String.format("interact d=%.2f", dist));
            return true;
        }
        return false;
    }

    public boolean onBlockPlace(PlayerData d, PacketPlayInBlockPlace p) {
        if (!st.badPacketsEnabled || d.exempt) return false;
        BlockPosition pos = Reflect.blockPlacePosition(p);
        int face = Reflect.blockPlaceFace(p);
        if (pos == null) {
            plugin.alerts().flag(d, "BadPackets", "place with null position");
            return true;
        }
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();

        // 1.8 sends one item-use packet with position (-1,-1,-1) and face 255.
        if (face == 255 && x == -1 && y == -1 && z == -1) return false;

        if (face < 0 || face > 5) {
            plugin.alerts().flag(d, "BadPackets", "place face=" + face);
            return true;
        }
        if (y < 0 || y > 255 || Math.abs(x) > 30_000_000 || Math.abs(z) > 30_000_000) {
            plugin.alerts().flag(d, "BadPackets", "place pos=" + x + "," + y + "," + z);
            return true;
        }
        return false;
    }

    public boolean onAbilities(PlayerData d, PacketPlayInAbilities p) {
        if (!st.badPacketsEnabled || d.exempt) return false;
        if (p.isFlying() && !d.allowFlight) {
            plugin.alerts().flag(d, "BadPackets", "flying without allow-flight");
            return true;
        }
        return false;
    }

    public boolean onHeldSlot(PlayerData d, PacketPlayInHeldItemSlot p) {
        if (!st.badPacketsEnabled || d.exempt) return false;
        if (p.a() < 0 || p.a() > 8) {
            plugin.alerts().flag(d, "BadPackets", "slot=" + p.a());
            return true;
        }
        return false;
    }

    public boolean onSteerVehicle(PlayerData d, PacketPlayInSteerVehicle p) {
        if (!st.badPacketsEnabled || d.exempt) return false;
        float forward = p.a();
        float strafe = p.b();
        if (!Geometry.finite(forward, strafe) || Math.abs(forward) > 1.0F || Math.abs(strafe) > 1.0F) {
            plugin.alerts().flag(d, "BadPackets", "vehicle input=" + forward + "/" + strafe);
            return true;
        }
        return false;
    }
}
