package com.lemonmc.rtp;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.List;

public class RtpGuiManager implements Listener {

    private final LemonRTPPlugin plugin;
    private final RtpAnimationManager animationManager;

    public RtpGuiManager(LemonRTPPlugin plugin, RtpAnimationManager animationManager) {
        this.plugin = plugin;
        this.animationManager = animationManager;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    private String getGuiTitle() {
        return plugin.colorize("&8&lRANDOM TELEPORT &7- &eSELECT WORLD");
    }

    public void openRtpMenu(Player player) {
        Inventory inv = Bukkit.createInventory(null, 27, getGuiTitle());

        ItemStack darkPane = createItem(Material.BLACK_STAINED_GLASS_PANE, plugin.colorize("&8."), List.of());
        ItemStack grayPane = createItem(Material.GRAY_STAINED_GLASS_PANE, plugin.colorize("&7."), List.of());

        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, (i % 2 == 0) ? darkPane : grayPane);
        }

        int cooldownSec = plugin.getConfig().getInt("settings.cooldown-seconds", 30);
        long remainingSec = animationManager.getRemainingCooldownSeconds(player);
        String cdLine = player.hasPermission("lemonrtp.bypass.cooldown")
                ? plugin.colorize("&7Cooldown: &aBypassed")
                : (remainingSec > 0
                ? plugin.colorize("&7Cooldown: &c" + remainingSec + "s remaining")
                : plugin.colorize("&7Cooldown: &e" + cooldownSec + "s"));

        int protSec = plugin.getConfig().getInt("protection.duration-seconds", 6);
        String protLine = plugin.getConfig().getBoolean("protection.enabled", true)
                ? plugin.colorize("&7Arrival Shield: &a" + protSec + "s")
                : plugin.colorize("&7Arrival Shield: &8Disabled");

        double hopBlocks = plugin.getConfig().getDouble("cinematic.hop-height-blocks", 4.0);

        inv.setItem(11, createItem(
                Material.GRASS_BLOCK,
                plugin.colorize("&a&lOVERWORLD"),
                List.of(
                        plugin.colorize("&8&m------------------------"),
                        plugin.colorize("&7DESCRIPTION >>"),
                        plugin.colorize("&fLow-hop (" + hopBlocks + " blocks) RTP with"),
                        plugin.colorize("&forbiting grass blocks and"),
                        plugin.colorize("&ffreelook pull-back camera."),
                        plugin.colorize("&8&m------------------------"),
                        plugin.colorize("&7INFORMATION >>"),
                        cdLine,
                        protLine,
                        plugin.colorize("&7Border Radius: &e" + plugin.getConfig().getInt("settings.radius", 3500)),
                        plugin.colorize("&8&m------------------------"),
                        plugin.colorize("&a&lCLICK TO TRAVEL")
                )
        ));

        inv.setItem(15, createItem(
                Material.NETHERRACK,
                plugin.colorize("&c&lNETHER"),
                List.of(
                        plugin.colorize("&8&m------------------------"),
                        plugin.colorize("&7DESCRIPTION >>"),
                        plugin.colorize("&fLow-hop (" + hopBlocks + " blocks) RTP with"),
                        plugin.colorize("&forbiting grass blocks and"),
                        plugin.colorize("&ffreelook pull-back camera."),
                        plugin.colorize("&8&m------------------------"),
                        plugin.colorize("&7INFORMATION >>"),
                        cdLine,
                        protLine,
                        plugin.colorize("&7Border Radius: &e" + plugin.getConfig().getInt("settings.radius", 3500)),
                        plugin.colorize("&8&m------------------------"),
                        plugin.colorize("&c&lCLICK TO TRAVEL")
                )
        ));

        player.playSound(player.getLocation(), Sound.BLOCK_CHEST_OPEN, 0.8f, 1.1f);
        player.openInventory(inv);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!event.getView().getTitle().equals(getGuiTitle())) {
            return;
        }
        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }

        ItemStack clicked = event.getCurrentItem();
        if (clicked == null || clicked.getType() == Material.AIR) {
            return;
        }

        World targetWorld = switch (event.getRawSlot()) {
            case 11 -> Bukkit.getWorld(plugin.getConfig().getString("settings.worlds.overworld", "world"));
            case 15 -> Bukkit.getWorld(plugin.getConfig().getString("settings.worlds.nether", "world_nether"));
            default -> null;
        };

        String prefix = plugin.colorize(plugin.getConfig().getString("header.prefix", "&8[&eLemonRTP&8] &7>> "));

        if (targetWorld == null) {
            if (event.getRawSlot() == 11 || event.getRawSlot() == 15) {
                player.closeInventory();
                player.sendMessage(prefix + plugin.colorize("&cTarget world is not loaded on this server."));
            }
            return;
        }

        player.closeInventory();
        animationManager.requestRtp(player, targetWorld);
    }

    private ItemStack createItem(Material material, String name, List<String> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (!lore.isEmpty()) {
                meta.setLore(lore);
            }
            item.setItemMeta(meta);
        }
        return item;
    }
}
