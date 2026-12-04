package com.lemonmc.rtp;

import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

public class LemonRTPPlugin extends JavaPlugin {

    private RtpAnimationManager animationManager;
    private RtpGuiManager guiManager;
    private LemonRtpExpansion placeholderExpansion;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.animationManager = new RtpAnimationManager(this);
        this.guiManager = new RtpGuiManager(this, animationManager);

        if (getCommand("lemonrtp") != null) {
            RtpCommand rtpCommand = new RtpCommand(this, animationManager, guiManager);
            getCommand("lemonrtp").setExecutor(rtpCommand);
            getCommand("lemonrtp").setTabCompleter(rtpCommand);
        }

        registerPlaceholderApi();
        getLogger().info("LemonRTP v2.0.0 enabled successfully.");
    }

    @Override
    public void onDisable() {
        if (animationManager != null) {
            animationManager.cleanupAll();
        }
        if (placeholderExpansion != null) {
            placeholderExpansion.unregister();
            placeholderExpansion = null;
        }
        getLogger().info("LemonRTP disabled.");
    }

    public void registerPlaceholderApi() {
        if (placeholderExpansion != null) {
            placeholderExpansion.unregister();
            placeholderExpansion = null;
        }
        if (getServer().getPluginManager().getPlugin("PlaceholderAPI") != null) {
            this.placeholderExpansion = new LemonRtpExpansion(this, animationManager);
            this.placeholderExpansion.register();
            getLogger().info("Hooked into PlaceholderAPI (%lemonrtp_...%).");
        }
    }

    public void reloadPluginConfig(CommandSender sender) {
        reloadConfig();
        if (animationManager != null) {
            animationManager.cleanupAll();
            this.animationManager = new RtpAnimationManager(this);
            this.guiManager = new RtpGuiManager(this, animationManager);
            if (getCommand("lemonrtp") != null) {
                RtpCommand rtpCommand = new RtpCommand(this, animationManager, guiManager);
                getCommand("lemonrtp").setExecutor(rtpCommand);
                getCommand("lemonrtp").setTabCompleter(rtpCommand);
            }
        }
        registerPlaceholderApi();
        sender.sendMessage(colorize(getConfig().getString("header.banner", "&8[&eLemonRTP&8]")));
        sender.sendMessage(colorize(getConfig().getString("header.prefix", "&8[&eLemonRTP&8] &7>> ")
                + getConfig().getString("messages.reloaded", "&aConfiguration reloaded successfully.")));
    }

    public String colorize(String text) {
        return ChatColor.translateAlternateColorCodes('&', text == null ? "" : text);
    }
}
