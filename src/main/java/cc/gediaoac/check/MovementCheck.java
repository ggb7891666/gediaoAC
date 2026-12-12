package cc.gediaoac.check;

import cc.gediaoac.GediaoACPlugin;
import cc.gediaoac.Settings;
import cc.gediaoac.data.PlayerData;
import cc.gediaoac.util.Geometry;
import net.minecraft.server.v1_8_R3.PacketPlayInFlying;

/**
 * Movement family: bad movement values, teleport, speed, fly, step, timer.
 * Forced sprint is never required for the speed budget; hovering without moving is never
 * flagged and never set back.
 */
public final class MovementCheck {

    private final GediaoACPlugin plugin;
    private final Settings st;

    public MovementCheck(GediaoACPlugin plugin, Settings st) {
        this.plugin = plugin;
        this.st = st;
    }

    /** @return true when the packet must not reach PlayerConnection. */
    public boolean handle(PlayerData d, PacketPlayInFlying p) {
        double px = p.a();
        double py = p.b();
        double pz = p.c();
        float yaw = p.d();
        float pitch = p.e();
        boolean ground = p.f();
        boolean hasPos = p.g();
        boolean hasLook = p.h();
        long now = System.nanoTime();
        if (d.dead) return false;

        if (hasLook) {
            if (!Geometry.finite(yaw, pitch)) {
                flag(d, "BadPackets", "non-finite rotation");
                return true;
            }
            if (pitch < -90.0001F || pitch > 90.0001F) {
                flag(d, "BadPackets", "pitch=" + pitch);
                return true;
            }
            if (Math.abs(yaw) > 1000.0F) {
                flag(d, "BadPackets", "yaw=" + yaw);
                return true;
            }
        }

        if (!hasPos) {
            // Idle tick. Only ground state can be refreshed; no position math is run.
            // Never let a spoofed onGround=true reset air time while already airborne.
            observeNoFall(d, ground, d.y, now);
            if (ground) {
                if (d.onGround) {
                    d.airTicks = 0;
                    d.groundTicks++;
                    d.takeoffY = Double.NaN;
                }
                d.onGround = true;
            } else {
                d.onGround = false;
            }
            if (hasLook) {
                d.yaw = yaw;
                d.pitch = pitch;
            }
            return false;
        }

        if (!Geometry.finite(px, py, pz)) {
            flag(d, "BadPackets", "non-finite position");
            return true;
        }
        if (Math.abs(px) > 30_000_000D || Math.abs(pz) > 30_000_000D) {
            flag(d, "BadPackets", "position out of world x/z");
            return true;
        }
        if (py < -100D || py > 320D) {
            flag(d, "BadPackets", "position out of world y=" + py);
            return true;
        }

        // ---- Server teleport window -------------------------------------------------
        if (d.teleportUntil > 0L && now < d.teleportUntil) {
            double toTp = Geometry.horizontal(px - d.tpX, pz - d.tpZ);
            if (toTp <= 2.0D && Math.abs(py - d.tpY) <= 2.0D) {
                // Client has applied the server teleport; make this the new baseline.
                d.x = px; d.y = py; d.z = pz;
                d.yaw = yaw; d.pitch = pitch;
                d.onGround = ground;
                d.lastMoveNanos = now;
                d.airTicks = 0;
                d.groundTicks = 1;
                d.takeoffY = Double.NaN;
                d.velocity.reset();
                d.speedBuffer = 0D;
                updateSafe(d);
                d.teleportUntil = 0L;
                return false;
            }
            double toFrom = Geometry.horizontal(px - d.tpFromX, pz - d.tpFromZ);
            if (toFrom <= 2.0D) {
                // A packet that was already in flight before the teleport: discard it.
                return true;
            }
            flag(d, "Teleport", String.format("jump=%.2f", Geometry.horizontal(px - d.tpX, pz - d.tpZ)));
            return true;
        }
        if (d.teleportUntil > 0L) d.teleportUntil = 0L;

        observeNoFall(d, ground, py, now);

        double dx = px - d.x;
        double dy = py - d.y;
        double dz = pz - d.z;
        double dh = Geometry.horizontal(dx, dz);

        if (st.teleportEnabled && (dh > st.maxTeleportDistance || Math.abs(dy) > st.maxTeleportVertical)) {
            flag(d, "Teleport", String.format("d=%.2f dy=%.2f", dh, dy));
            if (d.violationLevel("Teleport") >= 2) plugin.requestSetback(d);
            return true;
        }

        boolean skipPhysics = d.inLiquid || d.onLadder || d.inVehicle || d.allowFlight;
        long dtMs = Math.max(1L, (now - d.lastMoveNanos) / 1_000_000L);
        double dtTicks = Math.max(1.0D, Math.min(3.0D, Math.round(dtMs / 50.0D)));

        boolean jumpStart = dy > 0.30D && (d.onGround || d.airTicks <= 1);
        if (jumpStart) d.sprintJumpUntil = now + 150_000_000L;

        boolean hover = st.allowHover && dh <= st.hoverHorizontal && Math.abs(dy) <= st.hoverVertical;

        if (!skipPhysics) {
            if (st.movementEnabled && !d.onIce && !d.nearSlime) {
                double pot = 1.0D + st.speedPotion * (d.speedAmp + 1);
                double base = st.maxSpeed * pot;
                if (now < d.sprintJumpUntil) {
                    base = Math.max(base, st.sprintJumpSpeed * pot);
                } else if (d.airTicks > 0 && d.airTicks <= 4) {
                    base = Math.max(base, 0.40D * pot);
                }
                double allowed = base * dtTicks + 0.03D;
                if (d.velocity.pending && now - d.velocity.startNanos <= d.velocity.windowNanos) {
                    double kb = Geometry.horizontal(d.velocity.vx, d.velocity.vz);
                    allowed += kb * (d.velocity.maxHorizontal <= 0D ? 0.95D : 0.50D);
                }
                if (dh > allowed) {
                    d.speedBuffer += dh - allowed;
                } else {
                    d.speedBuffer *= 0.7D;
                }
                if (d.speedBuffer > st.speedBufferLimit) {
                    d.speedBuffer = 0D;
                    flag(d, "Speed", String.format("%.3f>%.3f", dh, allowed));
                    if (st.setback && d.violationLevel("Speed") >= st.movementSetbackVl) {
                        plugin.requestSetback(d);
                    }
                    d.x = px; d.y = py; d.z = pz;
                    d.yaw = yaw; d.pitch = pitch;
                    d.onGround = ground;
                    d.lastMoveNanos = now;
                    d.lastDeltaH = dh; d.lastDeltaY = dy;
                    return true;
                }
            }

            if (st.stepEnabled && dy > st.maxStep + 0.10D * Math.max(0, d.jumpAmp)
                    && !d.nearSlime && !d.velocity.pending) {
                flag(d, "Step", String.format("dy=%.3f", dy));
                if (st.setback) plugin.requestSetback(d);
                d.x = px; d.y = py; d.z = pz;
                d.yaw = yaw; d.pitch = pitch;
                d.onGround = ground;
                d.lastMoveNanos = now;
                d.lastDeltaH = dh; d.lastDeltaY = dy;
                return true;
            }

            boolean landed = ground && !Double.isNaN(d.supportY) && Math.abs(py - d.supportY) <= 0.1D;
            boolean airborne = !landed || dy > 0.05D;
            if (airborne) {
                if (d.airTicks == 0) d.takeoffY = d.y;
                d.airTicks++;
                d.groundTicks = 0;
            } else {
                d.airTicks = 0;
                d.groundTicks++;
                d.takeoffY = Double.NaN;
            }

            if (st.flyEnabled && !hover && !d.nearSlime) {
                double rise = Double.isNaN(d.takeoffY) ? 0D : py - d.takeoffY;
                double jumpLimit = st.maxJumpHeight + 0.45D * Math.max(0, d.jumpAmp + 1);
                boolean fly = false;
                if (d.airTicks > 2 && rise > jumpLimit && !d.nearSlime && !d.velocity.pending) {
                    fly = true;
                } else if (d.airTicks > st.maxAirRiseTicks && dy > 0.03D) {
                    fly = true;
                } else if (d.airTicks > st.glideAirTicks && dy > -0.25D && dh > 0.12D) {
                    fly = true;
                }
                if (fly) {
                    flag(d, "Fly", String.format("air=%d rise=%.2f dy=%.2f", d.airTicks, rise, dy));
                    if (st.setback) plugin.requestSetback(d);
                    d.x = px; d.y = py; d.z = pz;
                    d.yaw = yaw; d.pitch = pitch;
                    d.onGround = ground;
                    d.lastMoveNanos = now;
                    d.lastDeltaH = dh; d.lastDeltaY = dy;
                    return true;
                }
            }
        }

        // Contract violation (knockback) observation.
        d.velocity.observe(dh, dy, now);

        d.x = px; d.y = py; d.z = pz;
        d.yaw = yaw; d.pitch = pitch;
        d.onGround = ground;
        d.lastMoveNanos = now;
        d.lastDeltaY = dy;
        d.lastDeltaH = dh;
        updateSafe(d);

        if (st.timerEnabled) {
            d.burstPackets.addLast(now);
            pruneBurst(d, now);
            if (d.burstPackets.size() > st.timerBurstPackets) {
                flag(d, "Timer", "burst " + d.burstPackets.size() + "/" + st.timerBurstWindowMs + "ms");
                while (d.burstPackets.size() > st.timerBurstPackets) d.burstPackets.pollFirst();
            }

            d.positionPackets.addLast(now);
            prunePackets(d, now);
            while (d.positionPackets.size() > st.timerMaxPackets3s) {
                d.positionPackets.pollFirst();
                flag(d, "Timer", "position packets > " + st.timerMaxPackets3s + "/3s");
            }
        }
        return false;
    }

