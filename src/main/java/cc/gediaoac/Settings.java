package cc.gediaoac;

import org.bukkit.configuration.file.FileConfiguration;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * All tunables. Reloaded with /gediaoac reload.
 */
public final class Settings {

    public String prefix = "&8[&cgediaoAC&8]&r";

    public boolean alertConsole = true;
    public boolean alertStaff = true;
    public boolean playerVlNotify = false;

    public boolean setback = true;
    public long violationWindowMs = 60_000L;

    public String bypassPermission = "gediaoac.bypass";
    public Set<String> exemptPlayers = new HashSet<String>();
    public Set<String> exemptUuids = new HashSet<String>();

    public boolean movementEnabled = true;
    public double maxSpeed = 0.34D;
    public double speedPotion = 0.20D;
    public double sprintJumpSpeed = 0.48D;
    public double speedBufferLimit = 0.10D;
    public int movementSetbackVl = 3;

    public boolean flyEnabled = true;
    public boolean allowHover = true;
    /** Max vertical rise per packet in water/ladder (blocks): swim ~0.16, ladder 0.2, shallow jump 0.42. */
    public double fluidMaxRise = 0.65D;
    public double maxJumpHeight = 1.35D;
    public int maxAirRiseTicks = 8;
    public int glideAirTicks = 12;
    public double hoverHorizontal = 0.02D;
    public double hoverVertical = 0.02D;

    public boolean nofallEnabled = true;
    public double nofallTolerance = 0.10D;

    public boolean stepEnabled = true;
    public double maxStep = 0.65D;

    public boolean timerEnabled = true;
    public int timerMaxPackets3s = 63;
    public int timerBurstPackets = 6;
    public int timerBurstWindowMs = 100;

    public boolean teleportEnabled = true;
    public double maxTeleportDistance = 3.0D;
    public double maxTeleportVertical = 2.0D;
    /** Falling is much faster than rising: 1.8 terminal fall is 3.85/tick, so a normal
     *  drop from height used to be flagged as a teleport. */
    public double maxTeleportDown = 4.5D;

    public boolean badPacketsEnabled = true;

    public boolean velocityEnabled = true;
    public double velocityMinKnockback = 0.10D;
    public double velocityMinRatio = 0.75D;
    public long velocityWindowMs = 100L;
    public long velocityMaxPingCompensationMs = 300L;

    public boolean reachEnabled = true;
    public double maxReach = 3.10D;
    public boolean reachBlock = false;
    public int reachLagCompTicks = 1;

    public boolean cpsEnabled = true;
    public int maxCps = 15;
    public boolean cpsBlock = false;

    // Combat punishment: CPS -> damage halved, Reach -> victim i-frames, both for one minute.
    public boolean combatPunishEnabled = true;
    public int combatStrikesFirst = 5;
    public int combatStrikesSecond = 3;
    public int combatStrikesOthers = 2;
    public long combatPunishDurationMs = 60_000L;
    public long combatStrikeCooldownMs = 1_000L;
    public double combatDamageMultiplier = 0.5D;
    public int combatReachIframeTicks = 20;

