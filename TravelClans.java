package ru.travel.travelclans;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.wrappers.EnumWrappers;
import com.comphenix.protocol.wrappers.Pair;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.io.File;
import java.io.IOException;
import java.util.*;

public class TravelClans extends JavaPlugin implements Listener {

    private File clansFile;
    private YamlConfiguration clans;
    private File shopFile;
    private YamlConfiguration shopConfig;
    private File levelsFile;
    private YamlConfiguration levels;
    private Economy econ = null;
    private Map<String, String> invites = new HashMap<>();
    private Map<String, Boolean> clanFF = new HashMap<>();
    private Map<String, ChatColor> clanGlow = new HashMap<>();
    private Scoreboard scoreboard;
    private ProtocolManager protocolManager;
    private NamespacedKey GLOW_CHESTPLATE_KEY;

    private final List<String> allPerms = Arrays.asList("shop", "kick", "sethome", "invite", "pvp", "glow");

    @Override
    public void onEnable() {
        // Инициализация ProtocolLib
        if (getServer().getPluginManager().getPlugin("ProtocolLib") == null) {
            getLogger().severe("ProtocolLib не найден! Плагин не может работать без него.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        protocolManager = ProtocolLibrary.getProtocolManager();

        if (getConfig().getBoolean("clan-create-require-money", true)) {
            if (!setupEconomy()) {
                getLogger().warning("Vault не найден! Создание клана будет бесплатным.");
            } else {
                getLogger().info("Vault подключён — создание клана за деньги активно.");
            }
        }

        saveDefaultConfig();

        scoreboard = Bukkit.getScoreboardManager().getMainScoreboard();
        GLOW_CHESTPLATE_KEY = new NamespacedKey(this, "clan_glow_chestplate");

        clansFile = new File(getDataFolder(), "clans.yml");
        if (!clansFile.exists()) {
            clansFile.getParentFile().mkdirs();
            try {
                clansFile.createNewFile();
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
        clans = YamlConfiguration.loadConfiguration(clansFile);

        shopFile = new File(getDataFolder(), "shop.yml");
        if (!shopFile.exists()) {
            saveResource("shop.yml", false);
        }
        shopConfig = YamlConfiguration.loadConfiguration(shopFile);

        levelsFile = new File(getDataFolder(), "levels.yml");
        if (!levelsFile.exists()) {
            saveResource("levels.yml", false);
        }
        levels = YamlConfiguration.loadConfiguration(levelsFile);

        for (String c : clans.getKeys(false)) {
            clanFF.put(c, clans.getBoolean(c + ".ff", false));
            String glowStr = clans.getString(c + ".glow_color", "NONE");
            ChatColor glowColor = glowStr.equals("NONE") ? null : ChatColor.valueOf(glowStr);
            clanGlow.put(c, glowColor);
            updateTeamForClan(c);
            giveAllPermissionsToOwner(c);
        }

        getServer().getPluginManager().registerEvents(this, this);

        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new TravelClanPlaceholder(this).register();
            getLogger().info("PlaceholderAPI подключён! Плейсхолдеры %travelclan_*% активны.");
        }

        new BukkitRunnable() {
            @Override
            public void run() {
                for (Player p : getServer().getOnlinePlayers()) {
                    updateClanPrefix(p);
                    sendGlowToAll(p);
                }
            }
        }.runTaskTimer(this, 0L, 40L); // каждые 2 секунды
        // Подсказки для команды /clan — показываем все подкоманды всем игрокам
        getCommand("clan").setTabCompleter((sender, command, alias, args) -> {
            List<String> completions = new ArrayList<>();

            if (args.length == 1) {
                completions.addAll(Arrays.asList(
                        "help", "create", "invite", "accept", "kick",
                        "promote", "demote", "leave", "pvp", "glow",
                        "shop", "info", "sethome", "home", "disband"
                ));

                if (sender.hasPermission("travelclans.admin")) {
                    completions.addAll(Arrays.asList("admin", "reload"));
                }
            }

            if (!(sender instanceof Player)) return completions;
            Player p = (Player) sender;
            String clan = getClan(p);

            if (args.length == 2) {
                String sub = args[0].toLowerCase();

                if (sub.equals("invite")) {
                    for (Player online : Bukkit.getOnlinePlayers()) {
                        if (!online.equals(p) && getClan(online) == null) {
                            completions.add(online.getName());
                        }
                    }
                }

                if ((sub.equals("kick") || sub.equals("promote") || sub.equals("demote")) && clan != null) {
                    for (String member : clans.getStringList(clan + ".members")) {
                        if (!member.equalsIgnoreCase(p.getName())) {
                            completions.add(member);
                        }
                    }
                }
            }

            if (args.length >= 1) {
                String current = args[args.length - 1].toLowerCase();
                completions.removeIf(s -> !s.toLowerCase().startsWith(current));
            }

            return completions;
        });

    }

    private void updateTeamForClan(String clan) {
        Team team = scoreboard.getTeam(clan);
        if (team == null) {
            team = scoreboard.registerNewTeam(clan);
        }

        int level = getLevel(clan);
        String colorCode = levels.getString(level + ".color", "&f");
        ChatColor levelColor = ChatColor.getByChar(colorCode.replace("&", "").charAt(0));

        String format = getConfig().getString("clan-prefix.format", "%color%[%clan%] ");
        String prefix = format.replace("%color%", levelColor.toString()).replace("%clan%", clan);

        team.setPrefix(color(prefix));

        ChatColor glowColor = clanGlow.getOrDefault(clan, ChatColor.WHITE);
        if (glowColor != null) {
            team.setColor(glowColor);
        }

        boolean ff = clanFF.getOrDefault(clan, false);
        team.setOption(Team.Option.COLLISION_RULE, ff ? Team.OptionStatus.ALWAYS : Team.OptionStatus.NEVER);
        team.setOption(Team.Option.NAME_TAG_VISIBILITY, Team.OptionStatus.ALWAYS);
    }

    private void updateClanPrefix(Player p) {
        String clan = getClan(p);

        for (Team t : scoreboard.getTeams()) {
            t.removeEntry(p.getName());
        }

        if (clan == null) {
            p.setPlayerListName(p.getName());
            p.setCustomName(p.getName());
            p.setCustomNameVisible(false);
            return;
        }

        Team team = scoreboard.getTeam(clan);
        if (team == null) {
            team = scoreboard.registerNewTeam(clan);
            updateTeamForClan(clan);
        }

        team.addEntry(p.getName());

        p.setPlayerListName(team.getPrefix() + p.getName());
        p.setCustomName(team.getPrefix() + p.getName());
        p.setCustomNameVisible(true);
    }

    /**
     * Отправляет виртуальный нагрудник всем игрокам
     */
    private void sendGlowToAll(Player target) {
        String clan = getClan(target);
        if (clan == null) {
            sendRealChestplate(target);
            return;
        }

        ChatColor glowColor = clanGlow.get(clan);
        if (glowColor == null) {
            sendRealChestplate(target);
            return;
        }

        ItemStack virtualChest = createGlowChestplate(glowColor);

        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (viewer.equals(target)) continue;
            sendChestplatePacket(viewer, target, virtualChest);
        }
    }

    /**
     * Показывает реальный нагрудник игрока
     */
    private void sendRealChestplate(Player target) {
        ItemStack realChest = target.getInventory().getChestplate();
        if (realChest == null) realChest = new ItemStack(Material.AIR);

        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (viewer.equals(target)) continue;
            sendChestplatePacket(viewer, target, realChest);
        }
    }

    /**
     * Создаёт виртуальный нагрудник с цветом свечения
     */
    private ItemStack createGlowChestplate(ChatColor color) {
        ItemStack chest = new ItemStack(Material.LEATHER_CHESTPLATE);
        LeatherArmorMeta meta = (LeatherArmorMeta) chest.getItemMeta();
        if (meta != null) {
            meta.setColor(chatColorToBukkitColor(color));
            meta.setDisplayName(color + "Свечение клана");
            meta.setUnbreakable(true);
            meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE, ItemFlag.HIDE_ATTRIBUTES);
            chest.setItemMeta(meta);
        }
        return chest;
    }

