package ru.donshop;

import net.md_5.bungee.api.ChatColor;
import org.black_ixx.playerpoints.PlayerPoints;
import org.black_ixx.playerpoints.PlayerPointsAPI;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkEffectMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * DonShop — совместим с Spigot/Paper 1.16.5 – 1.21.x.
 * Важно для совместимости: не использовать getView() (InventoryView стал интерфейсом в 1.21),
 * не использовать enum-методы у Sound/PotionEffectType, не ссылаться на ItemFlag напрямую,
 * если флаг есть не во всех версиях.
 */
public class DonShop extends JavaPlugin implements CommandExecutor, Listener {

    private PlayerPointsAPI points;
    private NamespacedKey sphereKey;

    /** Старые и новые названия одних и тех же эффектов (переименованы в 1.20.5). */
    private static final String[][] EFFECT_ALIASES = {
            {"INCREASE_DAMAGE", "STRENGTH"},
            {"FAST_DIGGING", "HASTE"},
            {"SLOW_DIGGING", "MINING_FATIGUE"},
            {"JUMP", "JUMP_BOOST"},
            {"DAMAGE_RESISTANCE", "RESISTANCE"},
            {"SLOW", "SLOWNESS"},
            {"CONFUSION", "NAUSEA"},
            {"HEAL", "INSTANT_HEALTH"},
            {"HARM", "INSTANT_DAMAGE"}
    };

    private static class ShopHolder implements InventoryHolder {
        private Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        sphereKey = new NamespacedKey(this, "sphere");

        PlayerPoints pp = PlayerPoints.getInstance();
        if (pp == null) {
            getLogger().severe("PlayerPoints не найден! Отключаюсь.");
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }
        points = pp.getAPI();

        getCommand("donshop").setExecutor(this);
        Bukkit.getPluginManager().registerEvents(this, this);
    }

