package com.lemonmc.rtp;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public class RtpAnimationManager implements Listener {

    public enum Phase {
        COUNTDOWN,
        CAMERA_LIFT,
        LOADING_CHUNKS,
        DISSOLVING_ARRIVAL
    }

    private static class GrassRingRig {
        final List<BlockDisplay> blocks = new ArrayList<>();

        void remove() {
            for (BlockDisplay bd : blocks) {
                if (bd != null && bd.isValid()) {
                    bd.remove();
                }
            }
            blocks.clear();
        }
    }

    private static class RtpSession {
        final UUID playerId;
        Phase phase;
        final Location originLocation;
        final World targetWorld;
        final GameMode previousGameMode;
        GrassRingRig ringRig;
        Location destinationLocation;
        String destinationBiome = "Unknown";
        int tickCounter = 0;
        int lastCountdownSec = -1;
        double currentAngle = 0.0;
        final List<BukkitTask> tasks = new ArrayList<>();

        RtpSession(UUID playerId, Location originLocation, World targetWorld, GameMode previousGameMode) {
            this.playerId = playerId;
            this.originLocation = originLocation;
            this.targetWorld = targetWorld;
            this.previousGameMode = previousGameMode;
            this.phase = Phase.COUNTDOWN;
        }
    }

    private final LemonRTPPlugin plugin;
    private final Map<UUID, RtpSession> sessions = new HashMap<>();
    private final Set<UUID> activePlayers = new HashSet<>();
    private final Map<UUID, Long> cooldownEndMillis = new HashMap<>();
    private final Map<UUID, Long> damageProtectionEndMillis = new HashMap<>();

    public RtpAnimationManager(LemonRTPPlugin plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    private String getPrefix() {
        return plugin.colorize(plugin.getConfig().getString("header.prefix", "&8[&eLemonRTP&8] &7>> "));
    }

    private void sendActionBar(Player player, String rawTemplate, long seconds, String worldName, String biomeName, String hopBlocks) {
        if (!plugin.getConfig().getBoolean("actionbar.enabled", true)) {
            return;
        }
        String formatted = rawTemplate
                .replace("%seconds%", String.valueOf(seconds))
                .replace("%world%", worldName)
                .replace("%world_upper%", worldName.toUpperCase(Locale.ROOT))
                .replace("%biome%", biomeName)
                .replace("%hop_blocks%", hopBlocks);
        player.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(plugin.colorize(formatted)));
    }

    private void sendTitle(Player player, String title, String subtitle) {
        if (!plugin.getConfig().getBoolean("titles.enabled", true)) {
            return;
        }
        int fadeIn = plugin.getConfig().getInt("titles.fade-in", 2);
        int stay = plugin.getConfig().getInt("titles.stay", 15);
        int fadeOut = plugin.getConfig().getInt("titles.fade-out", 5);
        player.sendTitle(plugin.colorize(title), plugin.colorize(subtitle), fadeIn, stay, fadeOut);
    }

    public boolean isInSession(Player player) {
        return sessions.containsKey(player.getUniqueId());
    }

    public String getPhaseName(Player player) {
        RtpSession s = sessions.get(player.getUniqueId());
        return s == null ? "IDLE" : s.phase.name();
    }

    public String getStatusLabel(Player player) {
        RtpSession s = sessions.get(player.getUniqueId());
        if (s == null) {
            return getRemainingCooldownSeconds(player) > 0 ? "COOLDOWN" : "READY";
        }
        return switch (s.phase) {
            case COUNTDOWN -> "COUNTDOWN";
            case CAMERA_LIFT -> "CAMERA_LIFT";
            case LOADING_CHUNKS -> "LOADING_CHUNKS";
            case DISSOLVING_ARRIVAL -> "DISSOLVING";
        };
    }

    public String getTargetWorldName(Player player) {
        RtpSession s = sessions.get(player.getUniqueId());
        return s == null || s.targetWorld == null ? "" : s.targetWorld.getName();
    }

    public String getTargetBiomeName(Player player) {
        RtpSession s = sessions.get(player.getUniqueId());
        return s == null ? "" : s.destinationBiome;
    }

    public long getRemainingCooldownSeconds(Player player) {
        if (player.hasPermission("lemonrtp.bypass.cooldown")) {
            return 0L;
        }
        Long endTime = cooldownEndMillis.get(player.getUniqueId());
        if (endTime == null) {
            return 0L;
        }
        long diffMillis = endTime - System.currentTimeMillis();
        if (diffMillis <= 0L) {
            cooldownEndMillis.remove(player.getUniqueId());
            return 0L;
        }
        return (diffMillis + 999L) / 1000L;
    }

    public long getRemainingProtectionSeconds(Player player) {
        Long endMillis = damageProtectionEndMillis.get(player.getUniqueId());
        if (endMillis == null) {
            return 0L;
        }
        long diffMillis = endMillis - System.currentTimeMillis();
        if (diffMillis <= 0L) {
            damageProtectionEndMillis.remove(player.getUniqueId());
            return 0L;
        }
        return (diffMillis + 999L) / 1000L;
    }

    private void grantArrivalProtection(Player player, World world) {
        if (!plugin.getConfig().getBoolean("protection.enabled", true)) {
            return;
        }
        boolean allowOverworld = plugin.getConfig().getBoolean("protection.overworld", true);
        boolean allowNether = plugin.getConfig().getBoolean("protection.nether", true);
        if (world.getEnvironment() == World.Environment.NORMAL && !allowOverworld) {
            return;
        }
        if (world.getEnvironment() == World.Environment.NETHER && !allowNether) {
            return;
        }
        int durationSec = Math.max(1, plugin.getConfig().getInt("protection.duration-seconds", 6));
        damageProtectionEndMillis.put(player.getUniqueId(), System.currentTimeMillis() + (durationSec * 1000L));
        player.setFireTicks(0);
    }

    private boolean hasActiveProtection(UUID uuid) {
        Long endMillis = damageProtectionEndMillis.get(uuid);
        if (endMillis == null) {
            return false;
        }
        if (System.currentTimeMillis() >= endMillis) {
            damageProtectionEndMillis.remove(uuid);
            return false;
        }
        return true;
    }

    private void playConfiguredSound(Player player, Location loc, String path) {
        if (!plugin.getConfig().getBoolean("sounds." + path + ".enabled", true)) return;
        String soundName = plugin.getConfig().getString("sounds." + path + ".sound", "");
        if (soundName == null || soundName.isBlank()) return;
        float volume = (float) plugin.getConfig().getDouble("sounds." + path + ".volume", 1.0);
        float pitch = (float) plugin.getConfig().getDouble("sounds." + path + ".pitch", 1.0);
        player.playSound(loc, soundName, volume, pitch);
    }

    public void requestRtp(Player player, World targetWorld) {
        UUID uuid = player.getUniqueId();
        String prefix = getPrefix();

        if (activePlayers.contains(uuid)) {
            player.sendMessage(prefix + plugin.colorize(
                    plugin.getConfig().getString("messages.already-active", "&eYou already have an active RTP sequence!")));
            return;
        }

        long remaining = getRemainingCooldownSeconds(player);
        if (remaining > 0L) {
            sendActionBar(player,
                    plugin.getConfig().getString("actionbar.cooldown", "&cCooldown: &f%seconds%s &7remaining"),
                    remaining, targetWorld.getName(), "", "");
            String cdMsg = plugin.getConfig().getString("messages.cooldown-chat", "&ePlease wait &6%seconds%s &ebefore using RTP again.")
                    .replace("%seconds%", String.valueOf(remaining));
            player.sendMessage(prefix + plugin.colorize(cdMsg));
            return;
        }

        int cooldownSec = plugin.getConfig().getInt("settings.cooldown-seconds", 30);
        if (cooldownSec > 0 && !player.hasPermission("lemonrtp.bypass.cooldown")) {
            cooldownEndMillis.put(uuid, System.currentTimeMillis() + (cooldownSec * 1000L));
        }

        startCountdownPhase(player, targetWorld);
    }

    private void startCountdownPhase(Player player, World targetWorld) {
        UUID uuid = player.getUniqueId();
        cleanupPlayer(uuid);

        Location origin = player.getLocation().clone();
        GameMode prevMode = player.getGameMode();
        RtpSession session = new RtpSession(uuid, origin, targetWorld, prevMode);
        session.ringRig = createGrassRingRig(origin);
        sessions.put(uuid, session);
        activePlayers.add(uuid);

        int countdownSec = Math.max(1, plugin.getConfig().getInt("cinematic.countdown-seconds", 3));
        int totalTicks = countdownSec * 20;
        double baseSpin = plugin.getConfig().getDouble("cinematic.grass-base-spin-speed", 0.06);
        double radius = plugin.getConfig().getDouble("cinematic.grass-orbit-radius", 1.45);
        double heightOffset = plugin.getConfig().getDouble("cinematic.grass-orbit-height", 1.05);

        BukkitTask task = new BukkitRunnable() {
            @Override
            public void run() {
                Player p = Bukkit.getPlayer(uuid);
                if (p == null || !p.isOnline()) {
                    cleanupPlayer(uuid);
                    cancel();
                    return;
                }

                int remainingTicks = Math.max(0, totalTicks - session.tickCounter);
                int secLeft = Math.max(1, (remainingTicks + 19) / 20);

                if (secLeft != session.lastCountdownSec) {
                    session.lastCountdownSec = secLeft;
                    String title = plugin.getConfig().getString("titles.countdown-title", "&e&lTELEPORTING");
                    String sub = plugin.getConfig().getString("titles.countdown-subtitle", "&fTELEPORTING IN &e&l%seconds%&f SECONDS...")
                            .replace("%seconds%", String.valueOf(secLeft));
                    sendTitle(p, title, sub);
                    playConfiguredSound(p, p.getLocation(), "countdown-tick");
                }

                sendActionBar(p,
                        plugin.getConfig().getString("actionbar.countdown", "&eTeleporting in &6%seconds%s&e! Don't move!"),
                        secLeft, targetWorld.getName(), "", "");

                session.currentAngle += baseSpin;
                updateGrassRingOrbit(session.ringRig, origin, session.currentAngle, radius, heightOffset, 0.24f, session.tickCounter);

                session.tickCounter++;
                if (session.tickCounter >= totalTicks) {
                    cancel();
                    startCameraLiftPhase(p, session);
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);

        session.tasks.add(task);
    }

    private void startCameraLiftPhase(Player player, RtpSession session) {
        UUID uuid = player.getUniqueId();
        session.phase = Phase.CAMERA_LIFT;
        session.tickCounter = 0;

        int liftTicks = Math.max(10, plugin.getConfig().getInt("cinematic.takeoff-ticks", 36));
        double liftBlocks = Math.max(1.0, plugin.getConfig().getDouble("cinematic.hop-height-blocks", 4.0));
        double backDist = plugin.getConfig().getDouble("cinematic.freelook-back-distance", 3.4);
        double camHeight = plugin.getConfig().getDouble("cinematic.freelook-height", 1.55);
        double baseSpin = plugin.getConfig().getDouble("cinematic.grass-base-spin-speed", 0.06);
        double maxSpin = plugin.getConfig().getDouble("cinematic.grass-max-spin-speed", 0.36);
        double radius = plugin.getConfig().getDouble("cinematic.grass-orbit-radius", 1.45);
        double heightOffset = plugin.getConfig().getDouble("cinematic.grass-orbit-height", 1.05);

        // Anchor the player body on the ground with spectator camera so the camera rises safely without hurting or moving the player body
        Location groundAnchor = session.originLocation.clone();
        player.teleport(groundAnchor);
        player.setVelocity(new Vector(0, 0, 0));
        player.setFallDistance(0.0f);
        if (session.previousGameMode != GameMode.SPECTATOR) {
            player.setGameMode(GameMode.SPECTATOR);
        }

        String hopLabel = formatNumber(liftBlocks);
        String title = plugin.getConfig().getString("titles.takeoff-title", "&d&lTELEPORTING");
        String sub = plugin.getConfig().getString("titles.takeoff-subtitle", "&7SNEAK TO CANCEL");
        sendTitle(player, title, sub);
        playConfiguredSound(player, groundAnchor, "takeoff-start");

        BukkitTask task = new BukkitRunnable() {
            @Override
            public void run() {
                Player p = Bukkit.getPlayer(uuid);
                if (p == null || !p.isOnline()) {
                    cleanupPlayer(uuid);
                    cancel();
                    return;
                }

                session.tickCounter++;
                double progress = Math.min(1.0, (double) session.tickCounter / liftTicks);
                // Smooth ease-in-out lift up during takeoff, then smooth return down at arrival
                double liftCurve = 0.5 - 0.5 * Math.cos(progress * Math.PI);
                double camLiftY = liftBlocks * liftCurve;

                Vector lookDir = groundAnchor.getDirection().clone();
                if (lookDir.lengthSquared() < 0.0001) {
                    lookDir = new Vector(0, 0, 1);
                }
                Vector flatForward = lookDir.clone().setY(0).normalize();
                if (flatForward.lengthSquared() < 0.0001) {
                    flatForward = new Vector(0, 0, 1);
                }

                Vector backOffset = flatForward.clone().multiply(-backDist * liftCurve);
                Location desiredCam = groundAnchor.clone().add(
                        backOffset.getX(),
                        camLiftY + (camHeight * liftCurve),
                        backOffset.getZ()
                );
                Location camPos = clampCameraClearance(desiredCam, groundAnchor);

                // Look slightly downward toward the player/grass ring as the camera rises overhead
                Vector focusPoint = groundAnchor.clone().add(0, 0.9, 0).toVector();
                Vector toFocus = focusPoint.subtract(camPos.toVector());
                if (toFocus.lengthSquared() > 0.0001) {
                    camPos.setDirection(toFocus.normalize());
                }

                p.teleport(camPos);
                p.setVelocity(new Vector(0, 0, 0));
                p.setFallDistance(0.0f);

                double spinSpeed = baseSpin + ((maxSpin - baseSpin) * Math.pow(progress, 1.5));
                session.currentAngle += spinSpeed;

                float blockScale = 0.24f + (0.14f * (float) progress);
                updateGrassRingOrbit(session.ringRig, groundAnchor, session.currentAngle, radius, heightOffset, blockScale, session.tickCounter);
                spawnOrbitDust(groundAnchor, session.tickCounter);

                sendActionBar(p,
                        plugin.getConfig().getString("actionbar.takeoff", "&a&lRTP &7CAMERA LIFT &e%hop_blocks% BLOCKS &8| &7SHIFT TO CANCEL"),
                        0, session.targetWorld.getName(), "", hopLabel);

                if (session.tickCounter >= liftTicks) {
                    cancel();
                    startDestinationWarp(p, session);
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);

        session.tasks.add(task);
    }

    private void startDestinationWarp(Player player, RtpSession session) {
        UUID uuid = player.getUniqueId();
        session.phase = Phase.LOADING_CHUNKS;
        session.tickCounter = 0;

        if (session.ringRig != null) {
            session.ringRig.remove();
            session.ringRig = null;
        }

        Location safeDest = findSafeRandomLocation(session.targetWorld);
        session.destinationLocation = safeDest.clone();
        session.destinationBiome = formatBiomeName(safeDest);

        safeDest.getChunk().load(true);

        // Restore game mode and place player cleanly on solid ground (zero fall damage)
        player.setGameMode(session.previousGameMode);
        player.teleport(safeDest);
        player.setVelocity(new Vector(0, 0, 0));
        player.setFallDistance(0.0f);
        grantArrivalProtection(player, session.targetWorld);
        playConfiguredSound(player, safeDest, "teleport-whoosh");

        int loadingTicks = 10;
        BukkitTask task = new BukkitRunnable() {
            @Override
            public void run() {
                Player p = Bukkit.getPlayer(uuid);
                if (p == null || !p.isOnline()) {
                    cleanupPlayer(uuid);
                    cancel();
                    return;
                }

                session.tickCounter++;
                sendActionBar(p,
                        plugin.getConfig().getString("actionbar.loading-chunks", "&e&lLOADING CHUNKS... PLEASE WAIT"),
                        0, session.targetWorld.getName(), session.destinationBiome, "");

                if (session.tickCounter >= loadingTicks) {
                    cancel();
                    startDissolvingArrivalPhase(p, session);
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);

        session.tasks.add(task);
    }

    private void startDissolvingArrivalPhase(Player player, RtpSession session) {
        UUID uuid = player.getUniqueId();
        session.phase = Phase.DISSOLVING_ARRIVAL;
        session.tickCounter = 0;

        int dissolveTicks = Math.max(12, plugin.getConfig().getInt("cinematic.dissolve-ticks", 24));
        double radius = plugin.getConfig().getDouble("cinematic.grass-orbit-radius", 1.45);
        double heightOffset = plugin.getConfig().getDouble("cinematic.grass-orbit-height", 1.05);
        Location groundDest = session.destinationLocation.clone();

        player.setGameMode(session.previousGameMode);
        Location groundedPose = groundDest.clone();
        groundedPose.setYaw(groundDest.getYaw());
        groundedPose.setPitch(0.0f);
        player.teleport(groundedPose);
        player.setVelocity(new Vector(0, 0, 0));
        player.setFallDistance(0.0f);

        // Send clean coordinate alert in chat (not actionbar/title clutter)
        String alertTemplate = plugin.getConfig().getString(
                "messages.teleport-alert-chat",
                "&8[&eLemonRTP&8] &aTeleported to &eX: &f%x%&a, &eY: &f%y%&a, &eZ: &f%z% &7(&f%world%&7)"
        );
        String alertMsg = alertTemplate
                .replace("%x%", String.valueOf(groundDest.getBlockX()))
                .replace("%y%", String.valueOf(groundDest.getBlockY()))
                .replace("%z%", String.valueOf(groundDest.getBlockZ()))
                .replace("%world%", session.targetWorld.getName())
                .replace("%biome%", session.destinationBiome);
        player.sendMessage(plugin.colorize(alertMsg));

        session.ringRig = createGrassRingRig(groundDest);

        String title = plugin.getConfig().getString("titles.landing-title", "&a&lTELEPORTED");
        String sub = plugin.getConfig().getString("titles.landing-subtitle", "&aYOU HAVE RANDOM TELEPORTED");
        sendTitle(player, title, sub);
        playConfiguredSound(player, groundDest, "landing-complete");

        BukkitTask task = new BukkitRunnable() {
            @Override
            public void run() {
                Player p = Bukkit.getPlayer(uuid);
                if (p == null || !p.isOnline()) {
                    cleanupPlayer(uuid);
                    cancel();
                    return;
                }

                session.tickCounter++;
                double progress = Math.min(1.0, (double) session.tickCounter / dissolveTicks);
                float dissolveScale = Math.max(0.01f, 0.34f * (1.0f - (float) progress));

                // Smoothly settle camera/player onto solid groundDest as arrival effect dissolves
                Location settleLoc = groundDest.clone();
                settleLoc.setYaw(groundDest.getYaw());
                settleLoc.setPitch((float) (-18.0 * (1.0 - progress)));
                p.teleport(settleLoc);
                p.setVelocity(new Vector(0, 0, 0));
                p.setFallDistance(0.0f);

                session.currentAngle += 0.14;
                updateGrassRingOrbit(session.ringRig, groundDest, session.currentAngle, radius, heightOffset, dissolveScale, session.tickCounter);
                spawnDissolveParticles(groundDest, session.tickCounter, progress);

                long secLeft = Math.max(1L, ((dissolveTicks - session.tickCounter) + 19L) / 20L);
                sendActionBar(p,
                        plugin.getConfig().getString("actionbar.landing-skip", "&a&l%seconds%s &8| &7SHIFT TO SKIP"),
                        secLeft, session.targetWorld.getName(), session.destinationBiome, "");

                if (session.tickCounter >= dissolveTicks) {
                    cancel();
                    cleanupPlayer(uuid);
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);

        session.tasks.add(task);
    }

    private GrassRingRig createGrassRingRig(Location center) {
        World world = center.getWorld();
        if (world == null) return null;

        GrassRingRig rig = new GrassRingRig();
        int count = Math.max(4, Math.min(16, plugin.getConfig().getInt("cinematic.grass-block-count", 8)));
        double radius = plugin.getConfig().getDouble("cinematic.grass-orbit-radius", 1.45);
        double yOffset = plugin.getConfig().getDouble("cinematic.grass-orbit-height", 1.05);

        for (int i = 0; i < count; i++) {
            double angle = (2.0 * Math.PI * i) / count;
            double x = center.getX() + Math.cos(angle) * radius;
            double z = center.getZ() + Math.sin(angle) * radius;
            Location loc = new Location(world, x, center.getY() + yOffset, z);

            Entity spawned = world.spawnEntity(loc, EntityType.BLOCK_DISPLAY);
            if (spawned instanceof BlockDisplay bd) {
                bd.setBlock(Material.GRASS_BLOCK.createBlockData());
                bd.setInterpolationDuration(2);
                bd.setInterpolationDelay(0);
                bd.setTransformation(new Transformation(
                        new Vector3f(-0.12f, -0.12f, -0.12f),
                        new AxisAngle4f(0, 0, 1, 0),
                        new Vector3f(0.24f, 0.24f, 0.24f),
                        new AxisAngle4f(0, 0, 1, 0)
                ));
                rig.blocks.add(bd);
            }
        }
        return rig;
    }

    private void updateGrassRingOrbit(GrassRingRig rig, Location center, double baseAngle, double radius,
                                        double yOffset, float scale, int tick) {
        if (rig == null || rig.blocks.isEmpty()) return;
        World world = center.getWorld();
        if (world == null) return;

        int count = rig.blocks.size();
        for (int i = 0; i < count; i++) {
            BlockDisplay bd = rig.blocks.get(i);
            if (bd == null || !bd.isValid()) continue;

            double slotPhase = (2.0 * Math.PI * i) / count;
            double theta = baseAngle + slotPhase;
            double waveY = yOffset + (0.35 * Math.sin(theta * 2.0 + tick * 0.12));
            double rDynamic = radius + (0.18 * Math.cos(theta + tick * 0.08));

            double x = center.getX() + Math.cos(theta) * rDynamic;
            double z = center.getZ() + Math.sin(theta) * rDynamic;
            double y = center.getY() + waveY;

            bd.teleport(new Location(world, x, y, z));
            bd.setInterpolationDuration(2);
            bd.setInterpolationDelay(0);

            float half = scale * 0.5f;
            bd.setTransformation(new Transformation(
                    new Vector3f(-half, -half, -half),
                    new AxisAngle4f((float) (theta * 1.4), 0.45f, 1.0f, 0.35f),
                    new Vector3f(scale, scale, scale),
                    new AxisAngle4f(0, 0, 1, 0)
            ));
        }
    }

    private void spawnOrbitDust(Location center, int tick) {
        World world = center.getWorld();
        if (world == null) return;
        Particle.DustOptions leafGreen = new Particle.DustOptions(Color.fromRGB(115, 205, 70), 1.1f);
        double angle = tick * 0.25;
        Location pLoc = center.clone().add(Math.cos(angle) * 1.35, 1.0, Math.sin(angle) * 1.35);
        world.spawnParticle(Particle.DUST, pLoc, 2, 0.08, 0.08, 0.08, 0.0, leafGreen);
    }

    private void spawnDissolveParticles(Location center, int tick, double progress) {
        World world = center.getWorld();
        if (world == null) return;
        int count = Math.max(2, (int) (10 * (1.0 - progress)));
        world.spawnParticle(Particle.BLOCK, center.clone().add(0, 1.0, 0), count, 0.75, 0.55, 0.75, 0.02,
                Material.GRASS_BLOCK.createBlockData());
        if (tick % 3 == 0) {
            Particle.DustOptions fade = new Particle.DustOptions(Color.fromRGB(140, 220, 95), 0.9f);
            world.spawnParticle(Particle.DUST, center.clone().add(0, 1.0, 0), 4, 0.7, 0.5, 0.7, 0.0, fade);
        }
    }

    private Location clampCameraClearance(Location desiredCam, Location anchor) {
        World w = anchor.getWorld();
        if (w == null) return desiredCam;
        Location eye = anchor.clone().add(0, 1.1, 0);
        Vector delta = desiredCam.toVector().subtract(eye.toVector());
        int steps = 6;
        Location safe = eye.clone();
        for (int i = 1; i <= steps; i++) {
            double t = (double) i / steps;
            Vector v = eye.toVector().add(delta.clone().multiply(t));
            Location probe = new Location(w, v.getX(), v.getY(), v.getZ());
            if (probe.getBlock().getType().isSolid()) {
                break;
            }
            safe = probe;
        }
        return safe;
    }

    private String formatNumber(double value) {
        if (Math.abs(value - Math.rint(value)) < 0.001) {
            return String.valueOf((long) Math.rint(value));
        }
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private String formatBiomeName(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return "Unknown";
        }
        String raw = "";
        try {
            var biomeHolder = loc.getWorld().getBiome(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
            if (biomeHolder != null && biomeHolder.getKey() != null) {
                raw = biomeHolder.getKey().getKey();
            } else if (biomeHolder != null) {
                raw = biomeHolder.toString();
            }
        } catch (Throwable ignored) {
            raw = "";
        }
        if (raw == null || raw.isBlank()) {
            return "Unknown";
        }
        String cleaned = raw.replace("minecraft:", "").replace("CraftBiome{", "").replace("}", "");
        if (cleaned.contains("key=")) {
            int idx = cleaned.indexOf("key=") + 4;
            int end = cleaned.indexOf(',', idx);
            cleaned = (end > idx ? cleaned.substring(idx, end) : cleaned.substring(idx)).replace("minecraft:", "");
        }
        String[] parts = cleaned.toLowerCase(Locale.ROOT).split("[_\s:-]+");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty() || part.equals("craftbiome")) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return sb.isEmpty() ? "Unknown" : sb.toString();
    }

    private Location findSafeRandomLocation(World world) {
        int radius = plugin.getConfig().getInt("settings.radius", 3500);
        ThreadLocalRandom random = ThreadLocalRandom.current();

        for (int attempt = 0; attempt < 25; attempt++) {
            int x = random.nextInt(-radius, radius + 1);
            int z = random.nextInt(-radius, radius + 1);

            int y = world.getHighestBlockYAt(x, z);
            if (world.getEnvironment() == World.Environment.NETHER) {
                y = findNetherFloorY(world, x, z);
            }

            if (y <= world.getMinHeight() + 2) continue;

            Block floor = world.getBlockAt(x, y, z);
            Block feet = world.getBlockAt(x, y + 1, z);
            Block head = world.getBlockAt(x, y + 2, z);

            if (!floor.isLiquid() && floor.getType().isSolid()
                    && !feet.isLiquid() && feet.getType().isAir()
                    && !head.isLiquid() && head.getType().isAir()) {
                return new Location(world, x + 0.5, y + 1.0, z + 0.5);
            }
        }

        int fallbackY = world.getHighestBlockYAt(0, 0);
        return new Location(world, 0.5, fallbackY + 1.0, 0.5);
    }

    private int findNetherFloorY(World world, int x, int z) {
        for (int y = 100; y > world.getMinHeight() + 5; y--) {
            Block b = world.getBlockAt(x, y, z);
            Block above1 = world.getBlockAt(x, y + 1, z);
            Block above2 = world.getBlockAt(x, y + 2, z);
            if (b.getType().isSolid() && !b.isLiquid()
                    && above1.getType().isAir() && above2.getType().isAir()) {
                return y;
            }
        }
        return 64;
    }

    @EventHandler
    public void onPlayerMove(PlayerMoveEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        RtpSession session = sessions.get(uuid);
        if (session == null) return;

        if (session.phase == Phase.COUNTDOWN) {
            if (event.getFrom().getX() != event.getTo().getX() || event.getFrom().getZ() != event.getTo().getZ()) {
                Location lock = event.getFrom().clone();
                lock.setYaw(event.getTo().getYaw());
                lock.setPitch(event.getTo().getPitch());
                event.setTo(lock);
            }
        }
    }

    @EventHandler
    public void onPlayerToggleSneak(PlayerToggleSneakEvent event) {
        if (!event.isSneaking()) return;
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        RtpSession session = sessions.get(uuid);
        if (session == null) return;

        String prefix = getPrefix();

        if ((session.phase == Phase.COUNTDOWN || session.phase == Phase.CAMERA_LIFT)
                && plugin.getConfig().getBoolean("cinematic.cancel-on-sneak", true)) {
            Location origin = session.originLocation.clone();
            GameMode prev = session.previousGameMode;
            cleanupPlayer(uuid);
            player.setGameMode(prev);
            player.teleport(origin);
            playConfiguredSound(player, origin, "cancel-sound");
            sendTitle(player, "", "");
            player.sendMessage(prefix + plugin.colorize(
                    plugin.getConfig().getString("messages.cancelled-sneak", "&cRTP cancelled because you sneaked.")));
        } else if (session.phase == Phase.DISSOLVING_ARRIVAL && plugin.getConfig().getBoolean("cinematic.skip-landing-on-sneak", true)) {
            Location dest = session.destinationLocation.clone();
            GameMode prev = session.previousGameMode;
            cleanupPlayer(uuid);
            player.setGameMode(prev);
            player.teleport(dest);
            sendTitle(player, "", "");
            player.sendMessage(prefix + plugin.colorize(
                    plugin.getConfig().getString("messages.skipped-landing", "&aSkipped arrival effect.")));
        }
    }

    @EventHandler
    public void onEntityDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        if (hasActiveProtection(player.getUniqueId())) {
            event.setCancelled(true);
            player.setFireTicks(0);
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        RtpSession session = sessions.get(uuid);
        if (session != null) {
            event.getPlayer().setGameMode(session.previousGameMode);
        }
        damageProtectionEndMillis.remove(uuid);
        cleanupPlayer(uuid);
    }

    public void cleanupPlayer(UUID uuid) {
        RtpSession session = sessions.remove(uuid);
        activePlayers.remove(uuid);
        if (session != null) {
            for (BukkitTask task : session.tasks) {
                task.cancel();
            }
            session.tasks.clear();
            if (session.ringRig != null) {
                session.ringRig.remove();
                session.ringRig = null;
            }
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline() && p.getGameMode() == GameMode.SPECTATOR && session.previousGameMode != GameMode.SPECTATOR) {
                p.setGameMode(session.previousGameMode);
            }
        }
    }

    public void cleanupAll() {
        for (UUID uuid : new ArrayList<>(sessions.keySet())) {
            cleanupPlayer(uuid);
        }
        damageProtectionEndMillis.clear();
        HandlerList.unregisterAll(this);
    }
}