    /**
     * Отправляет пакет с нагрудником
     */
    private void sendChestplatePacket(Player viewer, Player target, ItemStack chestplate) {
        try {
            PacketContainer packet = protocolManager.createPacket(PacketType.Play.Server.ENTITY_EQUIPMENT);
            packet.getIntegers().write(0, target.getEntityId());
            packet.getSlotStackPairLists().write(0, Collections.singletonList(
                    new Pair<>(EnumWrappers.ItemSlot.CHEST, chestplate)
            ));
            protocolManager.sendServerPacket(viewer, packet);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /**
     * Конвертация ChatColor в Bukkit Color для кожаной брони
     */
    private org.bukkit.Color chatColorToBukkitColor(ChatColor chatColor) {
        if (chatColor == null) return org.bukkit.Color.WHITE;

        switch (chatColor) {
            case BLACK: return org.bukkit.Color.fromRGB(0, 0, 0);
            case DARK_BLUE: return org.bukkit.Color.fromRGB(0, 0, 170);
            case DARK_GREEN: return org.bukkit.Color.fromRGB(0, 170, 0);
            case DARK_AQUA: return org.bukkit.Color.fromRGB(0, 170, 170);
            case DARK_RED: return org.bukkit.Color.fromRGB(170, 0, 0);
            case DARK_PURPLE: return org.bukkit.Color.fromRGB(170, 0, 170);
            case GOLD: return org.bukkit.Color.fromRGB(255, 170, 0);
            case GRAY: return org.bukkit.Color.fromRGB(170, 170, 170);
            case DARK_GRAY: return org.bukkit.Color.fromRGB(85, 85, 85);
            case BLUE: return org.bukkit.Color.fromRGB(85, 85, 255);
            case GREEN: return org.bukkit.Color.fromRGB(85, 255, 85);
            case AQUA: return org.bukkit.Color.fromRGB(85, 255, 255);
            case RED: return org.bukkit.Color.fromRGB(255, 85, 85);
            case LIGHT_PURPLE: return org.bukkit.Color.fromRGB(255, 85, 255);
            case YELLOW: return org.bukkit.Color.fromRGB(255, 255, 85);
            case WHITE: return org.bukkit.Color.fromRGB(255, 255, 255);
            default: return org.bukkit.Color.WHITE;
        }
    }

    private void giveAllPermissionsToOwner(String clan) {
        String owner = clans.getString(clan + ".owner");
        if (owner == null) return;

        for (String perm : allPerms) {
            clans.set(clan + ".perms." + owner + "." + perm, true);
        }
        saveClans();
    }

    private boolean setupEconomy() {
        if (getServer().getPluginManager().getPlugin("Vault") == null) return false;
        RegisteredServiceProvider<Economy> rsp = getServer().getServicesManager().getRegistration(Economy.class);
        if (rsp == null) return false;
        econ = rsp.getProvider();
        return econ != null;
    }

    private void saveClans() {
        try {
            clans.save(clansFile);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private String color(String s) {
        return s == null ? "" : ChatColor.translateAlternateColorCodes('&', s);
    }

    private List<String> color(List<String> list) {
        if (list == null) return null;
        List<String> l = new ArrayList<>();
        for (String s : list) l.add(color(s));
        return l;
    }

    private String getMessage(String path, Object... replacements) {
        String rawMessage = getConfig().getString("messages." + path);
        if (rawMessage == null || rawMessage.isEmpty()) {
            rawMessage = "&c[Ошибка] Сообщение не найдено: " + path;
        }

        String message = rawMessage;
        for (int i = 0; i < replacements.length; i += 2) {
            message = message.replace("%" + replacements[i] + "%", String.valueOf(replacements[i + 1]));
        }

        String prefix = getConfig().getString("plugin-prefix", "&6Кланы: &7");
        return color(prefix) + color(message);
    }

    private String getClan(Player p) {
        if (p == null) return null;
        for (String c : clans.getKeys(false)) {
            if (clans.getStringList(c + ".members").contains(p.getName())) return c;
        }
        return null;
    }

    private boolean isOwner(OfflinePlayer p, String clan) {
        if (p == null || clan == null) return false;
        return clans.getString(clan + ".owner", "").equalsIgnoreCase(p.getName());
    }

    private boolean isModerator(String clan, String playerName) {
        return allPerms.stream().allMatch(perm -> hasPermission(clan, playerName, perm));
    }

    private int getLevel(String clan) {
        int exp = clans.getInt(clan + ".exp", 0);
        return Math.min(1 + exp / getConfig().getInt("exp.per-level", 100), 50);
    }

    private int getMaxMembers(String clan) {
        int level = getLevel(clan);
        return getConfig().getInt("max-members.base", 5) + level * getConfig().getInt("max-members.per-level", 1);
    }

    private Location getClanHome(String clan) {
        return clans.contains(clan + ".home") ? clans.getLocation(clan + ".home") : null;
    }

    private void setClanHome(String clan, Location loc) {
        clans.set(clan + ".home", loc);
        saveClans();
    }

    private int getKills(OfflinePlayer player, String clan) {
        return clans.getInt(clan + ".stats." + player.getName() + ".kills", 0);
    }

    private int getDeaths(OfflinePlayer player, String clan) {
        return clans.getInt(clan + ".stats." + player.getName() + ".deaths", 0);
    }

    private int getEarnedExp(OfflinePlayer player, String clan) {
        return clans.getInt(clan + ".stats." + player.getName() + ".earned_exp", 0);
    }

    private int getEarnedPoints(OfflinePlayer player, String clan) {
        return clans.getInt(clan + ".stats." + player.getName() + ".earned_points", 0);
    }

    private void addKill(Player p, String clan) {
        int kills = getKills(p, clan) + 1;
        clans.set(clan + ".stats." + p.getName() + ".kills", kills);
        addEarnedExp(p, clan, getConfig().getInt("exp.pvp-kill-exp", 5));
    }

    private void addDeath(Player p, String clan) {
        int deaths = getDeaths(p, clan) + 1;
        clans.set(clan + ".stats." + p.getName() + ".deaths", deaths);
        saveClans();
    }

    private void addEarnedExp(Player p, String clan, int amount) {
        int oldLevel = getLevel(clan);
        clans.set(clan + ".exp", clans.getInt(clan + ".exp", 0) + amount);
        clans.set(clan + ".stats." + p.getName() + ".earned_exp", getEarnedExp(p, clan) + amount);
        saveClans();
        int newLevel = getLevel(clan);
        if (newLevel > oldLevel) {
            updateTeamForClan(clan);
        }
    }

    private boolean hasPermission(String clan, String player, String perm) {
        return clans.getBoolean(clan + ".perms." + player + "." + perm, false);
    }

    private void setPermission(String clan, String player, String perm, boolean value) {
        clans.set(clan + ".perms." + player + "." + perm, value);
        saveClans();
    }

    private void togglePermission(String clan, String player, String perm) {
        boolean current = hasPermission(clan, player, perm);
        setPermission(clan, player, perm, !current);
    }

    private void setAllPermissions(String clan, String player, boolean value) {
        for (String perm : allPerms) {
            setPermission(clan, player, perm, value);
        }
    }

    private boolean checkPermission(Player p, String clan, String perm, String messagePath) {
        if (!hasPermission(clan, p.getName(), perm)) {
            p.sendMessage(getMessage("permission." + messagePath));
            return false;
        }
        return true;
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player dead = e.getEntity();
        Player killer = dead.getKiller();
        if (killer == null) return;

        String kc = getClan(killer);
        String dc = getClan(dead);

        if (kc == null || kc.equals(dc)) {
            if (dc != null) addDeath(dead, dc);
            return;
        }

        int exp = getConfig().getInt("exp.pvp-kill-exp", 5);
        addKill(killer, kc);
        addDeath(dead, dc);
        killer.sendMessage(getMessage("pvp-kill", "exp", exp));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        new BukkitRunnable() {
            @Override
            public void run() {
                updateClanPrefix(p);
                sendGlowToAll(p);

                // Отправляем свечение всех игроков новому игроку
                for (Player online : Bukkit.getOnlinePlayers()) {
                    if (!online.equals(p)) {
                        sendGlowToAll(online);
                    }
                }
            }
        }.runTaskLater(this, 20L); // через секунду, чтобы броня подгрузилась
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        // Очищаем данные при выходе (опционально)
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        ItemStack item = e.getItemDrop().getItemStack();
        if (item.hasItemMeta() &&
                item.getItemMeta().getPersistentDataContainer()
                        .has(GLOW_CHESTPLATE_KEY, PersistentDataType.BYTE)) {

            e.setCancelled(true);
            e.getItemDrop().remove();
        }
    }

    @EventHandler
    public void onInventoryMove(InventoryClickEvent e) {
        if (e.getClickedInventory() == null) return;
        if (e.getClickedInventory().getType() == InventoryType.PLAYER) return;

        ItemStack item = e.getCurrentItem();
        if (item != null && item.hasItemMeta() &&
                item.getItemMeta().getPersistentDataContainer()
                        .has(GLOW_CHESTPLATE_KEY, PersistentDataType.BYTE)) {

            e.setCancelled(true);
        }
    }

    private void openGlowMenu(Player p) {
        String clan = getClan(p);
        if (clan == null) return;

        int size = getConfig().getInt("glow-menu.size", 27);
        if (size < 9 || size > 54 || size % 9 != 0) size = 27; // защита от неверного размера

        String title = color(getConfig().getString("glow-menu.title", "&eВыбор цвета свечения клана"));
        Inventory inv = Bukkit.createInventory(null, size, title);

        ConfigurationSection colorsSection = getConfig().getConfigurationSection("glow-menu.colors");
        int slot = 0;

        if (colorsSection != null) {
            for (String key : colorsSection.getKeys(false)) {
                if (slot >= size) break;

                ConfigurationSection colorSec = colorsSection.getConfigurationSection(key);
                if (colorSec == null) continue;

                String chatColorStr = colorSec.getString("chat-color");
                if (chatColorStr == null) continue;

                try {
                    ChatColor chatColor = ChatColor.valueOf(chatColorStr.toUpperCase());
                    Material mat = Material.matchMaterial(colorSec.getString("material", "WHITE_STAINED_GLASS_PANE"));
                    if (mat == null) mat = Material.WHITE_STAINED_GLASS_PANE;

                    String name = color(colorSec.getString("name", "&f" + chatColor.name()));
                    List<String> lore = color(colorSec.getStringList("lore"));

                    ItemStack item = createItem(mat, name, lore, null);

                    // Добавляем PersistentData, чтобы потом узнать, что это цвет
                    ItemMeta meta = item.getItemMeta();
                    if (meta != null) {
                        meta.getPersistentDataContainer().set(new NamespacedKey(this, "glow_color"),
                                org.bukkit.persistence.PersistentDataType.STRING, chatColor.name());
                        item.setItemMeta(meta);
                    }

                    inv.setItem(slot++, item);
                } catch (IllegalArgumentException ignored) {}
            }
        }

        // Прозрачный цвет
        boolean transparentEnabled = getConfig().getBoolean("glow-menu.transparent.enabled", true);
        if (transparentEnabled && slot < size) {
            Material mat = Material.matchMaterial(getConfig().getString("glow-menu.transparent.material", "GLASS_PANE"));
            if (mat == null) mat = Material.GLASS_PANE;
            String name = color(getConfig().getString("glow-menu.transparent.name", "&7Без свечения"));
            List<String> lore = color(getConfig().getStringList("glow-menu.transparent.lore"));

            ItemStack item = createItem(mat, name, lore, null);

            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.getPersistentDataContainer().set(new NamespacedKey(this, "glow_color"),
                        org.bukkit.persistence.PersistentDataType.STRING, "NONE");
                item.setItemMeta(meta);
            }

            inv.setItem(slot++, item);
        }

        p.openInventory(inv);
    }

    @EventHandler
    public void onInventoryClick(org.bukkit.event.inventory.InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        String title = e.getView().getTitle();
        String clan = getClan(p);
        if (clan == null) return;

        String glowMenuTitle = color(getConfig().getString("glow-menu.title"));

        if (!title.equals(glowMenuTitle)) return;

        e.setCancelled(true);

        ItemStack clicked = e.getCurrentItem();
        if (clicked == null || clicked.getType() == Material.AIR) return;

        ItemMeta meta = clicked.getItemMeta();
        if (meta == null) return;

        org.bukkit.persistence.PersistentDataContainer data = meta.getPersistentDataContainer();
        NamespacedKey colorKey = new NamespacedKey(this, "glow_color");
        if (!data.has(colorKey, org.bukkit.persistence.PersistentDataType.STRING)) return;

        String colorStr = data.get(colorKey, org.bukkit.persistence.PersistentDataType.STRING);
        ChatColor selectedColor = colorStr.equals("NONE") ? null : ChatColor.valueOf(colorStr);

        if (!checkPermission(p, clan, "glow", "no-glow")) {
            p.closeInventory();
            return;
        }

        clanGlow.put(clan, selectedColor);
        clans.set(clan + ".glow_color", selectedColor == null ? "NONE" : selectedColor.name());
        saveClans();

        // Обновляем свечение для всех участников клана
        for (String memberName : clans.getStringList(clan + ".members")) {
            Player member = Bukkit.getPlayer(memberName);
            if (member != null) sendGlowToAll(member);
        }

        String colorName = selectedColor == null ? "прозрачный" : getColorName(selectedColor);
        p.sendMessage(getMessage("glow.changed", "color_name", colorName));
        p.closeInventory();
    }

    private String getColorName(ChatColor color) {
        if (color == null) return "Прозрачный";
        switch (color) {
            case WHITE: return "Белый";
            case YELLOW: return "Жёлтый";
            case GOLD: return "Оранжевый";
            case RED: return "Красный";
            case DARK_RED: return "Тёмно-красный";
            case LIGHT_PURPLE: return "Розовый";
            case DARK_PURPLE: return "Фиолетовый";
            case AQUA: return "Бирюзовый";
            case DARK_AQUA: return "Тёмно-бирюзовый";
            case GREEN: return "Зелёный";
            case DARK_GREEN: return "Тёмно-зелёный";
            case BLUE: return "Синий";
            case DARK_BLUE: return "Тёмно-синий";
            case BLACK: return "Чёрный";
            case DARK_GRAY: return "Тёмно-серый";
            case GRAY: return "Серый";
            default: return color.name();
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        // Перезагрузка для админа
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("travelclans.admin")) {
                sender.sendMessage(getMessage("reload.no-permission"));
                return true;
            }

            reloadConfig();
            clans = YamlConfiguration.loadConfiguration(clansFile);
            shopConfig = YamlConfiguration.loadConfiguration(shopFile);
            levels = YamlConfiguration.loadConfiguration(levelsFile);

            // Перезагружаем команды и свечение для всех онлайн
            for (Player online : getServer().getOnlinePlayers()) {
                updateClanPrefix(online);
                sendGlowToAll(online);
            }

            sender.sendMessage(getMessage("reload.success"));
            getLogger().info("Плагин перезагружен игроком: " + sender.getName());
            return true;
        }

        if (!(sender instanceof Player)) {
            sender.sendMessage(getMessage("player-only"));
            return true;
        }

        Player p = (Player) sender;
        String clan = getClan(p);

        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            p.sendMessage(color("&6=== TravelClans ==="));
            p.sendMessage(color("&e/clan create <название> &7— создать клан"));
            p.sendMessage(color("&e/clan invite <игрок> &7— пригласить в клан"));
            p.sendMessage(color("&e/clan accept <клан> &7— принять приглашение"));
            p.sendMessage(color("&e/clan kick <игрок> &7— исключить из клана"));
            p.sendMessage(color("&e/clan promote <игрок> &7— выдать модератора"));
            p.sendMessage(color("&e/clan demote <игрок> &7— забрать модератора"));
            p.sendMessage(color("&e/clan leave &7— выйти из клана"));
            p.sendMessage(color("&e/clan pvp &7— вкл/выкл PvP в клане"));
            p.sendMessage(color("&e/clan glow &7— выбрать цвет свечения"));
            p.sendMessage(color("&e/clan shop &7— магазин клана"));
            p.sendMessage(color("&e/clan info &7— информация о клане"));
            p.sendMessage(color("&e/clan sethome &7— установить дом клана"));
            p.sendMessage(color("&e/clan home &7— телепорт домой"));
            p.sendMessage(color("&e/clan disband &7— распустить клан"));
            if (p.hasPermission("travelclans.admin")) {
                p.sendMessage(color("&c/clan admin give/take/set <клан> exp/points <число>"));
                p.sendMessage(color("&c/clan reload &7— перезагрузить плагин"));
            }
            return true;
        }

        String sub = args[0].toLowerCase();

        // INFO
        if (sub.equals("info")) {
            if (clan == null && args.length == 1) {
                p.sendMessage(getMessage("not-in-clan"));
                return true;
            }
            String targetClan = clan;
            if (args.length > 1) {
                targetClan = args[1];
                if (!clans.contains(targetClan)) {
                    p.sendMessage(color("&cКлан &e" + targetClan + " &cне существует!"));
                    return true;
                }
            }
            openClanInfoGUI(p, targetClan);
            return true;
        }

        // SHOP
        if (sub.equals("shop")) {
            if (clan == null) {
                p.sendMessage(getMessage("not-in-clan"));
                return true;
            }
            if (!isOwner(p, clan) && !hasPermission(clan, p.getName(), "shop")) {
                p.sendMessage(getMessage("permission.no-shop"));
                return true;
            }
            openClanShop(p);
            return true;
        }

        // CREATE
        if (sub.equals("create")) {
            if (clan != null) {
                p.sendMessage(getMessage("create.already-in-clan"));
                return true;
            }
            if (args.length < 2) {
                p.sendMessage(color("&cИспользование: /clan create <название>"));
                return true;
            }
            String name = args[1];
            if (clans.contains(name)) {
                p.sendMessage(getMessage("create.name-exists"));
                return true;
            }

            double cost = getConfig().getDouble("clan-create-cost", 50000);
            if (cost > 0 && econ != null) {
                if (!econ.has(p, cost)) {
                    p.sendMessage(getMessage("create.no-money", "cost", cost));
                    return true;
                }
                econ.withdrawPlayer(p, cost);
                p.sendMessage(getMessage("create.money-taken", "cost", cost));
            }

            clans.set(name + ".owner", p.getName());
            clans.set(name + ".members", Collections.singletonList(p.getName()));
            clans.set(name + ".exp", 0);
            clans.set(name + ".points", 0);
            clans.set(name + ".ff", false);
            clans.set(name + ".glow_color", "NONE");
            saveClans();

            giveAllPermissionsToOwner(name); // ← Автоматически все права лидеру

            clanFF.put(name, false);
            clanGlow.put(name, null);
            updateTeamForClan(name);
            updateClanPrefix(p);
            p.sendMessage(getMessage("create.success", "clan", name));
            return true;
        }

        // INVITE
        if (sub.equals("invite")) {
            if (clan == null) {
                p.sendMessage(getMessage("not-in-clan"));
                return true;
            }
            if (!isOwner(p, clan) && !hasPermission(clan, p.getName(), "invite")) {
                p.sendMessage(getMessage("permission.no-invite"));
                return true;
            }
            if (args.length < 2) {
                p.sendMessage(color("&cИспользование: /clan invite <игрок>"));
                return true;
            }
            Player target = Bukkit.getPlayer(args[1]);
            if (target == null) {
                p.sendMessage(color("&cИгрок &e" + args[1] + " &cне в сети!"));
                return true;
            }
            if (target.getName().equals(p.getName())) {
                p.sendMessage(color("&cВы не можете пригласить самого себя!"));
                return true;
            }
            if (getClan(target) != null) {
                p.sendMessage(color("&cИгрок &e" + target.getName() + " &cуже состоит в клане!"));
                return true;
            }
            invites.put(target.getName(), clan);
            target.sendMessage(getMessage("invite.received", "clan", clan));
            p.sendMessage(getMessage("invite.sent", "player", target.getName()));
            return true;
        }

        // ACCEPT
        if (sub.equals("accept")) {
            if (args.length < 2) {
                p.sendMessage(color("&cИспользование: /clan accept <клан>"));
                return true;
            }
            String targetClan = args[1];
            if (!invites.getOrDefault(p.getName(), "").equals(targetClan)) {
                p.sendMessage(getMessage("invite.no-invite"));
                return true;
            }
            List<String> members = clans.getStringList(targetClan + ".members");
            members.add(p.getName());
            clans.set(targetClan + ".members", members);
            saveClans();
            invites.remove(p.getName());
            updateClanPrefix(p);
            p.sendMessage(getMessage("accept.success", "clan", targetClan));
            return true;
        }

        // KICK
        if (sub.equals("kick")) {
            if (clan == null) {
                p.sendMessage(getMessage("not-in-clan"));
                return true;
            }
            if (!isOwner(p, clan) && !hasPermission(clan, p.getName(), "kick")) {
                p.sendMessage(getMessage("permission.no-kick"));
                return true;
            }
            if (args.length < 2) {
                p.sendMessage(color("&cИспользование: /clan kick <игрок>"));
                return true;
            }
            String kickName = args[1];
            List<String> members = clans.getStringList(clan + ".members");
            if (!members.contains(kickName)) {
                p.sendMessage(color("&cИгрок &e" + kickName + " &cне состоит в вашем клане!"));
                return true;
            }
            if (kickName.equalsIgnoreCase(p.getName())) {
                p.sendMessage(getMessage("kick.cant-kick-self"));
                return true;
            }
            OfflinePlayer kickPlayer = Bukkit.getOfflinePlayer(kickName);
            if (isOwner(kickPlayer, clan)) {
                p.sendMessage(getMessage("kick.cant-kick-leader"));
                return true;
            }
            if (isModerator(clan, kickName)) {
                p.sendMessage(getMessage("kick.cant-kick-moderator"));
                return true;
            }

            members.remove(kickName);
            clans.set(clan + ".members", members);
            clans.set(clan + ".stats." + kickName, null);
            clans.set(clan + ".perms." + kickName, null);
            saveClans();

            Player kicked = Bukkit.getPlayer(kickName);
            if (kicked != null) {
                kicked.sendMessage(getMessage("kick.kicked-message", "clan", clan));
                updateClanPrefix(kicked);
            }
            p.sendMessage(getMessage("kick.success", "player", kickName));
            return true;
        }

        // PROMOTE
        if (sub.equals("promote")) {
            if (clan == null) {
                p.sendMessage(getMessage("not-in-clan"));
                return true;
            }
            if (!isOwner(p, clan)) {
                p.sendMessage(getMessage("promote.only-leader"));
                return true;
            }
            if (args.length < 2) {
                p.sendMessage(color("&cИспользование: /clan promote <игрок>"));
                return true;
            }
            String targetName = args[1];
            List<String> members = clans.getStringList(clan + ".members");
            if (!members.contains(targetName)) {
                p.sendMessage(color("&cИгрок &e" + targetName + " &cне состоит в вашем клане!"));
                return true;
            }
            OfflinePlayer target = Bukkit.getOfflinePlayer(targetName);
            if (isOwner(target, clan)) {
                p.sendMessage(getMessage("promote.cant-leader"));
                return true;
            }
            if (targetName.equalsIgnoreCase(p.getName())) {
                p.sendMessage(getMessage("promote.cant-self"));
                return true;
            }
            if (isModerator(clan, targetName)) {
                p.sendMessage(getMessage("promote.already"));
                return true;
            }

            setAllPermissions(clan, targetName, true);
            p.sendMessage(getMessage("promote.success", "player", targetName));
            Player tp = Bukkit.getPlayer(targetName);
            if (tp != null) tp.sendMessage(getMessage("promote.received"));
            return true;
        }

        // DEMOTE
        if (sub.equals("demote")) {
            if (clan == null) {
                p.sendMessage(getMessage("not-in-clan"));
                return true;
            }
            if (!isOwner(p, clan)) {
                p.sendMessage(getMessage("demote.only-leader"));
                return true;
            }
            if (args.length < 2) {
                p.sendMessage(color("&cИспользование: /clan demote <игрок>"));
                return true;
            }
            String targetName = args[1];
            List<String> members = clans.getStringList(clan + ".members");
            if (!members.contains(targetName)) {
                p.sendMessage(color("&cИгрок &e" + targetName + " &cне состоит в вашем клане!"));
                return true;
            }
            if (!isModerator(clan, targetName)) {
                p.sendMessage(getMessage("demote.not-moderator"));
                return true;
            }
            if (targetName.equalsIgnoreCase(p.getName())) {
                p.sendMessage(getMessage("demote.cant-self"));
                return true;
            }

            setAllPermissions(clan, targetName, false);
            p.sendMessage(getMessage("demote.success", "player", targetName));
            Player tp = Bukkit.getPlayer(targetName);
            if (tp != null) tp.sendMessage(getMessage("demote.received"));
            return true;
        }

        // LEAVE
        if (sub.equals("leave")) {
            if (clan == null) {
                p.sendMessage(getMessage("not-in-clan"));
                return true;
            }
            if (isOwner(p, clan)) {
                p.sendMessage(getMessage("leave.leader-cant-leave"));
                return true;
            }
            List<String> members = clans.getStringList(clan + ".members");
            members.remove(p.getName());
            clans.set(clan + ".members", members);
            saveClans();
            updateClanPrefix(p);
            p.sendMessage(getMessage("leave.success", "clan", clan));
            return true;
        }

        // PVP
        if (sub.equals("pvp")) {
            if (clan == null) {
                p.sendMessage(getMessage("not-in-clan"));
                return true;
            }
            if (!isOwner(p, clan) && !hasPermission(clan, p.getName(), "pvp")) {
                p.sendMessage(getMessage("permission.no-pvp"));
                return true;
            }
            Team team = scoreboard.getTeam(clan);
            if (team == null) return true;
            boolean current = team.getOption(Team.Option.COLLISION_RULE) == Team.OptionStatus.ALWAYS;
            boolean newState = !current;
            team.setOption(Team.Option.COLLISION_RULE, newState ? Team.OptionStatus.ALWAYS : Team.OptionStatus.NEVER);
            clanFF.put(clan, newState);
            clans.set(clan + ".ff", newState);
            saveClans();
            p.sendMessage(getMessage(newState ? "pvp.enabled" : "pvp.disabled"));
            return true;
        }

        // GLOW
        if (sub.equals("glow")) {
            if (clan == null) {
                p.sendMessage(getMessage("not-in-clan"));
                return true;
            }
            if (!isOwner(p, clan) && !hasPermission(clan, p.getName(), "glow")) {
                p.sendMessage(getMessage("permission.no-glow"));
                return true;
            }
            openGlowMenu(p);
            return true;
        }

        // SETHOME
        if (sub.equals("sethome")) {
            if (clan == null) {
                p.sendMessage(getMessage("not-in-clan"));
                return true;
            }
            if (!isOwner(p, clan) && !hasPermission(clan, p.getName(), "sethome")) {
                p.sendMessage(getMessage("permission.no-sethome"));
                return true;
            }
            setClanHome(clan, p.getLocation());
            p.sendMessage(getMessage("home.set"));
            return true;
        }

        // HOME
        if (sub.equals("home")) {
            if (clan == null) {
                p.sendMessage(getMessage("not-in-clan"));
                return true;
            }
            Location home = getClanHome(clan);
            if (home == null) {
                p.sendMessage(getMessage("home.not-set"));
                return true;
            }
            p.teleport(home);
            p.sendMessage(getMessage("home.teleport"));
            return true;
        }

        // DISBAND
        if (sub.equals("disband")) {
            if (clan == null) {
                p.sendMessage(getMessage("not-in-clan"));
                return true;
            }
            if (!isOwner(p, clan)) {
                p.sendMessage(getMessage("disband.only-leader"));
                return true;
            }
            Team team = scoreboard.getTeam(clan);
            if (team != null) team.unregister();
            clans.set(clan, null);
            clanFF.remove(clan);
            clanGlow.remove(clan);
            saveClans();
            for (Player online : getServer().getOnlinePlayers()) {
                updateClanPrefix(online);
            }
            p.sendMessage(getMessage("disband.success", "clan", clan));
            updateClanPrefix(p);
            return true;
        }

        // ADMIN команды
        if (sub.equals("admin") && p.hasPermission("travelclans.admin")) {
            if (args.length < 5) {
                p.sendMessage(color("&cИспользование: /clan admin give/take/set <клан> exp/points <число>"));
                return true;
            }
            String action = args[1].toLowerCase();
            String targetClan = args[2];
            String type = args[3].toLowerCase();
            int amount;
            try {
                amount = Integer.parseInt(args[4]);
            } catch (NumberFormatException ex) {
                p.sendMessage(color("&cНеверное число!"));
                return true;
            }

            if (!clans.contains(targetClan)) {
                p.sendMessage(color("&cКлан &e" + targetClan + " &cне существует!"));
                return true;
            }

            if (type.equals("exp")) {
                int current = clans.getInt(targetClan + ".exp", 0);
                int newVal = current;
                if ("give".equals(action)) newVal = current + amount;
                else if ("take".equals(action)) newVal = Math.max(0, current - amount);
                else if ("set".equals(action)) newVal = amount;

                clans.set(targetClan + ".exp", newVal);
                saveClans();
                updateTeamForClan(targetClan);
                p.sendMessage(color("&aEXP клана &e" + targetClan + " &aустановлен на &e" + newVal));
            } else if (type.equals("points")) {
                int current = clans.getInt(targetClan + ".points", 0);
                int newVal = current;
                if ("give".equals(action)) newVal = current + amount;
                else if ("take".equals(action)) newVal = Math.max(0, current - amount);
                else if ("set".equals(action)) newVal = amount;

                clans.set(targetClan + ".points", newVal);
                saveClans();
                p.sendMessage(color("&aПоинты клана &e" + targetClan + " &aустановлены на &e" + newVal));
            } else {
                p.sendMessage(color("&cТип должен быть exp или points"));
            }
            return true;
        }

        p.sendMessage(getMessage("unknown-command"));
        return true;
    }

    private void openClanInfoGUI(Player p, String clan) {
        Inventory inv = Bukkit.createInventory(null, 54, color(getConfig().getString("gui.titles.clan-info")));

        int level = getLevel(clan);
        int currentExp = clans.getInt(clan + ".exp", 0);
        int expNeeded = level * getConfig().getInt("exp.per-level", 100);
        int membersCount = clans.getStringList(clan + ".members").size();
        int maxMembers = getMaxMembers(clan);
        int onlineCount = 0;
        for (String memberName : clans.getStringList(clan + ".members")) {
            if (Bukkit.getPlayer(memberName) != null && Bukkit.getPlayer(memberName).isOnline()) onlineCount++;
        }
        int points = clans.getInt(clan + ".points", 0);

        List<String> clockLore = new ArrayList<>(getConfig().getStringList("gui.items.clan-info-clock.lore"));
        for (int i = 0; i < clockLore.size(); i++) {
            clockLore.set(i, clockLore.get(i)
                    .replace("%clan%", clan)
                    .replace("%level%", String.valueOf(level))
                    .replace("%exp%", String.valueOf(currentExp))
                    .replace("%needed_exp%", String.valueOf(expNeeded))
                    .replace("%points%", String.valueOf(points))
                    .replace("%members%", String.valueOf(membersCount))
                    .replace("%max_members%", String.valueOf(maxMembers))
                    .replace("%online%", String.valueOf(onlineCount)));
        }

        inv.setItem(4, createItem(Material.CLOCK, getConfig().getString("gui.items.clan-info-clock.name"), color(clockLore), "clan-info"));

        List<String> members = clans.getStringList(clan + ".members");
        int slot = 9;
        for (String memberName : members) {
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            if (meta != null) {
                meta.setOwner(memberName);
                OfflinePlayer member = Bukkit.getOfflinePlayer(memberName);
                boolean online = member.isOnline();
                int kills = getKills(member, clan);
                int deaths = getDeaths(member, clan);
                double kd = deaths == 0 ? kills : Math.round((double) kills / deaths * 100.0) / 100.0;

                String roleKey = isOwner(member, clan) ? "leader" : isModerator(clan, memberName) ? "moderator" : "member";
                String role = getConfig().getString("messages.roles." + roleKey);
                String status = getConfig().getString("messages.status." + (online ? "online" : "offline"));

                List<String> lore = new ArrayList<>(getConfig().getStringList("gui.items.member-head-in-list.lore"));
                for (int i = 0; i < lore.size(); i++) {
                    lore.set(i, lore.get(i)
                            .replace("%player%", memberName)
                            .replace("%role%", color(role))
                            .replace("%status%", color(status))
                            .replace("%kills%", String.valueOf(kills))
                            .replace("%deaths%", String.valueOf(deaths))
                            .replace("%kd%", String.format("%.2f", kd))
                            .replace("%earned_exp%", String.valueOf(getEarnedExp(member, clan)))
                            .replace("%earned_points%", String.valueOf(getEarnedPoints(member, clan))));
                }

                meta.setDisplayName(color(getConfig().getString("gui.items.member-head-in-list.name").replace("%player%", memberName)));
                meta.setLore(color(lore));
                head.setItemMeta(meta);
            }
            inv.setItem(slot++, head);
            if (slot % 9 == 0) slot += 1;
        }

        p.openInventory(inv);
    }

    private void openPlayerInfoGUI(Player p, String clan, String targetName) {
        String title = color(getConfig().getString("gui.titles.player-info").replace("%player%", targetName));
        Inventory inv = Bukkit.createInventory(null, 54, title);

        OfflinePlayer target = Bukkit.getOfflinePlayer(targetName);
        boolean online = target.isOnline();
        boolean isOwner = isOwner(target, clan);
        boolean isMod = isModerator(clan, targetName);

        int kills = getKills(target, clan);
        int deaths = getDeaths(target, clan);
        double kd = deaths == 0 ? kills : Math.round((double) kills / deaths * 100.0) / 100.0;

        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) head.getItemMeta();
        if (meta != null) {
            meta.setOwner(targetName);
            String roleKey = isOwner ? "leader" : isMod ? "moderator" : "member";
            String role = getConfig().getString("messages.roles." + roleKey);
            String status = getConfig().getString("messages.status." + (online ? "online" : "offline"));

            List<String> lore = new ArrayList<>(getConfig().getStringList("gui.items.player-head.lore"));
            for (int i = 0; i < lore.size(); i++) {
                lore.set(i, lore.get(i)
                        .replace("%role%", color(role))
                        .replace("%status%", color(status))
                        .replace("%kills%", String.valueOf(kills))
                        .replace("%deaths%", String.valueOf(deaths))
                        .replace("%kd%", String.format("%.2f", kd))
                        .replace("%earned_exp%", String.valueOf(getEarnedExp(target, clan)))
                        .replace("%earned_points%", String.valueOf(getEarnedPoints(target, clan))));
            }

            meta.setDisplayName(color(getConfig().getString("gui.items.player-head.name").replace("%player%", targetName)));
            meta.setLore(color(lore));
            head.setItemMeta(meta);
        }
        inv.setItem(4, head);

        if (isOwner(p, clan)) {
            createPermissionButton(inv, 21, clan, targetName, "shop");
            createPermissionButton(inv, 22, clan, targetName, "kick");
            createPermissionButton(inv, 23, clan, targetName, "sethome");
            createPermissionButton(inv, 30, clan, targetName, "invite");
            createPermissionButton(inv, 31, clan, targetName, "pvp");
            createPermissionButton(inv, 32, clan, targetName, "glow");
        }

        inv.setItem(45, createItem(Material.ARROW, getConfig().getString("gui.items.back-button.name"),
                color(getConfig().getStringList("gui.items.back-button.lore")), "back-button"));

        if (isOwner(p, clan) && !isOwner && !targetName.equalsIgnoreCase(p.getName()) && !isMod) {
            inv.setItem(53, createItem(Material.BARRIER, getConfig().getString("gui.items.kick-button.name"),
                    color(getConfig().getStringList("gui.items.kick-button.lore")), "kick-button"));
        }

        p.openInventory(inv);
    }

