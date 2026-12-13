package com.lemonmc.lemonrtp;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

public class RtpManager implements Listener {

    private final LemonRTPPlugin plugin;
    private final MessageManager messages;
    private final SafeLocationFinder finder;

    private final Map<UUID, BukkitTask> activeTasks = new ConcurrentHashMap<>();
    private final Set<UUID> searchingPlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> cooldowns = new ConcurrentHashMap<>();

    public RtpManager(LemonRTPPlugin plugin, MessageManager messages, SafeLocationFinder finder) {
        this.plugin = plugin;
        this.messages = messages;
        this.finder = finder;
    }

    public void reload() {
    }

    public void shutdown() {
        for (BukkitTask task : activeTasks.values()) {
            task.cancel();
        }
        activeTasks.clear();
        searchingPlayers.clear();
    }

    public long getCooldownSecondsLeft(UUID uuid) {
        Long expiresAt = cooldowns.get(uuid);
        if (expiresAt == null) return 0L;
        long left = (expiresAt - System.currentTimeMillis() + 999L) / 1000L;
        return Math.max(0L, left);
    }

    public boolean canSelectTarget(Player player, World.Environment requestedEnv) {
        World.Environment currentEnv = player.getWorld().getEnvironment();

        if (currentEnv == World.Environment.NORMAL) {
            if (!plugin.getConfig().getBoolean("settings.allow-rtp-in-overworld", true)) {
                return false;
            }
            return requestedEnv == World.Environment.NORMAL || requestedEnv == World.Environment.NETHER;
        }

        if (currentEnv == World.Environment.NETHER) {
            if (!plugin.getConfig().getBoolean("settings.allow-rtp-in-nether", true)) {
                return false;
            }
            return requestedEnv == World.Environment.NORMAL || requestedEnv == World.Environment.NETHER;
        }

        if (currentEnv == World.Environment.THE_END) {
            if (!plugin.getConfig().getBoolean("settings.allow-rtp-out-of-end", true)) {
                return false;
            }
            String mode = plugin.getConfig().getString("settings.end-exit-target", "BOTH").toUpperCase(Locale.ROOT);
            if ("OVERWORLD".equals(mode)) {
                return requestedEnv == World.Environment.NORMAL || requestedEnv == World.Environment.THE_END;
            }
            if ("NETHER".equals(mode)) {
                return requestedEnv == World.Environment.NETHER || requestedEnv == World.Environment.THE_END;
            }
            return requestedEnv == World.Environment.NORMAL
                    || requestedEnv == World.Environment.NETHER
                    || requestedEnv == World.Environment.THE_END;
        }

        return false;
    }

    public void startRtp(Player player) {
        World.Environment currentEnv = player.getWorld().getEnvironment();
        if (currentEnv == World.Environment.THE_END) {
            if (!plugin.getConfig().getBoolean("settings.allow-rtp-out-of-end", true)) {
                player.sendMessage(messages.parse("wrong-world", Map.of()));
                return;
            }
            String mode = plugin.getConfig().getString("settings.end-exit-target", "BOTH").toUpperCase(Locale.ROOT);
            if ("OVERWORLD".equals(mode)) {
                startRtpToEnvironment(player, World.Environment.NORMAL);
                return;
            }
            if ("NETHER".equals(mode)) {
                startRtpToEnvironment(player, World.Environment.NETHER);
                return;
            }
            startRtpToEnvironment(player, ThreadLocalRandom.current().nextBoolean() ? World.Environment.NORMAL : World.Environment.NETHER);
            return;
        }
        startRtpToEnvironment(player, currentEnv);
    }

