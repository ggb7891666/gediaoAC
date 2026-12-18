package cc.gediaoac;

import cc.gediaoac.check.CheckManager;
import cc.gediaoac.check.MobReachListener;
import cc.gediaoac.data.PlayerData;
import cc.gediaoac.net.PacketInterceptor;
import net.minecraft.server.v1_8_R3.AxisAlignedBB;
import net.minecraft.server.v1_8_R3.BlockPosition;
import net.minecraft.server.v1_8_R3.EntityPlayer;
import net.minecraft.server.v1_8_R3.IBlockData;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.craftbukkit.v1_8_R3.CraftWorld;
import org.bukkit.craftbukkit.v1_8_R3.entity.CraftPlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import io.netty.channel.Channel;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

public final class GediaoACPlugin extends JavaPlugin implements Listener {

    private static final String HANDLER_NAME = "gediaoac";

    private volatile Settings settings;
    private volatile AlertService alerts;
    private volatile CheckManager checks;
    private volatile CombatPunishService combatPunish;
    private BukkitTask tickTask;

    private final Map<UUID, PlayerData> players = new ConcurrentHashMap<UUID, PlayerData>();
    private final Map<Integer, PlayerData> byEntityId = new ConcurrentHashMap<Integer, PlayerData>();
    private final ConcurrentLinkedQueue<Runnable> mainQueue = new ConcurrentLinkedQueue<Runnable>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadSettings();
        combatPunish = new CombatPunishService(this);
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getPluginManager().registerEvents(combatPunish, this);
        Bukkit.getPluginManager().registerEvents(new MobReachListener(this), this);
        getCommand("gediaoac").setExecutor(new CommandHandler());
        for (Player p : Bukkit.getOnlinePlayers()) {
            handleJoin(p);
        }
        tickTask = Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                tick();
            }
        }, 1L, 1L);
        getLogger().info("gediaoAC enabled: movement/nofall/velocity/badpackets/timer/teleport/reach/cps only");
        if (settings.combatPunishEnabled && (settings.cpsBlock || settings.reachBlock)) {
            getLogger().warning("checks.cps.block / checks.reach.block are true: flagged attacks are dropped, "
                    + "so punish.combat has almost no effect. Set them to false to use the damage/i-frame penalty.");
        }
    }

    @Override
    public void onDisable() {
        if (combatPunish != null) combatPunish.saveNow();
        if (tickTask != null) tickTask.cancel();
        for (Player p : Bukkit.getOnlinePlayers()) {
            uninject(p);
        }
        players.clear();
        byEntityId.clear();
        mainQueue.clear();
    }

    private void loadSettings() {
        settings = Settings.load(getConfig());
        alerts = new AlertService(this, settings);
        checks = new CheckManager(this, settings);
    }

    public void reloadSettings() {
        reloadConfig();
        loadSettings();
        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerData d = players.get(p.getUniqueId());
            if (d != null) applyExempt(p, d, computeExempt(p));
        }
        if (combatPunish != null) {
            for (PlayerData d : players.values()) {
                combatPunish.onReload(d);
            }
        }
    }

    /** Exemption list / bypass permission check; true means fully trusted, all packets pass. */
    private boolean computeExempt(Player p) {
        return p.hasPermission(settings.bypassPermission)
                || settings.exemptPlayers.contains(p.getName().toLowerCase(Locale.ROOT))
                || settings.exemptUuids.contains(p.getUniqueId().toString());
    }

    /** Applies an exemption state change; leaving the list resyncs the baseline to server truth. */
    private void applyExempt(Player p, PlayerData d, boolean nowExempt) {
        boolean wasExempt = d.exempt;
        if (nowExempt && !wasExempt) {
            d.velocity.reset();
        } else if (!nowExempt && wasExempt) {
            resyncFromServer(p, d);
        }
        d.exempt = nowExempt;
    }

    private void resyncFromServer(Player p, PlayerData d) {
        Location loc = p.getLocation();
        long now = System.nanoTime();
        d.x = loc.getX(); d.y = loc.getY(); d.z = loc.getZ();
        d.yaw = loc.getYaw(); d.pitch = loc.getPitch();
        d.onGround = p.isOnGround();
        d.safeX = d.x; d.safeY = d.y; d.safeZ = d.z;
        d.safeYaw = loc.getYaw(); d.safePitch = loc.getPitch();
        d.clearMovementState();
        d.lastMoveNanos = now;
        d.lastPosAcceptNanos = now;
        d.teleportUntil = now + 300_000_000L;
        d.teleportWindowFlagged = false;
    }

    public Settings settings() { return settings; }
    public AlertService alerts() { return alerts; }
    public CheckManager checks() { return checks; }
    public CombatPunishService combatPunish() { return combatPunish; }

    public PlayerData data(Player p) { return players.get(p.getUniqueId()); }
    public PlayerData dataByEntityId(int id) { return byEntityId.get(id); }

    public void queue(Runnable r) { mainQueue.add(r); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        handleJoin(e.getPlayer());
    }

    private void handleJoin(Player p) {
        PlayerData d = new PlayerData(p);
        d.exempt = computeExempt(p);
        players.put(p.getUniqueId(), d);
        byEntityId.put(d.entityId, d);
        if (combatPunish != null) combatPunish.onJoin(d);
        snapshot(p, d);
        inject(p, d);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        uninject(p);
        PlayerData d = players.remove(p.getUniqueId());
        if (d != null) {
            byEntityId.remove(d.entityId);
            if (combatPunish != null) combatPunish.onQuit(d);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        PlayerData d = players.get(e.getPlayer().getUniqueId());
        if (d == null) return;
        Location to = e.getTo();
        long now = System.nanoTime();
        d.tpFromX = d.x; d.tpFromY = d.y; d.tpFromZ = d.z;
        d.tpX = to.getX(); d.tpY = to.getY(); d.tpZ = to.getZ();
        d.x = to.getX(); d.y = to.getY(); d.z = to.getZ();
        d.safeX = to.getX(); d.safeY = to.getY(); d.safeZ = to.getZ();
        d.safeYaw = to.getYaw(); d.safePitch = to.getPitch();
        d.teleportUntil = now + 300_000_000L;
        d.teleportWindowFlagged = false;
        d.clearMovementState();
        d.lastMoveNanos = now;
    }

    private void inject(Player p, PlayerData d) {
        try {
            EntityPlayer ep = ((CraftPlayer) p).getHandle();
            Channel channel = ep.playerConnection.networkManager.channel;
            if (channel == null) return;
            if (channel.pipeline().get(HANDLER_NAME) != null) {
                channel.pipeline().remove(HANDLER_NAME);
            }
            PacketInterceptor interceptor = new PacketInterceptor(this, d);
            if (channel.pipeline().get("packet_handler") != null) {
                channel.pipeline().addBefore("packet_handler", HANDLER_NAME, interceptor);
            } else {
                channel.pipeline().addLast(HANDLER_NAME, interceptor);
            }
        } catch (Throwable t) {
            getLogger().warning("Failed to inject " + p.getName() + ": " + t);
        }
    }

    private void uninject(Player p) {
        try {
            EntityPlayer ep = ((CraftPlayer) p).getHandle();
            Channel channel = ep.playerConnection.networkManager.channel;
            if (channel != null && channel.pipeline().get(HANDLER_NAME) != null) {
                channel.pipeline().remove(HANDLER_NAME);
            }
        } catch (Throwable ignored) {
            // player already disconnected
        }
    }

    /**
     * Immutable per-tick copy of entity boxes. The Netty thread must never walk
     * World.entityList itself, so right-click reach is measured against this snapshot.
     * Layout: minX, minY, minZ, maxX, maxY, maxZ.
     */
    private volatile Map<Integer, double[]> entitySnapshot = new HashMap<Integer, double[]>();

    public Map<Integer, double[]> entitySnapshot() {
        return entitySnapshot;
    }

    /** Only entities a client can right-click end up in the snapshot. */
    private static boolean clickable(org.bukkit.entity.Entity e) {
        return e instanceof org.bukkit.entity.LivingEntity
                || e instanceof org.bukkit.entity.Hanging
                || e instanceof org.bukkit.entity.Vehicle;
    }

    private void snapshotEntities() {
        Map<Integer, double[]> map = new HashMap<Integer, double[]>();
        for (World w : Bukkit.getWorlds()) {
            for (org.bukkit.entity.Entity e : w.getEntities()) {
                if (!clickable(e)) continue;
                // Real collision box: a fixed 0.8 x 1.2 box under-reported armour stands (1.975
                // tall) and ghasts (4 tall), so clicks from above slipped through the range check.
                AxisAlignedBB box;
                try {
                    box = ((org.bukkit.craftbukkit.v1_8_R3.entity.CraftEntity) e).getHandle().getBoundingBox();
                } catch (Throwable t) {
                    continue;
                }
                if (box == null) continue;
                map.put(e.getEntityId(), new double[]{box.a, box.b, box.c, box.d, box.e, box.f});
            }
        }
        entitySnapshot = map;
    }

    private void tick() {
        for (int i = 0; i < 400; i++) {
            Runnable r = mainQueue.poll();
            if (r == null) break;
            try {
                r.run();
            } catch (Throwable t) {
                getLogger().warning("task error: " + t);
            }
        }

        try {
            snapshotEntities();
        } catch (Throwable t) {
            getLogger().warning("entity snapshot error: " + t);
        }

        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerData d = players.get(p.getUniqueId());
            if (d == null) continue;
            try {
                snapshot(p, d);
                checks.tick(d);
            } catch (Throwable t) {
                getLogger().warning("tick error for " + p.getName() + ": " + t);
            }
        }
    }

    private void snapshot(Player p, PlayerData d) {
        int entityId = p.getEntityId();
        if (entityId != d.entityId) {
            byEntityId.remove(d.entityId);
            d.entityId = entityId;
            byEntityId.put(entityId, d);
        }
        d.dead = p.isDead();
        applyExempt(p, d, computeExempt(p));
        d.sprinting = p.isSprinting();
        d.sneaking = p.isSneaking();
        d.inVehicle = p.isInsideVehicle();
        d.allowFlight = p.getAllowFlight();
        d.foodLevel = p.getFoodLevel();
        d.ping = ((CraftPlayer) p).getHandle().ping;

        int speedAmp = -1;
        int jumpAmp = -1;
        for (PotionEffect effect : p.getActivePotionEffects()) {
            if (PotionEffectType.SPEED.equals(effect.getType())) speedAmp = effect.getAmplifier();
            else if (PotionEffectType.JUMP.equals(effect.getType())) jumpAmp = effect.getAmplifier();
        }
        d.speedAmp = speedAmp;
        d.jumpAmp = jumpAmp;

        Location loc = p.getLocation();
        World world = loc.getWorld();
        d.serverX = loc.getX();
        d.serverY = loc.getY();
        d.serverZ = loc.getZ();
        d.history.record(loc.getX(), loc.getY(), loc.getZ(), System.nanoTime());

        Block feet = loc.getBlock();
        Material feetType = feet.getType();
        d.inLiquid = isLiquid(feetType) || isLiquid(world.getBlockAt(loc.getBlockX(), loc.getBlockY() + 1, loc.getBlockZ()).getType());
        d.onLadder = feetType == Material.LADDER || feetType == Material.VINE
                || world.getBlockAt(loc.getBlockX(), loc.getBlockY() + 1, loc.getBlockZ()).getType() == Material.LADDER;

        Block below = world.getBlockAt(loc.getBlockX(), loc.getBlockY() - 1, loc.getBlockZ());
        d.supportY = supportTop(world, loc, feet, below);
        d.onIce = below.getType() == Material.ICE || below.getType() == Material.PACKED_ICE
                || feetType == Material.ICE || feetType == Material.PACKED_ICE;
        d.nearSlime = below.getType() == Material.SLIME_BLOCK || feetType == Material.SLIME_BLOCK;
        d.headBlocked = world.getBlockAt(loc.getBlockX(), loc.getBlockY() + 2, loc.getBlockZ()).getType().isSolid();

        int mask = 0;
        if (solidAt(world, loc.getX() + 0.7D, loc.getY() + 0.9D, loc.getZ())) mask |= 1;
        if (solidAt(world, loc.getX() - 0.7D, loc.getY() + 0.9D, loc.getZ())) mask |= 2;
        if (solidAt(world, loc.getX(), loc.getY() + 0.9D, loc.getZ() + 0.7D)) mask |= 4;
        if (solidAt(world, loc.getX(), loc.getY() + 0.9D, loc.getZ() - 0.7D)) mask |= 8;
        d.wallMask = mask;
    }

    private static double supportTop(World world, Location loc, Block feet, Block below) {
        double limit = loc.getY() + 0.1D;
        double top = Double.NaN;
        boolean nmsOk = false;
        // Real collision boxes first: chests (0.875), fences/walls (1.5), beds, farmland and
        // top-half slabs are not "solid full blocks", so a material check alone used to report
        // "no support" and turn a normal landing into a NoFall false positive.
        try {
            net.minecraft.server.v1_8_R3.World nms = ((CraftWorld) world).getHandle();
            double belowTop = collisionTop(nms, below.getX(), below.getY(), below.getZ());
            if (!Double.isNaN(belowTop)) {
                nmsOk = true;
                // A block the player is standing in (chest at feet level) must not outrank the
                // real floor underneath, so every candidate is validated on its own.
                if (belowTop <= limit) top = belowTop;
            }
            double feetTop = collisionTop(nms, feet.getX(), feet.getY(), feet.getZ());
            if (!Double.isNaN(feetTop)) {
                nmsOk = true;
                if (feetTop <= limit && (Double.isNaN(top) || feetTop > top)) top = feetTop;
            }
        } catch (Throwable ignored) {
            // fall through to the material approximation
        }
        if (!nmsOk) {
            double material = materialTop(feet, below, loc.getY());
            if (!Double.isNaN(material) && material <= limit) top = material;
        }
        return top;
    }

    /** Top of the block's actual collision box at this position; NaN when it has none. */
    private static double collisionTop(net.minecraft.server.v1_8_R3.World world, int x, int y, int z) {
        BlockPosition pos = new BlockPosition(x, y, z);
        IBlockData data = world.getType(pos);
        if (data == null) return Double.NaN;
        net.minecraft.server.v1_8_R3.Block block = data.getBlock();
        // 1.8 keeps one Block instance per type, so the cached min/max fields must be
        // rebuilt for this exact position before reading the box.
        block.updateShape(world, pos);
        AxisAlignedBB box = block.a(world, pos, data);
        return box == null ? Double.NaN : box.e;
    }

    /** Material-only approximation, used when NMS access fails for any reason. */
    private static double materialTop(Block feet, Block below, double playerY) {
        double top = Double.NaN;
        if (below.getType().isSolid()) top = below.getY() + 1.0D;
        Material ft = feet.getType();
        if (ft.isSolid()) {
            double fTop;
            if (ft == Material.STEP || ft == Material.WOOD_STEP) {
                fTop = feet.getY() + ((feet.getData() & 8) != 0 ? 1.0D : 0.5D);
            } else if (ft.name().contains("STAIRS")) {
                double upper = feet.getY() + 1.0D;
                double lower = feet.getY() + 0.5D;
                fTop = Math.abs(playerY - upper) < Math.abs(playerY - lower) ? upper : lower;
            } else {
                fTop = feet.getY() + 1.0D;
            }
            if (Double.isNaN(top) || fTop > top) top = fTop;
        }
        return top;
    }

    private static boolean isLiquid(Material m) {
        return m == Material.WATER || m == Material.STATIONARY_WATER
                || m == Material.LAVA || m == Material.STATIONARY_LAVA;
    }

    private static boolean solidAt(World world, double x, double y, double z) {
        Block b = world.getBlockAt((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        return b.getType().isSolid();
    }

    /** Teleports the player back to the last accepted position. Main thread only. */
    public void requestSetback(final PlayerData d) {
        if (!settings.setback) return;
        long now = System.currentTimeMillis();
        if (now - d.lastSetbackMs < 400L) return;
        d.lastSetbackMs = now;
        final double x = d.safeX, y = d.safeY, z = d.safeZ;
        final float yaw = d.safeYaw, pitch = d.safePitch;
        queue(new Runnable() {
            @Override
            public void run() {
                Player p = d.player();
                if (p == null || !p.isOnline() || p.isInsideVehicle() || p.getAllowFlight()) return;
                if (d.exempt) return;
                d.x = x; d.y = y; d.z = z;
                d.clearMovementState();
                d.lastMoveNanos = System.nanoTime();
                p.teleport(new Location(p.getWorld(), x, y, z, yaw, pitch));
            }
        });
    }

    // ------------------------------------------------------------------ command

    private final class CommandHandler implements org.bukkit.command.CommandExecutor {
        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!sender.hasPermission("gediaoac.admin")) {
                sender.sendMessage(ChatColor.RED + "No permission.");
                return true;
            }
            if (args.length == 0) {
                sender.sendMessage(ChatColor.YELLOW + "/gediaoac reload|alerts|status [player]|debug [player]");
                return true;
            }
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("reload")) {
                reloadSettings();
                sender.sendMessage(ChatColor.GREEN + "gediaoAC reloaded.");
                return true;
            }
            if (sub.equals("alerts")) {
                if (!(sender instanceof Player)) {
                    sender.sendMessage(ChatColor.RED + "Only players can toggle personal alerts.");
                    return true;
                }
                boolean on = alerts.toggle(((Player) sender).getUniqueId());
                sender.sendMessage(ChatColor.GREEN + "Alerts " + (on ? "enabled" : "muted") + " for you.");
                return true;
            }
            if (sub.equals("status")) {
                if (args.length >= 2) {
                    Player p = Bukkit.getPlayerExact(args[1]);
                    if (p == null) {
                        sender.sendMessage(ChatColor.RED + "Player not online.");
                        return true;
                    }
                    sendStatus(sender, p, players.get(p.getUniqueId()));
                } else {
                    for (Player p : Bukkit.getOnlinePlayers()) {
                        sendStatus(sender, p, players.get(p.getUniqueId()));
                    }
                }
                return true;
            }
            if (sub.equals("debug") && args.length >= 2) {
                Player p = Bukkit.getPlayerExact(args[1]);
                PlayerData d = p == null ? null : players.get(p.getUniqueId());
                if (d == null) {
                    sender.sendMessage(ChatColor.RED + "Player not online.");
                    return true;
                }
                sender.sendMessage(ChatColor.GRAY + d.name + " pos=" + fmt(d.x) + "," + fmt(d.y) + "," + fmt(d.z)
                        + " air=" + d.airTicks + " ground=" + d.onGround + " liquid=" + d.inLiquid
                        + " ladder=" + d.onLadder + " ice=" + d.onIce + " vehicle=" + d.inVehicle
                        + " credit=" + fmt(d.speedCredit) + " ping=" + d.ping
                        + " exempt=" + d.exempt + " tp=" + (d.teleportUntil > 0) + " vel=" + d.velocity.pending);
                return true;
            }
            sender.sendMessage(ChatColor.YELLOW + "/gediaoac reload|alerts|status [player]|debug [player]");
            return true;
        }

        private void sendStatus(CommandSender sender, Player p, PlayerData d) {
            if (d == null) return;
            StringBuilder sb = new StringBuilder();
            sb.append(ChatColor.GRAY).append(d.name);
            if (d.exempt) sb.append(" &a[EXEMPT]");
            sb.append(" &7VL:");
            boolean any = false;
            for (Map.Entry<String, PlayerData.Violation> e : d.violations().entrySet()) {
                int c = e.getValue().count;
                if (c > 0) {
                    sb.append(" &e").append(e.getKey()).append("=&c").append(c);
                    any = true;
                }
            }
            if (!any) sb.append(" &a0");
            sb.append(" &7punish=&eLv").append(d.combatPunish.level())
                    .append("&7(").append(d.combatPunish.strikes()).append("/").append(d.combatPunish.threshold()).append(")");
            long now = System.currentTimeMillis();
            long half = d.combatPunish.halfRemainingMs(now);
            long iframe = d.combatPunish.iframeRemainingMs(now);
            if (half > 0L) sb.append(" &7dmgHalf=&c").append(half / 1000L).append("s");
            if (iframe > 0L) sb.append(" &7iframe=&c").append(iframe / 1000L).append("s");
            sender.sendMessage(AlertService.color(sb.toString()));
        }

        private String fmt(double v) {
            return String.format("%.2f", v);
        }
    }
}
