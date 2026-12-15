package com.lemonmc.lemonrtp;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Locale;
import java.util.Map;

public class RtpGui implements Listener, InventoryHolder {

    private final LemonRTPPlugin plugin;
    private final MessageManager messages;
    private final RtpManager rtpManager;
    private Inventory inventory;

    public RtpGui(LemonRTPPlugin plugin, MessageManager messages, RtpManager rtpManager) {
        this.plugin = plugin;
        this.messages = messages;
        this.rtpManager = rtpManager;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    public void openFor(Player player) {
        int rows = Math.max(3, Math.min(6, plugin.getConfig().getInt("gui.rows", 3)));
        String titleRaw = plugin.getConfig().getString("gui.title", "<black>ʀᴀɴᴅᴏᴍ ᴛᴇʟᴇᴘᴏʀᴛ</black>");
        Component titleComp = messages.parseLiteral(titleRaw, Map.of());
        this.inventory = Bukkit.createInventory(this, rows * 9, titleComp);

        ItemStack glass = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta glassMeta = glass.getItemMeta();
        if (glassMeta != null) {
            glassMeta.displayName(Component.empty());
            glass.setItemMeta(glassMeta);
        }
        for (int i = 0; i < inventory.getSize(); i++) {
            inventory.setItem(i, glass);
        }

        int minDist = plugin.getConfig().getInt("settings.min-distance", 100);
        int maxDist = plugin.getConfig().getInt("settings.max-distance", 1500);
        String radiusText = formatRadius(minDist) + " - " + formatRadius(maxDist);
        boolean bypassCd = rtpManager.canBypassCooldown(player);
        long cdLeft = rtpManager.getCooldownSecondsLeft(player.getUniqueId());
        String cdStatus = bypassCd ? "ʙʏᴘᴀꜱꜱ (ᴀᴅᴍɪɴ)" : (cdLeft > 0 ? rtpManager.formatDuration(cdLeft) : "ʀᴇᴀᴅʏ");
        String statusText = (!bypassCd && cdLeft > 0) ? "<red>ᴄᴏᴏʟᴅᴏᴡɴ</red>" : "<green>ʀᴇᴀᴅʏ</green>";

        int overworldSlot = clampSlot(plugin.getConfig().getInt("gui.overworld-slot", 10), inventory.getSize());
        int netherSlot = clampSlot(plugin.getConfig().getInt("gui.nether-slot", 13), inventory.getSize());
        int endSlot = clampSlot(plugin.getConfig().getInt("gui.end-slot", 16), inventory.getSize());
        int closeSlot = clampSlot(plugin.getConfig().getInt("gui.close-slot", 22), inventory.getSize());

        boolean canChooseOverworld = rtpManager.canSelectTarget(player, World.Environment.NORMAL);
        boolean canChooseNether = rtpManager.canSelectTarget(player, World.Environment.NETHER);
        boolean canChooseEnd = rtpManager.canSelectTarget(player, World.Environment.THE_END);

        ItemStack overworldItem = createDestinationItem(
                canChooseOverworld ? Material.LIME_WOOL : Material.GRAY_WOOL,
                canChooseOverworld ? "<bold><green>ᴏᴠᴇʀᴡᴏʀʟᴅ</green></bold>" : "<bold><gray>ᴏᴠᴇʀᴡᴏʀʟᴅ (ʟᴏᴄᴋᴇᴅ)</gray></bold>",
                List.of(
                        "<gray>ʀᴀᴅɪᴜꜱ: <white>" + radiusText + "</white></gray>",
                        "<gray>ꜱᴛᴀᴛᴜꜱ: " + statusText + "</gray>",
                        "<gray>ᴄᴏᴏʟᴅᴏᴡɴ: <yellow>" + cdStatus + "</yellow></gray>",
                        canChooseOverworld
                                ? "<green>ᴄʟɪᴄᴋ ᴛᴏ ᴛᴇʟᴇᴘᴏʀᴛ ᴛᴏ ᴏᴠᴇʀᴡᴏʀʟᴅ</green>"
                                : "<red>ɴᴏᴛ ᴀᴠᴀɪʟᴀʙʟᴇ ꜰʀᴏᴍ ᴄᴜʀʀᴇɴᴛ ᴡᴏʀʟᴅ</red>"
                )
        );

        ItemStack netherItem = createDestinationItem(
                canChooseNether ? Material.RED_WOOL : Material.GRAY_WOOL,
                canChooseNether ? "<bold><red>ɴᴇᴛʜᴇʀ</red></bold>" : "<bold><gray>ɴᴇᴛʜᴇʀ (ʟᴏᴄᴋᴇᴅ)</gray></bold>",
                List.of(
                        "<gray>ʀᴀᴅɪᴜꜱ: <white>" + radiusText + "</white></gray>",
                        "<gray>ꜱᴛᴀᴛᴜꜱ: " + statusText + "</gray>",
                        "<gray>ᴄᴏᴏʟᴅᴏᴡɴ: <yellow>" + cdStatus + "</yellow></gray>",
                        canChooseNether
                                ? "<red>ᴄʟɪᴄᴋ ᴛᴏ ᴛᴇʟᴇᴘᴏʀᴛ ᴛᴏ ɴᴇᴛʜᴇʀ</red>"
                                : "<red>ɴᴏᴛ ᴀᴠᴀɪʟᴀʙʟᴇ ꜰʀᴏᴍ ᴄᴜʀʀᴇɴᴛ ᴡᴏʀʟᴅ</red>"
                )
        );

        ItemStack endItem = createDestinationItem(
                canChooseEnd ? Material.PURPLE_WOOL : Material.GRAY_WOOL,
                canChooseEnd ? "<bold><light_purple>ᴛʜᴇ ᴇɴᴅ</light_purple></bold>" : "<bold><gray>ᴛʜᴇ ᴇɴᴅ (ʟᴏᴄᴋᴇᴅ)</gray></bold>",
                List.of(
                        "<gray>ʀᴀᴅɪᴜꜱ: <white>" + radiusText + "</white></gray>",
                        "<gray>ꜱᴛᴀᴛᴜꜱ: " + statusText + "</gray>",
                        "<gray>ᴄᴏᴏʟᴅᴏᴡɴ: <yellow>" + cdStatus + "</yellow></gray>",
                        canChooseEnd
                                ? "<light_purple>ᴄʟɪᴄᴋ ᴛᴏ ᴛᴇʟᴇᴘᴏʀᴛ ɪɴ ᴛʜᴇ ᴇɴᴅ</light_purple>"
                                : "<red>ᴏɴʟʏ ᴀᴠᴀɪʟᴀʙʟᴇ ᴡʜᴇɴ ɪɴ ᴛʜᴇ ᴇɴᴅ</red>"
                )
        );

        ItemStack closeItem = createDestinationItem(
                Material.BARRIER,
                "<bold><red>ᴄʟᴏꜱᴇ</red></bold>",
                List.of("<gray>ᴄʟɪᴄᴋ ᴛᴏ ᴄʟᴏꜱᴇ ᴍᴇɴᴜ</gray>")
        );

        inventory.setItem(overworldSlot, overworldItem);
        inventory.setItem(netherSlot, netherItem);
        inventory.setItem(endSlot, endItem);
        inventory.setItem(closeSlot, closeItem);

        player.openInventory(inventory);
        playClickSound(player);
    }

    private ItemStack createDestinationItem(Material material, String nameRaw, List<String> loreRaw) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(messages.parseLiteral(nameRaw, Map.of()));
            meta.lore(loreRaw.stream().map(line -> messages.parseLiteral(line, Map.of())).toList());
            item.setItemMeta(meta);
        }
        return item;
    }

    private String formatRadius(int value) {
        if (value >= 1000) {
            double k = value / 1000.0;
            if (Math.abs(k - Math.round(k)) < 0.01) {
                return Math.round(k) + "k";
            }
            return String.format(Locale.ROOT, "%.1fk", k);
        }
        return String.valueOf(value);
    }

    private int clampSlot(int slot, int size) {
        if (slot < 0) return 0;
        if (slot >= size) return size - 1;
        return slot;
    }

    private void playClickSound(Player player) {
        String soundName = plugin.getConfig().getString("sounds.gui-open", "UI_BUTTON_CLICK");
        try {
            Sound sound = Sound.valueOf(soundName.toUpperCase(Locale.ROOT));
            player.playSound(player.getLocation(), sound, 0.7f, 1.2f);
        } catch (IllegalArgumentException ignored) {
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.7f, 1.2f);
        }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof RtpGui)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (event.getClickedInventory() == null || !event.getClickedInventory().equals(event.getInventory())) {
            return;
        }

        int slot = event.getSlot();
        int overworldSlot = clampSlot(plugin.getConfig().getInt("gui.overworld-slot", 10), event.getInventory().getSize());
        int netherSlot = clampSlot(plugin.getConfig().getInt("gui.nether-slot", 13), event.getInventory().getSize());
        int endSlot = clampSlot(plugin.getConfig().getInt("gui.end-slot", 16), event.getInventory().getSize());
        int closeSlot = clampSlot(plugin.getConfig().getInt("gui.close-slot", 22), event.getInventory().getSize());

        if (slot == closeSlot) {
            playClickSound(player);
            player.closeInventory();
            return;
        }

        if (slot == overworldSlot) {
            player.closeInventory();
            rtpManager.startRtpToEnvironment(player, World.Environment.NORMAL);
            return;
        }

        if (slot == netherSlot) {
            player.closeInventory();
            rtpManager.startRtpToEnvironment(player, World.Environment.NETHER);
            return;
        }

        if (slot == endSlot) {
            player.closeInventory();
            rtpManager.startRtpToEnvironment(player, World.Environment.THE_END);
        }
    }
}
