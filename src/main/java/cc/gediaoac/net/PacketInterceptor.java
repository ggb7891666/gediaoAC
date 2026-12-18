package cc.gediaoac.net;

import cc.gediaoac.GediaoACPlugin;
import cc.gediaoac.data.PlayerData;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.util.ReferenceCountUtil;
import net.minecraft.server.v1_8_R3.Packet;
import net.minecraft.server.v1_8_R3.PacketPlayInAbilities;
import net.minecraft.server.v1_8_R3.PacketPlayInBlockPlace;
import net.minecraft.server.v1_8_R3.PacketPlayInFlying;
import net.minecraft.server.v1_8_R3.PacketPlayInHeldItemSlot;
import net.minecraft.server.v1_8_R3.PacketPlayInSteerVehicle;
import net.minecraft.server.v1_8_R3.PacketPlayInUseEntity;
import net.minecraft.server.v1_8_R3.PacketPlayOutEntityVelocity;
import net.minecraft.server.v1_8_R3.PacketPlayOutPosition;
import net.minecraft.server.v1_8_R3.PacketPlayOutRespawn;

/**
 * Pipeline handler installed between the 1.8.8 decoder and "packet_handler".
 * Inbound: validate/cancel. Outbound: see S12 velocity, S08 position, S07 respawn before
 * they are encoded to the client.
 */
public final class PacketInterceptor extends ChannelDuplexHandler {

    private final GediaoACPlugin plugin;
    private final PlayerData data;
    private long lastErrorLog;

    public PacketInterceptor(GediaoACPlugin plugin, PlayerData data) {
        this.plugin = plugin;
        this.data = data;
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
        // Exempt players are trusted: every packet — including illegal/malformed ones
        // (BadPackets) — passes straight through untouched and takes effect, never cancelled.
        if (data.exempt) {
            super.channelRead(ctx, msg);
            return;
        }
        if (!(msg instanceof Packet)) {
            super.channelRead(ctx, msg);
            return;
        }
        boolean drop;
        try {
            drop = inbound((Packet<?>) msg);
        } catch (Throwable t) {
            long now = System.currentTimeMillis();
            if (now - lastErrorLog > 5000L) {
                lastErrorLog = now;
                plugin.getLogger().warning("packet handler error for " + data.name + ": " + t);
            }
            drop = false;
        }
        if (drop) {
            ReferenceCountUtil.release(msg);
            return;
        }
        super.channelRead(ctx, msg);
    }

    private boolean inbound(Packet<?> packet) {
        if (packet instanceof PacketPlayInFlying) {
            return plugin.checks().onFlying(data, (PacketPlayInFlying) packet);
        }
        if (packet instanceof PacketPlayInUseEntity) {
            return plugin.checks().onUseEntity(data, (PacketPlayInUseEntity) packet);
        }
        if (packet instanceof PacketPlayInBlockPlace) {
            return plugin.checks().onBlockPlace(data, (PacketPlayInBlockPlace) packet);
        }
        if (packet instanceof PacketPlayInAbilities) {
            return plugin.checks().onAbilities(data, (PacketPlayInAbilities) packet);
        }
        if (packet instanceof PacketPlayInHeldItemSlot) {
            return plugin.checks().onHeldSlot(data, (PacketPlayInHeldItemSlot) packet);
        }
        if (packet instanceof PacketPlayInSteerVehicle) {
            return plugin.checks().onSteerVehicle(data, (PacketPlayInSteerVehicle) packet);
        }
        return false;
    }

    @Override
    public void write(ChannelHandlerContext ctx, Object msg, io.netty.channel.ChannelPromise promise) throws Exception {
        // Trusted player: no outbound tracking/rewriting either, server packets go out as-is.
        if (data.exempt) {
            super.write(ctx, msg, promise);
            return;
        }
        try {
            if (msg instanceof PacketPlayOutEntityVelocity) {
                plugin.checks().onServerVelocity(data, (PacketPlayOutEntityVelocity) msg);
            } else if (msg instanceof PacketPlayOutPosition) {
                plugin.checks().onServerPosition(data, (PacketPlayOutPosition) msg);
            } else if (msg instanceof PacketPlayOutRespawn) {
                plugin.checks().onServerRespawn(data);
            }
        } catch (Throwable t) {
            long now = System.currentTimeMillis();
            if (now - lastErrorLog > 5000L) {
                lastErrorLog = now;
                plugin.getLogger().warning("outbound handler error for " + data.name + ": " + t);
            }
        }
        super.write(ctx, msg, promise);
    }
}
