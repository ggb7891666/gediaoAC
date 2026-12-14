package cc.gediaoac;

import cc.gediaoac.data.CombatPunishState;
import cc.gediaoac.data.PlayerData;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageModifier;

import java.io.File;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Applies the escalating combat punishment (CPS / Reach).
 *
 * <p>CPS punishment halves the offender's outgoing melee damage (players and mobs alike) for a minute; Reach
 * punishment stretches the offender's own attack interval on a victim to 20 ticks (1 s),
 * nobody else's hits on that victim are affected. Whitelisted players are never punished and
 * whitelisted victims are never altered.</p>
 */
public final class CombatPunishService implements Listener {

    private static final String FILE_NAME = "combat-punish.yml";

    private final GediaoACPlugin plugin;
    private final File file;
    private final YamlConfiguration store;

    /** uuid -> last saved punishment level; kept so a relog cannot reset the escalation. */
    private final ConcurrentHashMap<UUID, Integer> levels = new ConcurrentHashMap<UUID, Integer>();
    /** uuid -> {damage-half until, victim i-frame until}; keeps a running punishment across relogs. */
    private final ConcurrentHashMap<UUID, long[]> windows = new ConcurrentHashMap<UUID, long[]>();

    public CombatPunishService(GediaoACPlugin plugin) {
        this.plugin = plugin;
        if (!plugin.getDataFolder().exists()) {
            plugin.getDataFolder().mkdirs();
        }
        this.file = new File(plugin.getDataFolder(), FILE_NAME);
        this.store = file.exists() ? YamlConfiguration.loadConfiguration(file) : new YamlConfiguration();
        if (store.isConfigurationSection("players")) {
            for (String key : store.getConfigurationSection("players").getKeys(false)) {
                try {
                    UUID id = UUID.fromString(key);
                    levels.put(id, Math.max(0, store.getInt("players." + key + ".level", 0)));
                    long half = store.getLong("players." + key + ".half-until", 0L);
                    long iframe = store.getLong("players." + key + ".iframe-until", 0L);
                    if (half > 0L || iframe > 0L) {
                        windows.put(id, new long[]{half, iframe});
                    }
                } catch (Throwable ignored) {
                    // malformed entry, ignore
                }
            }
        }
    }

    // ------------------------------------------------------------------ state plumbing

    /** Called on join: applies the current config and restores the persisted level/windows. */
    public void onJoin(PlayerData d) {
        applyRules(d);
        Integer saved = levels.get(d.uuid);
        if (saved != null && saved > 0) {
            d.combatPunish.restore(saved, 0);
        }
        long[] w = windows.get(d.uuid);
        if (w != null) {
            d.combatPunish.restoreWindows(w[0], w[1]);
        }
    }

    /** Called after /gediaoac reload: config only, in-memory progress untouched. */
    public void onReload(PlayerData d) {
        applyRules(d);
    }

    private void applyRules(PlayerData d) {
        Settings st = plugin.settings();
        d.combatPunish.configure(st.combatStrikesFirst, st.combatStrikesSecond, st.combatStrikesOthers,
                st.combatStrikeCooldownMs, st.combatPunishDurationMs);
    }

    /** Thread-safe: called from the Netty thread right after a CPS/Reach flag. */
    public void onFlag(final PlayerData d, final String check) {
        if (!plugin.settings().combatPunishEnabled || d.exempt) return;

        final CombatPunishState.Kind kind = "CPS".equals(check)
                ? CombatPunishState.Kind.CPS : CombatPunishState.Kind.REACH;
        CombatPunishState.Outcome outcome = d.combatPunish.strike(kind, System.currentTimeMillis());
        if (outcome != CombatPunishState.Outcome.PUNISH) return;

        final int level = d.combatPunish.level();
        levels.put(d.uuid, level);
        long[] w = new long[]{d.combatPunish.halfUntilMs(), d.combatPunish.iframeUntilMs()};
        windows.put(d.uuid, w);
        plugin.queue(new Runnable() {
            @Override
            public void run() {
                save();
            }
        });
        plugin.alerts().combatPunish(d, level, kind == CombatPunishState.Kind.CPS ? "damage-x0.5" : "attack-interval-20t",
                plugin.settings().combatPunishDurationMs / 1000L);
    }

    private void save() {
        for (UUID id : levels.keySet()) {
            store.set("players." + id + ".level", levels.get(id));
            long[] w = windows.get(id);
            if (w != null) {
                store.set("players." + id + ".half-until", w[0]);
                store.set("players." + id + ".iframe-until", w[1]);
            }
        }
        try {
            store.save(file);
        } catch (Throwable t) {
            plugin.getLogger().warning("Could not save " + FILE_NAME + ": " + t);
        }
    }

    public void saveNow() {
        save();
    }

    // ------------------------------------------------------------------ damage hooks

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        Settings st = plugin.settings();
        if (!st.combatPunishEnabled) return;
        if (!(e.getEntity() instanceof LivingEntity)) return;

        if (e.getEntity() instanceof Player) {
            PlayerData vd = plugin.data((Player) e.getEntity());
            // A whitelisted victim is left completely alone: no i-frame change, no interference.
            if (vd == null || vd.exempt || vd.dead) return;
        }
        if (!(e.getDamager() instanceof Player)) return;

        PlayerData ad = plugin.data((Player) e.getDamager());
        if (ad == null || ad.exempt || ad.dead) return;

        final int targetId = e.getEntity().getEntityId();
        final long now = System.currentTimeMillis();
        final boolean reachPunished = ad.combatPunish.iframesActive(now);

        // Extended 20-tick i-frames from a Reach punishment. The gate sits on the attacker and is
        // keyed by victim, so only this offender's own follow-up hit on this victim bounces:
        // everyone else still hits the victim at normal speed. Vanilla 1.8 already stops ~10 of
        // the 20 ticks, this enforces the remaining ones.
        if (reachPunished && ad.reachIframes.blocked(targetId, now)) {
            e.setCancelled(true);
            return;
        }

        if (ad.combatPunish.damageHalved(now)) {
            halve(e, st.combatDamageMultiplier);
        }
        if (reachPunished) {
            ad.reachIframes.arm(targetId, now, CombatPunishState.ticksToMs(st.combatReachIframeTicks));
        }
    }

    /**
     * Scales the final damage by {@code multiplier} without disturbing armor/resistance
     * modifiers: the BASE component is reduced by the missing amount.
     */
    private void halve(EntityDamageByEntityEvent e, double multiplier) {
        double factor = Math.max(0.0D, Math.min(1.0D, multiplier));
        if (factor >= 1.0D) return;
        double before = e.getDamage();
        if (before <= 0.0D) return;
        try {
            if (e.isApplicable(DamageModifier.BASE)) {
                double base = e.getDamage(DamageModifier.BASE);
                e.setDamage(DamageModifier.BASE, Math.max(0.0D, base - before * (1.0D - factor)));
                return;
            }
        } catch (Throwable ignored) {
            // fall through to the plain setter
        }
        e.setDamage(before * factor);
    }
}
