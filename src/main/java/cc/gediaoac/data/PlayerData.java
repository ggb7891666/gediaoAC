package cc.gediaoac.data;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Per-player state. Packet thread reads volatile snapshots written by the main-thread
 * tick task; compound collections are synchronized on themselves or the instance.
 */
public final class PlayerData {

    public final UUID uuid;
    public final String name;
    public volatile int entityId;

    // client-authoritative position, only updated by accepted movement packets
    public volatile double x, y, z;
    public volatile float yaw, pitch;
    public volatile boolean onGround;
    public volatile long lastMoveNanos;

    // vertical state
    public volatile int airTicks;
    public volatile int groundTicks;
    public volatile double takeoffY = Double.NaN;
    public volatile long sprintJumpUntil;
    public volatile double lastDeltaY;
    public volatile double lastDeltaH;
    /**
     * True when the last accepted movement packet was a still-in-air hover (悬空静止/卡空):
     * same condition that exempts Fly from &quot;hover&quot;, kept here so VelocityCheck uses the
     * exact same state instead of re-deriving it from stale deltas.
     */
    public volatile boolean hovering;

    // last plausible location used for setbacks
    public volatile double safeX, safeY, safeZ;
    public volatile float safeYaw, safePitch;

    // server teleport bookkeeping
    public volatile long teleportUntil;
    public volatile double tpX, tpY, tpZ;
    public volatile double tpFromX, tpFromY, tpFromZ;
    public volatile long lastSetbackMs;

    // main-thread snapshot of Bukkit state
    public volatile boolean inLiquid;
    public volatile boolean onLadder;
    public volatile boolean inVehicle;
    public volatile boolean allowFlight;
    public volatile boolean sprinting;
    public volatile boolean sneaking;
    public volatile boolean onIce;
    public volatile boolean nearSlime;
    /** Slime bounce window: standing on slime only excuses vertical checks right after a bounce. */
    public volatile long slimeBounceUntil;
    public volatile boolean headBlocked;
    public volatile int speedAmp = -1;
    public volatile int jumpAmp = -1;
    public volatile int foodLevel = 20;
    public volatile int ping;
    public volatile int wallMask;
    public volatile double serverX, serverY, serverZ;
    /** Y of the highest solid support under/near the player's feet; NaN when airborne. */
    public volatile double supportY = Double.NaN;
    /** Pending NoFall observation: client claimed onGround while this Y had no support. */
    public volatile double pendingNoFallY = Double.NaN;
    public volatile long pendingNoFallNanos;
    public volatile boolean exempt;
    public volatile boolean dead;

    /**
     * Reach-punishment gate for this player's own outgoing hits, keyed by victim entity id.
     * Only the offender's hits on the victim are delayed; the victim stays hittable by everyone else.
     */
    public final TargetIframeGate reachIframes = new TargetIframeGate();

    public volatile double speedBuffer;
    /**
     * Movement credit in blocks. Refilled by elapsed time, spent by horizontal distance, capped
     * at {@code SpeedBudget.creditCap(base)}. Keeping it per player is what makes the budget
     * independent of the packet rate: a burst is paid for by the time it covers, not forgiven.
     * Starts at zero: a fresh join must not hand out free distance, and a setback clears it.
     */
    public volatile double speedCredit;
    /** Last burst / 3 s packet-rate alert, kept apart so one does not mute the other. */
    public volatile long timerBurstFlagNanos;
    public volatile long timerPosFlagNanos;
    /** One Teleport flag per server teleport, so in-flight packets cannot inflate the VL. */
    public volatile boolean teleportWindowFlagged;

    /** When a position packet was last applied; gaps mean the baseline is deliberately stale. */
    public volatile long lastPosAcceptNanos;

    public final ConcurrentLinkedDeque<Long> positionPackets = new ConcurrentLinkedDeque<Long>();
    public final ConcurrentLinkedDeque<Long> burstPackets = new ConcurrentLinkedDeque<Long>();
    public final ConcurrentLinkedDeque<Long> attackTimes = new ConcurrentLinkedDeque<Long>();

