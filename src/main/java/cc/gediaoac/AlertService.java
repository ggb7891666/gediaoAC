package cc.gediaoac;

import cc.gediaoac.data.PlayerData;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListSet;

public final class AlertService {

    private final GediaoACPlugin plugin;
    private final Settings settings;
    private final Map<String, Long> lastAlertMs = new ConcurrentHashMap<String, Long>();
    private final Set<UUID> muted = new ConcurrentSkipListSet<UUID>();

    public AlertService(GediaoACPlugin plugin, Settings settings) {
        this.plugin = plugin;
        this.settings = settings;
    }

    /** Thread-safe: called from the Netty thread. */
    public void flag(final PlayerData data, final String check, final String detail) {
        final int vl = data.flag(check, System.nanoTime(), settings.violationWindowMs);
        final long now = System.currentTimeMillis();
        String key = data.uuid + ":" + check;
        Long last = lastAlertMs.get(key);
        boolean announce = last == null || now - last >= 750L;
        if (announce) lastAlertMs.put(key, now);

        if (announce) {
            final String line = data.name
                    + " failed " + check + " VL=" + vl
                    + " (" + detail + ")";
            plugin.queue(new Runnable() {
                @Override
                public void run() {
                    if (settings.alertConsole) {
                        Bukkit.getLogger().warning("[gediaoAC] " + line);
                    }
                    if (settings.alertStaff) {
                        String msg = color(settings.prefix) + " &c" + data.name + " &7failed &e" + check
                                + " &7VL=&c" + vl + " &8(" + detail + ")";
                        for (Player p : Bukkit.getOnlinePlayers()) {
                            if (muted.contains(p.getUniqueId())) continue;
                            if (p.hasPermission("gediaoac.alerts")) {
                                p.sendMessage(color(msg));
                            }
                        }
                    }
                    if (settings.playerVlNotify) {
                        Player p = Bukkit.getPlayer(data.uuid);
                        if (p != null && p.isOnline()) {
                            p.sendMessage(color(settings.prefix + " &e" + check
                                    + " &7Cheat Level: &c" + vl));
                        }
                    }
                }
            });
        }

    }

    /** Announce an applied combat punishment to console/staff. Called from the Netty thread. */
    public void combatPunish(final PlayerData data, final int level, final String effect, final long durationSeconds) {
        plugin.queue(new Runnable() {
            @Override
            public void run() {
                String line = data.name + " combat punish Lv." + level
                        + " (" + effect + ", " + durationSeconds + "s)";
                if (settings.alertConsole) {
                    Bukkit.getLogger().warning("[gediaoAC] " + line);
                }
                if (settings.alertStaff) {
                    String msg = color(settings.prefix) + " &c" + data.name + " &7combat punish &cLv." + level
                            + " &8(" + effect + ", " + durationSeconds + "s)";
                    for (Player p : Bukkit.getOnlinePlayers()) {
                        if (muted.contains(p.getUniqueId())) continue;
                        if (p.hasPermission("gediaoac.alerts")) {
                            p.sendMessage(color(msg));
                        }
                    }
                }
            }
        });
    }

    public boolean toggle(UUID uuid) {
        if (muted.contains(uuid)) {
            muted.remove(uuid);
            return true;
        }
        muted.add(uuid);
        return false;
    }

    public static String color(String input) {
        return ChatColor.translateAlternateColorCodes('&', input);
    }
}