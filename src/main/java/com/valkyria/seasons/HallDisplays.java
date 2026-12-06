package com.valkyria.seasons;

import com.mira.seasons.MiraSeasonsPlugin;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import java.io.File;
import java.util.*;

public final class HallDisplays implements Listener {
    private final MiraSeasonsPlugin plugin;
    private final File file;
    private final YamlConfiguration data;
    private final NamespacedKey marker;

    public HallDisplays(MiraSeasonsPlugin plugin) {
        this.plugin = plugin;
        file = new File(plugin.getDataFolder(), "hall-displays.yml");
        data = YamlConfiguration.loadConfiguration(file);
        marker = new NamespacedKey(plugin, "hall_display");
        Bukkit.getPluginManager().registerEvents(this, plugin);
        Bukkit.getScheduler().runTask(plugin, this::refreshLoaded);
    }

    public boolean command(CommandSender sender, String[] args) {
        if (!sender.hasPermission("valkyriaseasons.admin")) {
            sender.sendMessage("No permission."); return true;
        }
        if (args.length == 2 && args[1].equalsIgnoreCase("refresh")) {
            refreshLoaded(); sender.sendMessage("Hall displays refreshed."); return true;
        }
        if (args.length == 2 && args[1].equalsIgnoreCase("list")) {
            sender.sendMessage("Hall displays: " + String.join(", ", ids())); return true;
        }
        if (args.length == 3 && args[1].equalsIgnoreCase("remove")) {
            String id = args[2].toLowerCase(Locale.ROOT);
            if (!valid(id) || !ids().contains(id)) { sender.sendMessage("Unknown display."); return true; }
            data.set("displays." + id, null); save(); refreshLoaded();
            sender.sendMessage("Display removed."); return true;
        }
        if (args.length == 5 && args[1].equalsIgnoreCase("set") && sender instanceof Player player) {
            String id = args[2].toLowerCase(Locale.ROOT), season = args[3], board = args[4];
            if (!valid(id) || !valid(season) || !valid(board) || !plugin.completedSeason(season)
                    || winner(season, board).isEmpty()) {
                sender.sendMessage("Choose a valid display ID, completed season and archived board."); return true;
            }
            Location l = player.getLocation();
            String p = "displays." + id;
            data.set(p + ".world", l.getWorld().getUID().toString());
            data.set(p + ".x", l.getX()); data.set(p + ".y", l.getY()); data.set(p + ".z", l.getZ());
            data.set(p + ".season", season); data.set(p + ".board", board);
            save(); refreshLoaded(); sender.sendMessage("Hall display placed."); return true;
        }
        sender.sendMessage("/halloffame display set <id> <season> <board> | remove <id> | list | refresh");
        return true;
    }

    private boolean valid(String s) { return s.matches("[A-Za-z0-9_-]{1,64}"); }
    private Set<String> ids() {
        var root = data.getConfigurationSection("displays");
        return root == null ? Set.of() : root.getKeys(false);
    }
    private Optional<Map<String,Object>> winner(String season, String board) {
        return plugin.archivedChampions(season).stream().filter(w -> board.equalsIgnoreCase(w.get("board").toString())).findFirst();
    }
    private void save() {
        try { AtomicYaml.save(data, file); }
        catch (java.io.IOException e) { throw new IllegalStateException("Could not save Hall of Fame displays", e); }
    }
    private Location location(String id) {
        String p = "displays." + id;
        try {
            World w = Bukkit.getWorld(UUID.fromString(data.getString(p + ".world", "")));
            return w == null ? null : new Location(w, data.getDouble(p+".x"), data.getDouble(p+".y"), data.getDouble(p+".z"));
        } catch (IllegalArgumentException e) { return null; }
    }
    @EventHandler public void onChunk(ChunkLoadEvent event) {
        Chunk chunk = event.getChunk();
        Bukkit.getScheduler().runTask(plugin, () -> { if (chunk.isLoaded()) refresh(chunk); });
    }
    private void refreshLoaded() {
        for (World world : Bukkit.getWorlds()) for (Chunk chunk : world.getLoadedChunks()) refresh(chunk);
    }
    private void refresh(Chunk chunk) {
        // Only remove entities created by this service. Unloaded chunks reconcile when loaded.
        for (Entity entity : chunk.getEntities())
            if (entity.getPersistentDataContainer().has(marker, PersistentDataType.STRING)) entity.remove();
        for (String id : ids()) {
            Location l = location(id);
            if (l == null || !l.getWorld().equals(chunk.getWorld()) || l.getBlockX() >> 4 != chunk.getX() || l.getBlockZ() >> 4 != chunk.getZ()) continue;
            String p = "displays." + id;
            String season = data.getString(p+".season",""), board = data.getString(p+".board","");
            var entry = winner(season, board);
            if (entry.isEmpty()) continue;
            var w = entry.get();
            l.getWorld().spawn(l.clone().add(0, 2.2, 0), TextDisplay.class, display -> {
                display.getPersistentDataContainer().set(marker, PersistentDataType.STRING, id);
                display.setBillboard(Display.Billboard.CENTER);
                display.text(Component.text(season + " | " + board + "\n#1 " + w.get("name") + "\n" + w.get("score")));
            });
            l.getWorld().spawn(l, ArmorStand.class, stand -> {
                stand.getPersistentDataContainer().set(marker, PersistentDataType.STRING, id);
                stand.setGravity(false); stand.setInvulnerable(true); stand.setMarker(true); stand.setVisible(false);
                ItemStack head = new ItemStack(Material.PLAYER_HEAD);
                if (head.getItemMeta() instanceof SkullMeta meta) {
                    try { meta.setOwningPlayer(Bukkit.getOfflinePlayer(UUID.fromString(w.get("id").toString()))); }
                    catch (IllegalArgumentException ignored) {}
                    head.setItemMeta(meta);
                }
                if (stand.getEquipment() != null) stand.getEquipment().setHelmet(head);
            });
        }
    }
}
