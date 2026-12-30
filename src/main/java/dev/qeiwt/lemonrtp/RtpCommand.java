package dev.qeiwt.lemonrtp;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.List;

public final class RtpCommand implements CommandExecutor, TabCompleter {

    private final RtpChestMenu chestMenu;
    private final RtpTeleportManager rtpManager;
    private final MiniMessage mm = MiniMessage.miniMessage();

    public RtpCommand(RtpChestMenu chestMenu, RtpTeleportManager rtpManager) {
        this.chestMenu = chestMenu;
        this.rtpManager = rtpManager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(mm.deserialize("<gradient:#FF5252:#FF1744>PLAYERS ONLY</gradient>"));
            return true;
        }

        if (args.length == 0) {
            chestMenu.open(player);
            return true;
        }

        World.Environment env = switch (args[0].toLowerCase()) {
            case "overworld", "world", "normal" -> World.Environment.NORMAL;
            case "nether" -> World.Environment.NETHER;
            case "the_end", "end" -> World.Environment.THE_END;
            default -> null;
        };

        if (env == null) {
            chestMenu.open(player);
            return true;
        }

        rtpManager.startRtp(player, env);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return List.of("overworld", "nether", "the_end");
        return List.of();
    }
}