    public static Settings load(FileConfiguration c) {
        Settings s = new Settings();
        s.prefix = c.getString("prefix", s.prefix);
        s.alertConsole = c.getBoolean("alerts.console", s.alertConsole);
        s.alertStaff = c.getBoolean("alerts.staff", s.alertStaff);
        s.playerVlNotify = c.getBoolean("alerts.player-vl", s.playerVlNotify);

        s.setback = c.getBoolean("punish.setback", s.setback);
        s.violationWindowMs = Math.max(1000L, c.getLong("punish.violation-window-seconds", 60L) * 1000L);

        s.bypassPermission = c.getString("exempt.permission", s.bypassPermission);
        s.exemptPlayers.clear();
        List<String> names = c.getStringList("exempt.players");
        if (names != null) {
            for (String n : names) {
                if (n != null) s.exemptPlayers.add(n.toLowerCase(Locale.ROOT));
            }
        }
        s.exemptUuids.clear();
        List<String> uuids = c.getStringList("exempt.uuids");
        if (uuids != null) {
            for (String u : uuids) {
                if (u != null) s.exemptUuids.add(u.toLowerCase(Locale.ROOT));
            }
        }

        s.movementEnabled = c.getBoolean("checks.movement.enabled", s.movementEnabled);
        s.maxSpeed = clamp(c.getDouble("checks.movement.max-speed", s.maxSpeed), 0.1D, 2.0D);
        s.speedPotion = clamp(c.getDouble("checks.movement.speed-potion", s.speedPotion), 0.0D, 1.0D);
        s.sprintJumpSpeed = clamp(c.getDouble("checks.movement.sprint-jump-speed", s.sprintJumpSpeed), 0.1D, 2.0D);
        s.speedBufferLimit = clamp(c.getDouble("checks.movement.buffer", s.speedBufferLimit), 0.01D, 10.0D);
        s.movementSetbackVl = Math.max(1, c.getInt("checks.movement.setback-vl", s.movementSetbackVl));

        s.flyEnabled = c.getBoolean("checks.fly.enabled", s.flyEnabled);
        s.allowHover = c.getBoolean("checks.fly.allow-hover", s.allowHover);
        s.fluidMaxRise = clamp(c.getDouble("checks.fly.fluid-max-rise", s.fluidMaxRise), 0.5D, 5.0D);
        s.maxJumpHeight = clamp(c.getDouble("checks.fly.max-jump-height", s.maxJumpHeight), 0.5D, 10.0D);
        s.maxAirRiseTicks = Math.max(1, c.getInt("checks.fly.max-air-rise-ticks", s.maxAirRiseTicks));
        s.glideAirTicks = Math.max(1, c.getInt("checks.fly.glide-air-ticks", s.glideAirTicks));
        s.hoverHorizontal = clamp(c.getDouble("checks.fly.hover-horizontal", s.hoverHorizontal), 0.0D, 0.2D);
        s.hoverVertical = clamp(c.getDouble("checks.fly.hover-vertical", s.hoverVertical), 0.0D, 0.2D);

        s.nofallEnabled = c.getBoolean("checks.nofall.enabled", s.nofallEnabled);
        s.nofallTolerance = clamp(c.getDouble("checks.nofall.tolerance", s.nofallTolerance), 0.01D, 0.5D);

        s.stepEnabled = c.getBoolean("checks.step.enabled", s.stepEnabled);
        s.maxStep = clamp(c.getDouble("checks.step.max-step", s.maxStep), 0.55D, 10.0D);

        s.timerEnabled = c.getBoolean("checks.timer.enabled", s.timerEnabled);
        s.timerMaxPackets3s = Math.max(20, c.getInt("checks.timer.max-position-packets-3s", s.timerMaxPackets3s));
        s.timerBurstPackets = Math.max(2, c.getInt("checks.timer.max-burst-packets", s.timerBurstPackets));
        s.timerBurstWindowMs = Math.max(50, c.getInt("checks.timer.burst-window-ms", s.timerBurstWindowMs));

        s.teleportEnabled = c.getBoolean("checks.teleport.enabled", s.teleportEnabled);
        s.maxTeleportDistance = clamp(c.getDouble("checks.teleport.max-distance", s.maxTeleportDistance), 1.0D, 1000.0D);
        s.maxTeleportVertical = clamp(c.getDouble("checks.teleport.max-vertical", s.maxTeleportVertical), 0.5D, 1000.0D);
        s.maxTeleportDown = clamp(c.getDouble("checks.teleport.max-down", s.maxTeleportDown), 0.5D, 1000.0D);

        s.badPacketsEnabled = c.getBoolean("checks.badpackets.enabled", s.badPacketsEnabled);

        s.velocityEnabled = c.getBoolean("checks.velocity.enabled", s.velocityEnabled);
        s.velocityMinKnockback = clamp(c.getDouble("checks.velocity.min-knockback", s.velocityMinKnockback), 0.01D, 10.0D);
        s.velocityMinRatio = clamp(c.getDouble("checks.velocity.min-ratio", s.velocityMinRatio), 0.05D, 1.0D);
        s.velocityWindowMs = Math.max(50L, c.getLong("checks.velocity.window-ms", s.velocityWindowMs));
        s.velocityMaxPingCompensationMs = Math.max(0L, c.getLong("checks.velocity.max-ping-compensation-ms", s.velocityMaxPingCompensationMs));

        s.reachEnabled = c.getBoolean("checks.reach.enabled", s.reachEnabled);
        s.maxReach = clamp(c.getDouble("checks.reach.max-reach", s.maxReach), 1.0D, 10.0D);
        s.reachBlock = c.getBoolean("checks.reach.block", s.reachBlock);
        s.reachLagCompTicks = Math.max(0, Math.min(4, c.getInt("checks.reach.lag-comp-ticks", s.reachLagCompTicks)));

        s.cpsEnabled = c.getBoolean("checks.cps.enabled", s.cpsEnabled);
        s.maxCps = Math.max(1, c.getInt("checks.cps.max-cps", s.maxCps));
        s.cpsBlock = c.getBoolean("checks.cps.block", s.cpsBlock);

        s.combatPunishEnabled = c.getBoolean("punish.combat.enabled", s.combatPunishEnabled);
        s.combatStrikesFirst = Math.max(1, c.getInt("punish.combat.strikes-first", s.combatStrikesFirst));
        s.combatStrikesSecond = Math.max(1, c.getInt("punish.combat.strikes-second", s.combatStrikesSecond));
        s.combatStrikesOthers = Math.max(1, c.getInt("punish.combat.strikes-others", s.combatStrikesOthers));
        s.combatPunishDurationMs = Math.max(1L, c.getLong("punish.combat.duration-seconds", 60L)) * 1000L;
        s.combatStrikeCooldownMs = Math.max(0L, c.getLong("punish.combat.strike-cooldown-ms", s.combatStrikeCooldownMs));
        s.combatDamageMultiplier = clamp(c.getDouble("punish.combat.damage-multiplier", s.combatDamageMultiplier), 0.0D, 1.0D);
        s.combatReachIframeTicks = Math.max(1, c.getInt("punish.combat.reach-iframe-ticks", s.combatReachIframeTicks));

        return s;
    }

    private static double clamp(double v, double min, double max) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return min;
        return Math.max(min, Math.min(max, v));
    }
}