    public void startRtpToEnvironment(Player player, World.Environment requestedEnv) {
        UUID uuid = player.getUniqueId();
        if (activeTasks.containsKey(uuid) || searchingPlayers.contains(uuid)) {
            player.sendMessage(messages.parse("already-rtp", Map.of()));
            return;
        }

        if (!canSelectTarget(player, requestedEnv)) {
            player.sendMessage(messages.parse("wrong-world", Map.of()));
            return;
        }

        boolean isAdmin = player.hasPermission("lemonrtp.admin");
        long cdLeft = getCooldownSecondsLeft(uuid);
        if (!isAdmin && cdLeft > 0) {
            player.sendMessage(messages.parse("cooldown-active", Map.of("time", String.valueOf(cdLeft))));
            return;
        }

        World targetWorld = resolveWorldByEnv(requestedEnv);
        if (targetWorld == null) {
            player.sendMessage(messages.parse("world-not-found", Map.of()));
            return;
        }

        String targetLabel = switch (requestedEnv) {
            case NETHER -> "Nether";
            case THE_END -> "The End";
            default -> "Overworld";
        };
        int delaySec = isAdmin ? 0 : Math.max(1, plugin.getConfig().getInt("settings.delay-seconds", 5));

        if (delaySec == 0) {
            executeTeleport(player, targetWorld, targetLabel, isAdmin);
            return;
        }

        player.sendMessage(messages.parse("delay-start", Map.of("target", targetLabel, "seconds", String.valueOf(delaySec))));
        final int totalSeconds = delaySec;

        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, new Runnable() {
            int secondsLeft = totalSeconds;

            @Override
            public void run() {
                if (!player.isOnline()) {
                    cancelTask(uuid);
                    return;
                }

                if (secondsLeft > 0) {
                    showCountdownScreen(player, String.valueOf(secondsLeft), targetLabel);
                    playCountdownSound(player, totalSeconds - secondsLeft);
                    secondsLeft--;
                } else {
                    cancelTask(uuid);
                    executeTeleport(player, targetWorld, targetLabel, isAdmin);
                }
            }
        }, 0L, 20L);