    public final PositionHistory history = new PositionHistory(10);
    public final VelocityState velocity = new VelocityState();
    public final CombatPunishState combatPunish = new CombatPunishState();

    private final Map<String, Violation> violations = new ConcurrentHashMap<String, Violation>();

    public PlayerData(Player p) {
        this.uuid = p.getUniqueId();
        this.name = p.getName();
        this.entityId = p.getEntityId();
        Location loc = p.getLocation();
        this.x = loc.getX();
        this.y = loc.getY();
        this.z = loc.getZ();
        this.serverX = this.x;
        this.serverY = this.y;
        this.serverZ = this.z;
        this.yaw = loc.getYaw();
        this.pitch = loc.getPitch();
        this.onGround = p.isOnGround();
        this.safeX = this.x;
        this.safeY = this.y;
        this.safeZ = this.z;
        this.safeYaw = this.yaw;
        this.safePitch = this.pitch;
        this.lastMoveNanos = System.nanoTime();
        this.lastPosAcceptNanos = this.lastMoveNanos;
        this.history.record(this.x, this.y, this.z, System.nanoTime());
    }

    public Player player() {
        return Bukkit.getPlayer(uuid);
    }

    /**
     * Returns the new violation level inside a sliding window: the window follows the newest
     * flag instead of expiring all at once, so a player who stopped cheating is not kept
     * "setback eligible" for a full window after his last flag.
     */
    public int flag(String check, long nowNanos, long windowMs) {
        Violation v = violations.get(check);
        if (v == null) {
            v = new Violation();
            violations.put(check, v);
        }
        long nowMs = nowNanos / 1_000_000L;
        synchronized (v) {
            v.windowMs = windowMs;
            v.prune(nowMs);
            v.times.addLast(nowMs);
            // A 100 packets/s client can push thousands of flags into a 60 s window; the level
            // only ever needs to say "far past the setback threshold", so cap the queue.
            while (v.times.size() > 4096) v.times.pollFirst();
            v.lastFlagMs = nowMs;
            v.count = v.times.size();
            return v.count;
        }
    }

    public int violationLevel(String check) {
        Violation v = violations.get(check);
        if (v == null) return 0;
        long nowMs = System.nanoTime() / 1_000_000L;
        synchronized (v) {
            v.prune(nowMs);
            return v.times.size();
        }
    }

    public int totalViolationLevel() {
        int total = 0;
        long nowMs = System.nanoTime() / 1_000_000L;
        for (Violation v : violations.values()) {
            synchronized (v) {
                v.prune(nowMs);
                total += v.times.size();
            }
        }
        return total;
    }

    public Map<String, Violation> violations() {
        return violations;
    }

    public void clearMovementState() {
        airTicks = 0;
        groundTicks = 0;
        takeoffY = Double.NaN;
        sprintJumpUntil = 0L;
        lastDeltaY = 0D;
        lastDeltaH = 0D;
        hovering = false;
        speedBuffer = 0D;
        // A setback must not refund distance: 1.0 here let every pull-back pay for one free block.
        speedCredit = 0D;
        pendingNoFallY = Double.NaN;
        pendingNoFallNanos = 0L;
        slimeBounceUntil = 0L;
        burstPackets.clear();
        positionPackets.clear();
        velocity.reset();
    }

    public static final class Violation {
        private final java.util.ArrayDeque<Long> times = new java.util.ArrayDeque<Long>();
        public long windowMs = 60_000L;
        public long lastFlagMs;
        /** Snapshot for /gediaoac status; the live value comes from count(). */
        public volatile int count;

        private void prune(long nowMs) {
            Long head;
            while ((head = times.peekFirst()) != null && nowMs - head > windowMs) {
                times.pollFirst();
            }
        }

        /** Flags still inside the sliding window; used by /gediaoac status. */
        public int count() {
            synchronized (this) {
                prune(System.nanoTime() / 1_000_000L);
                return times.size();
            }
        }
    }
}
