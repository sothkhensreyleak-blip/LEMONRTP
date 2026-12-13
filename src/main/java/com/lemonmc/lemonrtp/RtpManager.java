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
        // Configuration is read dynamically per RTP
    }

    public void shutdown() {
        for (BukkitTask task : activeTasks.values()) {
            task.cancel();
        }
        activeTasks.clear();
        searchingPlayers.clear();
    }

    public void startRtp(Player player) {
        UUID uuid = player.getUniqueId();
        if (activeTasks.containsKey(uuid) || searchingPlayers.contains(uuid)) {
            player.sendMessage(messages.parse("already-rtp", Map.of()));
            return;
        }

        boolean isAdmin = player.hasPermission("lemonrtp.admin");
        long now = System.currentTimeMillis();
        int cooldownSec = plugin.getConfig().getInt("settings.cooldown-seconds", 30);
        if (!isAdmin && cooldowns.containsKey(uuid)) {
            long expiresAt = cooldowns.get(uuid);
            if (now < expiresAt) {
                long left = Math.max(1L, (expiresAt - now + 999L) / 1000L);
                player.sendMessage(messages.parse("cooldown-active", Map.of("time", String.valueOf(left))));
                return;
            }
        }

        World targetWorld = resolveTargetWorld(player.getWorld());
        if (targetWorld == null) {
            player.sendMessage(messages.parse("wrong-world", Map.of()));
            return;
        }

        int delaySec = isAdmin
                ? 0
                : Math.max(1, plugin.getConfig().getInt("settings.delay-seconds", 5));

        if (delaySec == 0) {
            executeTeleport(player, targetWorld, isAdmin);
            return;
        }

        player.sendMessage(messages.parse("delay-start", Map.of("seconds", String.valueOf(delaySec))));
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
                    showCountdownScreen(player, String.valueOf(secondsLeft), false);
                    player.sendMessage(messages.parse("delay-tick", Map.of("seconds", String.valueOf(secondsLeft))));
                    playCountdownSound(player, totalSeconds - secondsLeft);
                    secondsLeft--;
                } else {
                    cancelTask(uuid);
                    showCountdownScreen(player, "0", true);
                    executeTeleport(player, targetWorld, isAdmin);
                }
            }
        }, 0L, 20L);

        activeTasks.put(uuid, task);
    }

    private void showCountdownScreen(Player player, String value, boolean isFinal) {
        if (!plugin.getConfig().getBoolean("countdown-screen.enabled", true)) {
            return;
        }
        String topRaw = plugin.getConfig().getString("countdown-screen.title-top", "<bold><gradient:#FFE600:#FF9900>ʟᴇᴍᴏɴ ʀᴛᴘ</gradient></bold>");
        String subRaw = isFinal
                ? plugin.getConfig().getString("countdown-screen.subtitle-final", "<bold><gradient:#55FF55:#55FFFF>ᴛᴇʟᴇᴘᴏʀᴛɪɴɢ...</gradient></bold>")
                : plugin.getConfig().getString("countdown-screen.subtitle-countdown", "<bold><aqua>ᴄᴏᴜɴᴛᴅᴏᴡɴ: <white>{count}ꜱ</white></aqua></bold>");

        Component titleComp = messages.parseLiteral(topRaw, Map.of("count", value));
        Component subComp = messages.parseLiteral(subRaw, Map.of("count", value));

        int fadeIn = plugin.getConfig().getInt("countdown-screen.fade-in-ticks", 2);
        int stay = plugin.getConfig().getInt("countdown-screen.stay-ticks", 25);
        int fadeOut = plugin.getConfig().getInt("countdown-screen.fade-out-ticks", 4);

        Title title = Title.title(
                titleComp,
                subComp,
                Title.Times.times(Duration.ofMillis(fadeIn * 50L), Duration.ofMillis(stay * 50L), Duration.ofMillis(fadeOut * 50L))
        );
        player.showTitle(title);
    }

    private void playCountdownSound(Player player, int step) {
        Sound tickSound = parseSound(plugin.getConfig().getString("sounds.countdown-tick", "ENTITY_WARDEN_SONIC_BOOM"), Sound.ENTITY_WARDEN_SONIC_BOOM);
        float volume = (float) plugin.getConfig().getDouble("sounds.countdown-volume", 0.55);
        float basePitch = (float) plugin.getConfig().getDouble("sounds.countdown-pitch", 1.35);
        float pitch = Math.min(2.0f, basePitch + (step * 0.08f));
        player.playSound(player.getLocation(), tickSound, volume, pitch);
    }

    private void executeTeleport(Player player, World targetWorld, boolean isAdmin) {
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

            int cooldownSec = plugin.getConfig().getInt("settings.cooldown-seconds", 30);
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

    /**
     * Rules:
     * - Overworld: RTP within Overworld (if enabled).
     * - Nether: RTP within Nether (if enabled).
     * - The End: RTP out of The End into Overworld or Nether (never RTP into The End).
     */
    private World resolveTargetWorld(World current) {
        World.Environment env = current.getEnvironment();
        if (env == World.Environment.NORMAL) {
            if (!plugin.getConfig().getBoolean("settings.allow-rtp-in-overworld", true)) {
                return null;
            }
            World overworld = getOverworld(current);
            return overworld;
        }
        if (env == World.Environment.NETHER) {
            if (!plugin.getConfig().getBoolean("settings.allow-rtp-in-nether", true)) {
                return null;
            }
            World nether = getNetherWorld(current);
            return nether;
        }
        if (env == World.Environment.THE_END) {
            if (!plugin.getConfig().getBoolean("settings.allow-rtp-out-of-end", true)) {
                return null;
            }
            World overworld = getOverworld(null);
            World nether = getNetherWorld(null);
            String mode = plugin.getConfig().getString("settings.end-exit-target", "BOTH").toUpperCase(Locale.ROOT);

            if ("OVERWORLD".equals(mode)) {
                return overworld;
            }
            if ("NETHER".equals(mode)) {
                return nether;
            }
            if (overworld != null && nether != null) {
                return ThreadLocalRandom.current().nextBoolean() ? overworld : nether;
            }
            return overworld != null ? overworld : nether;
        }
        return null;
    }

    private World getOverworld(World fallback) {
        String configured = plugin.getConfig().getString("settings.overworld-name", "world");
        World w = Bukkit.getWorld(configured);
        if (w != null && w.getEnvironment() == World.Environment.NORMAL) {
            return w;
        }
        for (World candidate : Bukkit.getWorlds()) {
            if (candidate.getEnvironment() == World.Environment.NORMAL) {
                return candidate;
            }
        }
        return fallback;
    }

    private World getNetherWorld(World fallback) {
        String configured = plugin.getConfig().getString("settings.nether-world-name", "world_nether");
        World w = Bukkit.getWorld(configured);
        if (w != null && w.getEnvironment() == World.Environment.NETHER) {
            return w;
        }
        for (World candidate : Bukkit.getWorlds()) {
            if (candidate.getEnvironment() == World.Environment.NETHER) {
                return candidate;
            }
        }
        return fallback;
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
