package dev.qeiwt.lemonrdp;

import org.bukkit.plugin.java.JavaPlugin;

public final class LemonRdpPlugin extends JavaPlugin {

    private RtpTeleportManager rtpManager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.rtpManager = new RtpTeleportManager(this);
        var command = getCommand("rtp");
        if (command != null) {
            RtpCommand executor = new RtpCommand(rtpManager);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }
    }

    @Override
    public void onDisable() {
        if (rtpManager != null) {
            rtpManager.shutdown();
        }
    }
}
