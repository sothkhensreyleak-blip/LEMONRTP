package dev.qeiwt.lemonrtp;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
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
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;

import java.util.List;

public final class RtpChestMenu implements Listener {

    private final LemonRtpPlugin plugin;
    private final RtpTeleportManager rtpManager;
    private final MiniMessage mm = MiniMessage.miniMessage();

    private static final int OVERWORLD_SLOT = 11;
    private static final int NETHER_SLOT = 13;
    private static final int END_SLOT = 15;

    public static final class MenuHolder implements InventoryHolder {
        private Inventory inventory;

        @Override
        public @NotNull Inventory getInventory() {
            return inventory;
        }

        public void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }
    }

    public RtpChestMenu(LemonRtpPlugin plugin, RtpTeleportManager rtpManager) {
        this.plugin = plugin;
        this.rtpManager = rtpManager;
    }

    public void open(Player player) {
        MenuHolder holder = new MenuHolder();
        Inventory inv = Bukkit.createInventory(holder, 27, mm.deserialize("<gradient:#FFD54F:#FF9800>RANDOM TELEPORT</gradient>"));
        holder.setInventory(inv);

        ItemStack filler = createPane(Material.BLACK_STAINED_GLASS_PANE, "<dark_gray> </dark_gray>");
        ItemStack accent = createPane(Material.YELLOW_STAINED_GLASS_PANE, "<gradient:#FFD54F:#FF9800>✦</gradient>");
        for (int i = 0; i < inv.getSize(); i++) {
            if (i == 0 || i == 8 || i == 18 || i == 26) {
                inv.setItem(i, accent);
            } else {
                inv.setItem(i, filler);
            }
        }

        int radius = Math.max(200, plugin.getConfig().getInt("max-search-radius", 2500));

        inv.setItem(OVERWORLD_SLOT, createWorldItem(
                Material.GRASS_BLOCK,
                "<gradient:#66BB6A:#00E676>OVERWORLD</gradient>",
                List.of(
                        "<gradient:#A5D6A7:#FFFFFF>ᴡᴏʀʟᴅ ᴛʏᴘᴇ: ɴᴏʀᴍᴀʟ</gradient>",
                        "",
                        "<gradient:#FFD54F:#FF9800>DESCRIPTION ↓</gradient>",
                        "<gradient:#E0E0E0:#FFFFFF>ᴛʜɪꜱ ᴡɪʟʟ ᴛᴇʟᴇᴘᴏʀᴛ ʏᴏᴜ</gradient>",
                        "<gradient:#E0E0E0:#FFFFFF>ᴛᴏ ᴛʜᴇ ᴄʟᴀꜱꜱɪᴄ ᴡᴏʀʟᴅ.</gradient>",
                        "",
                        "<gradient:#4FC3F7:#00E5FF>INFORMATION ↓</gradient>",
                        "<gradient:#B2EBF2:#FFFFFF>ʙᴏʀᴅᴇʀ: ±" + radius + "</gradient>",
                        "<gradient:#66BB6A:#00E676>STATUS: ENABLED</gradient>",
                        "",
                        "<gradient:#FFD54F:#FFF176>ᴄʟɪᴄᴋ ᴛᴏ ᴛʀᴀᴠᴇʟ</gradient>"
                )
        ));

        inv.setItem(NETHER_SLOT, createWorldItem(
                Material.NETHERRACK,
                "<gradient:#FF7043:#FF1744>NETHER</gradient>",
                List.of(
                        "<gradient:#FFAB91:#FFFFFF>ᴡᴏʀʟᴅ ᴛʏᴘᴇ: ɴᴇᴛʜᴇʀ</gradient>",
                        "",
                        "<gradient:#FFD54F:#FF9800>DESCRIPTION ↓</gradient>",
                        "<gradient:#E0E0E0:#FFFFFF>ᴛʜɪꜱ ᴡɪʟʟ ᴛᴇʟᴇᴘᴏʀᴛ ʏᴏᴜ</gradient>",
                        "<gradient:#E0E0E0:#FFFFFF>ᴛᴏ ᴛʜᴇ ɴᴇᴛʜᴇʀ ʀᴇᴀʟᴍ.</gradient>",
                        "",
                        "<gradient:#4FC3F7:#00E5FF>INFORMATION ↓</gradient>",
                        "<gradient:#B2EBF2:#FFFFFF>ʙᴏʀᴅᴇʀ: ±" + radius + "</gradient>",
                        "<gradient:#66BB6A:#00E676>STATUS: ENABLED</gradient>",
                        "",
                        "<gradient:#FFD54F:#FFF176>ᴄʟɪᴄᴋ ᴛᴏ ᴛʀᴀᴠᴇʟ</gradient>"
                )
        ));

        boolean endAllowed = rtpManager.isRtpAllowed(player.getWorld().getEnvironment(), World.Environment.THE_END);
        String endStatus = endAllowed
                ? "<gradient:#66BB6A:#00E676>STATUS: ENABLED</gradient>"
                : "<gradient:#FF5252:#FF1744>STATUS: LOCKED</gradient>";
        inv.setItem(END_SLOT, createWorldItem(
                Material.END_STONE,
                "<gradient:#BA68C8:#7C4DFF>THE END</gradient>",
                List.of(
                        "<gradient:#E1BEE7:#FFFFFF>ᴡᴏʀʟᴅ ᴛʏᴘᴇ: ᴛʜᴇ ᴇɴᴅ</gradient>",
                        "",
                        "<gradient:#FFD54F:#FF9800>DESCRIPTION ↓</gradient>",
                        "<gradient:#E0E0E0:#FFFFFF>ᴛʜɪꜱ ᴡɪʟʟ ᴛᴇʟᴇᴘᴏʀᴛ ʏᴏᴜ</gradient>",
                        "<gradient:#E0E0E0:#FFFFFF>ᴛᴏ ᴛʜᴇ ᴇɴᴅ ɪꜱʟᴀɴᴅꜱ.</gradient>",
                        "",
                        "<gradient:#4FC3F7:#00E5FF>INFORMATION ↓</gradient>",
                        "<gradient:#B2EBF2:#FFFFFF>ʙᴏʀᴅᴇʀ: ±" + radius + "</gradient>",
                        endStatus,
                        "",
                        endAllowed
                                ? "<gradient:#FFD54F:#FFF176>ᴄʟɪᴄᴋ ᴛᴏ ᴛʀᴀᴠᴇʟ</gradient>"
                                : "<gradient:#FF8A80:#FF5252>ᴅɪꜱᴀʙʟᴇᴅ ꜰʀᴏᴍ ᴛʜɪꜱ ᴡᴏʀʟᴅ</gradient>"
                )
        ));

        player.playSound(player.getLocation(), Sound.BLOCK_CHEST_OPEN, 0.7f, 1.2f);
        player.openInventory(inv);
    }

    private ItemStack createPane(Material material, String name) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(mm.deserialize(name));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack createWorldItem(Material material, String name, List<String> loreLines) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(mm.deserialize(name));
            List<Component> lore = loreLines.stream().map(mm::deserialize).toList();
            meta.lore(lore);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
            item.setItemMeta(meta);
        }
        return item;
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof MenuHolder)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= event.getInventory().getSize()) {
            return;
        }

        World.Environment target = switch (slot) {
            case OVERWORLD_SLOT -> World.Environment.NORMAL;
            case NETHER_SLOT -> World.Environment.NETHER;
            case END_SLOT -> World.Environment.THE_END;
            default -> null;
        };

        if (target == null) {
            return;
        }

        player.closeInventory();
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.9f, 1.2f);
        rtpManager.startRtp(player, target);
    }
}
