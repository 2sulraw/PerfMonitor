package com.example.perfmonitor;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.ServerTickManager;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class PerfMonitor extends JavaPlugin implements Listener {

    private static final long NANOS_PER_SECOND = 1_000_000_000L;

    private BukkitTask tickTask;
    private BukkitTask cleanTask;
    private BukkitTask hudTask;
    private final Set<UUID> hudPlayers = new HashSet<>();

    private long windowStart;
    private long windowTicks;
    private long lastTick;
    private long worstGap;

    private volatile double lastTps = 20.0;
    private volatile double lastWorstGapMs = 0.0;

    private double warnTps;
    private long warnIntervalNanos;
    private long lastWarnNanos;

    private SparkIntegration spark;
    private int sparkRetryTicks;
    private boolean loggedRealMspt;

    public record WorldStat(String name, int entities, int chunks) {}

    public record PerfStats(
            double tps,
            boolean healthy,
            float targetTickRate,
            Double sparkTps,
            double[] sparkMspt,
            long usedMb,
            long maxMb,
            int memPct,
            int chunks,
            int totalEntities,
            int items,
            int orbs,
            Map<EntityType, Integer> topTypes,
            List<WorldStat> worlds,
            double worstGapMs) {}

    @Override
    public void onEnable() {
        saveDefaultConfig();
        warnTps = getConfig().getDouble("monitor.warn-tps", 15.0);
        warnIntervalNanos = getConfig().getLong("monitor.warn-interval-seconds", 30L) * NANOS_PER_SECOND;

        Bukkit.getPluginManager().registerEvents(this, this);

        ensureSpark();
        if (spark == null) {
            getLogger().info("spark API not ready yet - will keep trying");
        }

        if (getConfig().getBoolean("monitor.enabled", true)) {
            tickTask = Bukkit.getScheduler().runTaskTimer(this, this::onTick, 1L, 1L);
        }
        if (getConfig().getBoolean("auto-clean.enabled", false)) {
            long period = getConfig().getLong("auto-clean.interval-seconds", 300L) * 20L;
            cleanTask = Bukkit.getScheduler().runTaskTimer(this, () -> clean(false, null), period, period);
        }
        hudTask = Bukkit.getScheduler().runTaskTimer(this, this::updateHud, 20L, 10L);
        getLogger().info("PerfMonitor enabled");
    }

    @Override
    public void onDisable() {
        if (tickTask != null) tickTask.cancel();
        if (cleanTask != null) cleanTask.cancel();
        if (hudTask != null) hudTask.cancel();
        for (UUID id : hudPlayers) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                player.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(""));
            }
        }
        hudPlayers.clear();
        getLogger().info("PerfMonitor disabled");
    }

    private void ensureSpark() {
        if (spark != null) {
            return;
        }
        try {
            spark = new SparkIntegration();
            getLogger().info("Hooked into spark API");
        } catch (Throwable t) {
            spark = null;
        }
    }

    private void onTick() {
        if (spark == null && ++sparkRetryTicks >= 20) {
            sparkRetryTicks = 0;
            ensureSpark();
        }

        ServerTickManager tm = Bukkit.getServerTickManager();
        if (tm != null && !tm.isRunningNormally()) {
            lastTick = 0L;
            windowStart = 0L;
            windowTicks = 0L;
            worstGap = 0L;
            return;
        }

        long now = System.nanoTime();
        if (lastTick != 0L) {
            long gap = now - lastTick;
            if (gap > worstGap) {
                worstGap = gap;
            }
        }
        lastTick = now;

        if (windowStart == 0L) {
            windowStart = now;
            return;
        }

        windowTicks++;
        long elapsed = now - windowStart;
        if (elapsed < NANOS_PER_SECOND) {
            return;
        }

        double seconds = elapsed / (double) NANOS_PER_SECOND;
        lastTps = windowTicks / seconds;
        lastWorstGapMs = worstGap / 1_000_000.0;

        boolean logGap = getConfig().getBoolean("monitor.log-worst-gap", true);
        if (logGap && lastTps < warnTps && now - lastWarnNanos >= warnIntervalNanos) {
            lastWarnNanos = now;
            getLogger().warning(String.format(
                    "TPS %.2f (target %.0f), approx %.1f ms/tick, worst tick gap %.0f ms",
                    lastTps, targetTickRate(), approximateMspt(lastTps), lastWorstGapMs));
        }

        if (spark != null && !loggedRealMspt) {
            double[] m = spark.mspt();
            if (m != null) {
                loggedRealMspt = true;
                getLogger().info(String.format(
                        "Real MSPT available via spark (%.1f ms avg / %.1f ms max)", m[0], m[1]));
            }
        }

        windowStart = now;
        windowTicks = 0L;
        worstGap = 0L;
    }

    private float targetTickRate() {
        ServerTickManager tm = Bukkit.getServerTickManager();
        return tm == null ? 20f : tm.getTickRate();
    }

    private static double approximateMspt(double tps) {
        return tps < 0.001 ? 0.0 : 1000.0 / tps;
    }

    public PerfStats collectStats() {
        ensureSpark();

        Runtime rt = Runtime.getRuntime();
        long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L);
        long maxMb = rt.maxMemory() / (1024L * 1024L);
        int memPct = maxMb <= 0 ? 0 : (int) (usedMb * 100L / maxMb);

        int totalEntities = 0;
        int items = 0;
        int orbs = 0;
        int chunks = 0;
        Map<EntityType, Integer> types = new EnumMap<>(EntityType.class);
        List<WorldStat> worlds = new ArrayList<>();

        for (World world : Bukkit.getWorlds()) {
            List<Entity> entities = world.getEntities();
            int worldChunks = world.getLoadedChunks().length;
            chunks += worldChunks;
            totalEntities += entities.size();
            for (Entity e : entities) {
                types.merge(e.getType(), 1, Integer::sum);
                if (e instanceof Item) {
                    items++;
                } else if (e instanceof ExperienceOrb) {
                    orbs++;
                }
            }
            worlds.add(new WorldStat(world.getName(), entities.size(), worldChunks));
        }

        double[] sparkMspt = spark == null ? null : spark.mspt();
        Double sparkTps = spark == null ? null : spark.tps();
        double tps = (sparkTps != null && sparkTps > 0.0) ? sparkTps : lastTps;
        boolean healthy = tps >= 19.5;

        return new PerfStats(tps, healthy, targetTickRate(), sparkTps, sparkMspt,
                usedMb, maxMb, memPct, chunks, totalEntities, items, orbs,
                types, worlds, lastWorstGapMs);
    }

    public boolean isHudEnabled(Player player) {
        return hudPlayers.contains(player.getUniqueId());
    }

    public void toggleHud(Player player) {
        UUID id = player.getUniqueId();
        if (hudPlayers.remove(id)) {
            player.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(""));
            player.sendMessage(ChatColor.GRAY + "Live HUD " + ChatColor.RED + "disabled" + ChatColor.GRAY + ".");
        } else {
            hudPlayers.add(id);
            player.sendMessage(ChatColor.GRAY + "Live HUD " + ChatColor.GREEN + "enabled"
                    + ChatColor.GRAY + " (only for you).");
            sendHud(player);
        }
    }

    private void updateHud() {
        if (hudPlayers.isEmpty()) {
            return;
        }
        String line = hudLine();
        for (Iterator<UUID> it = hudPlayers.iterator(); it.hasNext(); ) {
            Player player = Bukkit.getPlayer(it.next());
            if (player == null || !player.isOnline()) {
                it.remove();
                continue;
            }
            player.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(line));
        }
    }

    private void sendHud(Player player) {
        player.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(hudLine()));
    }

    private String hudLine() {
        double tps = lastTps;
        Double sparkTps = spark == null ? null : spark.tps();
        if (sparkTps != null && sparkTps > 0.0) {
            tps = sparkTps;
        }
        double[] mspt = spark == null ? null : spark.mspt();

        Runtime rt = Runtime.getRuntime();
        long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L);
        long maxMb = rt.maxMemory() / (1024L * 1024L);
        int memPct = maxMb <= 0 ? 0 : (int) (usedMb * 100L / maxMb);

        ChatColor tpsColor = tps >= 19.5 ? ChatColor.GREEN : (tps >= warnTps ? ChatColor.YELLOW : ChatColor.RED);
        ChatColor memColor = memPct < 80 ? ChatColor.GREEN : (memPct < 90 ? ChatColor.YELLOW : ChatColor.RED);
        ChatColor gapColor = lastWorstGapMs > 1000 ? ChatColor.RED : (lastWorstGapMs > 100 ? ChatColor.YELLOW : ChatColor.GRAY);

        StringBuilder sb = new StringBuilder();
        sb.append(ChatColor.GOLD).append("⚡ ").append(tpsColor).append(String.format("%.1f", tps)).append(" TPS");
        if (mspt != null) {
            ChatColor msptColor = mspt[0] <= 50.0 ? ChatColor.GREEN : (mspt[0] <= 100.0 ? ChatColor.YELLOW : ChatColor.RED);
            sb.append(ChatColor.DARK_GRAY).append(" | ").append(msptColor)
                    .append(String.format("%.1f", mspt[0])).append(" ms");
        } else {
            sb.append(ChatColor.DARK_GRAY).append(" | ").append(ChatColor.GRAY).append("ms n/a");
        }
        sb.append(ChatColor.DARK_GRAY).append(" | ").append(memColor)
                .append(usedMb).append('/').append(maxMb).append(" MB");
        sb.append(ChatColor.DARK_GRAY).append(" | ").append(gapColor)
                .append("gap ").append(String.format("%.0f", lastWorstGapMs)).append(" ms");
        return sb.toString();
    }

    private void sendReport(CommandSender sender) {
        PerfStats s = collectStats();

        ChatColor tpsColor = s.tps() >= 19.5 ? ChatColor.GREEN : (s.tps() >= warnTps ? ChatColor.YELLOW : ChatColor.RED);
        ChatColor memColor = s.memPct() < 80 ? ChatColor.GREEN : (s.memPct() < 90 ? ChatColor.YELLOW : ChatColor.RED);
        ChatColor gapColor = s.worstGapMs() > 1000 ? ChatColor.RED : (s.worstGapMs() > 100 ? ChatColor.YELLOW : ChatColor.GRAY);
        String divider = ChatColor.DARK_GRAY + "▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬";

        sender.sendMessage(ChatColor.GOLD + "" + ChatColor.BOLD + "⚡ Performance Monitor " + ChatColor.RESET + ChatColor.DARK_GRAY + "| performance report");
        sender.sendMessage(divider);
        sender.sendMessage(ChatColor.YELLOW + "⚡ TPS " + ChatColor.DARK_GRAY + "» " + tpsColor + String.format("%.2f", s.tps())
                + ChatColor.GRAY + " / " + ChatColor.WHITE + String.format("%.0f", s.targetTickRate())
                + "   " + (s.healthy() ? ChatColor.GREEN + "✔ HEALTHY" : ChatColor.RED + "✖ LAGGING")
                + (s.sparkTps() != null ? ChatColor.DARK_GRAY + " (spark)" : ""));

        if (s.sparkMspt() != null) {
            double avg = s.sparkMspt()[0];
            double max = s.sparkMspt()[1];
            ChatColor msptColor = avg <= 50.0 ? ChatColor.GREEN : (avg <= 100.0 ? ChatColor.YELLOW : ChatColor.RED);
            sender.sendMessage(ChatColor.YELLOW + "✦ MSPT " + ChatColor.DARK_GRAY + "» " + msptColor + String.format("%.1f ms", avg)
                    + ChatColor.GRAY + " avg / " + ChatColor.WHITE + String.format("%.1f ms", max) + ChatColor.GRAY + " max "
                    + ChatColor.DARK_GRAY + "(spark)");
        } else {
            String msptPart = s.healthy()
                    ? ChatColor.GRAY + "n/a"
                    : ChatColor.WHITE + String.format("%.1f ms", approximateMspt(s.tps())) + ChatColor.GRAY + " (est.)";
            boolean paperLike = Bukkit.getName().toLowerCase().contains("paper");
            String note = spark == null
                    ? "(spark not hooked)"
                    : (paperLike ? "(waiting for spark MSPT sample)" : "(Spigot: real MSPT needs Paper)");
            sender.sendMessage(ChatColor.YELLOW + "✦ MSPT " + ChatColor.DARK_GRAY + "» " + msptPart
                    + ChatColor.DARK_GRAY + "   |   " + ChatColor.YELLOW + "Worst gap " + ChatColor.DARK_GRAY + "» "
                    + gapColor + String.format("%.0f ms", s.worstGapMs())
                    + ChatColor.DARK_GRAY + "   " + note);
        }
        sender.sendMessage(ChatColor.YELLOW + "❤ Memory " + ChatColor.DARK_GRAY + "» " + memColor + s.usedMb() + " MB"
                + ChatColor.GRAY + " / " + ChatColor.WHITE + s.maxMb() + " MB " + ChatColor.DARK_GRAY + "(" + s.memPct() + "%)");
        sender.sendMessage(ChatColor.YELLOW + "● Chunks " + ChatColor.DARK_GRAY + "» " + ChatColor.WHITE + s.chunks()
                + ChatColor.DARK_GRAY + "   |   " + ChatColor.YELLOW + "Entities " + ChatColor.DARK_GRAY + "» " + ChatColor.WHITE + s.totalEntities()
                + ChatColor.GRAY + " (items " + ChatColor.AQUA + s.items() + ChatColor.GRAY + ", orbs " + ChatColor.AQUA + s.orbs() + ChatColor.GRAY + ")");
        sender.sendMessage(ChatColor.YELLOW + "☠ Top entities " + ChatColor.DARK_GRAY + "» " + ChatColor.WHITE + topTypes(s.topTypes(), 5));

        StringBuilder worldLines = new StringBuilder();
        for (WorldStat w : s.worlds()) {
            worldLines.append("\n  ").append(ChatColor.DARK_AQUA).append("➤ ")
                    .append(ChatColor.AQUA).append(w.name())
                    .append(ChatColor.GRAY).append("  ").append(w.entities()).append(" entities")
                    .append(ChatColor.DARK_GRAY).append("  |  ").append(w.chunks()).append(" chunks");
        }
        sender.sendMessage(ChatColor.YELLOW + "★ Worlds" + worldLines);
    }

    private static String topTypes(Map<EntityType, Integer> types, int limit) {
        if (types.isEmpty()) {
            return "none";
        }
        List<Map.Entry<EntityType, Integer>> list = new ArrayList<>(types.entrySet());
        list.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size() && i < limit; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(list.get(i).getKey()).append(' ').append(list.get(i).getValue());
        }
        return sb.toString();
    }

    public void clean(boolean force, CommandSender sender) {
        int maxAgeTicks = getConfig().getInt("auto-clean.item-max-age-seconds", 300) * 20;
        boolean removeOrbs = getConfig().getBoolean("auto-clean.remove-xp-orbs", true);

        List<Entity> toRemove = new ArrayList<>();
        int scannedItems = 0;
        int scannedOrbs = 0;
        for (World world : Bukkit.getWorlds()) {
            for (Entity e : world.getEntities()) {
                if (e instanceof Item item) {
                    scannedItems++;
                    if (force || item.getTicksLived() >= maxAgeTicks) {
                        toRemove.add(e);
                    }
                } else if (removeOrbs && e instanceof ExperienceOrb orb) {
                    scannedOrbs++;
                    if (force || orb.getTicksLived() >= maxAgeTicks) {
                        toRemove.add(e);
                    }
                }
            }
        }

        int removedItems = 0;
        int removedOrbs = 0;
        for (Entity e : toRemove) {
            if (e instanceof Item) {
                removedItems++;
            } else if (e instanceof ExperienceOrb) {
                removedOrbs++;
            }
            e.remove();
        }

        String message = String.format("Removed %d items and %d xp orbs (scanned %d items / %d orbs, force=%s)",
                removedItems, removedOrbs, scannedItems, scannedOrbs, force);
        getLogger().info(message);
        if (sender != null) {
            sender.sendMessage(ChatColor.GREEN + "✔ " + ChatColor.WHITE + "Removed "
                    + ChatColor.AQUA + removedItems + ChatColor.WHITE + " items and "
                    + ChatColor.AQUA + removedOrbs + ChatColor.WHITE + " xp orbs");
            if (!force && removedItems + removedOrbs == 0) {
                if (scannedItems + scannedOrbs == 0) {
                    sender.sendMessage(ChatColor.GRAY + "No dropped items or XP orbs found in loaded chunks.");
                } else {
                    sender.sendMessage(ChatColor.GRAY + "Found " + (scannedItems + scannedOrbs)
                            + " but none older than " + (maxAgeTicks / 20) + "s. Use "
                            + ChatColor.YELLOW + "/perfmonitor clean force" + ChatColor.GRAY + " to remove all.");
                }
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        hudPlayers.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        var holder = event.getInventory().getHolder();
        if (holder instanceof PerfMonitorGui gui) {
            event.setCancelled(true);
            if (event.getClickedInventory() == event.getInventory() && event.getWhoClicked() instanceof Player player) {
                gui.handleClick(player, event.getRawSlot());
            }
        } else if (holder instanceof LagInspectorGui gui) {
            event.setCancelled(true);
            if (event.getClickedInventory() == event.getInventory() && event.getWhoClicked() instanceof Player player) {
                gui.handleClick(player, event.getRawSlot());
            }
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        var holder = event.getInventory().getHolder();
        if (holder instanceof PerfMonitorGui || holder instanceof LagInspectorGui) {
            event.setCancelled(true);
        }
    }

    public boolean canReport(CommandSender sender) {
        return has(sender, "perfmonitor.report", "perfmonitor.use");
    }

    public boolean canClean(CommandSender sender) {
        return has(sender, "perfmonitor.clean");
    }

    public boolean canForceClean(CommandSender sender) {
        return has(sender, "perfmonitor.clean.force");
    }

    public boolean canUseGui(CommandSender sender) {
        return has(sender, "perfmonitor.gui", "perfmonitor.use");
    }

    public boolean canInspect(CommandSender sender) {
        return has(sender, "perfmonitor.gui.inspect");
    }

    public boolean canUseHud(CommandSender sender) {
        return has(sender, "perfmonitor.hud", "perfmonitor.use");
    }

    private static boolean has(CommandSender sender, String node, String... parents) {
        if (sender.hasPermission(node) || sender.hasPermission("perfmonitor.admin")
                || sender.hasPermission("perfmonitor.*")) {
            return true;
        }
        for (String parent : parents) {
            if (sender.hasPermission(parent)) {
                return true;
            }
        }
        return false;
    }

    public static void noPermission(CommandSender sender, String node) {
        sender.sendMessage(ChatColor.RED + "✖ You need " + ChatColor.YELLOW + node
                + ChatColor.RED + " to do that.");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String name = command.getName().toLowerCase();
        if (!name.equals("perfmonitor")) {
            return false;
        }

        if (args.length > 0 && args[0].equalsIgnoreCase("gui")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(ChatColor.RED + "✖ The GUI is only available to players.");
                return true;
            }
            if (!canUseGui(player)) {
                noPermission(player, "perfmonitor.gui");
                return true;
            }
            new PerfMonitorGui(this).open(player);
            return true;
        }

        String sub = args.length == 0 ? "report" : args[0].toLowerCase();
        switch (sub) {
            case "report" -> {
                if (!canReport(sender)) {
                    noPermission(sender, "perfmonitor.report");
                    return true;
                }
                sendReport(sender);
            }
            case "clean" -> {
                boolean force = args.length > 1 && args[1].equalsIgnoreCase("force");
                if (force) {
                    if (!canForceClean(sender)) {
                        noPermission(sender, "perfmonitor.clean.force");
                        return true;
                    }
                } else if (!canClean(sender)) {
                    noPermission(sender, "perfmonitor.clean");
                    return true;
                }
                clean(force, sender);
            }
            case "help" -> {
                sender.sendMessage(ChatColor.GOLD + "" + ChatColor.BOLD + "⚡ Performance Monitor " + ChatColor.RESET + ChatColor.DARK_GRAY + "commands");
                sender.sendMessage(ChatColor.YELLOW + "  /perfmonitor " + ChatColor.GRAY + "- performance report");
                sender.sendMessage(ChatColor.YELLOW + "  /perfmonitor clean [force] " + ChatColor.GRAY + "- remove old items and xp orbs");
                sender.sendMessage(ChatColor.YELLOW + "  /perfmonitor gui " + ChatColor.GRAY + "- open the performance GUI");
            }
            default -> sender.sendMessage(ChatColor.RED + "✖ Unknown subcommand. Try " + ChatColor.YELLOW + "/perfmonitor help");
        }
        return true;
    }
}
