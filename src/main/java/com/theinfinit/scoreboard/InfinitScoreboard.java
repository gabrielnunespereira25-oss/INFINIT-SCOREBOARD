package com.theinfinit.scoreboard;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public final class InfinitScoreboard extends JavaPlugin implements Listener {
    private File marketFolder;
    private int taskId;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        String folder = getConfig().getString("market-plugin-folder", "TheInfinitMarket");
        marketFolder = new File(new File("plugins"), folder);

        if (!marketFolder.exists()) {
            getLogger().warning("Pasta do TheInfinitMarket não encontrada: " + marketFolder.getPath());
            getLogger().warning("Confira market-plugin-folder no config.yml.");
        }

        Bukkit.getPluginManager().registerEvents(this, this);
        for (Player player : Bukkit.getOnlinePlayers()) {
            setupBoard(player);
        }

        long refresh = Math.max(20L, getConfig().getLong("refresh-ticks", 40L));
        taskId = Bukkit.getScheduler().scheduleSyncRepeatingTask(this, this::updateAll, 20L, refresh);
        getLogger().info("Scoreboard INFINIT ativado.");
    }

    @Override
    public void onDisable() {
        if (taskId != 0) Bukkit.getScheduler().cancelTask(taskId);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        setupBoard(event.getPlayer());
        Bukkit.getScheduler().runTaskLater(this, () -> updatePlayer(event.getPlayer()), 2L);
    }

    private void setupBoard(Player player) {
        Scoreboard board = Bukkit.getScoreboardManager().getNewScoreboard();
        Objective objective = board.registerNewObjective("infinit", "dummy", ChatColor.DARK_PURPLE + "" + ChatColor.BOLD + "INFINITE");
        objective.setDisplaySlot(DisplaySlot.SIDEBAR);

        for (int i = 0; i < 7; i++) {
            String entry = ChatColor.values()[i].toString();
            Team team = board.registerNewTeam("line" + i);
            team.addEntry(entry);
            objective.getScore(entry).setScore(7 - i);
        }
        player.setScoreboard(board);
    }

    private void updateAll() {
        for (Player player : Bukkit.getOnlinePlayers()) updatePlayer(player);
    }

    private void updatePlayer(Player player) {
        if (player.getScoreboard() == Bukkit.getScoreboardManager().getMainScoreboard()) {
            setupBoard(player);
        }

        Scoreboard board = player.getScoreboard();
        String playerName = player.getName();
        int online = Bukkit.getOnlinePlayers().size();
        int configuredLimit = getConfig().getInt("server-limit-override", 0);
        int limit = configuredLimit > 0 ? configuredLimit : Bukkit.getMaxPlayers();

        YamlConfiguration market = loadYaml(new File(marketFolder, "config.yml"));
        YamlConfiguration clansFile = loadYaml(new File(marketFolder, "clans.yml"));

        String uuid = player.getUniqueId().toString();
        long balance = market.getLong("economy.balances." + uuid, 0L);
        long bounty = market.getLong("bounty.active." + uuid, 0L);

        ClanInfo clan = findClan(clansFile, player.getUniqueId());
        String clanLine = clan == null ? "Sem clã | -" : clan.name + " | #" + clan.rank;
        String clanOnlineLine = clan == null ? "0 / 0" : clan.online + " / " + clan.total;

        String[] lines = new String[] {
                ChatColor.GRAY + "Jogador: " + ChatColor.WHITE + playerName,
                ChatColor.GRAY + "Online: " + ChatColor.WHITE + online + " / " + limit,
                ChatColor.GRAY + "Saldo: " + ChatColor.GOLD + formatCoins(balance) + " IC",
                ChatColor.GRAY + "Bounty: " + ChatColor.RED + formatCoins(bounty) + " IC",
                ChatColor.GRAY + "Clan | Ranking",
                ChatColor.LIGHT_PURPLE + clanLine,
                ChatColor.GRAY + "Clan Online: " + ChatColor.WHITE + clanOnlineLine
        };

        // O título fica no Objective. As sete linhas abaixo são atualizadas sem recriar o placar.
        for (int i = 0; i < lines.length; i++) {
            Team team = board.getTeam("line" + i);
            if (team == null) continue;
            team.setPrefix(lines[i]);
        }
    }

    private YamlConfiguration loadYaml(File file) {
        if (!file.isFile()) return new YamlConfiguration();
        return YamlConfiguration.loadConfiguration(file);
    }

    private ClanInfo findClan(YamlConfiguration data, UUID playerId) {
        ConfigurationSection section = data.getConfigurationSection("clans");
        if (section == null) return null;

        List<ClanInfo> ranking = new ArrayList<>();
        ClanInfo playerClan = null;

        for (String id : section.getKeys(false)) {
            ConfigurationSection clan = section.getConfigurationSection(id);
            if (clan == null) continue;

            String name = clan.getString("name", id);
            String leader = clan.getString("leader", "");
            List<String> members = clan.getStringList("members");
            if (!leader.isBlank() && !members.contains(leader)) { members = new ArrayList<>(members); members.add(leader); }

            int wins = Math.max(0, clan.getInt("wins", 0));
            long bank = Math.max(0L, clan.getLong("bank", 0L));
            int online = 0;
            for (String member : members) {
                try {
                    UUID memberId = UUID.fromString(member);
                    OfflinePlayer offline = Bukkit.getOfflinePlayer(memberId);
                    if (offline.isOnline()) online++;
                    if (memberId.equals(playerId)) {
                        // Guardamos temporariamente o clã do jogador; a posição será preenchida após ordenar.
                        playerClan = new ClanInfo(id, name, wins, bank, members.size(), online, 0);
                    }
                } catch (IllegalArgumentException ignored) {
                    // Ignora UUID inválido sem interromper o scoreboard.
                }
            }
            ranking.add(new ClanInfo(id, name, wins, bank, members.size(), online, 0));
        }

        ranking.sort(Comparator.comparingInt((ClanInfo c) -> c.wins).reversed()
                .thenComparing(Comparator.comparingLong((ClanInfo c) -> c.bank).reversed())
                .thenComparing(c -> c.name, String.CASE_INSENSITIVE_ORDER));

        for (int i = 0; i < ranking.size(); i++) {
            ClanInfo current = ranking.get(i);
            if (playerClan != null && current.id.equals(playerClan.id)) {
                return new ClanInfo(current.id, current.name, current.wins, current.bank,
                        current.total, countOnlineMembers(section.getConfigurationSection(current.id)), i + 1);
            }
        }
        return null;
    }

    private int countOnlineMembers(ConfigurationSection clan) {
        if (clan == null) return 0;
        List<String> members = new ArrayList<>(clan.getStringList("members"));
        String leader = clan.getString("leader", "");
        if (!leader.isBlank() && !members.contains(leader)) members.add(leader);
        int count = 0;
        for (String member : members) {
            try {
                if (Bukkit.getOfflinePlayer(UUID.fromString(member)).isOnline()) count++;
            } catch (IllegalArgumentException ignored) {}
        }
        return count;
    }

    private String formatCoins(long value) {
        return String.format(java.util.Locale.US, "%,d", Math.max(0L, value)).replace(',', '.');
    }

    private record ClanInfo(String id, String name, int wins, long bank, int total, int online, int rank) {}
}
