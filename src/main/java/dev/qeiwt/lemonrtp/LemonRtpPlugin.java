package dev.qeiwt.lemonrtp;

import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.plugin.java.JavaPlugin;

public final class LemonRtpPlugin extends JavaPlugin {

    private RtpTeleportManager rtpManager;
    private RtpChestMenu chestMenu;
    private final MiniMessage mm = MiniMessage.miniMessage();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.rtpManager = new RtpTeleportManager(this);
        this.chestMenu = new RtpChestMenu(this, rtpManager);

        getServer().getPluginManager().registerEvents(chestMenu, this);
        getServer().getPluginManager().registerEvents(rtpManager, this);

        var command = getCommand("rtp");
        if (command != null) {
            RtpCommand executor = new RtpCommand(chestMenu, rtpManager);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }

        String author = getConfig().getString("author", "Crownixed");
        String paperVersion = getConfig().getString("paper-version", "1.21.11+");
        String banner = LegacyComponentSerializer.legacySection().serialize(
                mm.deserialize(
                        "<gradient:#FFD54F:#FF9800>LEMON RTP</gradient> "
                                + "<gradient:#FFE082:#FFCA28>ʙʏ " + author + "</gradient> "
                                + "<gradient:#4FC3F7:#00E5FF>PAPER " + paperVersion + "</gradient> "
                                + "<gradient:#66BB6A:#00E676>READY</gradient>"
                )
        );
        getLogger().info(banner);
    }

    @Override
    public void onDisable() {
        if (rtpManager != null) {
            rtpManager.shutdown();
        }
        String author = getConfig().getString("author", "Crownixed");
        String paperVersion = getConfig().getString("paper-version", "1.21.11+");
        String goodbye = LegacyComponentSerializer.legacySection().serialize(
                mm.deserialize(
                        "<gradient:#FF9800:#FF5252>LEMON RTP</gradient> "
                                + "<gradient:#FFE082:#FFCA28>ʙʏ " + author + "</gradient> "
                                + "<gradient:#4FC3F7:#00E5FF>PAPER " + paperVersion + "</gradient> "
                                + "<gradient:#EF9A9A:#FF5252>STOPPED</gradient>"
                )
        );
        getLogger().info(goodbye);
    }
}