        activeTasks.put(uuid, task);
    }

    private void showCountdownScreen(Player player, String countValue, String targetLabel) {
        if (!plugin.getConfig().getBoolean("countdown-screen.enabled", true)) {
            return;
        }
        String topRaw = plugin.getConfig().getString("countdown-screen.title-top", "<bold><gradient:#55FF55:#Aaff00>{count}</gradient></bold>");
        String subRaw = plugin.getConfig().getString("countdown-screen.subtitle-countdown", "<white>ᴛᴇʟᴇᴘᴏʀᴛɪɴɢ... ꜱᴛᴀɴᴅ ꜱᴛɪʟʟ</white>");
        String actionbarRaw = plugin.getConfig().getString("countdown-screen.actionbar-countdown", "<gray>ᴛᴇʟᴇᴘᴏʀᴛɪɴɢ ᴛᴏ <green>{target}</green> ɪɴ <yellow>{count}ꜱ</yellow></gray>");

        Map<String, String> ph = Map.of("count", countValue, "target", targetLabel);
        Component titleComp = messages.parseLiteral(topRaw, ph);
        Component subComp = messages.parseLiteral(subRaw, ph);
        Component actionComp = messages.parseLiteral(actionbarRaw, ph);

        int fadeIn = plugin.getConfig().getInt("countdown-screen.fade-in-ticks", 1);
        int stay = plugin.getConfig().getInt("countdown-screen.stay-ticks", 22);
        int fadeOut = plugin.getConfig().getInt("countdown-screen.fade-out-ticks", 2);

        Title title = Title.title(
                titleComp,
                subComp,
                Title.Times.times(Duration.ofMillis(fadeIn * 50L), Duration.ofMillis(stay * 50L), Duration.ofMillis(fadeOut * 50L))
        );
        player.showTitle(title);
        player.sendActionBar(actionComp);
    }

    private void playCountdownSound(Player player, int step) {
        Sound tickSound = parseSound(plugin.getConfig().getString("sounds.countdown-tick", "BLOCK_NOTE_BLOCK_PLING"), Sound.BLOCK_NOTE_BLOCK_PLING);
        float volume = (float) plugin.getConfig().getDouble("sounds.countdown-volume", 0.7);
        float basePitch = (float) plugin.getConfig().getDouble("sounds.countdown-pitch", 1.2);
        float pitch = Math.min(2.0f, basePitch + (step * 0.08f));
        player.playSound(player.getLocation(), tickSound, volume, pitch);
    }

    private void executeTeleport(Player player, World targetWorld, String targetLabel, boolean isAdmin) {
        UUID uuid = player.getUniqueId();
        searchingPlayers.add(uuid);
        Location center = targetWorld.getSpawnLocation();

        finder.findSafeLocationAsync(targetWorld, center, safeLoc -> {
            searchingPlayers.remove(uuid);
            if (!player.isOnline()) {
                return;
            }
            if (safeLoc == null) {
                player.sendMessage(messages.parse("no-safe-location", Map.of()));
                return;
            }

            safeLoc.setYaw(player.getLocation().getYaw());
            safeLoc.setPitch(player.getLocation().getPitch());
            player.teleport(safeLoc);
            finder.saveLastLocation(uuid, safeLoc);

            int cooldownSec = plugin.getConfig().getInt("settings.cooldown-seconds", 55);
            if (!isAdmin && cooldownSec > 0) {
                cooldowns.put(uuid, System.currentTimeMillis() + (cooldownSec * 1000L));
            }

            Sound arriveSound = parseSound(plugin.getConfig().getString("sounds.teleport-sound", "ENTITY_ENDERMAN_TELEPORT"), Sound.ENTITY_ENDERMAN_TELEPORT);
            float arriveVol = (float) plugin.getConfig().getDouble("sounds.teleport-volume", 1.0);
            float arrivePitch = (float) plugin.getConfig().getDouble("sounds.teleport-pitch", 1.0);
            player.playSound(safeLoc, arriveSound, arriveVol, arrivePitch);

            String rawBiomeKey = safeLoc.getBlock().getBiome().getKey().getKey().toLowerCase(Locale.ROOT);
            String smallCapsBiome = toSmallCaps(rawBiomeKey.replace('_', ' '));
            String biomeColor = resolveBiomeColor(rawBiomeKey);
            int dist = (int) Math.round(Math.hypot(safeLoc.getBlockX() - center.getBlockX(), safeLoc.getBlockZ() - center.getBlockZ()));

            Map<String, String> ph = new HashMap<>();
            ph.put("target", targetLabel);
            ph.put("biome", smallCapsBiome);
            ph.put("biome_color", biomeColor);
            ph.put("x", String.valueOf(safeLoc.getBlockX()));
            ph.put("y", String.valueOf(safeLoc.getBlockY()));
            ph.put("z", String.valueOf(safeLoc.getBlockZ()));
            ph.put("distance", String.valueOf(dist));

            if (plugin.getConfig().getBoolean("biome-alert.show-title", true)) {
                Component titleComp = messages.parseWithoutPrefix("biome-title", ph);
                Component subComp = messages.parseWithoutPrefix("biome-subtitle", ph);
                int fadeIn = plugin.getConfig().getInt("biome-alert.title-fade-in-ticks", 8);
                int stay = plugin.getConfig().getInt("biome-alert.title-stay-ticks", 55);
                int fadeOut = plugin.getConfig().getInt("biome-alert.title-fade-out-ticks", 12);
                Title title = Title.title(
                        titleComp,
                        subComp,
                        Title.Times.times(Duration.ofMillis(fadeIn * 50L), Duration.ofMillis(stay * 50L), Duration.ofMillis(fadeOut * 50L))
                );
                player.showTitle(title);
            }

            if (plugin.getConfig().getBoolean("biome-alert.show-chat-details", true)) {
                player.sendMessage(messages.parse("rtp-success-chat", ph));
            }
        });
    }

    private World resolveWorldByEnv(World.Environment env) {
        if (env == World.Environment.NORMAL) {
            String configured = plugin.getConfig().getString("settings.overworld-name", "world");
            World w = Bukkit.getWorld(configured);
            if (w != null && w.getEnvironment() == World.Environment.NORMAL) return w;
            for (World c : Bukkit.getWorlds()) {
                if (c.getEnvironment() == World.Environment.NORMAL) return c;
            }
        } else if (env == World.Environment.NETHER) {
            String configured = plugin.getConfig().getString("settings.nether-world-name", "world_nether");
            World w = Bukkit.getWorld(configured);
            if (w != null && w.getEnvironment() == World.Environment.NETHER) return w;
            for (World c : Bukkit.getWorlds()) {
                if (c.getEnvironment() == World.Environment.NETHER) return c;
            }
        } else if (env == World.Environment.THE_END) {
            String configured = plugin.getConfig().getString("settings.end-world-name", "world_the_end");
            World w = Bukkit.getWorld(configured);
            if (w != null && w.getEnvironment() == World.Environment.THE_END) return w;
            for (World c : Bukkit.getWorlds()) {
                if (c.getEnvironment() == World.Environment.THE_END) return c;
            }
        }
        return null;
    }

    private String resolveBiomeColor(String biomeKey) {
        String configured = plugin.getConfig().getString("biome-alert.biome-colors." + biomeKey);
        if (configured != null && !configured.isEmpty()) {
            return configured;
        }
        return plugin.getConfig().getString("biome-alert.default-color", "<gradient:#55FF55:#55FFFF>");
    }

    private String toSmallCaps(String input) {
        String normal = "abcdefghijklmnopqrstuvwxyz";
        String small  = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ";
        StringBuilder sb = new StringBuilder();
        for (char c : input.toLowerCase(Locale.ROOT).toCharArray()) {
            int idx = normal.indexOf(c);
            if (idx >= 0) {
                sb.append(small.charAt(idx));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private Sound parseSound(String name, Sound fallback) {
        if (name == null) return fallback;
        try {
            return Sound.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }

    private void cancelTask(UUID uuid) {
        BukkitTask task = activeTasks.remove(uuid);
        if (task != null) {
            task.cancel();
        }
    }

    @EventHandler
    public void onPlayerMove(PlayerMoveEvent event) {
        if (!plugin.getConfig().getBoolean("settings.cancel-on-move", true)) {
            return;
        }
        UUID uuid = event.getPlayer().getUniqueId();
        if (!activeTasks.containsKey(uuid)) {
            return;
        }
        Location from = event.getFrom();
        Location to = event.getTo();
        if (from.getBlockX() != to.getBlockX() || from.getBlockY() != to.getBlockY() || from.getBlockZ() != to.getBlockZ()) {
            cancelTask(uuid);
            Sound cancelSound = parseSound(plugin.getConfig().getString("sounds.cancel-sound", "ENTITY_VILLAGER_NO"), Sound.ENTITY_VILLAGER_NO);
            event.getPlayer().playSound(event.getPlayer().getLocation(), cancelSound, 0.9f, 1.0f);
            event.getPlayer().sendMessage(messages.parse("cancelled-move", Map.of()));
        }
    }

    @EventHandler
    public void onEntityDamage(EntityDamageEvent event) {
        if (!plugin.getConfig().getBoolean("settings.cancel-on-damage", true)) {
            return;
        }
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (activeTasks.containsKey(uuid)) {
            cancelTask(uuid);
            Sound cancelSound = parseSound(plugin.getConfig().getString("sounds.cancel-sound", "ENTITY_VILLAGER_NO"), Sound.ENTITY_VILLAGER_NO);
            player.playSound(player.getLocation(), cancelSound, 0.9f, 1.0f);
            player.sendMessage(messages.parse("cancelled-damage", Map.of()));
        }
    }
}
