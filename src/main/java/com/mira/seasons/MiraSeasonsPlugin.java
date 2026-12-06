package com.mira.seasons;

import com.mira.core.api.MiraCore;
import com.mira.core.api.MiraCoreProvider;
import com.mira.core.api.ModuleHealth;
import com.mira.seasons.api.event.MiraSeasonEndedEvent;
import com.mira.seasons.api.event.MiraSeasonStartedEvent;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.util.*;

public class MiraSeasonsPlugin extends JavaPlugin implements org.bukkit.event.Listener {
    private static final String PREFIX = "&5&lValkyria &8>> &r";
    private MiraCore core;
    private SeasonService seasons;
    private com.valkyria.seasons.ResetCoordinator resets;
    private com.valkyria.seasons.HallDisplays displays;

    @Override
    public void onEnable() {
        if (!com.valkyria.seasons.SeasonSetup.accepted(this)) {
            getServer().getPluginManager().registerEvents(new org.bukkit.event.Listener(){
                @org.bukkit.event.EventHandler(priority=org.bukkit.event.EventPriority.HIGHEST)
                public void login(org.bukkit.event.player.PlayerLoginEvent e){
                    e.disallow(org.bukkit.event.player.PlayerLoginEvent.Result.KICK_OTHER,"ValkyriaSeasons setup acknowledgement required.");
                }
            },this);
            Bukkit.shutdown();
            return;
        }
        saveDefaultConfig();
        core = MiraCoreProvider.require();
        resets = new com.valkyria.seasons.ResetCoordinator(this, core.maintenance());
        seasons = new SeasonService(this);
        if(seasons.current().isEmpty() && !seasons.all().isEmpty()) resets.ended(seasons.all().getFirst().id());
        getServer().getServicesManager().register(MiraSeasonsApi.class, seasons, this, ServicePriority.Normal);
        core.modules().register(this, "ValkyriaSeasons");
        core.services().register(MiraSeasonsApi.class, seasons);
        core.modules().setHealth(this, ModuleHealth.HEALTHY,
                "Authoritative season lifecycle, archive, winner milestones and placeholders ready");
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) new SeasonPlaceholders(this).register();
        getServer().getPluginManager().registerEvents(this, this);
        displays = new com.valkyria.seasons.HallDisplays(this);
        Objects.requireNonNull(getCommand("halloffame")).setExecutor(this);
        Objects.requireNonNull(getCommand("season")).setExecutor(this);
        Objects.requireNonNull(getCommand("valkyriaseason")).setExecutor(this);
        getLogger().info("ValkyriaSeasons v" + getDescription().getVersion() + " enabled.");
    }

    public Set<String> seasonalWorldIds(String season){
        if(resets==null)throw new IllegalStateException("Seasons unavailable");
        return resets.seasonalWorldIds(season);
    }

    @Override
    public void onDisable() {
        if (seasons != null) seasons.save();
        getServer().getServicesManager().unregisterAll(this);
        if (core != null) {
            if (seasons != null) core.services().unregister(MiraSeasonsApi.class, seasons);
            core.modules().unregister(this);
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (resets == null || seasons == null) {sender.sendMessage("ValkyriaSeasons setup acknowledgement required.");return true;}
        if (command.getName().equalsIgnoreCase("halloffame")) {
            if (args.length > 0 && args[0].equalsIgnoreCase("display")) return displays.command(sender, args);
            int page = 0;
            try { if (args.length > 0) page = Math.max(0, Integer.parseInt(args[0]) - 1); } catch (NumberFormatException ignored) {}
            if (sender instanceof org.bukkit.entity.Player player) openHall(player, page);
            else for (Season season : seasons.all()) if (!season.active()) msg(sender, season.name() + ": " + String.join(", ", season.winners()));
            return true;
        }
        if (command.getName().equalsIgnoreCase("season") && args.length == 0) {
            Season current = seasons.current().orElse(null);
            if (current == null) {
                msg(sender, "&7No season is currently active.");
                return true;
            }
            msg(sender, "&6&l" + current.name());
            msg(sender, "&7ID: &f" + current.id());
            msg(sender, "&7Ends: &f" + formatDuration(Math.max(0, current.endsAt() - System.currentTimeMillis())));
            if (!current.winners().isEmpty()) msg(sender, "&7Winners: &f" + String.join(", ", current.winners()));
            return true;
        }

        if (!sender.hasPermission("valkyriaseasons.admin")) {
            msg(sender, "&cYou do not have permission.");
            return true;
        }
        if (args.length == 0) {
            msg(sender, "&e/season start <id> <duration> [display name]");
            msg(sender, "&e/season end [id]");
            msg(sender, "&e/season winner <name>");
            msg(sender, "&e/season list");
            msg(sender, "&e/season reload");
            return true;
        }

        if (resets.command(sender,args)) return true;
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "start" -> {
                if (seasons.current().isPresent() || !resets.canStart()) {msg(sender,"&cEnd the active season and complete the reset before starting another.");return true;}
                if (args.length < 3) return false;
                if (!args[1].matches("[A-Za-z0-9_-]{1,48}")) {
                    msg(sender, "&cSeason IDs may only contain letters, numbers, underscores and hyphens.");
                    return true;
                }
                if (seasons.get(args[1]).isPresent()) {
                    msg(sender, "&cThat season ID already exists in the archive. Use a new ID.");
                    return true;
                }
                long duration = parseDuration(args[2]);
                if (duration <= 0) {
                    msg(sender, "&cUse a duration such as 7d, 12h or 30m.");
                    return true;
                }
                String name = args.length >= 4 ? String.join(" ", Arrays.copyOfRange(args, 3, args.length)) : args[1];
                Season season = seasons.start(args[1], name, duration);
                resets.started();
                core.audit().record("ValkyriaSeasons", "SEASON_STARTED",
                        sender instanceof org.bukkit.entity.Player player ? player.getUniqueId() : null,
                        sender.getName(), season.id(), "Started season",
                        Map.of("name", season.name(), "endsAt", Long.toString(season.endsAt())));
                broadcast("&6&lSeason Started &8» &f" + season.name());
            }
            case "end" -> {
                Season ended = seasons.end(args.length >= 2 ? args[1] : null).orElse(null);
                if (ended == null) {
                    msg(sender, "&cNo matching active season.");
                } else {
                    core.audit().record("ValkyriaSeasons", "SEASON_ENDED",
                            sender instanceof org.bukkit.entity.Player player ? player.getUniqueId() : null,
                            sender.getName(), ended.id(), "Ended season", Map.of("name", ended.name()));
                    broadcast("&6&lSeason Ended &8» &f" + ended.name());
                }
            }
            case "winner" -> {
                if (args.length < 2) return false;
                String winnerName = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
                Season current = seasons.current().orElse(null);
                if (current == null || !seasons.addWinner(winnerName)) {
                    msg(sender, "&cNo active season.");
                    break;
                }

                OfflinePlayer winner = Bukkit.getOfflinePlayer(winnerName);
                if (winner.isOnline() || winner.hasPlayedBefore()) {
                    core.milestones().award(winner.getUniqueId(), "season." + current.id() + ".champion",
                            "ValkyriaSeasons", Map.of("season", current.id(), "seasonName", current.name()));
                }
                core.audit().record("ValkyriaSeasons", "SEASON_WINNER_RECORDED",
                        sender instanceof org.bukkit.entity.Player player ? player.getUniqueId() : null,
                        sender.getName(), current.id(), "Recorded season winner",
                        Map.of("winner", winnerName));
                msg(sender, "&aSeason winner recorded.");
            }
            case "list", "history" -> {
                msg(sender, "&6Valkyria Seasons");
                for (Season season : seasons.all()) {
                    msg(sender, (season.active() ? "&a" : "&7") + season.id() + " &8- &f" + season.name() + (season.active() ? " &aACTIVE" : ""));
                }
            }
            case "reload" -> {
                if(resets.maintenance()){msg(sender,"&cReload disabled during maintenance.");return true;}
                seasons.load();
                msg(sender, "&aValkyriaSeasons reloaded.");
            }
            default -> msg(sender, "&cUnknown subcommand.");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                      @NotNull String alias, @NotNull String[] args) {
        if (!sender.hasPermission("valkyriaseasons.admin")) {
            return List.of();
        }
        if (args.length == 1) {
            return complete(args[0], List.of("start", "end", "winner", "list", "history", "status", "reset", "worlds", "reload"));
        }
        if (seasons == null) return List.of();
        if (args.length == 2 && args[0].equalsIgnoreCase("reset")) return complete(args[1],List.of("preview","confirm","worlds"));
        if (args.length == 3 && args[0].equalsIgnoreCase("reset") && args[1].equalsIgnoreCase("worlds")) return complete(args[2],List.of("confirm"));
        if (args.length == 2 && args[0].equalsIgnoreCase("end")) {
            return complete(args[1], seasons.all().stream().filter(Season::active).map(Season::id).toList());
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("winner")) {
            return complete(args[1], Bukkit.getOnlinePlayers().stream().map(org.bukkit.entity.Player::getName).toList());
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("start")) {
            return complete(args[2], List.of("30m", "1h", "12h", "1d", "7d", "4w"));
        }
        return List.of();
    }

    public List<Map<String, Object>> archivedChampions(String season) {
        var provider = Bukkit.getPluginManager().getPlugin("ValkyriaLeaderboards");
        if (provider == null || !provider.isEnabled()) return List.of();
        try {
            Object result = provider.getClass().getMethod("seasonChampions", String.class).invoke(provider, season);
            if (!(result instanceof List<?> rows)) return List.of();
            List<Map<String, Object>> champions = new ArrayList<>();
            for (Object row : rows) if (row instanceof Map<?, ?> map
                    && map.get("board") instanceof String board && map.get("id") instanceof String id
                    && map.get("name") instanceof String name && map.get("score") instanceof Number score)
                champions.add(Map.of("board", board, "id", id, "name", name, "score", score.doubleValue()));
            return List.copyOf(champions);
        } catch (ReflectiveOperationException e) {
            return List.of();
        }
    }

    public boolean completedSeason(String id) {
        return seasons != null && seasons.get(id).filter(s -> !s.active()).isPresent();
    }

    private record HallHolder(int page) implements org.bukkit.inventory.InventoryHolder {
        @Override public org.bukkit.inventory.Inventory getInventory() { return null; }
    }

    private void openHall(org.bukkit.entity.Player player, int requested) {
        var history = seasons.all().stream().filter(s -> !s.active()).toList();
        int page = Math.min(Math.max(0, requested), Math.max(0, (history.size() - 1) / 45));
        var inventory = Bukkit.createInventory(new HallHolder(page), 54, net.kyori.adventure.text.Component.text("Valkyria Hall of Fame"));
        for (int i = 0; i < 45 && page * 45 + i < history.size(); i++) {
            Season season = history.get(page * 45 + i);
            var item = new org.bukkit.inventory.ItemStack(org.bukkit.Material.GOLD_BLOCK);
            var meta = item.getItemMeta();
            meta.displayName(net.kyori.adventure.text.Component.text(season.name(), net.kyori.adventure.text.format.NamedTextColor.GOLD));
            var lore = new ArrayList<net.kyori.adventure.text.Component>();
            lore.add(net.kyori.adventure.text.Component.text("Season: " + season.id()));
            lore.add(net.kyori.adventure.text.Component.text("Recorded champions:"));
            for (String winner : season.winners().stream().limit(20).toList()) lore.add(net.kyori.adventure.text.Component.text(winner));
            var champions = archivedChampions(season.id());
            for (var winner : champions.stream().limit(12).toList()) lore.add(net.kyori.adventure.text.Component.text(winner.get("board") + ": " + winner.get("name")));
            if (season.winners().isEmpty() && champions.isEmpty()) lore.add(net.kyori.adventure.text.Component.text("No archived champions available"));
            lore.add(net.kyori.adventure.text.Component.text("Click to view full record"));
            meta.lore(lore);
            item.setItemMeta(meta);
            inventory.setItem(i, item);
        }
        if (page > 0) inventory.setItem(45, new org.bukkit.inventory.ItemStack(org.bukkit.Material.ARROW));
        inventory.setItem(49, new org.bukkit.inventory.ItemStack(org.bukkit.Material.BARRIER));
        if ((page + 1) * 45 < history.size()) inventory.setItem(53, new org.bukkit.inventory.ItemStack(org.bukkit.Material.ARROW));
        player.openInventory(inventory);
    }

    @org.bukkit.event.EventHandler
    public void hallClick(org.bukkit.event.inventory.InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof HallHolder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof org.bukkit.entity.Player player)) return;
        int slot = event.getRawSlot();
        if (slot == 49) Bukkit.getScheduler().runTask(this, () -> { player.closeInventory(); });
        else if (slot == 45 || slot == 53) Bukkit.getScheduler().runTask(this, () -> openHall(player, holder.page() + (slot == 45 ? -1 : 1)));
        else if (slot >= 0 && slot < 45) {
            var history = seasons.all().stream().filter(s -> !s.active()).toList();
            int index = holder.page() * 45 + slot;
            if (index < history.size()) {
                Season season = history.get(index);
                player.sendMessage(net.kyori.adventure.text.Component.text(season.name() + ": " + (season.winners().isEmpty() ? "No manually recorded champions" : String.join(", ", season.winners()))));
                for (var winner : archivedChampions(season.id())) {
                    String board = winner.get("board").toString();
                    if (!board.matches("[a-z0-9_-]{1,64}")) continue;
                    player.sendMessage(net.kyori.adventure.text.Component.text(board + ": " + winner.get("name") + " (" + winner.get("score") + ") [View standings]")
                        .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/leaderboard history " + season.id() + " " + board)));
                }
            }
        }
    }

    @org.bukkit.event.EventHandler
    public void hallDrag(org.bukkit.event.inventory.InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof HallHolder) event.setCancelled(true);
    }

    private static List<String> complete(String prefix, Collection<String> values) {
        String lower = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return values.stream()
                .filter(value -> value.toLowerCase(Locale.ROOT).startsWith(lower))
                .distinct().sorted().toList();
    }

    private void msg(CommandSender sender, String raw) {
        sender.sendMessage(c(getConfig().getString("messages.prefix", PREFIX) + raw));
    }

    private void broadcast(String raw) {
        Bukkit.broadcastMessage(c(getConfig().getString("messages.prefix", PREFIX) + raw));
    }

    static String c(String s) { return ChatColor.translateAlternateColorCodes('&', s); }
    static String formatDuration(long millis) {
        Duration d = Duration.ofMillis(millis);
        long days = d.toDays();
        long hours = d.minusDays(days).toHours();
        long mins = d.minusDays(days).minusHours(hours).toMinutes();
        if (days > 0) return days + "d " + hours + "h";
        if (hours > 0) return hours + "h " + mins + "m";
        return Math.max(0, mins) + "m";
    }
    static long parseDuration(String raw) {
        if (raw == null || raw.length() < 2) return -1;
        try {
            long n = Long.parseLong(raw.substring(0, raw.length() - 1));
            return switch (Character.toLowerCase(raw.charAt(raw.length() - 1))) {
                case 'm' -> Duration.ofMinutes(n).toMillis();
                case 'h' -> Duration.ofHours(n).toMillis();
                case 'd' -> Duration.ofDays(n).toMillis();
                case 'w' -> Duration.ofDays(Math.multiplyExact(n,7)).toMillis();
                default -> -1;
            };
        } catch (RuntimeException e) { return -1; }
    }

    public interface MiraSeasonsApi {
        Optional<Season> current();
        Optional<Season> get(String id);
        List<Season> all();
        boolean isActive(String id);
        long remainingMillis();
    }

    public record Season(String id, String name, long startsAt, long endsAt, boolean active, List<String> winners) {}

    static final class SeasonService implements MiraSeasonsApi {
        private final MiraSeasonsPlugin plugin;
        private final File file;
        private YamlConfiguration data;
        private final Map<String, Season> records = new LinkedHashMap<>();
        private String currentId;

        SeasonService(MiraSeasonsPlugin plugin) {
            this.plugin = plugin;
            this.file = new File(plugin.getDataFolder(), "seasons.yml");
            load();
            Bukkit.getScheduler().runTaskTimer(plugin, this::expireIfNeeded, 20L, 20L * 30);
        }

        synchronized void load() {
            data = YamlConfiguration.loadConfiguration(file);
            records.clear();
            currentId = data.getString("current");
            var root = data.getConfigurationSection("seasons");
            if (root != null) for (String id : root.getKeys(false)) {
                String p = "seasons." + id;
                records.put(id.toLowerCase(Locale.ROOT), new Season(id, data.getString(p + ".name", id), data.getLong(p + ".starts-at"), data.getLong(p + ".ends-at"), data.getBoolean(p + ".active"), List.copyOf(data.getStringList(p + ".winners"))));
            }
            expireIfNeeded();
        }

        synchronized Season start(String id, String name, long durationMillis) {
            if(current().isPresent()) throw new IllegalStateException("Season already active");
            long now = System.currentTimeMillis();
            Season season = new Season(id, name, now, Math.addExact(now,durationMillis), true, List.of());
            records.put(id.toLowerCase(Locale.ROOT), season);
            currentId = id;
            save();
            Bukkit.getPluginManager().callEvent(new MiraSeasonStartedEvent(
                    season.id(), season.name(), season.startsAt(), season.endsAt()));
            return season;
        }

        synchronized Optional<Season> end(@Nullable String id) {
            return end(id, MiraSeasonEndedEvent.Reason.MANUAL);
        }

        synchronized Optional<Season> end(@Nullable String id, MiraSeasonEndedEvent.Reason reason) {
            Season target = id == null ? current().orElse(null) : get(id).orElse(null);
            if (target == null || !target.active()) return Optional.empty();
            Season ended = new Season(target.id(), target.name(), target.startsAt(),
                    Math.min(System.currentTimeMillis(), target.endsAt()), false, List.copyOf(target.winners()));
            plugin.resets.ended(target.id());
            records.put(target.id().toLowerCase(Locale.ROOT), ended);
            if (currentId != null && currentId.equalsIgnoreCase(target.id())) currentId = null;
            save();
            Bukkit.getPluginManager().callEvent(new MiraSeasonEndedEvent(ended.id(), ended.name(), reason));
            return Optional.of(ended);
        }

        synchronized boolean addWinner(String winner) {
            Season cur = current().orElse(null);
            if (cur == null) return false;
            List<String> winners = new ArrayList<>(cur.winners());
            if (winners.stream().noneMatch(w -> w.equalsIgnoreCase(winner))) winners.add(winner);
            records.put(cur.id().toLowerCase(Locale.ROOT), new Season(cur.id(), cur.name(), cur.startsAt(), cur.endsAt(), true, List.copyOf(winners)));
            save();
            return true;
        }

        private synchronized void expireIfNeeded() {
            Season cur = currentRaw().orElse(null);
            if (cur != null && cur.endsAt() > 0 && cur.endsAt() <= System.currentTimeMillis()) {
                end(cur.id(), MiraSeasonEndedEvent.Reason.EXPIRED);
                plugin.core.audit().record("ValkyriaSeasons", "SEASON_EXPIRED", null, "scheduler",
                        cur.id(), "Season expired", Map.of("name", cur.name()));
                plugin.broadcast("&6&lSeason Ended &8» &f" + cur.name());
            }
        }

        private Optional<Season> currentRaw() { return currentId == null ? Optional.empty() : get(currentId); }
        @Override public synchronized Optional<Season> current() { return currentRaw().filter(Season::active); }
        @Override public synchronized Optional<Season> get(String id) { return id == null ? Optional.empty() : Optional.ofNullable(records.get(id.toLowerCase(Locale.ROOT))); }
        @Override public synchronized List<Season> all() { return records.values().stream().sorted(Comparator.comparingLong(Season::startsAt).reversed()).toList(); }
        @Override public synchronized boolean isActive(String id) { return get(id).map(Season::active).orElse(false); }
        @Override public synchronized long remainingMillis() { return current().map(s -> Math.max(0, s.endsAt() - System.currentTimeMillis())).orElse(0L); }

        synchronized void save() {
            data = new YamlConfiguration();
            data.set("current", currentId);
            for (Season s : records.values()) {
                String p = "seasons." + s.id();
                data.set(p + ".name", s.name());
                data.set(p + ".starts-at", s.startsAt());
                data.set(p + ".ends-at", s.endsAt());
                data.set(p + ".active", s.active());
                data.set(p + ".winners", s.winners());
            }
            try { com.valkyria.seasons.AtomicYaml.save(data,file); } catch (IOException e) { throw new IllegalStateException("Unable to persist seasons",e); }
        }
    }

    static final class SeasonPlaceholders extends PlaceholderExpansion {
        private final MiraSeasonsPlugin plugin;
        SeasonPlaceholders(MiraSeasonsPlugin plugin) { this.plugin = plugin; }
        @Override public @NotNull String getIdentifier() { return "valkyriaseasons"; }
        @Override public @NotNull String getAuthor() { return "FiveS"; }
        @Override public @NotNull String getVersion() { return plugin.getDescription().getVersion(); }
        @Override public boolean persist() { return true; }
        @Override public @Nullable String onRequest(OfflinePlayer player, @NotNull String params) {
            Season s = plugin.seasons.current().orElse(null);
            Season last = plugin.seasons.all().stream().filter(season -> !season.active()).findFirst().orElse(null);
            return switch (params.toLowerCase(Locale.ROOT)) {
                case "id" -> s == null ? "" : s.id();
                case "name" -> s == null ? "No Season" : s.name();
                case "active" -> Boolean.toString(s != null);
                case "remaining" -> s == null ? "0m" : formatDuration(plugin.seasons.remainingMillis());
                case "starts_at" -> s == null ? "0" : Long.toString(s.startsAt());
                case "ends_at" -> s == null ? "0" : Long.toString(s.endsAt());
                case "winner_count" -> s == null ? "0" : Integer.toString(s.winners().size());
                case "winners" -> s == null ? "" : String.join(", ", s.winners());
                case "last_id" -> last == null ? "" : last.id();
                case "last_name" -> last == null ? "" : last.name();
                case "last_winner_count" -> last == null ? "0" : Integer.toString(last.winners().size());
                case "last_winners" -> last == null ? "" : String.join(", ", last.winners());
                default -> null;
            };
        }
    }
}
