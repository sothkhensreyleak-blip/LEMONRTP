package com.lemonmc.lemonrtp;

import org.bukkit.plugin.java.JavaPlugin;

public class LemonRTPPlugin extends JavaPlugin {

    private MessageManager messageManager;
    private LandsHook landsHook;
    private SafeLocationFinder safeLocationFinder;
    private RtpManager rtpManager;
    private RtpGui rtpGui;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.messageManager = new MessageManager(this);
        this.landsHook = new LandsHook(this);
        this.safeLocationFinder = new SafeLocationFinder(this, landsHook);
        this.rtpManager = new RtpManager(this, messageManager, safeLocationFinder);
        this.rtpGui = new RtpGui(this, messageManager, rtpManager);

        RtpCommandHandler commandHandler = new RtpCommandHandler(this, messageManager, rtpManager, rtpGui);
        if (getCommand("rtp") != null) {
            getCommand("rtp").setExecutor(commandHandler);
            getCommand("rtp").setTabCompleter(commandHandler);
        }
        if (getCommand("lemonrtp") != null) {
            getCommand("lemonrtp").setExecutor(commandHandler);
            getCommand("lemonrtp").setTabCompleter(commandHandler);
        }

        getServer().getPluginManager().registerEvents(rtpManager, this);
        getServer().getPluginManager().registerEvents(rtpGui, this);
        getLogger().info("LemonRTP enabled!");
    }

    @Override
    public void onDisable() {
        if (rtpManager != null) {
            rtpManager.shutdown();
        }
        getLogger().info("LemonRTP disabled!");
    }

    public void reloadPluginData() {
        reloadConfig();
        messageManager.reload();
        landsHook.reload();
        safeLocationFinder.reload();
        rtpManager.reload();
    }
}