    // ---------- Команда ----------

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("donshop.admin")) {
                sender.sendMessage(msg("no-permission"));
                return true;
            }
            reloadConfig();
            sender.sendMessage(msg("reloaded"));
            return true;
        }

        if (!(sender instanceof Player)) {
            sender.sendMessage(getConfig().getString("messages.only-player"));
            return true;
        }
        Player player = (Player) sender;
        if (!player.hasPermission("donshop.use")) {
            player.sendMessage(msg("no-permission"));
            return true;
        }
        openMenu(player);
        return true;
    }

    // ---------- Меню ----------

    private void openMenu(Player player) {
        int size = getConfig().getInt("menu-size", 27);
        ShopHolder holder = new ShopHolder();
        Inventory inv = Bukkit.createInventory(holder, size, color(getConfig().getString("menu-title")));
        holder.inventory = inv;

        ItemStack filler = new ItemStack(Material.BLACK_STAINED_GLASS_PANE);
        ItemMeta fm = filler.getItemMeta();
        fm.setDisplayName(" ");
        filler.setItemMeta(fm);
        for (int i = 0; i < size; i++) inv.setItem(i, filler);

        int balance = points.look(player.getUniqueId());

        ConfigurationSection sec = getConfig().getConfigurationSection("spheres");
        if (sec != null) {
            for (String id : sec.getKeys(false)) {
                ConfigurationSection s = sec.getConfigurationSection(id);
                if (s == null) continue;
                int slot = s.getInt("slot");
                if (slot < 0 || slot >= size) continue;
                inv.setItem(slot, buildSphere(id, s, balance));
            }
        }
        player.openInventory(inv);
    }

    private ItemStack buildSphere(String id, ConfigurationSection s, int balance) {
        String hex = s.getString("color", "#FFFFFF");
        int price = s.getInt("price");

        ItemStack item = new ItemStack(Material.FIREWORK_STAR);
        FireworkEffectMeta meta = (FireworkEffectMeta) item.getItemMeta();
        meta.setEffect(FireworkEffect.builder().withColor(parseColor(hex)).build());
        meta.setDisplayName(ChatColor.of(hex) + "" + ChatColor.BOLD + s.getString("name", id));

        List<String> lore = new ArrayList<>();
        lore.add("");
        for (String line : s.getStringList("lore")) lore.add(color(line));
        lore.add("");
        lore.add(color("&7Цена: &e" + price + " поинтов"));
        lore.add(color("&7Ваш баланс: &f" + balance));
        lore.add("");
        lore.add(balance >= price ? color("&aНажмите, чтобы купить") : color("&cНедостаточно поинтов"));
        meta.setLore(lore);

        // Флаги, которых может не быть в старых/новых версиях — добавляем по имени
        for (String flagName : Arrays.asList("HIDE_ATTRIBUTES", "HIDE_POTION_EFFECTS", "HIDE_ADDITIONAL_TOOLTIP")) {
            try {
                meta.addItemFlags(ItemFlag.valueOf(flagName));
            } catch (IllegalArgumentException ignored) {
                // такого флага нет в этой версии
            }
        }

        meta.getPersistentDataContainer().set(sphereKey, PersistentDataType.STRING, id);
        item.setItemMeta(meta);
        return item;
    }

    private boolean isShop(Inventory inv) {
        return inv != null && inv.getHolder() instanceof ShopHolder;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        // e.getInventory() = верхний инвентарь (без getView(), чтобы работало на 1.16 – 1.21)
        if (!isShop(e.getInventory())) return;
        e.setCancelled(true);

        if (e.getClickedInventory() == null || !isShop(e.getClickedInventory())) return;
        ItemStack clicked = e.getCurrentItem();
        if (clicked == null || !clicked.hasItemMeta()) return;

        String id = clicked.getItemMeta().getPersistentDataContainer().get(sphereKey, PersistentDataType.STRING);
        if (id == null) return;

        buy((Player) e.getWhoClicked(), id);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (isShop(e.getInventory())) e.setCancelled(true);
    }

    // ---------- Покупка ----------

    private void buy(Player player, String id) {
        ConfigurationSection s = getConfig().getConfigurationSection("spheres." + id);
        if (s == null) return;

        int price = s.getInt("price");
        int balance = points.look(player.getUniqueId());

        if (balance < price) {
            player.sendMessage(msg("not-enough")
                    .replace("%price%", String.valueOf(price))
                    .replace("%balance%", String.valueOf(balance)));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }

        if (!points.take(player.getUniqueId(), price)) {
            player.sendMessage(msg("error"));
            return;
        }

        for (String raw : s.getStringList("effects")) {
            String[] p = raw.split(":");
            if (p.length < 3) continue;
            PotionEffectType type = findEffect(p[0]);
            if (type == null) {
                getLogger().warning("Неизвестный эффект: " + p[0]);
                continue;
            }
            try {
                int amp = Math.max(0, Integer.parseInt(p[1].trim()) - 1);
                int ticks = Integer.parseInt(p[2].trim()) * 20;
                player.addPotionEffect(new PotionEffect(type, ticks, amp, true, true, true));
            } catch (NumberFormatException ex) {
                getLogger().warning("Неверный формат эффекта: " + raw);
            }
        }

        for (String command : s.getStringList("commands")) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command.replace("%player%", player.getName()));
        }

        String coloredName = ChatColor.of(s.getString("color", "#FFFFFF")) + s.getString("name", id);
        player.sendMessage(msg("bought").replace("%sphere%", coloredName));
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.2f);

        openMenu(player);
    }

    // ---------- Утилиты ----------

    /** Ищет эффект по любому из названий (старому или новому). */
    @SuppressWarnings("deprecation")
    private PotionEffectType findEffect(String name) {
        String up = name.trim().toUpperCase();
        PotionEffectType t = PotionEffectType.getByName(up);
        if (t != null) return t;
        for (String[] group : EFFECT_ALIASES) {
            if (Arrays.asList(group).contains(up)) {
                for (String alt : group) {
                    t = PotionEffectType.getByName(alt);
                    if (t != null) return t;
                }
            }
        }
        return null;
    }

    private String msg(String key) {
        return color(getConfig().getString("messages." + key, key));
    }

    private static String color(String s) {
        return ChatColor.translateAlternateColorCodes('&', s == null ? "" : s);
    }

    private static Color parseColor(String hex) {
        try {
            return Color.fromRGB(Integer.parseInt(hex.replace("#", ""), 16));
        } catch (Exception e) {
            return Color.WHITE;
        }
    }
}
