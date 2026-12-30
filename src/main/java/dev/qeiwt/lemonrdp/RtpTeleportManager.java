package dev.qeiwt.lemonrdp;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class RtpTeleportManager {

    private final LemonRdpPlugin plugin;
    private final MiniMessage mm = MiniMessage.miniMessage();
    private final Map<UUID, BukkitTask> activeTasks = new HashMap<>();
    private final Map<UUID, BossBar> activeBars = new HashMap<>();

    public RtpTeleportManager(LemonRdpPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean isRtpAllowed(World.Environment from, World.Environment to) {
        if (from == World.Environment.NORMAL && to == World.Environment.THE_END) {
            return plugin.getConfig().getBoolean("world-rules.allow-overworld-to-end", false);
        }
        if (from == World.Environment.NETHER && to == World.Environment.THE_END) {
            return plugin.getConfig().getBoolean("world-rules.allow-nether-to-end", false);
        }
        if (from == World.Environment.THE_END && to == World.Environment.NORMAL) {
            return plugin.getConfig().getBoolean("world-rules.allow-end-to-overworld", true);
        }
        if (from == World.Environment.THE_END && to == World.Environment.NETHER) {
            return plugin.getConfig().getBoolean("world-rules.allow-end-to-nether", true);
        }
        if (from == World.Environment.THE_END && to == World.Environment.THE_END) {
            return plugin.getConfig().getBoolean("world-rules.allow-end-to-end", true);
        }
        return true;
    }

    public void startRtp(Player player, World.Environment targetEnv) {
        World.Environment currentEnv = player.getWorld().getEnvironment();
        if (!isRtpAllowed(currentEnv, targetEnv)) {
            player.sendMessage(mm.deserialize("<gradient:#FF5252:#FF1744>BLOCKED</gradient> <gradient:#FFCDD2:#EF9A9A>ʀᴛᴘ ᴛᴏ ᴛʜɪꜱ ᴡᴏʀʟᴅ ɪꜱ ᴅɪꜱᴀʙʟᴇᴅ</gradient>"));
            return;
        }

        cancel(player, false);

        int seconds = Math.max(1, plugin.getConfig().getInt("rtp-countdown-seconds", 3));
        BossBar bar = BossBar.bossBar(
                mm.deserialize("<gradient:#FFD54F:#FF8F00>RTP: TAKING OFF</gradient>"),
                1.0f,
                BossBar.Color.YELLOW,
                BossBar.Overlay.PROGRESS
        );
        player.showBossBar(bar);
        activeBars.put(player.getUniqueId(), bar);

        final int[] remaining = {seconds};
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!player.isOnline()) {
                cancel(player, false);
                return;
            }
            if (plugin.getConfig().getBoolean("cancel-on-sneak", true) && player.isSneaking()) {
                cancel(player, true);
                return;
            }

            if (remaining[0] > 0) {
                float progress = Math.max(0f, (float) remaining[0] / seconds);
                bar.progress(progress);
                player.showTitle(Title.title(
                        mm.deserialize("<gradient:#FFF176:#FFB300>TELEPORTING</gradient>"),
                        mm.deserialize("<gradient:#FFE082:#FFCA28>ꜱɴᴇᴀᴋ ᴛᴏ ᴄᴀɴᴄᴇʟ ᴛᴀᴋᴇᴏꜰꜰ</gradient>"),
                        Title.Times.times(Duration.ZERO, Duration.ofMillis(1100), Duration.ofMillis(200))
                ));
                player.sendActionBar(mm.deserialize("<gradient:#FFE082:#FFB300>ʀᴛᴘ ᴄᴏᴜɴᴛᴅᴏᴡɴ: " + remaining[0] + "s</gradient>"));
                player.getWorld().spawnParticle(Particle.CLOUD, player.getLocation().add(0, 1, 0), 18, 0.6, 0.8, 0.6, 0.04);
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 1.2f);
                remaining[0]--;
                return;
            }

            finishTeleport(player, targetEnv);
        }, 0L, 20L);

        activeTasks.put(player.getUniqueId(), task);
    }

    private void finishTeleport(Player player, World.Environment env) {
        World targetWorld = Bukkit.getWorlds().stream()
                .filter(w -> w.getEnvironment() == env)
                .findFirst()
                .orElse(player.getWorld());

        int radius = Math.max(200, plugin.getConfig().getInt("max-search-radius", 2500));
        int x = ThreadLocalRandom.current().nextInt(-radius, radius + 1);
        int z = ThreadLocalRandom.current().nextInt(-radius, radius + 1);
        int y = targetWorld.getHighestBlockYAt(x, z) + 1;
        Location dest = new Location(targetWorld, x + 0.5, y, z + 0.5);

        BossBar bar = activeBars.get(player.getUniqueId());
        if (bar != null) {
            bar.name(mm.deserialize("<gradient:#4FC3F7:#00E5FF>RTP: LANDING IN " + targetWorld.getName().toUpperCase() + "</gradient>"));
            bar.color(BossBar.Color.BLUE);
            bar.progress(0.45f);
        }

        player.teleportAsync(dest).thenAccept(ok -> Bukkit.getScheduler().runTask(plugin, () -> {
            cleanup(player);
            if (!ok) {
                return;
            }
            String biomeName = dest.getBlock().getBiome().getKey().value().replace('_', ' ');
            player.showTitle(Title.title(
                    mm.deserialize("<gradient:#66BB6A:#00E676>TELEPORTED</gradient>"),
                    mm.deserialize("<gradient:#A5D6A7:#66BB6A>" + biomeName.toUpperCase() + "</gradient>"),
                    Title.Times.times(Duration.ofMillis(100), Duration.ofSeconds(2), Duration.ofMillis(400))
            ));
            player.sendMessage(mm.deserialize("<gradient:#FFD54F:#FF9800>RTP RANDOM</gradient> <gradient:#A5D6A7:#66BB6A>ꜱᴜᴄᴄᴇꜱꜱꜰᴜʟʟʏ ᴡᴀʀᴘᴇᴅ ᴛᴏ " + biomeName + "</gradient>"));
            player.getWorld().spawnParticle(Particle.FIREWORK, dest.clone().add(0, 1.5, 0), 35, 1.2, 1.2, 1.2, 0.08);
            player.playSound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 1.0f);
        }));
    }

    public void cancel(Player player, boolean notify) {
        cleanup(player);
        if (notify && player.isOnline()) {
            player.sendMessage(mm.deserialize("<gradient:#FF5252:#FF1744>CANCELLED</gradient> <gradient:#FFCDD2:#EF9A9A>ʀᴛᴘ ʀᴀɴᴅᴏᴍ ꜱᴛᴏᴘᴘᴇᴅ</gradient>"));
        }
    }

    private void cleanup(Player player) {
        BukkitTask task = activeTasks.remove(player.getUniqueId());
        if (task != null) {
            task.cancel();
        }
        BossBar bar = activeBars.remove(player.getUniqueId());
        if (bar != null) {
            player.hideBossBar(bar);
        }
    }

    public void shutdown() {
        activeTasks.values().forEach(BukkitTask::cancel);
        activeTasks.clear();
        for (var entry : activeBars.entrySet()) {
            Player p = Bukkit.getPlayer(entry.getKey());
            if (p != null) {
                p.hideBossBar(entry.getValue());
            }
        }
        activeBars.clear();
    }
}
