package cc.gediaoac.check;

import cc.gediaoac.GediaoACPlugin;
import cc.gediaoac.Settings;
import cc.gediaoac.data.PlayerData;
import cc.gediaoac.util.Reflect;
import net.minecraft.server.v1_8_R3.PacketPlayInAbilities;
import net.minecraft.server.v1_8_R3.PacketPlayInBlockPlace;
import net.minecraft.server.v1_8_R3.PacketPlayInFlying;
import net.minecraft.server.v1_8_R3.PacketPlayInHeldItemSlot;
import net.minecraft.server.v1_8_R3.PacketPlayInSteerVehicle;
import net.minecraft.server.v1_8_R3.PacketPlayInUseEntity;
import net.minecraft.server.v1_8_R3.PacketPlayOutEntityVelocity;
import net.minecraft.server.v1_8_R3.PacketPlayOutPosition;

public final class CheckManager {

    private final GediaoACPlugin plugin;
    private final Settings st;
    private final MovementCheck movement;
    private final VelocityCheck velocity;
    private final CombatCheck combat;
    private final MiscPacketCheck misc;

    public CheckManager(GediaoACPlugin plugin, Settings st) {
        this.plugin = plugin;
        this.st = st;
        this.movement = new MovementCheck(plugin, st);
        this.velocity = new VelocityCheck(plugin, st);
        this.combat = new CombatCheck(plugin, st);
        this.misc = new MiscPacketCheck(plugin, st);
    }

    public boolean onFlying(PlayerData d, PacketPlayInFlying p) {
        if (d.exempt) return false;
        try {
            return movement.handle(d, p);
        } catch (Throwable t) {
            plugin.getLogger().warning("movement check error: " + t);
            return false;
        }
    }

    public boolean onUseEntity(PlayerData d, PacketPlayInUseEntity p) {
        if (d.exempt) return false;
        if (misc.onUseEntity(d, p)) return true;
        if (p.a() == PacketPlayInUseEntity.EnumEntityUseAction.ATTACK) {
            int target = Reflect.useEntityId(p);
            return combat.handleAttack(d, target);
        }
        return false;
    }

    public boolean onBlockPlace(PlayerData d, PacketPlayInBlockPlace p) {
        if (d.exempt) return false;
        return misc.onBlockPlace(d, p);
    }

    public boolean onAbilities(PlayerData d, PacketPlayInAbilities p) {
        if (d.exempt) return false;
        return misc.onAbilities(d, p);
    }

    public boolean onHeldSlot(PlayerData d, PacketPlayInHeldItemSlot p) {
        if (d.exempt) return false;
        return misc.onHeldSlot(d, p);
    }

    public boolean onSteerVehicle(PlayerData d, PacketPlayInSteerVehicle p) {
        if (d.exempt) return false;
        return misc.onSteerVehicle(d, p);
    }

    public void onServerVelocity(PlayerData d, PacketPlayOutEntityVelocity p) {
        if (d.exempt) return;
        velocity.begin(d, p);
    }

    public void onServerPosition(PlayerData d, PacketPlayOutPosition p) {
        if (d.exempt) return;
        double[] pos = Reflect.position(p);
        if (pos == null) return;
        long now = System.nanoTime();
        if (Reflect.hasRelativePosition(p)) {
            pos[0] += d.x;
            pos[1] += d.y;
            pos[2] += d.z;
        }
        if (d.teleportUntil == 0L) {
            d.tpFromX = d.x;
            d.tpFromY = d.y;
            d.tpFromZ = d.z;
        }
        d.tpX = pos[0];
        d.tpY = pos[1];
        d.tpZ = pos[2];
        d.x = pos[0];
        d.y = pos[1];
        d.z = pos[2];
        d.safeX = pos[0];
        d.safeY = pos[1];
        d.safeZ = pos[2];
        d.lastMoveNanos = now;
        d.teleportUntil = now + (200L + Math.min(Math.max(0, d.ping), 300L)) * 1_000_000L;
        d.teleportWindowFlagged = false;
        d.clearMovementState();
    }

    public void onServerRespawn(PlayerData d) {
        if (d.exempt) return;
        d.clearMovementState();
        d.teleportUntil = 0L;
        d.lastMoveNanos = System.nanoTime();
    }

    public void tick(PlayerData d) {
        movement.tick(d);
        velocity.tick(d);
    }
}
