package cc.gediaoac.check;

import cc.gediaoac.GediaoACPlugin;
import cc.gediaoac.Settings;
import cc.gediaoac.data.PlayerData;
import cc.gediaoac.util.Geometry;
import cc.gediaoac.util.SpeedBudget;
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
            // Status-only tick: it carries no position, so it may only refresh rotation.
            // It used to write onGround/airTicks/groundTicks/takeoffY, which let a client send
            // C04(ground=false) + C03(ground=true) forever: the air-time counter never grew,
            // Fly never fired and the speed budget stayed on the 0.40 air tier.
            if (hasLook) {
                d.yaw = yaw;
                d.pitch = pitch;
            }
            // A status packet still proves the client is alive: dt must not grow to 3 ticks
            // just because the client switched from C04 to C03.
            d.lastMoveNanos = now;
            if (timer(d, now, false)) return true;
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
            // A client that applied the S08 sits on the exact teleport target; 1.5 blocks of
            // slack was a free dash plus a full state reset (air, credit, velocity) per
            // teleport, and SkyWars teleports ten times a round.
            if (toTp <= 0.75D && Math.abs(py - d.tpY) <= 0.75D) {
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
                d.speedCredit = 0D;
                d.lastPosAcceptNanos = now;
                d.hovering = false;
                updateSafe(d);
                d.teleportUntil = 0L;
                return false;
            }
            double toFrom = Geometry.horizontal(px - d.tpFromX, pz - d.tpFromZ);
            if (toFrom <= 2.0D) {
                // A packet that was already in flight before the teleport: discard it.
                return true;
            }
            // One flag per teleport: the packet is dropped either way, and a client that kept
            // running before the S08 arrived used to stack the VL to hundreds in a second.
            if (!d.teleportWindowFlagged) {
                d.teleportWindowFlagged = true;
                flag(d, "Teleport", String.format("jump=%.2f", Geometry.horizontal(px - d.tpX, pz - d.tpZ)));
            }
            return true;
        }
        if (d.teleportUntil > 0L) d.teleportUntil = 0L;

        observeNoFall(d, ground, py, now);

        double dx = px - d.x;
        double dy = py - d.y;
        double dz = pz - d.z;
        double dh = Geometry.horizontal(dx, dz);

        // The baseline is the last position the server applied. After a dropped packet the next
        // dh is simply the distance the client covered while we refused to move it — the drop's
        // own residue, not a teleport. Charging Teleport on top produced a second violation chain
        // (VL 8.01 -> 19.17 -> 28.23) on a 1 ms packet client that was already being dropped.
        long staleMs = (now - d.lastPosAcceptNanos) / 1_000_000L;
        if (staleMs > 200L && dh > st.maxTeleportDistance) {
            if (st.setback) plugin.requestSetback(d);
            return true;
        }
        if (st.teleportEnabled && (dh > st.maxTeleportDistance
                || dy > st.maxTeleportVertical
                || dy < -st.maxTeleportDown)) {
            flag(d, "Teleport", String.format("d=%.2f dy=%.2f", dh, dy));
            if (d.violationLevel("Teleport") >= 2) plugin.requestSetback(d);
            return true;
        }

        boolean skipPhysics = d.inLiquid || d.onLadder || d.inVehicle || d.allowFlight;
        long dtMs = Math.max(1L, (now - d.lastMoveNanos) / 1_000_000L);
        // The budget is time based: a packet is credited exactly the time it covers and spends
        // the credit it moves, so packet rate cannot buy distance (see SpeedBudget).

        boolean jumpStart = dy > 0.30D && (d.onGround || d.airTicks <= 1);
        if (jumpStart) d.sprintJumpUntil = now + 150_000_000L;

        // Hover must stay inside jump height: otherwise a client climbs forever at 0.02/tick
        // (still |dy| <= hover-vertical) and Fly is short-circuited on every packet.
        boolean hover = st.allowHover && dh <= st.hoverHorizontal && Math.abs(dy) <= st.hoverVertical
                && (Double.isNaN(d.takeoffY) || py - d.takeoffY <= st.maxJumpHeight);
        // Same hover state, but only while airborne: standing still on the ground is not 卡空
        // and must stay subject to the knockback check.
        boolean hoverStill = false;

        if (!skipPhysics) {
            // Slime blocks only excuse the vertical bounce; keeping the speed gate closed
            // means a slime column cannot outrun sprint without tripping Speed.
            if (st.movementEnabled) {
                double pot = 1.0D + st.speedPotion * (d.speedAmp + 1);
                // Ice used to disable the gate completely, and ice is exactly where a client can
                // drop its own blocks (scaffold) and slide at 60 blocks/s. A slide tops out near
                // 0.9/tick, so 1.0 is a ceiling rather than a preference. Ice acceleration comes
                // from friction, not from the potion, so the speed effect is damped there
                // instead of scaling the whole 1.0 by 1.4 per level.
                double base = d.onIce
                        ? 1.0D * (1.0D + st.speedPotion * 0.5D * (d.speedAmp + 1))
                        : st.maxSpeed * pot;
                if (!d.onIce) {
                    if (now < d.sprintJumpUntil) {
                        base = Math.max(base, st.sprintJumpSpeed * pot);
                    } else if (d.airTicks > 0 && d.airTicks <= 4) {
                        base = Math.max(base, 0.37D * pot);
                    }
                }
                boolean over = speedOverBudget(d, base, dh, dtMs, now);
                if (over && d.speedBuffer > st.speedBufferLimit) {
                    d.speedBuffer = 0D;
                    flag(d, "Speed", String.format("%.3f over %.3f/tick%s", dh, base * SpeedBudget.dtTicks(dtMs), d.onIce ? " ice" : ""));
                    if (st.setback && d.violationLevel("Speed") >= st.movementSetbackVl) {
                        plugin.requestSetback(d);
                    }
                    // The packet is dropped, so the server never applied this position: the
                    // baseline has to stay where the server still is, not follow the client.
                    d.yaw = yaw; d.pitch = pitch;
                    d.onGround = ground;
                    d.lastMoveNanos = now;
                    d.lastDeltaH = dh; d.lastDeltaY = dy;
                    return true;
                }
            }

            // Knockback must not buy a free Fly/Step window: a snowball or arrow also lands
            // here, so the vertical and step checks keep running. The velocity allowance in
            // the speed budget above is what stays.
            if (st.stepEnabled && dy > st.maxStep + 0.10D * Math.max(0, d.jumpAmp)
                    && (!d.nearSlime || now > d.slimeBounceUntil)) {
                flag(d, "Step", String.format("dy=%.3f", dy));
                if (st.setback) plugin.requestSetback(d);
                d.yaw = yaw; d.pitch = pitch;
                d.onGround = ground;
                d.lastMoveNanos = now;
                d.lastDeltaH = dh; d.lastDeltaY = dy;
                return true;
            }

            boolean landed = ground && !Double.isNaN(d.supportY) && Math.abs(py - d.supportY) <= 0.1D;
            // A bounce shows up as a sign flip in dy; requiring a clean landing first meant the
            // window almost never opened on a slime block (the bounce packet is already airborne).
            if (d.nearSlime
                    && (landed || (dy > 0.10D && d.lastDeltaY < -0.10D))) {
                d.slimeBounceUntil = now + 200_000_000L;
            }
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
            hoverStill = hover && airborne;

            if (st.flyEnabled && !hover && (!d.nearSlime || now > d.slimeBounceUntil)) {
                double rise = Double.isNaN(d.takeoffY) ? 0D : py - d.takeoffY;
                double jumpLimit = st.maxJumpHeight + 0.45D * Math.max(0, d.jumpAmp + 1);
                boolean fly = false;
                if (d.airTicks > 2 && rise > jumpLimit) {
                    fly = true;
                } else if (d.airTicks > st.maxAirRiseTicks && dy > 0.03D) {
                    fly = true;
                } else if (d.airTicks > st.glideAirTicks && dy > -0.25D && dh > 0.12D
                        && !d.velocity.pending) {
                    fly = true;
                }
                if (fly) {
                    flag(d, "Fly", String.format("air=%d rise=%.2f dy=%.2f", d.airTicks, rise, dy));
                    if (st.setback) plugin.requestSetback(d);
                    d.yaw = yaw; d.pitch = pitch;
                    d.onGround = ground;
                    d.lastMoveNanos = now;
                    d.lastDeltaH = dh; d.lastDeltaY = dy;
                    return true;
                }
            }
        } else if (st.movementEnabled && !d.inVehicle && !d.allowFlight) {
            // Water and ladders used to disable the speed gate completely, so the only limit was
            // the 3.0 blocks/packet teleport check: 60 b/s at 20 packets/s. A ladder or a swim
            // still has a ceiling, it is just not the walking one.
            // The gate above is horizontal only, and the vertical side had nothing below the 2.0
            // teleport line: the server accepts 0.4 up-steps in water without correcting them, so
            // 0.4 every 50 ms climbed 8 b/s with every check silent. Vanilla reference: swimming
            // up ~0.06-0.16/tick, ladder 0.2/tick, jumping out of shallow water 0.42/tick (+0.1
            // per jump-boost level). A knockback (S12) or slime bounce keeps its own exemption.
            if (st.flyEnabled && dy > st.fluidMaxRise + 0.10D * Math.max(0, d.jumpAmp + 1)
                    && (!d.nearSlime || now > d.slimeBounceUntil)
                    && !(d.velocity.pending && now - d.velocity.startNanos <= d.velocity.windowNanos)) {
                flag(d, "Fly", String.format("dy=%.3f fluid", dy));
                if (st.setback) plugin.requestSetback(d);
                d.yaw = yaw; d.pitch = pitch;
                d.onGround = ground;
                d.lastMoveNanos = now;
                d.lastDeltaH = dh; d.lastDeltaY = dy;
                return true;
            }
            double pot = 1.0D + st.speedPotion * (d.speedAmp + 1);
            double base = st.maxSpeed * 1.8D * pot;
            if (speedOverBudget(d, base, dh, dtMs, now) && d.speedBuffer > st.speedBufferLimit) {
                d.speedBuffer = 0D;
                flag(d, "Speed", String.format("%.3f>%.3f fluid", dh, base * SpeedBudget.dtTicks(dtMs)));
                if (st.setback && d.violationLevel("Speed") >= st.movementSetbackVl) {
                    plugin.requestSetback(d);
                }
                d.yaw = yaw; d.pitch = pitch;
                d.onGround = ground;
                d.lastMoveNanos = now;
                d.lastDeltaH = dh; d.lastDeltaY = dy;
                return true;
            }
        } else if (st.movementEnabled && d.inVehicle && !d.allowFlight) {
            // Riding packets do not move the server-side player (the vehicle carries it), so the
            // packet can simply be dropped: an alert-only branch let a boat run at 56 blocks/s
            // with no consequence at all. 2.2/tick is above an ice boat and far below the 3.0
            // teleport line.
            if (dh > 2.2D * SpeedBudget.dtTicks(dtMs)) {
                d.speedCredit = 0D;
                return true;
            }
            d.speedCredit = 0D;
        }

        // Timer runs before the knockback and baseline bookkeeping: a dropped packet was never
        // applied by the server, so it must not count towards a velocity window either.
        if (timer(d, now, true)) return true;
        d.velocity.observe(dh, dy, now);

        d.x = px; d.y = py; d.z = pz;
        d.yaw = yaw; d.pitch = pitch;
        d.onGround = ground;
        d.lastMoveNanos = now;
        d.lastPosAcceptNanos = now;
        d.lastDeltaY = dy;
        d.lastDeltaH = dh;
        d.hovering = hoverStill;
        updateSafe(d);
        return false;
    }

    /**
     * Packet rate. The queue is only trimmed by time, never by count: trimming it back to the
     * limit on every packet made {@code size()} top out at limit + 1, so the 1.5x enforcement
     * threshold was unreachable and the whole branch was dead code. Alerts are throttled so a
     * 200 packets/s client prints one line, not one per packet.
     *
     * @return true when this packet must be dropped.
     */
    private boolean timer(PlayerData d, long now, boolean hasPos) {
        if (!st.timerEnabled) return false;
        d.burstPackets.addLast(now);
        pruneBurst(d, now);
        int burst = d.burstPackets.size();
        if (burst > st.timerBurstPackets) {
            if (now - d.timerBurstFlagNanos > 500_000_000L) {
                d.timerBurstFlagNanos = now;
                flag(d, "Timer", "burst " + burst + "/" + st.timerBurstWindowMs + "ms");
            }
            if (burst > st.timerBurstPackets * 2) {
                return enforceRate(d);
            }
        }

        if (!hasPos) return false;
        d.positionPackets.addLast(now);
        prunePackets(d, now);
        int packets = d.positionPackets.size();
        if (packets > st.timerMaxPackets3s) {
            if (now - d.timerPosFlagNanos > 1_000_000_000L) {
                d.timerPosFlagNanos = now;
                flag(d, "Timer", "position packets > " + st.timerMaxPackets3s + "/3s");
            }
            if (packets > st.timerMaxPackets3s * 3 / 2) {
                return enforceRate(d);
            }
        }
        return false;
    }

    /**
     * The client is choosing its own tick rate: drop the packet and reset the movement credit.
     *
     * <p>The baseline deliberately stays on the last accepted position: the next packet then
     * reports the whole skipped distance over the whole skipped time, so the ratio is still
     * honest and the distance is charged exactly once. Moving the baseline to a position the
     * server never applied would charge the same distance twice and turn one Timer hit into a
     * chain of fake Speed flags.</p>
     */
    private boolean enforceRate(PlayerData d) {
        d.speedCredit = 0D;
        d.speedBuffer = 0D;
        d.velocity.reset();
        // Without clearing, the queue stays above the enforcement line and every following packet
        // is dropped for the rest of the 3 s window even after the client calmed down.
        d.positionPackets.clear();
        d.burstPackets.clear();
        if (st.setback) plugin.requestSetback(d);
        return true;
    }

    /**
     * Spend this packet's horizontal distance from the player's movement credit.
     *
     * @return true when the packet moved further than the credit it earned.
     */
    private boolean speedOverBudget(PlayerData d, double base, double dh, long dtMs, long now) {
        double cap = SpeedBudget.creditCap(base);
        // Clamp after the refill: clamping first let the bucket end every packet at cap + one
        // refill (a 600 ms stall added 4.44 on top of a full bucket).
        d.speedCredit = Math.min(cap, d.speedCredit + SpeedBudget.refill(base, dtMs));
        // Knockback is a one-shot allowance for this packet, never stored credit: pumping it into
        // the pool let a single TNT hit bank 6.66 blocks and pay for a 6.7 block blink later.
        double kbBonus = 0D;
        if (d.velocity.pending && now - d.velocity.startNanos <= d.velocity.windowNanos) {
            double kb = Geometry.horizontal(d.velocity.vx, d.velocity.vz);
            kbBonus = kb * (d.velocity.maxHorizontal <= 0D ? 0.95D : 0.50D);
        }
        // The spend limit follows the time the packet covers, not a constant per packet.
        double spend = Math.min(d.speedCredit, SpeedBudget.spendCap(base, dtMs)) + kbBonus;
        if (dh > spend) {
            d.speedBuffer += dh - spend;
            d.speedCredit = 0D;
            return true;
        }
        d.speedCredit = Math.max(0D, d.speedCredit - dh);
        d.speedBuffer *= 0.7D;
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
        resync(d);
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
        // Hard cap only for memory: 40 packets in 100 ms is already 4x the enforcement line.
        while (d.burstPackets.size() > 40) d.burstPackets.pollFirst();
    }

    private void prunePackets(PlayerData d, long now) {
        Long head;
        while ((head = d.positionPackets.peekFirst()) != null
                && now - head > 3_000_000_000L) {
            d.positionPackets.pollFirst();
        }
        // 400 packets in 3 s is 133/s; keep the queue bounded but far above the 94 threshold.
        while (d.positionPackets.size() > 400) d.positionPackets.pollFirst();
    }

    /**
     * Adopt the server-side position when it no longer matches our baseline.
     *
     * <p>The server can move a player without a {@code PlayerTeleportEvent}: the spawn fix-up on
     * join is sent straight as an S08, and any plugin that talks to {@code PlayerConnection} does
     * the same. If that packet is sent before we inject, the baseline keeps the pre-teleport
     * location, every packet from the client is 8 blocks "away", and the player is flagged and
     * frozen at spawn until he walks back. The snapshot is the authority anyway: the server only
     * moves a player with a position packet that we either accepted or cancelled.</p>
     */
    private void resync(PlayerData d) {
        if (d.dead || d.teleportUntil != 0L) return;
        double dh = Geometry.horizontal(d.serverX - d.x, d.serverZ - d.z);
        double dy = Math.abs(d.serverY - d.y);
        if (dh <= 2.0D && dy <= 2.0D) return;
        d.x = d.serverX;
        d.y = d.serverY;
        d.z = d.serverZ;
        d.airTicks = 0;
        d.groundTicks = 1;
        d.takeoffY = Double.NaN;
        d.speedBuffer = 0D;
        d.speedCredit = 0D;
        d.velocity.reset();
        d.hovering = false;
        updateSafe(d);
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
