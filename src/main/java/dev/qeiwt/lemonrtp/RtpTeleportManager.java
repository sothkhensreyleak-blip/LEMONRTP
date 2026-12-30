package dev.qeiwt.lemonrtp;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class RtpTeleportManager {

    private final LemonRtpPlugin plugin;
    private final MiniMessage mm = MiniMessage.miniMessage();
    private final Map<UUID, BukkitTask> activeTasks = new HashMap<>();
    private final Map<UUID, BossBar> activeBars = new HashMap<>();
    private final Map<UUID, SavedState> savedStates = new HashMap<>();

    private record SavedState(Location origin, GameMode gameMode, boolean allowFlight, boolean flying) {}

    public RtpTeleportManager(LemonRtpPlugin plugin) {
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
                mm.deserialize("<gradient:#FFD54F:#FF8F00>RTP: TAKING OFF FROM " + player.getWorld().getName().toUpperCase() + "</gradient>"),
                1.0f,
                BossBar.Color.YELLOW,
                BossBar.Overlay.PROGRESS
        );
        player.showBossBar(bar);
        activeBars.put(player.getUniqueId(), bar);

        final int[] remaining = {seconds};
        BukkitTask countdownTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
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
                        mm.deserialize("<gradient:#FFFFFF:#FFE082>ᴛᴇʟᴇᴘᴏʀᴛɪɴɢ ɪɴ " + remaining[0] + " ꜱᴇᴄᴏɴᴅꜱ...</gradient>"),
                        Title.Times.times(Duration.ZERO, Duration.ofMillis(1100), Duration.ofMillis(200))
                ));
                player.sendActionBar(mm.deserialize("<gradient:#FFE082:#FFB300>ᴛᴇʟᴇᴘᴏʀᴛɪɴɢ ɪɴ " + remaining[0] + " ꜱᴇᴄᴏɴᴅꜱ! ᴅᴏɴ'ᴛ ᴍᴏᴠᴇ!</gradient>"));
                player.getWorld().spawnParticle(Particle.CLOUD, player.getLocation().add(0, 1, 0), 16, 0.5, 0.6, 0.5, 0.03);
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 1.2f);
                remaining[0]--;
                return;
            }

            BukkitTask t = activeTasks.remove(player.getUniqueId());
            if (t != null) t.cancel();

            if (plugin.getConfig().getBoolean("takeoff.enabled", true)) {
                startTakeoffAnimation(player, targetEnv, bar);
            } else {
                startLandingSequence(player, targetEnv, bar);
            }
        }, 0L, 20L);

        activeTasks.put(player.getUniqueId(), countdownTask);
    }

    private void startTakeoffAnimation(Player player, World.Environment targetEnv, BossBar bar) {
        Location origin = player.getLocation().clone();
        savedStates.put(player.getUniqueId(), new SavedState(origin, player.getGameMode(), player.getAllowFlight(), player.isFlying()));

        player.setAllowFlight(true);
        player.setFlying(true);
        player.playSound(origin, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1.0f, 0.9f);

        int maxLift = Math.max(25, plugin.getConfig().getInt("takeoff.max-lift-height", 95));
        int stepTicks = Math.max(1, plugin.getConfig().getInt("takeoff.step-ticks", 2));
        final int[] lifted = {0};

        BukkitTask liftTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!player.isOnline()) {
                cancel(player, false);
                return;
            }
            if (plugin.getConfig().getBoolean("cancel-on-sneak", true) && player.isSneaking()) {
                cancel(player, true);
                return;
            }

            int delta = lifted[0] < 30 ? 6 : 12;
            lifted[0] += delta;
            Location cam = origin.clone().add(0, lifted[0], 0);
            cam.setPitch(82f);
            player.teleport(cam);

            bar.progress(Math.max(0.05f, 1.0f - (float) lifted[0] / maxLift));
            player.showTitle(Title.title(
                    mm.deserialize("<gradient:#FF80AB:#FFD54F>TELEPORTING</gradient>"),
                    mm.deserialize("<gradient:#FFFFFF:#FFE082>ꜱɴᴇᴀᴋ ᴛᴏ ᴄᴀɴᴄᴇʟ ᴛᴀᴋᴇᴏꜰꜰ</gradient>"),
                    Title.Times.times(Duration.ZERO, Duration.ofMillis(400), Duration.ofMillis(100))
            ));

            if (lifted[0] >= maxLift - 12) {
                player.sendActionBar(mm.deserialize("<gradient:#FFD54F:#FFF176>OVER THE CLOUDS</gradient> <gradient:#FFFFFF:#E0E0E0>ꜱʜɪꜰᴛ ᴛᴏ ᴄᴀɴᴄᴇʟ</gradient>"));
            } else {
                player.sendActionBar(mm.deserialize("<gradient:#FFD54F:#FFF176>" + lifted[0] + "M</gradient> <gradient:#FFFFFF:#E0E0E0>ꜱʜɪꜰᴛ ᴛᴏ ᴄᴀɴᴄᴇʟ</gradient>"));
            }

            player.getWorld().spawnParticle(Particle.CLOUD, player.getLocation().subtract(0, 1.5, 0), 12, 0.8, 0.4, 0.8, 0.05);

            if (lifted[0] >= maxLift) {
                BukkitTask t = activeTasks.remove(player.getUniqueId());
                if (t != null) t.cancel();
                startLandingSequence(player, targetEnv, bar);
            }
        }, 0L, stepTicks);

        activeTasks.put(player.getUniqueId(), liftTask);
    }

    private void startLandingSequence(Player player, World.Environment env, BossBar bar) {
        World targetWorld = Bukkit.getWorlds().stream()
                .filter(w -> w.getEnvironment() == env)
                .findFirst()
                .orElse(player.getWorld());

        int radius = Math.max(200, plugin.getConfig().getInt("max-search-radius", 2500));
        int x = ThreadLocalRandom.current().nextInt(-radius, radius + 1);
        int z = ThreadLocalRandom.current().nextInt(-radius, radius + 1);
        int y = targetWorld.getHighestBlockYAt(x, z) + 1;
        Location dest = new Location(targetWorld, x + 0.5, y, z + 0.5);

        player.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 30, 1, false, false, false));
        player.sendActionBar(mm.deserialize("<gradient:#4FC3F7:#00E5FF>ʟᴏᴀᴅɪɴɢ ᴄʜᴜɴᴋꜱ... ᴘʟᴇᴀꜱᴇ ᴡᴀɪᴛ</gradient>"));
        bar.name(mm.deserialize("<gradient:#66BB6A:#00E676>RTP: LANDING IN " + targetWorld.getName().toUpperCase() + "</gradient>"));
        bar.color(BossBar.Color.GREEN);
        bar.progress(0.5f);

        Location dropStart = dest.clone().add(0, 32, 0);
        dropStart.setPitch(78f);

        player.teleportAsync(dropStart).thenAccept(ok -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (!ok || !player.isOnline()) {
                cancel(player, false);
                return;
            }

            final int[] remainingDrop = {32};
            BukkitTask dropTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
                if (!player.isOnline()) {
                    cancel(player, false);
                    return;
                }
                remainingDrop[0] -= 8;
                if (remainingDrop[0] > 0) {
                    Location step = dest.clone().add(0, remainingDrop[0], 0);
                    step.setPitch(68f);
                    player.teleport(step);
                    player.getWorld().spawnParticle(Particle.CLOUD, step.clone().add(0, 0.5, 0), 15, 0.6, 0.6, 0.6, 0.04);
                    return;
                }

                BukkitTask t = activeTasks.remove(player.getUniqueId());
                if (t != null) t.cancel();

                player.teleport(dest);
                restoreState(player);
                cleanup(player);

                String biomeName = dest.getBlock().getBiome().getKey().value().replace('_', ' ').toUpperCase();
                player.showTitle(Title.title(
                        mm.deserialize("<gradient:#66BB6A:#00E676>TELEPORTED</gradient>"),
                        mm.deserialize("<gradient:#A5D6A7:#66BB6A>ʏᴏᴜ ʜᴀᴠᴇ ʙᴇᴇɴ ꜱᴜᴄᴄᴇꜱꜱꜰᴜʟʟʏ ᴛᴇʟᴇᴘᴏʀᴛᴇᴅ: " + biomeName + "</gradient>"),
                        Title.Times.times(Duration.ofMillis(100), Duration.ofSeconds(2), Duration.ofMillis(400))
                ));
                player.sendMessage(mm.deserialize(
                        "<gradient:#66BB6A:#00E676>✔ " + biomeName + " ✔</gradient> "
                                + "<gradient:#A5D6A7:#FFFFFF>ʏᴏᴜ ʜᴀᴠᴇ ʙᴇᴇɴ ꜱᴜᴄᴄᴇꜱꜱꜰᴜʟʟʏ ᴛᴇʟᴇᴘᴏʀᴛᴇᴅ ᴛᴏ " + targetWorld.getName().toUpperCase() + "</gradient>"
                ));
                player.getWorld().spawnParticle(Particle.FIREWORK, dest.clone().add(0, 1.5, 0), 40, 1.2, 1.2, 1.2, 0.08);
                player.playSound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 1.0f);
            }, 0L, 2L);

            activeTasks.put(player.getUniqueId(), dropTask);
        }));
    }

    public void cancel(Player player, boolean notify) {
        SavedState state = savedStates.remove(player.getUniqueId());
        if (state != null && player.isOnline()) {
            player.teleport(state.origin());
            player.setGameMode(state.gameMode());
            player.setAllowFlight(state.allowFlight());
            player.setFlying(state.flying());
        }
        cleanup(player);
        if (notify && player.isOnline()) {
            player.sendMessage(mm.deserialize("<gradient:#FF5252:#FF1744>CANCELLED</gradient> <gradient:#FFCDD2:#EF9A9A>ʀᴛᴘ ᴛᴀᴋᴇᴏꜰꜰ ᴄᴀɴᴄᴇʟʟᴇᴅ</gradient>"));
        }
    }

    private void restoreState(Player player) {
        SavedState state = savedStates.remove(player.getUniqueId());
        if (state != null && player.isOnline()) {
            player.setGameMode(state.gameMode());
            player.setAllowFlight(state.allowFlight());
            player.setFlying(state.flying());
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
        for (UUID id : savedStates.keySet().toArray(new UUID[0])) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                restoreState(p);
            }
        }
        savedStates.clear();
    }
}
