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
        return plugin.colorize("&8&lLemon RTP &7- &fSelect World");
    }

    public void openRtpMenu(Player player) {
        Inventory inv = Bukkit.createInventory(null, 27, getGuiTitle());

        ItemStack blackPane = createItem(Material.BLACK_STAINED_GLASS_PANE, plugin.colorize("&8▪"), List.of());
        ItemStack whitePane = createItem(Material.WHITE_STAINED_GLASS_PANE, plugin.colorize("&f▪"), List.of());

        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, (i % 2 == 0) ? blackPane : whitePane);
        }

        int cooldownSec = plugin.getConfig().getInt("settings.cooldown-seconds", 30);
        long remainingSec = animationManager.getRemainingCooldownSeconds(player);
        String cdLine = player.hasPermission("lemonrtp.bypass.cooldown")
                ? plugin.colorize("&fCooldown: &8Bypassed")
                : (remainingSec > 0
                ? plugin.colorize("&fCooldown: &8" + remainingSec + "s remaining")
                : plugin.colorize("&fCooldown: &f" + cooldownSec + "s"));

        int protSec = plugin.getConfig().getInt("protection.duration-seconds", 6);
        String protLine = plugin.getConfig().getBoolean("protection.enabled", true)
                ? plugin.colorize("&fArrival Shield: &f" + protSec + "s")
                : plugin.colorize("&fArrival Shield: &8Off");

        inv.setItem(11, createItem(
                Material.GRASS_BLOCK,
                plugin.colorize("&f&lOVERWORLD"),
                List.of(
                        plugin.colorize("&8&m------------------"),
                        plugin.colorize("&fRandom teleport into Overworld."),
                        plugin.colorize("&73D model + spiral + camera pan."),
                        cdLine,
                        protLine,
                        plugin.colorize("&8&m------------------"),
                        plugin.colorize("&f&lCLICK TO TELEPORT")
                )
        ));

        inv.setItem(15, createItem(
                Material.NETHERRACK,
                plugin.colorize("&8&lNETHER"),
                List.of(
                        plugin.colorize("&8&m------------------"),
                        plugin.colorize("&fRandom teleport into Nether."),
                        plugin.colorize("&73D model + spiral + camera pan."),
                        cdLine,
                        protLine,
                        plugin.colorize("&8&m------------------"),
                        plugin.colorize("&f&lCLICK TO TELEPORT")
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

        String prefix = plugin.colorize(plugin.getConfig().getString("header.prefix", "&8[&fLemon RTP&8] &7» "));

        if (targetWorld == null) {
            if (event.getRawSlot() == 11 || event.getRawSlot() == 15) {
                player.closeInventory();
                player.sendMessage(prefix + plugin.colorize("&fTarget world is not loaded on this server."));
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