    private void createPermissionButton(Inventory inv, int slot, String clan, String targetName, String perm) {
        boolean hasPerm = hasPermission(clan, targetName, perm);
        Material dye = hasPerm ? Material.LIME_DYE : Material.GRAY_DYE;

        ItemStack item = new ItemStack(dye);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            String display = getConfig().getString("gui.items.permission-button." + perm, "&f" + perm);
            meta.setDisplayName(color(display));

            String state = getConfig().getString("gui.items.permission-" + (hasPerm ? "enabled" : "disabled"));
            meta.setLore(Collections.singletonList(color(state)));

            meta.getPersistentDataContainer().set(new NamespacedKey(this, "permission_type"), PersistentDataType.STRING, perm);
            meta.getPersistentDataContainer().set(new NamespacedKey(this, "target_player"), PersistentDataType.STRING, targetName);

            int cmd = getConfig().getInt("custom-model-data.player-perm-" + perm, 0);
            if (cmd > 0) meta.setCustomModelData(cmd);

            item.setItemMeta(meta);
        }
        inv.setItem(slot, item);
    }

    private void openClanShop(Player p) {
        String clan = getClan(p);
        Inventory inv = Bukkit.createInventory(null, 54, color(getConfig().getString("gui.titles.shop-main")));

        if (shopConfig.contains("categories.resources.slot")) {
            int slot = shopConfig.getInt("categories.resources.slot");
            Material icon = Material.matchMaterial(shopConfig.getString("categories.resources.icon", "CHEST"));
            String name = color(shopConfig.getString("categories.resources.name"));
            List<String> lore = color(shopConfig.getStringList("categories.resources.lore"));
            inv.setItem(slot, createItem(icon, name, lore, null));
        }

        if (shopConfig.contains("categories.kits.slot")) {
            int slot = shopConfig.getInt("categories.kits.slot");
            Material icon = Material.matchMaterial(shopConfig.getString("categories.kits.icon", "DIAMOND_SWORD"));
            String name = color(shopConfig.getString("categories.kits.name"));
            List<String> lore = color(shopConfig.getStringList("categories.kits.lore"));
            inv.setItem(slot, createItem(icon, name, lore, null));
        }

        int points = clans.getInt(clan + ".points", 0);
        Material coinsMat = Material.matchMaterial(shopConfig.getString("coins-item.material", "SUNFLOWER"));
        List<String> coinsLore = new ArrayList<>(color(shopConfig.getStringList("coins-item.lore")));
        coinsLore.replaceAll(line -> line.replace("%points%", String.valueOf(points)));
        inv.setItem(53, createItem(coinsMat, shopConfig.getString("coins-item.name"), coinsLore, null));

        p.openInventory(inv);
    }

    private void openResourcesMenu(Player p) {
        Inventory inv = Bukkit.createInventory(null, 54, color(getConfig().getString("gui.titles.resources")));

        for (String sub : Arrays.asList("shulkers", "spawners", "items")) {
            String path = "subcategories." + sub;
            if (shopConfig.contains(path + ".slot")) {
                int slot = shopConfig.getInt(path + ".slot");
                Material icon = Material.matchMaterial(shopConfig.getString(path + ".icon"));
                String name = color(shopConfig.getString(path + ".name"));
                inv.setItem(slot, createItem(icon, name, null, null));
            }
        }

        inv.setItem(49, createItem(Material.BARRIER, getConfig().getString("gui.items.back-button.name"),
                color(getConfig().getStringList("gui.items.back-button.lore")), "back-button"));

        String clan = getClan(p);
        int points = clans.getInt(clan + ".points", 0);
        Material coinsMat = Material.matchMaterial(shopConfig.getString("coins-item.material"));
        List<String> coinsLore = new ArrayList<>(color(shopConfig.getStringList("coins-item.lore")));
        coinsLore.replaceAll(line -> line.replace("%points%", String.valueOf(points)));
        inv.setItem(53, createItem(coinsMat, shopConfig.getString("coins-item.name"), coinsLore, null));

        p.openInventory(inv);
    }

    private void openCategoryShop(Player p, String category) {
        String clan = getClan(p);
        String title = color(getConfig().getString("gui.titles." + category));
        Inventory inv = Bukkit.createInventory(null, 54, title);

        if (shopConfig.isConfigurationSection("items." + category)) {
            for (String key : shopConfig.getConfigurationSection("items." + category).getKeys(false)) {
                String path = "items." + category + "." + key;
                int slot = shopConfig.getInt(path + ".slot", -1);
                if (slot == -1) continue;

                Material mat = Material.matchMaterial(shopConfig.getString(path + ".material"));
                if (mat == null) continue;

                String name = shopConfig.getString(path + ".name");
                List<String> lore = new ArrayList<>(color(shopConfig.getStringList(path + ".lore")));
                int price = shopConfig.getInt(path + ".price");
                lore.add(color("&7Цена: &e" + price + " коинов"));

                ItemStack item = new ItemStack(mat, shopConfig.getInt(path + ".amount", 1));
                ItemMeta meta = item.getItemMeta();
                if (meta != null) {
                    meta.setDisplayName(color(name));
                    meta.setLore(lore);
                    int cmd = shopConfig.getInt(path + ".custom-model-data", 0);
                    if (cmd > 0) meta.setCustomModelData(cmd);
                    item.setItemMeta(meta);
                }
                inv.setItem(slot, item);
            }
        }

        inv.setItem(49, createItem(Material.BARRIER, getConfig().getString("gui.items.back-button.name"),
                color(getConfig().getStringList("gui.items.back-button.lore")), "back-button"));

        int points = clans.getInt(clan + ".points", 0);
        Material coinsMat = Material.matchMaterial(shopConfig.getString("coins-item.material"));
        List<String> coinsLore = new ArrayList<>(color(shopConfig.getStringList("coins-item.lore")));
        coinsLore.replaceAll(line -> line.replace("%points%", String.valueOf(points)));
        inv.setItem(53, createItem(coinsMat, shopConfig.getString("coins-item.name"), coinsLore, null));

        p.openInventory(inv);
    }

    private void openKitsMenu(Player p) {
        String clan = getClan(p);
        Inventory inv = Bukkit.createInventory(null, 54, color(getConfig().getString("gui.titles.kits")));

        if (shopConfig.isConfigurationSection("kits")) {
            for (String key : shopConfig.getConfigurationSection("kits").getKeys(false)) {
                String path = "kits." + key;
                int slot = shopConfig.getInt(path + ".slot");
                Material icon = Material.matchMaterial(shopConfig.getString(path + ".icon", "CHEST"));
                if (icon == null) icon = Material.CHEST;
                String name = shopConfig.getString(path + ".name");
                List<String> lore = new ArrayList<>(color(shopConfig.getStringList(path + ".lore")));
                int price = shopConfig.getInt(path + ".price");
                lore.add(color("&7Цена: &e" + price + " коинов"));

                ItemStack item = new ItemStack(icon);
                ItemMeta meta = item.getItemMeta();
                if (meta != null) {
                    meta.setDisplayName(color(name));
                    meta.setLore(lore);
                    int cmd = shopConfig.getInt(path + ".custom-model-data", 0);
                    if (cmd > 0) meta.setCustomModelData(cmd);
                    item.setItemMeta(meta);
                }
                inv.setItem(slot, item);
            }
        }

        inv.setItem(49, createItem(Material.BARRIER, getConfig().getString("gui.items.back-button.name"),
                color(getConfig().getStringList("gui.items.back-button.lore")), "back-button"));

        int points = clans.getInt(clan + ".points", 0);
        Material coinsMat = Material.matchMaterial(shopConfig.getString("coins-item.material"));
        List<String> coinsLore = new ArrayList<>(color(shopConfig.getStringList("coins-item.lore")));
        coinsLore.replaceAll(line -> line.replace("%points%", String.valueOf(points)));
        inv.setItem(53, createItem(coinsMat, shopConfig.getString("coins-item.name"), coinsLore, null));

        p.openInventory(inv);
    }

    private ItemStack createItem(Material m, String name, List<String> lore, String cmdKey) {
        ItemStack i = new ItemStack(m);
        ItemMeta im = i.getItemMeta();
        if (im != null) {
            if (name != null) im.setDisplayName(color(name));
            if (lore != null) im.setLore(lore);

            if (cmdKey != null) {
                int cmd = getConfig().getInt("custom-model-data." + cmdKey, 0);
                if (cmd > 0) im.setCustomModelData(cmd);
            }

            i.setItemMeta(im);
        }
        return i;
    }

    public class TravelClanPlaceholder extends PlaceholderExpansion {
        private final ru.travel.travelclans.TravelClans plugin;

        public TravelClanPlaceholder(ru.travel.travelclans.TravelClans plugin) {
            this.plugin = plugin;
        }

        @Override
        public String getIdentifier() {
            return "travelclan";
        }

        @Override
        public String getAuthor() {
            return "Travel";
        }

        @Override
        public String getVersion() {
            return "2.0";
        }

        @Override
        public boolean persist() {
            return true;
        }

        @Override
        public String onPlaceholderRequest(Player p, String params) {
            if (p == null) return "";

            String clan = plugin.getClan(p);
            if (clan == null) {
                if (params.equalsIgnoreCase("prefix")) return "";
                if (params.equalsIgnoreCase("name") || params.equalsIgnoreCase("clan")) return "Без клана";
                return "0";
            }

            switch (params.toLowerCase()) {
                case "name":
                case "clan":
                    return clan;
                case "level":
                    return String.valueOf(plugin.getLevel(clan));
                case "exp":
                    return String.valueOf(plugin.clans.getInt(clan + ".exp", 0));
                case "points":
                    return String.valueOf(plugin.clans.getInt(clan + ".points", 0));
                case "prefix":
                    int level = plugin.getLevel(clan);
                    String code = plugin.levels.getString(level + ".color", "&f");
                    ChatColor col = ChatColor.getByChar(code.charAt(1));
                    String format = plugin.getConfig().getString("clan-prefix.format", "%color%[%clan%] ");
                    return plugin.color(format.replace("%color%", col.toString()).replace("%clan%", clan));
                case "owner":
                    return plugin.clans.getString(clan + ".owner", "Неизвестно");
                case "members_count":
                    return String.valueOf(plugin.clans.getStringList(clan + ".members").size());
                case "max_members":
                    return String.valueOf(plugin.getMaxMembers(clan));
                case "online":
                    int onlineCount = 0;
                    for (String member : plugin.clans.getStringList(clan + ".members")) {
                        Player op = Bukkit.getPlayer(member);
                        if (op != null && op.isOnline()) onlineCount++;
                    }
                    return String.valueOf(onlineCount);
                case "glow":
                    String glowColor = clans.getString(clan + ".glow_color", "NONE");
                    return glowColor.equals("NONE") ? "Без свечения" : glowColor;
                default:
                    return null;
            }
        }
    }
}