package dev.qeiwt.lemonrdp;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.List;

public final class RtpCommand implements CommandExecutor, TabCompleter {

    private final RtpTeleportManager rtpManager;
    private final MiniMessage mm = MiniMessage.miniMessage();

    public RtpCommand(RtpTeleportManager rtpManager) {
        this.rtpManager = rtpManager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(mm.deserialize("<gradient:#FF5252:#FF1744>PLAYERS ONLY</gradient>"));
            return true;
        }
        if (args.length == 0 || !args[0].equalsIgnoreCase("random")) {
            player.sendMessage(mm.deserialize("<gradient:#FFD54F:#FF9800>RTP RANDOM</gradient> <gradient:#FFF59D:#FFD54F>ᴜꜱᴀɢᴇ: /ʀᴛᴘ ʀᴀɴᴅᴏᴍ [ᴏᴠᴇʀᴡᴏʀʟᴅ|ɴᴇᴛʜᴇʀ|ᴛʜᴇ_ᴇɴᴅ]</gradient>"));
            return true;
        }

        World.Environment env = World.Environment.NORMAL;
        if (args.length >= 2) {
            env = switch (args[1].toLowerCase()) {
                case "nether" -> World.Environment.NETHER;
                case "the_end", "end" -> World.Environment.THE_END;
                default -> World.Environment.NORMAL;
            };
        }

        rtpManager.startRtp(player, env);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return List.of("random");
        if (args.length == 2) return List.of("overworld", "nether", "the_end");
        return List.of();
    }
}
