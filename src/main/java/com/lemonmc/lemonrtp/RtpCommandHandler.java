package com.lemonmc.lemonrtp;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class RtpCommandHandler implements CommandExecutor, TabCompleter {

    private final LemonRTPPlugin plugin;
    private final MessageManager messages;
    private final RtpManager rtpManager;
    private final RtpGui rtpGui;

    public RtpCommandHandler(LemonRTPPlugin plugin, MessageManager messages, RtpManager rtpManager, RtpGui rtpGui) {
        this.plugin = plugin;
        this.messages = messages;
        this.rtpManager = rtpManager;
        this.rtpGui = rtpGui;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        String cmdName = command.getName().toLowerCase();

        if (cmdName.equals("rtp")) {
            if (!(sender instanceof Player player)) {
                if (args.length >= 1) {
                    Player target = Bukkit.getPlayerExact(args[0]);
                    if (target == null) {
                        sender.sendMessage("Player not found.");
                        return true;
                    }
                    rtpManager.startRtp(target);
                    sender.sendMessage("Triggered RTP for " + target.getName());
                    return true;
                }
                sender.sendMessage(messages.parseWithoutPrefix("only-players", Map.of()));
                return true;
            }
            if (!player.hasPermission("lemonrtp.use")) {
                player.sendMessage(messages.parse("no-permission", Map.of()));
                return true;
            }
            if (plugin.getConfig().getBoolean("gui.enabled", true)) {
                rtpGui.openFor(player);
            } else {
                rtpManager.startRtp(player);
            }
            return true;
        }

        if (cmdName.equals("lemonrtp")) {
            if (!sender.hasPermission("lemonrtp.admin")) {
                sender.sendMessage(messages.parse("no-permission", Map.of()));
                return true;
            }
            if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
                for (String line : messages.getRawList("help-lines")) {
                    Component comp = messages.parseLiteral(line, Map.of());
                    sender.sendMessage(comp);
                }
                return true;
            }
            if (args[0].equalsIgnoreCase("reload")) {
                plugin.reloadPluginData();
                sender.sendMessage(messages.parse("reloaded", Map.of()));
                return true;
            }
            if (args[0].equalsIgnoreCase("rtp")) {
                if (args.length < 2) {
                    sender.sendMessage(messages.parseLiteral("<red>Usage: /lemonrtp rtp <player></red>", Map.of()));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    sender.sendMessage(messages.parse("player-not-found", Map.of()));
                    return true;
                }
                rtpManager.startRtp(target);
                sender.sendMessage(messages.parse("admin-rtp-sent", Map.of("player", target.getName())));
                return true;
            }
        }

        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        List<String> completions = new ArrayList<>();
        String cmdName = command.getName().toLowerCase();

        if (cmdName.equals("rtp") && sender.hasPermission("lemonrtp.admin") && args.length == 1) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase().startsWith(args[0].toLowerCase())) {
                    completions.add(p.getName());
                }
            }
            return completions;
        }

        if (cmdName.equals("lemonrtp") && sender.hasPermission("lemonrtp.admin")) {
            if (args.length == 1) {
                for (String sub : List.of("rtp", "reload", "help")) {
                    if (sub.startsWith(args[0].toLowerCase())) {
                        completions.add(sub);
                    }
                }
            } else if (args.length == 2 && args[0].equalsIgnoreCase("rtp")) {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.getName().toLowerCase().startsWith(args[1].toLowerCase())) {
                        completions.add(p.getName());
                    }
                }
            }
        }
        return completions;
    }
}
