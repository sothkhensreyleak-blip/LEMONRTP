package com.lemonmc.rtp;

import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

public class LemonRTPPlugin extends JavaPlugin {

    private RtpAnimationManager animationManager;
    private RtpGuiManager guiManager;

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

        getLogger().info("Lemon RTP enabled successfully!");
    }

    @Override
    public void onDisable() {
        if (animationManager != null) {
            animationManager.cleanupAll();
        }
        getLogger().info("Lemon RTP disabled!");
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
        sender.sendMessage(colorize(getConfig().getString("header.banner", "&8[&fLemon RTP&8]")));
        sender.sendMessage(colorize(getConfig().getString("header.prefix", "&8[&fLemon RTP&8] &7» ")
                + "&fConfig reloaded successfully!"));
    }

    public String colorize(String text) {
        return ChatColor.translateAlternateColorCodes('&', text == null ? "" : text);
    }
}
