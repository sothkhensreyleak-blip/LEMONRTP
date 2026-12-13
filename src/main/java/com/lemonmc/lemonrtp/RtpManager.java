package com.lemonmc.lemonrtp;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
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

        long now = System.currentTimeMillis();
        int cooldownSec = plugin.getConfig().getInt("settings.cooldown-seconds", 30);
        if (!player.hasPermission("lemonrtp.bypass.cooldown") && cooldowns.containsKey(uuid)) {
            long expiresAt = cooldowns.get(uuid);
            if (now < expiresAt) {
                long left = Math.max(1L, (expiresAt - now + 999L) / 1000L);
                player.sendMessage(messages.parse("cooldown-active", Map.of("time", String.valueOf(left))));
                return;
            }
        }

        World targetWorld = resolveTargetWorld(player.getWorld());
        if (targetWorld == null) {
            player.sendMessage(messages.parse("world-not-found", Map.of()));
            return;
        }

        boolean allowFromOther = plugin.getConfig().getBoolean("settings.allow-from-other-worlds", false);
        if (!allowFromOther && !player.getWorld().equals(targetWorld)) {
            player.sendMessage(messages.parse("wrong-world", Map.of()));
            return;
        }

        int delaySec = player.hasPermission("lemonrtp.bypass.delay")
                ? 0
                : Math.max(1, plugin.getConfig().getInt("settings.delay-seconds", 4));

        player.sendMessage(messages.parse("delay-start", Map.of("seconds", String.valueOf(delaySec))));
        final float originalPitch = player.getLocation().getPitch();
        final float originalYaw = player.getLocation().getYaw();
        final int totalSeconds = delaySec;
        final int totalSteps = totalSeconds * 5;

        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, new Runnable() {
            int secondsLeft = totalSeconds;
            int subTick = 0;
            int stepIndex = 0;

            @Override
            public void run() {
                if (!player.isOnline()) {
                    cancelTask(uuid);
                    return;
                }

                double progress = Math.min(1.0, (double) stepIndex / Math.max(1, totalSteps));
                playVortexTick(player, progress, originalYaw, originalPitch);

                if (subTick == 0) {
                    showCountdownScreen(player, String.valueOf(secondsLeft), false);
                    player.sendMessage(messages.parse("delay-tick", Map.of("seconds", String.valueOf(secondsLeft))));
                }

                stepIndex++;
                subTick++;
                if (subTick >= 5) {
                    subTick = 0;
                    secondsLeft--;
                }

                if (secondsLeft <= 0) {
                    cancelTask(uuid);
                    showCountdownScreen(player, "RTP", true);
                    restoreCamera(player, originalYaw, originalPitch);
                    executeTeleport(player, targetWorld);
                }
            }
        }, 0L, 4L);

        activeTasks.put(uuid, task);
    }

    private void showCountdownScreen(Player player, String value, boolean isFinal) {
        if (!plugin.getConfig().getBoolean("countdown-screen.enabled", true)) {
            return;
        }
        String topRaw = plugin.getConfig().getString("countdown-screen.title-top", "<gradient:#FFE600:#FF9900>ʀᴀɴᴅᴏᴍ ʀᴛᴘ</gradient>");
        String subRaw = isFinal
                ? plugin.getConfig().getString("countdown-screen.subtitle-final", "<gradient:#55FF55:#55FFFF>  ʀᴛᴘ</gradient>")
                : plugin.getConfig().getString("countdown-screen.subtitle-countdown", "<aqua>  {count}</aqua>");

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

    private void playVortexTick(Player player, double progress, float yaw, float pitch) {
        if (!plugin.getConfig().getBoolean("animation.enabled", true)) {
            return;
        }
        Location base = player.getLocation().clone();
        if (plugin.getConfig().getBoolean("animation.vortex-particles", true)) {
            Particle particle = parseParticle(plugin.getConfig().getString("animation.vortex-particle-type", "END_ROD"), Particle.END_ROD);
            int countPerPoint = Math.max(1, plugin.getConfig().getInt("animation.particle-count-per-point", 4));
            int rings = Math.max(1, plugin.getConfig().getInt("animation.vortex-rings", 3));
            double radius = 1.8 * (1.0 - 0.55 * progress) + 0.4;
            double angle = progress * Math.PI * 10;

            for (int r = 0; r < rings; r++) {
                double ringY = 0.25 + (r * 0.65) + (progress * 0.8);
                for (int i = 0; i < 4; i++) {
                    double a = angle + (i * (Math.PI / 2.0)) + (r * 0.4);
                    double x = Math.cos(a) * radius;
                    double z = Math.sin(a) * radius;
                    Location pLoc = base.clone().add(x, ringY, z);
                    player.getWorld().spawnParticle(particle, pLoc, countPerPoint, 0.04, 0.04, 0.04, 0.01);
                }
            }
        }

        if (plugin.getConfig().getBoolean("animation.camera-tilt-illusion", true)) {
            float lift = (float) plugin.getConfig().getDouble("animation.camera-pitch-lift", -35.0);
            float targetPitch = Math.max(-85.0f, Math.min(85.0f, pitch + (float) (lift * progress)));
            Location camLoc = base.clone();
            camLoc.setYaw(yaw + (float) (progress * 28.0));
            camLoc.setPitch(targetPitch);
            player.teleport(camLoc);
        }

        Sound tickSound = parseSound(plugin.getConfig().getString("animation.sound-tick", "BLOCK_NOTE_BLOCK_PLING"), Sound.BLOCK_NOTE_BLOCK_PLING);
        player.playSound(base, tickSound, 0.9f, (float) (0.8 + progress * 0.9));
    }

    private void restoreCamera(Player player, float yaw, float pitch) {
        if (plugin.getConfig().getBoolean("animation.camera-tilt-illusion", true) && player.isOnline()) {
            Location loc = player.getLocation().clone();
            loc.setYaw(yaw);
            loc.setPitch(pitch);
            player.teleport(loc);
        }
    }

    private void executeTeleport(Player player, World targetWorld) {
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
            if (!player.hasPermission("lemonrtp.bypass.cooldown") && cooldownSec > 0) {
                cooldowns.put(uuid, System.currentTimeMillis() + (cooldownSec * 1000L));
            }

            if (plugin.getConfig().getBoolean("animation.enabled", true)) {
                Particle arrivalParticle = parseParticle(plugin.getConfig().getString("animation.arrival-particle-type", "END_ROD"), Particle.END_ROD);
                int arrivalCount = Math.max(10, plugin.getConfig().getInt("animation.arrival-particle-count", 80));
                player.getWorld().spawnParticle(arrivalParticle, safeLoc.clone().add(0, 1.0, 0), arrivalCount, 0.8, 1.0, 0.8, 0.08);
                Sound arriveSound = parseSound(plugin.getConfig().getString("animation.sound-teleport", "ENTITY_ENDERMAN_TELEPORT"), Sound.ENTITY_ENDERMAN_TELEPORT);
                player.playSound(safeLoc, arriveSound, 1.0f, 1.0f);
            }

            String biomeName = formatBiomeName(safeLoc);
            int dist = (int) Math.round(Math.hypot(safeLoc.getBlockX() - center.getBlockX(), safeLoc.getBlockZ() - center.getBlockZ()));

            Map<String, String> ph = new HashMap<>();
            ph.put("biome", biomeName);
            ph.put("x", String.valueOf(safeLoc.getBlockX()));
            ph.put("y", String.valueOf(safeLoc.getBlockY()));
            ph.put("z", String.valueOf(safeLoc.getBlockZ()));
            ph.put("distance", String.valueOf(dist));

            if (plugin.getConfig().getBoolean("biome-alert.show-title", true)) {
                Component titleComp = messages.parseWithoutPrefix("biome-title", ph);
                Component subComp = messages.parseWithoutPrefix("biome-subtitle", ph);
                int fadeIn = plugin.getConfig().getInt("biome-alert.title-fade-in-ticks", 8);
                int stay = plugin.getConfig().getInt("biome-alert.title-stay-ticks", 45);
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

    private World resolveTargetWorld(World current) {
        String configuredName = plugin.getConfig().getString("settings.target-world", "world");
        World w = Bukkit.getWorld(configuredName);
        if (w != null) {
            return w;
        }
        return current.getEnvironment() == World.Environment.NORMAL ? current : null;
    }

    private String formatBiomeName(Location loc) {
        String raw = loc.getBlock().getBiome().getKey().getKey();
        return raw.replace('_', ' ').toLowerCase(Locale.ROOT);
    }

    private Particle parseParticle(String name, Particle fallback) {
        if (name == null) return fallback;
        try {
            return Particle.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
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
            Sound cancelSound = parseSound(plugin.getConfig().getString("animation.sound-cancel", "ENTITY_VILLAGER_NO"), Sound.ENTITY_VILLAGER_NO);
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
            Sound cancelSound = parseSound(plugin.getConfig().getString("animation.sound-cancel", "ENTITY_VILLAGER_NO"), Sound.ENTITY_VILLAGER_NO);
            player.playSound(player.getLocation(), cancelSound, 0.9f, 1.0f);
            player.sendMessage(messages.parse("cancelled-damage", Map.of()));
        }
    }
}
