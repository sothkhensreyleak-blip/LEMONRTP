package com.lemonmc.rtp;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class RtpCommand implements CommandExecutor, TabCompleter {

    private final LemonRTPPlugin plugin;
    private final RtpAnimationManager animationManager;
    private final RtpGuiManager guiManager;

    public RtpCommand(LemonRTPPlugin plugin, RtpAnimationManager animationManager, RtpGuiManager guiManager) {
        this.plugin = plugin;
        this.animationManager = animationManager;
        this.guiManager = guiManager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String prefix = plugin.colorize(plugin.getConfig().getString("header.prefix", "&8[&eLemonRTP&8] &7>> "));

        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("lemonrtp.reload")) {
                sender.sendMessage(prefix + plugin.colorize(
                        plugin.getConfig().getString("messages.no-permission", "&cNo permission.")));
                return true;
            }
            plugin.reloadPluginConfig(sender);
            return true;
        }

        if (!(sender instanceof Player player)) {
            sender.sendMessage(prefix + plugin.colorize(
                    plugin.getConfig().getString("messages.player-only", "&cOnly players can use RTP.")));
            return true;
        }

        if (!player.hasPermission("lemonrtp.use")) {
            player.sendMessage(prefix + plugin.colorize(
                    plugin.getConfig().getString("messages.no-permission", "&cNo permission.")));
            return true;
        }

        if (args.length == 0) {
            guiManager.openRtpMenu(player);
            return true;
        }

        String choice = args[0].toLowerCase(Locale.ROOT);
        if (!choice.equals("overworld") && !choice.equals("world")
                && !choice.equals("nether") && !choice.equals("world_nether")) {
            player.sendMessage(prefix + plugin.colorize(
                    plugin.getConfig().getString("messages.invalid-world", "&cSupported targets: &eoverworld &7or &enether&7.")));
            return true;
        }

        World targetWorld = resolveWorld(choice, player.getWorld());
        if (targetWorld == null) {
            String msg = plugin.getConfig().getString("messages.world-not-found", "&cWorld not found: &f%world%")
                    .replace("%world%", args[0]);
            player.sendMessage(prefix + plugin.colorize(msg));
            return true;
        }

        animationManager.requestRtp(player, targetWorld);
        return true;
    }

    public World resolveWorld(String choice, World fallback) {
        String configuredOverworld = plugin.getConfig().getString("settings.worlds.overworld", "world");
        String configuredNether = plugin.getConfig().getString("settings.worlds.nether", "world_nether");

        return switch (choice) {
            case "overworld", "world" -> Bukkit.getWorld(configuredOverworld) != null
                    ? Bukkit.getWorld(configuredOverworld)
                    : fallback;
            case "nether", "world_nether" -> Bukkit.getWorld(configuredNether);
            default -> null;
        };
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> options = new ArrayList<>(List.of("overworld", "nether"));
            if (sender.hasPermission("lemonrtp.reload")) {
                options.add("reload");
            }
            return options;
        }
        return new ArrayList<>();
    }
}