    /**
     * Record a ground=true claim that did not match the server-side support snapshot.
     * It is verified one tick later, after the server has applied the movement packet,
     * so a normal landing packet is not mistaken for NoFall.
     */
    private void observeNoFall(PlayerData d, boolean ground, double y, long now) {
        if (!st.nofallEnabled || !ground) return;
        if (d.teleportUntil > 0L && now < d.teleportUntil) return;
        if (d.inLiquid || d.onLadder || d.inVehicle || d.allowFlight) return;
        if (!Double.isNaN(d.supportY) && Math.abs(y - d.supportY) <= st.nofallTolerance) {
            clearNoFall(d);
            return;
        }
        // If the server already believes the player is ground and its support snapshot is
        // merely incomplete, do not turn that into a false NoFall alert.
        if (d.onGround && d.groundTicks > 3 && Double.isNaN(d.supportY)) return;
        d.pendingNoFallY = y;
        d.pendingNoFallNanos = now;
    }

    /** Called from the main-thread tick after the server-side support snapshot is refreshed. */
    public void tick(PlayerData d) {
        long now = System.nanoTime();
        if (d.pendingNoFallNanos == 0L) return;
        if (d.dead || d.exempt || now - d.pendingNoFallNanos > 300_000_000L) {
            clearNoFall(d);
            return;
        }
        if (d.teleportUntil > 0L && now < d.teleportUntil) {
            clearNoFall(d);
            return;
        }
        if (d.inLiquid || d.onLadder || d.inVehicle || d.allowFlight) {
            clearNoFall(d);
            return;
        }
        // The server may not have applied the pending packet yet; don't judge an unapplied
        // position. Once applied, serverY should be close to the claimed Y.
        if (Math.abs(d.serverY - d.pendingNoFallY) > 0.75D) {
            clearNoFall(d);
            return;
        }
        if (!Double.isNaN(d.supportY)
                && Math.abs(d.pendingNoFallY - d.supportY) <= st.nofallTolerance) {
            clearNoFall(d);
            return;
        }
        String support = Double.isNaN(d.supportY) ? "none" : String.format("%.3f", d.supportY);
        flag(d, "NoFall", String.format("ground=true y=%.3f support=%s", d.pendingNoFallY, support));
        clearNoFall(d);
    }

    private void clearNoFall(PlayerData d) {
        d.pendingNoFallY = Double.NaN;
        d.pendingNoFallNanos = 0L;
    }

    private void pruneBurst(PlayerData d, long now) {
        Long head;
        while ((head = d.burstPackets.peekFirst()) != null
                && now - head > st.timerBurstWindowMs * 1_000_000L) {
            d.burstPackets.pollFirst();
        }
    }

    private void prunePackets(PlayerData d, long now) {
        Long head;
        while ((head = d.positionPackets.peekFirst()) != null
                && now - head > 3_000_000_000L) {
            d.positionPackets.pollFirst();
        }
    }

    private void updateSafe(PlayerData d) {
        d.safeX = d.x;
        d.safeY = d.y;
        d.safeZ = d.z;
        d.safeYaw = d.yaw;
        d.safePitch = d.pitch;
    }

    private void flag(PlayerData d, String check, String detail) {
        plugin.alerts().flag(d, check, detail);
    }
}
