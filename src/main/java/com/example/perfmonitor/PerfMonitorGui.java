package com.example.perfmonitor;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class PerfMonitorGui implements InventoryHolder {

    private static final int SIZE = 54;

    private static final int SLOT_TPS = 10;
    private static final int SLOT_MSPT = 12;
    private static final int SLOT_MEM = 14;
    private static final int SLOT_CHUNKS = 19;
    private static final int SLOT_ENTITIES = 21;
    private static final int SLOT_ITEMS = 23;
    private static final int SLOT_ORBS = 28;
    private static final int SLOT_GAP = 30;
    private static final int SLOT_WORLDS = 32;
    private static final int SLOT_INFO = 40;
    private static final int SLOT_REFRESH = 45;
    private static final int SLOT_CLEAN = 49;
    private static final int SLOT_INSPECT = 50;
    private static final int SLOT_HUD = 51;
    private static final int SLOT_CLOSE = 53;

    private final PerfMonitor plugin;
    private final Inventory inventory;
    private boolean confirmClean;
    private Player viewer;

    public PerfMonitorGui(PerfMonitor plugin) {
        this.plugin = plugin;
        this.inventory = Bukkit.createInventory(this, SIZE,
                ChatColor.DARK_AQUA + "" + ChatColor.BOLD + "⚡ Performance Monitor");
        render();
    }

    public void open(Player player) {
        this.viewer = player;
        render();
        player.openInventory(inventory);
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public void handleClick(Player player, int slot) {
        if (slot == SLOT_CLEAN && !plugin.canForceClean(player)) {
            PerfMonitor.noPermission(player, "perfmonitor.clean.force");
            return;
        }
        if (slot == SLOT_INSPECT && !plugin.canInspect(player)) {
            PerfMonitor.noPermission(player, "perfmonitor.gui.inspect");
            return;
        }
        if (slot == SLOT_HUD && !plugin.canUseHud(player)) {
            PerfMonitor.noPermission(player, "perfmonitor.hud");
            return;
        }
        if (slot != SLOT_CLEAN) {
            confirmClean = false;
        }
        switch (slot) {
            case SLOT_REFRESH -> render();
            case SLOT_CLEAN -> {
                if (confirmClean) {
                    confirmClean = false;
                    plugin.clean(true, player);
                } else {
                    confirmClean = true;
                }
                render();
            }
            case SLOT_INSPECT -> new LagInspectorGui(plugin).open(player);
            case SLOT_HUD -> {
                plugin.toggleHud(player);
                render();
            }
            case SLOT_CLOSE -> player.closeInventory();
            default -> { }
        }
    }

    public void render() {
        PerfMonitor.PerfStats s = plugin.collectStats();
        inventory.clear();

        ItemStack filler = item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < SIZE; i++) {
            inventory.setItem(i, filler.clone());
        }

        ChatColor tpsColor = s.tps() >= 19.5 ? ChatColor.GREEN : (s.tps() >= 15.0 ? ChatColor.YELLOW : ChatColor.RED);
        ChatColor memColor = s.memPct() < 80 ? ChatColor.GREEN : (s.memPct() < 90 ? ChatColor.YELLOW : ChatColor.RED);
        ChatColor gapColor = s.worstGapMs() > 1000 ? ChatColor.RED : (s.worstGapMs() > 100 ? ChatColor.YELLOW : ChatColor.GRAY);

        List<String> tpsLore = new ArrayList<>();
        tpsLore.add(ChatColor.GRAY + "Current: " + tpsColor + String.format("%.2f", s.tps())
                + ChatColor.GRAY + " / " + ChatColor.WHITE + String.format("%.0f", s.targetTickRate()));
        tpsLore.add(s.healthy() ? ChatColor.GREEN + "✔ HEALTHY" : ChatColor.RED + "✖ LAGGING");
        if (s.sparkTps() != null) {
            tpsLore.add(ChatColor.DARK_GRAY + "source: spark");
        }
        inventory.setItem(SLOT_TPS, item(Material.CLOCK, ChatColor.YELLOW + "" + ChatColor.BOLD + "TPS", tpsLore));

        List<String> msptLore = new ArrayList<>();
        if (s.sparkMspt() != null) {
            double avg = s.sparkMspt()[0];
            double max = s.sparkMspt()[1];
            ChatColor msptColor = avg <= 50.0 ? ChatColor.GREEN : (avg <= 100.0 ? ChatColor.YELLOW : ChatColor.RED);
            msptLore.add(ChatColor.GRAY + "Average: " + msptColor + String.format("%.1f ms", avg));
            msptLore.add(ChatColor.GRAY + "Maximum: " + ChatColor.WHITE + String.format("%.1f ms", max));
            msptLore.add(ChatColor.DARK_GRAY + "source: spark");
        } else {
            msptLore.add(ChatColor.GRAY + "Not available");
            msptLore.add(ChatColor.DARK_GRAY + (s.sparkTps() != null
                    ? "Spark MSPT needs Paper"
                    : "Spark not hooked"));
        }
        inventory.setItem(SLOT_MSPT, item(Material.REDSTONE, ChatColor.YELLOW + "" + ChatColor.BOLD + "MSPT", msptLore));

        List<String> memLore = List.of(
                ChatColor.GRAY + "Used: " + memColor + s.usedMb() + " MB",
                ChatColor.GRAY + "Max: " + ChatColor.WHITE + s.maxMb() + " MB",
                ChatColor.GRAY + "Usage: " + memColor + s.memPct() + "%");
        inventory.setItem(SLOT_MEM, item(Material.PAPER, ChatColor.YELLOW + "" + ChatColor.BOLD + "Memory", memLore));

        inventory.setItem(SLOT_CHUNKS, item(Material.GRASS_BLOCK, ChatColor.YELLOW + "" + ChatColor.BOLD + "Chunks",
                List.of(ChatColor.GRAY + "Loaded: " + ChatColor.WHITE + s.chunks())));

        List<String> entLore = new ArrayList<>();
        entLore.add(ChatColor.GRAY + "Total: " + ChatColor.WHITE + s.totalEntities());
        entLore.add(ChatColor.GRAY + "Top types:");
        for (Map.Entry<EntityType, Integer> e : top(s.topTypes(), 5)) {
            entLore.add(ChatColor.DARK_GRAY + " • " + ChatColor.WHITE + e.getKey()
                    + ChatColor.GRAY + " x" + e.getValue());
        }
        inventory.setItem(SLOT_ENTITIES, item(Material.ROTTEN_FLESH, ChatColor.YELLOW + "" + ChatColor.BOLD + "Entities", entLore));

        inventory.setItem(SLOT_ITEMS, item(Material.ITEM_FRAME, ChatColor.YELLOW + "" + ChatColor.BOLD + "Dropped items",
                List.of(ChatColor.GRAY + "Items: " + ChatColor.WHITE + s.items())));

        inventory.setItem(SLOT_ORBS, item(Material.EXPERIENCE_BOTTLE, ChatColor.YELLOW + "" + ChatColor.BOLD + "XP orbs",
                List.of(ChatColor.GRAY + "Orbs: " + ChatColor.WHITE + s.orbs())));

        inventory.setItem(SLOT_GAP, item(Material.COMPARATOR, ChatColor.YELLOW + "" + ChatColor.BOLD + "Worst tick gap",
                List.of(ChatColor.GRAY + "Last second: " + gapColor + String.format("%.0f ms", s.worstGapMs()))));

        List<String> worldLore = new ArrayList<>();
        for (PerfMonitor.WorldStat w : s.worlds()) {
            worldLore.add(ChatColor.AQUA + w.name() + ChatColor.GRAY + "  "
                    + w.entities() + " entities / " + w.chunks() + " chunks");
        }
        if (worldLore.isEmpty()) {
            worldLore.add(ChatColor.GRAY + "No worlds loaded");
        }
        inventory.setItem(SLOT_WORLDS, item(Material.BOOK, ChatColor.YELLOW + "" + ChatColor.BOLD + "Worlds", worldLore));

        inventory.setItem(SLOT_INFO, item(Material.COMPASS, ChatColor.YELLOW + "" + ChatColor.BOLD + "Performance Monitor",
                List.of(ChatColor.GRAY + "Monitoring via " + ChatColor.WHITE + (s.sparkTps() != null ? "Spark" : "built-in"),
                        ChatColor.DARK_GRAY + "Use /perfmonitor for the chat report")));

        inventory.setItem(SLOT_REFRESH, item(Material.LIME_DYE, ChatColor.GREEN + "" + ChatColor.BOLD + "Refresh",
                List.of(ChatColor.GRAY + "Click to update stats")));
        if (confirmClean) {
            inventory.setItem(SLOT_CLEAN, item(Material.REDSTONE_BLOCK,
                    ChatColor.RED + "" + ChatColor.BOLD + "Confirm clean all",
                    List.of(ChatColor.RED + "Removes ALL dropped items & XP orbs",
                            ChatColor.GRAY + "Click again to confirm",
                            ChatColor.DARK_GRAY + "Click anything else to cancel")));
        } else {
            inventory.setItem(SLOT_CLEAN, item(Material.CAULDRON,
                    ChatColor.GOLD + "" + ChatColor.BOLD + "Clean all",
                    List.of(ChatColor.GRAY + "Removes ALL dropped items & XP orbs",
                            ChatColor.DARK_GRAY + "Click twice to confirm")));
        }
        inventory.setItem(SLOT_INSPECT, item(Material.SPYGLASS, ChatColor.AQUA + "" + ChatColor.BOLD + "Lag inspector",
                List.of(ChatColor.GRAY + "Top 10 chunks & entity types",
                        ChatColor.GRAY + "Click-to-teleport hotspots",
                        ChatColor.GREEN + "Click to open")));
        boolean hudOn = viewer != null && plugin.isHudEnabled(viewer);
        inventory.setItem(SLOT_HUD, item(hudOn ? Material.LIME_DYE : Material.GRAY_DYE,
                ChatColor.AQUA + "" + ChatColor.BOLD + "Live HUD",
                List.of(ChatColor.GRAY + "Status: " + (hudOn ? ChatColor.GREEN + "ON" : ChatColor.RED + "OFF"),
                        ChatColor.GRAY + "Per-player action bar",
                        ChatColor.GREEN + "Click to toggle")));
        inventory.setItem(SLOT_CLOSE, item(Material.BARRIER, ChatColor.RED + "" + ChatColor.BOLD + "Close",
                List.of(ChatColor.GRAY + "Click to close")));
    }

    private static List<Map.Entry<EntityType, Integer>> top(Map<EntityType, Integer> types, int limit) {
        List<Map.Entry<EntityType, Integer>> list = new ArrayList<>(types.entrySet());
        list.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        return list.subList(0, Math.min(limit, list.size()));
    }

    private static ItemStack item(Material material, String name, List<String> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            meta.setLore(lore);
            stack.setItemMeta(meta);
        }
        return stack;
    }
}
