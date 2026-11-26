package com.example.perfmonitor;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public final class LagInspectorGui implements InventoryHolder {

    private enum Mode { CHUNKS, ENTITIES }

    private static final int SIZE = 54;
    private static final int[] CONTENT_SLOTS = {10, 11, 12, 13, 14, 19, 20, 21, 22, 23};

    private static final int SLOT_INFO = 4;
    private static final int SLOT_BACK = 45;
    private static final int SLOT_TOGGLE = 48;
    private static final int SLOT_REFRESH = 49;
    private static final int SLOT_CLOSE = 53;

    private final PerfMonitor plugin;
    private final Inventory inventory;

    private Mode mode = Mode.CHUNKS;
    private List<ChunkStat> chunkStats = List.of();
    private List<EntityStat> entityStats = List.of();
    private int scannedChunks;
    private int scannedEntities;

    private record ChunkStat(String world, int chunkX, int chunkZ,
                             int entities, int tileEntities, int items, int orbs, double score) {}

    private record EntityStat(EntityType type, int count, double weight, double score, Location sample) {}

    public LagInspectorGui(PerfMonitor plugin) {
        this.plugin = plugin;
        this.inventory = Bukkit.createInventory(this, SIZE,
                ChatColor.DARK_RED + "" + ChatColor.BOLD + "Lag Inspector");
        scan();
        render();
    }

    public void open(Player player) {
        if (!plugin.canInspect(player)) {
            PerfMonitor.noPermission(player, "perfmonitor.gui.inspect");
            return;
        }
        player.openInventory(inventory);
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public void handleClick(Player player, int slot) {
        if (!plugin.canInspect(player)) {
            PerfMonitor.noPermission(player, "perfmonitor.gui.inspect");
            player.closeInventory();
            return;
        }
        if (slot == SLOT_BACK) {
            new PerfMonitorGui(plugin).open(player);
            return;
        }
        if (slot == SLOT_TOGGLE) {
            mode = mode == Mode.CHUNKS ? Mode.ENTITIES : Mode.CHUNKS;
            render();
            return;
        }
        if (slot == SLOT_REFRESH) {
            scan();
            render();
            return;
        }
        if (slot == SLOT_CLOSE) {
            player.closeInventory();
            return;
        }

        int index = contentIndex(slot);
        if (index < 0) {
            return;
        }
        if (mode == Mode.CHUNKS) {
            if (index < chunkStats.size()) {
                teleportToChunk(player, chunkStats.get(index));
            }
        } else if (index < entityStats.size()) {
            teleportToEntity(player, entityStats.get(index));
        }
    }

    private void scan() {
        Map<EntityType, Integer> counts = new EnumMap<>(EntityType.class);
        Map<EntityType, Location> samples = new EnumMap<>(EntityType.class);
        List<ChunkStat> chunks = new ArrayList<>();
        int totalChunks = 0;
        int totalEntities = 0;

        for (World world : Bukkit.getWorlds()) {
            for (Chunk chunk : world.getLoadedChunks()) {
                totalChunks++;
                int entities = 0;
                int items = 0;
                int orbs = 0;
                for (Entity entity : chunk.getEntities()) {
                    entities++;
                    totalEntities++;
                    EntityType type = entity.getType();
                    counts.merge(type, 1, Integer::sum);
                    samples.putIfAbsent(type, entity.getLocation().clone());
                    if (type == EntityType.ITEM) {
                        items++;
                    } else if (type == EntityType.EXPERIENCE_ORB) {
                        orbs++;
                    }
                }
                int tileEntities = chunk.getTileEntities().length;
                if (entities > 0 || tileEntities > 0) {
                    double score = entities + tileEntities * 0.5 + items + orbs;
                    chunks.add(new ChunkStat(world.getName(), chunk.getX(), chunk.getZ(),
                            entities, tileEntities, items, orbs, score));
                }
            }
        }

        chunks.sort((a, b) -> Double.compare(b.score(), a.score()));
        chunkStats = new ArrayList<>(chunks.subList(0, Math.min(10, chunks.size())));
        scannedChunks = totalChunks;

        List<EntityStat> entities = new ArrayList<>();
        for (Map.Entry<EntityType, Integer> entry : counts.entrySet()) {
            double weight = weight(entry.getKey());
            entities.add(new EntityStat(entry.getKey(), entry.getValue(), weight,
                    entry.getValue() * weight, samples.get(entry.getKey())));
        }
        entities.sort((a, b) -> Double.compare(b.score(), a.score()));
        entityStats = new ArrayList<>(entities.subList(0, Math.min(10, entities.size())));
        scannedEntities = totalEntities;
    }

    private void render() {
        inventory.clear();
        ItemStack filler = item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < SIZE; i++) {
            inventory.setItem(i, filler.clone());
        }

        inventory.setItem(SLOT_INFO, item(Material.SPYGLASS,
                ChatColor.AQUA + "" + ChatColor.BOLD + "Lag Inspector",
                List.of(ChatColor.GRAY + "View: " + ChatColor.WHITE
                                + (mode == Mode.CHUNKS ? "Top chunks" : "Top entity types"),
                        ChatColor.GRAY + "Scanned: " + ChatColor.WHITE + scannedChunks + " chunks, "
                                + scannedEntities + " entities",
                        ChatColor.DARK_GRAY + "Heuristic: density, not real tick time",
                        ChatColor.GREEN + "Click an item to teleport")));

        if (mode == Mode.CHUNKS) {
            for (int i = 0; i < CONTENT_SLOTS.length && i < chunkStats.size(); i++) {
                ChunkStat c = chunkStats.get(i);
                List<String> lore = new ArrayList<>();
                lore.add(ChatColor.GRAY + "Entities: " + ChatColor.WHITE + c.entities()
                        + ChatColor.GRAY + " (items " + c.items() + ", orbs " + c.orbs() + ")");
                lore.add(ChatColor.GRAY + "Tile entities: " + ChatColor.WHITE + c.tileEntities());
                lore.add(ChatColor.GRAY + "Score: " + ChatColor.AQUA + String.format("%.1f", c.score()));
                lore.add(ChatColor.GREEN + "Click to teleport");
                inventory.setItem(CONTENT_SLOTS[i], item(Material.GRASS_BLOCK,
                        ChatColor.YELLOW + "" + ChatColor.BOLD + c.world() + " "
                                + ChatColor.WHITE + "[" + c.chunkX() + ", " + c.chunkZ() + "]",
                        lore));
            }
            if (chunkStats.isEmpty()) {
                inventory.setItem(22, item(Material.BARRIER, ChatColor.GRAY + "No chunk data",
                        List.of(ChatColor.DARK_GRAY + "No loaded chunks with entities found")));
            }
        } else {
            for (int i = 0; i < CONTENT_SLOTS.length && i < entityStats.size(); i++) {
                EntityStat e = entityStats.get(i);
                List<String> lore = new ArrayList<>();
                lore.add(ChatColor.GRAY + "Count: " + ChatColor.WHITE + e.count());
                lore.add(ChatColor.GRAY + "Weight: " + ChatColor.WHITE + String.format("%.1f", e.weight()));
                lore.add(ChatColor.GRAY + "Score: " + ChatColor.AQUA + String.format("%.1f", e.score()));
                if (e.sample() != null && e.sample().getWorld() != null) {
                    lore.add(ChatColor.DARK_GRAY + "Sample: " + e.sample().getWorld().getName()
                            + " " + e.sample().getBlockX() + ", " + e.sample().getBlockY()
                            + ", " + e.sample().getBlockZ());
                }
                lore.add(ChatColor.GREEN + "Click to teleport");
                inventory.setItem(CONTENT_SLOTS[i], item(Material.ROTTEN_FLESH,
                        ChatColor.YELLOW + "" + ChatColor.BOLD + e.type().name(), lore));
            }
            if (entityStats.isEmpty()) {
                inventory.setItem(22, item(Material.BARRIER, ChatColor.GRAY + "No entity data",
                        List.of(ChatColor.DARK_GRAY + "No loaded entities found")));
            }
        }

        inventory.setItem(SLOT_BACK, item(Material.ARROW, ChatColor.WHITE + "" + ChatColor.BOLD + "Back",
                List.of(ChatColor.GRAY + "Return to Performance Monitor")));
        inventory.setItem(SLOT_TOGGLE, item(Material.COMPARATOR,
                ChatColor.GOLD + "" + ChatColor.BOLD + "View: "
                        + (mode == Mode.CHUNKS ? "Chunks" : "Entities"),
                List.of(ChatColor.GRAY + "Click to switch to "
                        + (mode == Mode.CHUNKS ? "entity types" : "chunks"))));
        inventory.setItem(SLOT_REFRESH, item(Material.LIME_DYE, ChatColor.GREEN + "" + ChatColor.BOLD + "Refresh",
                List.of(ChatColor.GRAY + "Re-scan chunks and entities")));
        inventory.setItem(SLOT_CLOSE, item(Material.BARRIER, ChatColor.RED + "" + ChatColor.BOLD + "Close",
                List.of(ChatColor.GRAY + "Click to close")));
    }

    private void teleportToChunk(Player player, ChunkStat c) {
        World world = Bukkit.getWorld(c.world());
        if (world == null) {
            player.sendMessage(ChatColor.RED + "✖ World not loaded: " + c.world());
            return;
        }
        int x = (c.chunkX() << 4) + 8;
        int z = (c.chunkZ() << 4) + 8;
        int y = world.getHighestBlockYAt(x, z) + 1;
        player.teleport(new Location(world, x + 0.5, y, z + 0.5), TeleportCause.PLUGIN);
        player.sendMessage(ChatColor.GREEN + "➤ Teleported to " + ChatColor.AQUA + c.world()
                + ChatColor.GRAY + " [" + c.chunkX() + ", " + c.chunkZ() + "]");
    }

    private void teleportToEntity(Player player, EntityStat e) {
        Location sample = e.sample();
        if (sample == null || sample.getWorld() == null) {
            player.sendMessage(ChatColor.RED + "✖ Entity is no longer available.");
            scan();
            render();
            return;
        }
        player.teleport(sample.clone().add(0, 1, 0), TeleportCause.PLUGIN);
        player.sendMessage(ChatColor.GREEN + "➤ Teleported to " + ChatColor.AQUA + e.type().name()
                + ChatColor.GRAY + " at " + sample.getBlockX() + ", " + sample.getBlockY()
                + ", " + sample.getBlockZ());
    }

    private static int contentIndex(int slot) {
        for (int i = 0; i < CONTENT_SLOTS.length; i++) {
            if (CONTENT_SLOTS[i] == slot) {
                return i;
            }
        }
        return -1;
    }

    private static double weight(EntityType type) {
        return switch (type) {
            case ITEM, EXPERIENCE_ORB -> 1.0;
            case HOPPER_MINECART -> 6.0;
            case CHEST_MINECART, TNT_MINECART, FURNACE_MINECART, COMMAND_BLOCK_MINECART -> 4.0;
            case ARMOR_STAND -> 2.0;
            case ITEM_FRAME, GLOW_ITEM_FRAME, PAINTING -> 1.5;
            case VILLAGER, WANDERING_TRADER, ZOMBIE_VILLAGER, IRON_GOLEM -> 3.0;
            default -> 1.0;
        };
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
