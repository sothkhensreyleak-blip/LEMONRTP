package com.lemonmc.lemonrtp;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.title.Title;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.block.Biome;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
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
    private final Map<UUID, BukkitTask> swoopTasks = new ConcurrentHashMap<>();
    private final Map<UUID, BukkitTask> windTailTasks = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> previousAllowFlight = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> previousInvisible = new ConcurrentHashMap<>();
    private final Map<UUID, ArmorStand> cameraEntities = new ConcurrentHashMap<>();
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
        for (BukkitTask task : windTailTasks.values()) {
            task.cancel();
        }
        windTailTasks.clear();
        for (UUID uuid : Set.copyOf(swoopTasks.keySet())) {
            cancelSwoop(uuid, Bukkit.getPlayer(uuid), true);
        }
        searchingPlayers.clear();
    }

    public boolean isAnimating(UUID uuid) {
        return swoopTasks.containsKey(uuid);
    }

    public boolean canBypassCooldown(Player player) {
        return player.hasPermission("lemonrtp.admin")
                && plugin.getConfig().getBoolean("settings.admin-bypass-cooldown", false);
    }

    public boolean canBypassDelay(Player player) {
        return player.hasPermission("lemonrtp.admin")
                && plugin.getConfig().getBoolean("settings.admin-bypass-delay", false);
    }


    public long getCooldownSecondsLeft(UUID uuid) {
        Long expiresAt = cooldowns.get(uuid);
        if (expiresAt == null) return 0L;
        long left = (expiresAt - System.currentTimeMillis() + 999L) / 1000L;
        return Math.max(0L, left);
    }

    public String formatDuration(long totalSeconds) {
        if (totalSeconds <= 0) return "0ꜱ";
        long minutes = totalSeconds / 60L;
        long seconds = totalSeconds % 60L;
        if (minutes > 0 && seconds > 0) {
            return minutes + "ᴍ " + seconds + "ꜱ";
        }
        if (minutes > 0) {
            return minutes + "ᴍ";
        }
        return seconds + "ꜱ";
    }

    public boolean canSelectTarget(Player player, World.Environment requestedEnv) {
        World.Environment currentEnv = player.getWorld().getEnvironment();

        if (currentEnv == World.Environment.NORMAL) {
            if (!plugin.getConfig().getBoolean("settings.allow-rtp-in-overworld", true)) {
                return false;
            }
            if (requestedEnv == World.Environment.NORMAL) {
                return true;
            }
            if (requestedEnv == World.Environment.NETHER) {
                return true;
            }
            if (requestedEnv == World.Environment.THE_END) {
                return plugin.getConfig().getBoolean("settings.allow-rtp-to-end-from-overworld", false);
            }
            return false;
        }

        if (currentEnv == World.Environment.NETHER) {
            if (!plugin.getConfig().getBoolean("settings.allow-rtp-in-nether", true)) {
                return false;
            }
            if (requestedEnv == World.Environment.NORMAL || requestedEnv == World.Environment.NETHER) {
                return true;
            }
            if (requestedEnv == World.Environment.THE_END) {
                return plugin.getConfig().getBoolean("settings.allow-rtp-to-end-from-nether", false);
            }
            return false;
        }

        if (currentEnv == World.Environment.THE_END) {
            if (requestedEnv == World.Environment.THE_END) {
                return plugin.getConfig().getBoolean("settings.allow-rtp-within-end", false);
            }
            if (!plugin.getConfig().getBoolean("settings.allow-rtp-out-of-end", true)) {
                return false;
            }
            String mode = plugin.getConfig().getString("settings.end-exit-target", "BOTH").toUpperCase(Locale.ROOT);
            if ("OVERWORLD".equals(mode)) {
                return requestedEnv == World.Environment.NORMAL;
            }
            if ("NETHER".equals(mode)) {
                return requestedEnv == World.Environment.NETHER;
            }
            return requestedEnv == World.Environment.NORMAL || requestedEnv == World.Environment.NETHER;
        }

        return false;
    }

    public void startRtp(Player player) {        World.Environment currentEnv = player.getWorld().getEnvironment();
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
        if (activeTasks.containsKey(uuid) || searchingPlayers.contains(uuid) || swoopTasks.containsKey(uuid)) {
            player.sendMessage(messages.parse("already-rtp", Map.of()));
            return;
        }
        if (!canSelectTarget(player, requestedEnv)) {
            player.sendMessage(messages.parse("wrong-world", Map.of()));
            return;
        }

        boolean bypassCd = canBypassCooldown(player);
        long cdLeft = getCooldownSecondsLeft(uuid);
        if (!bypassCd && cdLeft > 0) {
            String formattedTime = formatDuration(cdLeft);
            player.sendMessage(messages.parse("cooldown-active", Map.of("time", formattedTime)));
            showCooldownScreen(player, formattedTime);
            Sound cancelSound = parseSound(plugin.getConfig().getString("sounds.cancel-sound", "ENTITY_VILLAGER_NO"), Sound.ENTITY_VILLAGER_NO);
            player.playSound(player.getLocation(), cancelSound, 0.9f, 1.0f);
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
        boolean bypassDelay = canBypassDelay(player);
        int delaySec = bypassDelay ? 0 : Math.max(0, plugin.getConfig().getInt("settings.delay-seconds", 3));

        if (delaySec == 0) {
            executeTeleport(player, targetWorld, targetLabel, bypassCd);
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
                    executeTeleport(player, targetWorld, targetLabel, bypassCd);
                }
            }
        }, 0L, 20L);

        activeTasks.put(uuid, task);
    }

    private void showCooldownScreen(Player player, String formattedTime) {
        if (!plugin.getConfig().getBoolean("cooldown-screen.enabled", true)) {
            return;
        }
        String topRaw = plugin.getConfig().getString("cooldown-screen.title-top", "<bold><gradient:#FF5555:#FFAA00>ᴄᴏᴏʟᴅᴏᴡɴ</gradient></bold>");
        String subRaw = plugin.getConfig().getString("cooldown-screen.subtitle-text", "<white>ᴘʟᴇᴀꜱᴇ ᴡᴀɪᴛ <yellow>{time}</yellow> ʙᴇꜰᴏʀᴇ ʀᴛᴘ ᴀɢᴀɪɴ</white>");
        String actionbarRaw = plugin.getConfig().getString("cooldown-screen.actionbar-text", "<red>ʀᴛᴘ ᴄᴏᴏʟᴅᴏᴡɴ: <yellow>{time}</yellow></red>");

        Map<String, String> ph = Map.of("time", formattedTime);
        Component titleComp = messages.parseLiteral(topRaw, ph);
        Component subComp = messages.parseLiteral(subRaw, ph);
        Component actionComp = messages.parseLiteral(actionbarRaw, ph);

        int fadeIn = plugin.getConfig().getInt("cooldown-screen.fade-in-ticks", 3);
        int stay = plugin.getConfig().getInt("cooldown-screen.stay-ticks", 40);
        int fadeOut = plugin.getConfig().getInt("cooldown-screen.fade-out-ticks", 5);

        Title title = Title.title(
                titleComp,
                subComp,
                Title.Times.times(Duration.ofMillis(fadeIn * 50L), Duration.ofMillis(stay * 50L), Duration.ofMillis(fadeOut * 50L))
        );
        player.showTitle(title);
        player.sendActionBar(actionComp);
    }

    private void showCountdownScreen(Player player, String countValue, String targetLabel) {
        if (!plugin.getConfig().getBoolean("countdown-screen.enabled", true)) {
            return;
        }
        String topRaw = plugin.getConfig().getString("countdown-screen.title-top", "<bold><gradient:#FFE600:#FF9900>ᴛᴇʟᴇᴘᴏʀᴛɪɴɢ</gradient></bold>");
        String subRaw = plugin.getConfig().getString("countdown-screen.subtitle-countdown", "<white>ᴛᴇʟᴇᴘᴏʀᴛɪɴɢ ɪɴ <yellow>{count}</yellow> ꜱᴇᴄᴏɴᴅꜱ...</white>");
        String actionbarRaw = plugin.getConfig().getString("countdown-screen.actionbar-countdown", "<yellow>ʀᴛᴘ</yellow> <dark_gray>»</dark_gray> <white>ᴛᴇʟᴇᴘᴏʀᴛɪɴɢ ɪɴ <yellow>{count}</yellow> ꜱᴇᴄᴏɴᴅꜱ... <red>(ᴅᴏɴ'ᴛ ᴍᴏᴠᴇ!)</red></white>");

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

    private void executeTeleport(Player player, World targetWorld, String targetLabel, boolean bypassCd) {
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
            finder.saveLastLocation(uuid, safeLoc);

            int cooldownSec = plugin.getConfig().getInt("settings.cooldown-seconds", 300);
            if (!bypassCd && cooldownSec > 0) {
                cooldowns.put(uuid, System.currentTimeMillis() + (cooldownSec * 1000L));
            }

            if (plugin.getConfig().getBoolean("animation.enabled", true)) {
                startCameraLiftAndDrop(player, targetWorld, targetLabel, center, safeLoc);
            } else {
                completeLanding(player, targetWorld, targetLabel, center, safeLoc);
            }
        });
    }

    private void startCameraLiftAndDrop(Player player, World targetWorld, String targetLabel, Location center, Location finalLoc) {
        UUID uuid = player.getUniqueId();
        cancelSwoop(uuid, player, true);

        int liftTicks = Math.max(10, plugin.getConfig().getInt("animation.lift-ticks", 30));
        int dropTicks = Math.max(12, plugin.getConfig().getInt("animation.drop-ticks", 34));
        int totalTicks = liftTicks + dropTicks;
        int heightOffset = Math.max(35, plugin.getConfig().getInt("animation.start-height-offset", 100));
        float lookPitch = Math.max(55.0f, Math.min(89.0f, (float) plugin.getConfig().getDouble("animation.look-pitch", 82.0)));
        boolean allowSkip = plugin.getConfig().getBoolean("animation.allow-shift-skip", true);
        int windInterval = Math.max(2, plugin.getConfig().getInt("animation.wind-interval-ticks", 6));

        // The real player is moved to the safe RTP destination ONCE and stays there.
        // Only the invisible camera anchor moves vertically during the cinematic.
        Location bodyLoc = finalLoc.clone();
        bodyLoc.setPitch(0.0f);
        player.setFallDistance(0.0f);
        player.setVelocity(new org.bukkit.util.Vector(0, 0, 0));
        player.teleport(bodyLoc);

        double baseY = bodyLoc.getY() + 1.62;
        double peakY = Math.min(targetWorld.getMaxHeight() - 8.0, baseY + heightOffset);
        double liftDistance = Math.max(1.0, peakY - baseY);
        String rawBiomeKey = resolveBiomeName(finalLoc);
        String smallCapsBiome = toSmallCaps(rawBiomeKey.replace('_', ' '));
        String biomeColor = resolveBiomeColor(rawBiomeKey);

        ArmorStand camera = targetWorld.spawn(bodyLoc.clone().add(0, 1.62, 0), ArmorStand.class, stand -> {
            stand.setInvisible(true);
            stand.setMarker(true);
            stand.setGravity(false);
            stand.setInvulnerable(true);
            stand.setSilent(true);
            stand.setCollidable(false);
            stand.setPersistent(false);
        });
        cameraEntities.put(uuid, camera);
        if (!sendCameraPacket(player, camera)) {
            camera.remove();
            cameraEntities.remove(uuid);
            // Fail safely: keep the player at the RTP destination and finish normally.
            completeLanding(player, targetWorld, targetLabel, center, finalLoc);
            return;
        }

        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, new Runnable() {
            int tick = 0;
            @Override public void run() {
                if (!player.isOnline() || !camera.isValid()) {
                    cancelSwoop(uuid, player, true);
                    return;
                }
                if ((allowSkip && player.isSneaking() && tick >= 3) || tick >= totalTicks) {
                    cancelSwoop(uuid, player, true);
                    completeLanding(player, targetWorld, targetLabel, center, finalLoc);
                    return;
                }

                double cameraY;
                if (tick < liftTicks) {
                    double progress = (double) tick / liftTicks;
                    cameraY = baseY + liftDistance * (1.0 - Math.pow(1.0 - progress, 3.0));
                } else {
                    double progress = (double) (tick - liftTicks) / dropTicks;
                    cameraY = peakY - liftDistance * (progress * progress * (3.0 - 2.0 * progress));
                }
                Location cameraLoc = new Location(targetWorld, bodyLoc.getX(), cameraY, bodyLoc.getZ(), bodyLoc.getYaw(), lookPitch);
                camera.teleport(cameraLoc);
                spawnCinematicPortal(cameraLoc, tick, liftTicks, totalTicks, liftDistance);

                if (tick % windInterval == 0) {
                    Sound windSound = parseSound(plugin.getConfig().getString("animation.wind-sound", "ITEM_ELYTRA_FLYING"), Sound.ITEM_ELYTRA_FLYING);
                    player.playSound(bodyLoc, windSound,
                            (float) plugin.getConfig().getDouble("animation.wind-volume", 0.75),
                            (float) plugin.getConfig().getDouble("animation.wind-pitch", 1.15));
                }
                int remainingMeters = Math.max(0, (int) Math.round(cameraY - baseY));
                Map<String, String> ph = Map.of("biome", smallCapsBiome, "biome_color", biomeColor,
                        "height_meters", String.valueOf(remainingMeters), "target", targetLabel);
                String actionRaw = plugin.getConfig().getString("animation.actionbar-landing",
                        "<aqua>ʀᴛᴘ</aqua> <dark_gray>|</dark_gray> <white>ʟᴀɴᴅɪɴɢ ɪɴ {biome_color}{biome}</white>");
                String subRaw = plugin.getConfig().getString("animation.swoop-subtitle",
                        "<yellow>▼ {height_meters} ᴍ</yellow>  <gray>ꜱʜɪꜰᴛ ᴛᴏ ꜱᴋɪᴘ</gray>");
                player.sendActionBar(messages.parseLiteral(actionRaw, ph));
                player.showTitle(Title.title(Component.empty(), messages.parseLiteral(subRaw, ph),
                        Title.Times.times(Duration.ZERO, Duration.ofMillis(220), Duration.ofMillis(80))));
                tick++;
            }
        }, 0L, 1L);
        swoopTasks.put(uuid, task);
    }

    /** Sends the vanilla camera-target packet using reflection, avoiding a ProtocolLib dependency. */
    private boolean sendCameraPacket(Player player, Entity target) {
        try {
            Object handle = player.getClass().getMethod("getHandle").invoke(player);
            java.lang.reflect.Field connectionField = handle.getClass().getField("connection");
            Object connection = connectionField.get(handle);
            Class<?> nmsEntity = Class.forName("net.minecraft.world.entity.Entity");
            Class<?> packetType = Class.forName("net.minecraft.network.protocol.Packet");
            Class<?> cameraPacket = Class.forName("net.minecraft.network.protocol.game.ClientboundSetCameraPacket");
            Object targetHandle = target.getClass().getMethod("getHandle").invoke(target);
            Object packet = cameraPacket.getConstructor(nmsEntity).newInstance(targetHandle);
            java.lang.reflect.Method send = connection.getClass().getMethod("send", packetType);
            send.invoke(connection, packet);
            return true;
        } catch (Throwable first) {
            try {
                Object handle = player.getClass().getMethod("getHandle").invoke(player);
                Object connection = handle.getClass().getField("connection").get(handle);
                Class<?> nmsEntity = Class.forName("net.minecraft.world.entity.Entity");
                Class<?> packetType = Class.forName("net.minecraft.network.protocol.Packet");
                Class<?> cameraPacket = Class.forName("net.minecraft.network.protocol.game.ClientboundSetCameraPacket");
                Object targetHandle = target.getClass().getMethod("getHandle").invoke(target);
                Object packet = cameraPacket.getConstructor(nmsEntity).newInstance(targetHandle);
                for (java.lang.reflect.Method method : connection.getClass().getMethods()) {
                    if (method.getName().equals("send") && method.getParameterCount() == 1
                            && method.getParameterTypes()[0].isAssignableFrom(packetType)) {
                        method.invoke(connection, packet);
                        return true;
                    }
                }
            } catch (Throwable ignored) { }
            plugin.getLogger().warning("Could not switch camera for " + player.getName() + "; cinematic camera skipped safely.");
            return false;
        }
    }

    /**
     * Adds a layered magical portal effect without changing RTP, cooldown,
     * protection, GUI, or teleport destination logic.
     */
    private void spawnCinematicPortal(Location playerLoc, int tick, int liftTicks,
                                      int totalTicks, double liftDistance) {
        World world = playerLoc.getWorld();
        if (world == null) return;

        double phase = tick * 0.24;
        double radius = 1.05 + (Math.sin(phase * 0.65) * 0.12);
        double y = playerLoc.getY() - 1.15;
        Location center = playerLoc.clone().add(0, -0.35, 0);

        // Two rotating, counter-moving rings create a portal/vortex silhouette.
        for (int i = 0; i < 18; i++) {
            double angle = (Math.PI * 2.0 * i / 18.0) + phase;
            double x = Math.cos(angle) * radius;
            double z = Math.sin(angle) * radius;
            Location ring = new Location(world, center.getX() + x, y + 0.12 * Math.sin(angle * 2 + phase), center.getZ() + z);
            world.spawnParticle(Particle.PORTAL, ring, 2, 0.025, 0.035, 0.025, 0.02);
            if (i % 3 == 0) {
                world.spawnParticle(Particle.END_ROD, ring, 1, 0.015, 0.02, 0.015, 0.0);
            }

            double reverseAngle = -angle + (phase * 0.45);
            double innerRadius = 0.58 + (Math.sin(phase + i) * 0.06);
            Location inner = center.clone().add(Math.cos(reverseAngle) * innerRadius,
                    0.35 + Math.sin(phase + i * 0.7) * 0.22,
                    Math.sin(reverseAngle) * innerRadius);
            if (i % 2 == 0) {
                world.spawnParticle(Particle.ELECTRIC_SPARK, inner, 1, 0.02, 0.025, 0.02, 0.01);
            }
        }

        // Rising energy stream and a brighter burst at the start / landing phase.
        if (tick % 2 == 0) {
            world.spawnParticle(Particle.WITCH, center.clone().add(0, 0.45, 0), 5, 0.42, 0.65, 0.42, 0.015);
            world.spawnParticle(Particle.SOUL_FIRE_FLAME, center.clone().add(0, 0.1, 0), 3, 0.35, 0.35, 0.35, 0.015);
        }
        if (tick == 0 || tick == 2 || tick == liftTicks || tick == totalTicks - 2) {
            world.spawnParticle(Particle.FLASH, center, 1, 0, 0, 0, 0, Color.fromRGB(190, 100, 255));
            world.spawnParticle(Particle.EXPLOSION, center, 1, 0.15, 0.1, 0.15, 0);
            world.spawnParticle(Particle.END_ROD, center, 22, 0.7, 0.35, 0.7, 0.08);
        }

        // A subtle trail follows the vertical camera lift/drop.
        if (tick % 3 == 0) {
            world.spawnParticle(Particle.PORTAL, playerLoc.clone().add(0, -0.8, 0),
                    8, 0.32, 0.28, 0.32, 0.04);
        }
    }

    private void completeLanding(Player player, World targetWorld, String targetLabel, Location center, Location safeLoc) {
        safeLoc.setYaw(player.getLocation().getYaw());
        safeLoc.setPitch(0.0f);
        player.setFallDistance(0f);
        player.teleport(safeLoc);

        Sound arriveSound = parseSound(plugin.getConfig().getString("animation.landing-sound",
                plugin.getConfig().getString("sounds.teleport-sound", "ENTITY_ENDERMAN_TELEPORT")), Sound.ENTITY_ENDERMAN_TELEPORT);
        float arriveVol = (float) plugin.getConfig().getDouble("animation.landing-volume",
                plugin.getConfig().getDouble("sounds.teleport-volume", 1.0));
        float arrivePitch = (float) plugin.getConfig().getDouble("animation.landing-pitch",
                plugin.getConfig().getDouble("sounds.teleport-pitch", 1.0));
        player.playSound(safeLoc, arriveSound, arriveVol, arrivePitch);

        double tailSeconds = Math.max(0.0, plugin.getConfig().getDouble("animation.wind-stop-after-landing-seconds", 1.0));
        final UUID playerUuid = player.getUniqueId();
        BukkitTask oldTail = windTailTasks.remove(playerUuid);
        if (oldTail != null) {
            oldTail.cancel();
        }
        if (tailSeconds > 0.0) {
            long tailTicks = Math.max(1L, Math.round(tailSeconds * 20.0));
            BukkitTask tailTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                windTailTasks.remove(playerUuid);
                if (player.isOnline()) {
                    try {
                        player.stopSound(Sound.ITEM_ELYTRA_FLYING);
                    } catch (Throwable ignored) {
                    }
                }
            }, tailTicks);
            windTailTasks.put(playerUuid, tailTask);
        } else {
            try {
                player.stopSound(Sound.ITEM_ELYTRA_FLYING);
            } catch (Throwable ignored) {
            }
        }

        String rawBiomeKey = resolveBiomeName(safeLoc);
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
            int fadeIn = plugin.getConfig().getInt("biome-alert.title-fade-in-ticks", 6);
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
            String coordsText = safeLoc.getBlockX() + " " + safeLoc.getBlockY() + " " + safeLoc.getBlockZ();
            Component baseChat = messages.parseWithoutPrefix("rtp-success-chat", ph);
            Component copyBtn = Component.text(" [Copy]")
                    .color(net.kyori.adventure.text.format.NamedTextColor.AQUA)
                    .clickEvent(ClickEvent.copyToClipboard(coordsText))
                    .hoverEvent(HoverEvent.showText(Component.text("Click to copy: " + coordsText)));
            player.sendMessage(baseChat.append(copyBtn));
        }
    }

    private void cancelSwoop(UUID uuid, Player player, boolean restoreFlight) {
        BukkitTask task = swoopTasks.remove(uuid);
        if (task != null) {
            task.cancel();
        }
        Boolean prevInvisible = previousInvisible.remove(uuid);
        Boolean prevFlight = previousAllowFlight.remove(uuid);
        ArmorStand camera = cameraEntities.remove(uuid);
        if (player != null && player.isOnline() && camera != null) {
            sendCameraPacket(player, player);
        }
        if (camera != null && camera.isValid()) camera.remove();
        if (player != null && player.isOnline() && restoreFlight) {
            player.removePotionEffect(PotionEffectType.INVISIBILITY);
            player.setInvisible(prevInvisible != null && prevInvisible);
            player.setFlying(false);
            if (prevFlight != null && player.getGameMode() != GameMode.CREATIVE && player.getGameMode() != GameMode.SPECTATOR) {
                player.setAllowFlight(prevFlight);
            }
        }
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

    private String resolveBiomeName(Location loc) {
        try {
            Biome biome = loc.getBlock().getBiome();
            var registry = RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME);
            var key = registry.getKey(biome);
            if (key != null) {
                return key.getKey().toLowerCase(Locale.ROOT);
            }
        } catch (Throwable ignored) {
        }
        try {
            String raw = loc.getBlock().getBiome().toString().toLowerCase(Locale.ROOT);
            int colon = raw.indexOf(':');
            if (colon >= 0) {
                raw = raw.substring(colon + 1);
            }
            return raw.replace("}", "").trim();
        } catch (Throwable ignored) {
        }
        return "plains";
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
        UUID uuid = event.getPlayer().getUniqueId();
        if (swoopTasks.containsKey(uuid)) {
            event.setTo(event.getFrom());
            return;
        }
        if (!plugin.getConfig().getBoolean("settings.cancel-on-move", true)) {
            return;
        }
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
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (swoopTasks.containsKey(uuid)) {
            event.setCancelled(true);
            return;
        }
        if (!plugin.getConfig().getBoolean("settings.cancel-on-damage", true)) {
            return;
        }
        if (activeTasks.containsKey(uuid)) {
            cancelTask(uuid);
            Sound cancelSound = parseSound(plugin.getConfig().getString("sounds.cancel-sound", "ENTITY_VILLAGER_NO"), Sound.ENTITY_VILLAGER_NO);
            player.playSound(player.getLocation(), cancelSound, 0.9f, 1.0f);
            player.sendMessage(messages.parse("cancelled-damage", Map.of()));
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        cancelTask(uuid);
        BukkitTask tail = windTailTasks.remove(uuid);
        if (tail != null) {
            tail.cancel();
        }
        cancelSwoop(uuid, event.getPlayer(), true);
    }
}
