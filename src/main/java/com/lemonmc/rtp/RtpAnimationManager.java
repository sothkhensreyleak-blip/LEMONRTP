package com.lemonmc.rtp;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.Color;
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
        PORTAL_ACTIVE,
        LOADING_CHUNKS,
        ARRIVAL_CAMERA
    }

    private static class PortalRig {
        final Location center;
        final List<BlockDisplay> parts = new ArrayList<>();

        PortalRig(Location center) {
            this.center = center;
        }

        void remove() {
            for (BlockDisplay bd : parts) {
                if (bd != null && bd.isValid()) {
                    bd.remove();
                }
            }
            parts.clear();
        }
    }

    private static class RtpSession {
        final UUID playerId;
        Phase phase;
        final Location originLocation;
        final World targetWorld;
        PortalRig originPortal;
        PortalRig destinationPortal;
        Location destinationLocation;
        String destinationBiome = "Unknown";
        int tickCounter = 0;
        int lastCountdownSec = -1;
        final List<BukkitTask> tasks = new ArrayList<>();

        RtpSession(UUID playerId, Location originLocation, World targetWorld) {
            this.playerId = playerId;
            this.originLocation = originLocation;
            this.targetWorld = targetWorld;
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

    private void sendActionBar(Player player, String rawTemplate, long seconds, String worldName, String biomeName) {
        if (!plugin.getConfig().getBoolean("actionbar.enabled", true)) {
            return;
        }
        String formatted = rawTemplate
                .replace("%seconds%", String.valueOf(seconds))
                .replace("%world%", worldName)
                .replace("%world_upper%", worldName.toUpperCase(Locale.ROOT))
                .replace("%biome%", biomeName);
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
            case COUNTDOWN -> "SUMMONING";
            case PORTAL_ACTIVE -> "PORTAL_OPEN";
            case LOADING_CHUNKS -> "LOADING_CHUNKS";
            case ARRIVAL_CAMERA -> "ARRIVAL_CAMERA";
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
                    remaining, targetWorld.getName(), "");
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
        // Place the ground portal slightly ahead on the ground so the player can walk into it
        Vector forward = origin.getDirection().setY(0).normalize();
        if (forward.lengthSquared() < 0.001) {
            forward = new Vector(0, 0, 1);
        }
        Location portalSpot = findGroundSpot(origin.clone().add(forward.multiply(2.2)));

        RtpSession session = new RtpSession(uuid, origin, targetWorld);
        session.originPortal = createGroundPortalRig(portalSpot, false);
        sessions.put(uuid, session);
        activePlayers.add(uuid);

        int countdownSec = Math.max(1, plugin.getConfig().getInt("portal.countdown-seconds", 3));
        int totalTicks = countdownSec * 20;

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
                    String title = plugin.getConfig().getString("titles.countdown-title", "&6&lSUMMONING PORTAL");
                    String sub = plugin.getConfig().getString("titles.countdown-subtitle", "&fPORTAL EMERGING IN &e&l%seconds%&f SECONDS...")
                            .replace("%seconds%", String.valueOf(secLeft));
                    sendTitle(p, title, sub);
                    playConfiguredSound(p, portalSpot, "countdown-tick");
                }

                sendActionBar(p,
                        plugin.getConfig().getString("actionbar.countdown", "&ePortal rising in &6%seconds%s&e! Stand still!"),
                        secLeft, targetWorld.getName(), "");

                float riseProgress = Math.min(1.0f, (float) session.tickCounter / totalTicks);
                updatePortalRigScale(session.originPortal, riseProgress * 0.45f, session.tickCounter);
                spawnGroundRingParticles(portalSpot, session.tickCounter);

                session.tickCounter++;
                if (session.tickCounter >= totalTicks) {
                    cancel();
                    startPortalActivePhase(p, session);
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);

        session.tasks.add(task);
    }

    private void startPortalActivePhase(Player player, RtpSession session) {
        UUID uuid = player.getUniqueId();
        session.phase = Phase.PORTAL_ACTIVE;
        session.tickCounter = 0;

        Location portalLoc = session.originPortal.center.clone();
        int lifetimeTicks = Math.max(40, plugin.getConfig().getInt("portal.portal-lifetime-ticks", 140));
        double triggerRadius = plugin.getConfig().getDouble("portal.portal-trigger-radius", 1.55);

        String title = plugin.getConfig().getString("titles.portal-open-title", "&6&lPORTAL READY");
        String sub = plugin.getConfig().getString("titles.portal-open-subtitle", "&eWALK INTO THE GROUND PORTAL &7(SHIFT TO CANCEL)");
        sendTitle(player, title, sub);
        playConfiguredSound(player, portalLoc, "portal-emerge");
        spawnLavaBurst(portalLoc);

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
                float pulse = 1.0f + 0.06f * (float) Math.sin(session.tickCounter * 0.25);
                updatePortalRigScale(session.originPortal, pulse, session.tickCounter);
                spawnGroundRingParticles(portalLoc, session.tickCounter);

                if (session.tickCounter % 18 == 0) {
                    spawnLavaBurst(portalLoc);
                }

                sendActionBar(p,
                        plugin.getConfig().getString("actionbar.portal-ready", "&6&lPORTAL OPEN &8- &eSTEP INTO THE PORTAL &8| &7SHIFT TO CANCEL"),
                        0, session.targetWorld.getName(), "");

                // Ground-level check only (no flight or velocity manipulation)
                if (p.getWorld().equals(portalLoc.getWorld())
                        && p.getLocation().distanceSquared(portalLoc) <= (triggerRadius * triggerRadius)) {
                    cancel();
                    startDestinationPortalPhase(p, session);
                    return;
                }

                if (session.tickCounter >= lifetimeTicks) {
                    cleanupPlayer(uuid);
                    cancel();
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);

        session.tasks.add(task);
    }

    private void startDestinationPortalPhase(Player player, RtpSession session) {
        UUID uuid = player.getUniqueId();
        session.phase = Phase.LOADING_CHUNKS;
        session.tickCounter = 0;

        // Remove origin portal rig right as the player enters
        if (session.originPortal != null) {
            session.originPortal.remove();
            session.originPortal = null;
        }

        Location safeDest = findSafeRandomLocation(session.targetWorld);
        session.destinationLocation = safeDest.clone();
        session.destinationBiome = formatBiomeName(safeDest.getWorld().getBiome(
                safeDest.getBlockX(), safeDest.getBlockY(), safeDest.getBlockZ()).toString());

        safeDest.getChunk().load(true);

        // Place player cleanly on the ground at destination (never flying or high up)
        player.teleport(safeDest);
        grantArrivalProtection(player, session.targetWorld);
        playConfiguredSound(player, safeDest, "teleport-whoosh");

        // Summon destination ground portal rig and burst lava
        session.destinationPortal = createGroundPortalRig(safeDest, true);
        playConfiguredSound(player, safeDest, "portal-emerge");
        spawnLavaBurst(safeDest);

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
                        0, session.targetWorld.getName(), session.destinationBiome);

                if (session.tickCounter >= loadingTicks) {
                    cancel();
                    startArrivalFreecamPhase(p, session);
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);

        session.tasks.add(task);
    }

    private void startArrivalFreecamPhase(Player player, RtpSession session) {
        UUID uuid = player.getUniqueId();
        session.phase = Phase.ARRIVAL_CAMERA;
        session.tickCounter = 0;

        int cameraTicks = Math.max(15, plugin.getConfig().getInt("portal.arrival-camera-ticks", 36));
        double camDist = plugin.getConfig().getDouble("portal.freecam-distance", 4.5);
        double camHeight = plugin.getConfig().getDouble("portal.freecam-height", 2.2);
        Location groundDest = session.destinationLocation.clone();

        String title = plugin.getConfig().getString("titles.arrival-title", "&a&lTELEPORTED");
        String sub = plugin.getConfig().getString("titles.arrival-subtitle", "&7ARRIVED IN &e%biome% &8- &7PORTAL OPENING...")
                .replace("%biome%", session.destinationBiome);
        sendTitle(player, title, sub);
        playConfiguredSound(player, groundDest, "arrival-complete");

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
                double progress = Math.min(1.0, (double) session.tickCounter / cameraTicks);
                // Pull back to freecam orbit then smoothly return to the player at ground level
                double pullCurve = Math.sin(progress * Math.PI);
                double angle = progress * Math.PI * 0.75;

                double offsetX = -Math.sin(angle) * camDist * pullCurve;
                double offsetZ = -Math.cos(angle) * camDist * pullCurve;
                double offsetY = camHeight * pullCurve;

                Location camPos = findSafeCameraSpot(groundDest.clone().add(offsetX, offsetY, offsetZ), groundDest);
                Vector lookDir = groundDest.clone().add(0, 1.2, 0).toVector().subtract(camPos.toVector());
                Location lookLoc = camPos.clone();
                if (lookDir.lengthSquared() > 0.0001) {
                    lookLoc.setDirection(lookDir.normalize());
                }

                p.teleport(lookLoc);

                if (session.destinationPortal != null) {
                    updatePortalRigScale(session.destinationPortal, 1.0f - (float) (progress * 0.65), session.tickCounter);
                }
                spawnGroundRingParticles(groundDest, session.tickCounter);

                long secLeft = Math.max(1L, ((cameraTicks - session.tickCounter) + 19L) / 20L);
                sendActionBar(p,
                        plugin.getConfig().getString("actionbar.arrival-camera", "&a&l%seconds%s &e%biome% &8| &7SHIFT TO SKIP CAMERA"),
                        secLeft, session.targetWorld.getName(), session.destinationBiome);

                if (session.tickCounter >= cameraTicks) {
                    cancel();
                    Location returnLoc = groundDest.clone();
                    returnLoc.setYaw(groundDest.getYaw());
                    returnLoc.setPitch(0.0f);
                    p.teleport(returnLoc);
                    cleanupPlayer(uuid);
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);

        session.tasks.add(task);
    }

    private Location findSafeCameraSpot(Location desired, Location anchor) {
        World w = anchor.getWorld();
        if (w == null) return anchor;

        Location start = anchor.clone().add(0, 1.2, 0);
        Vector delta = desired.toVector().subtract(start.toVector());
        int steps = 6;
        Location lastSafe = start.clone();
        for (int i = 1; i <= steps; i++) {
            double t = (double) i / steps;
            Vector stepVec = start.toVector().add(delta.clone().multiply(t));
            Location sample = new Location(w, stepVec.getX(), stepVec.getY(), stepVec.getZ());
            Block b = sample.getBlock();
            if (b.getType().isSolid()) {
                break;
            }
            lastSafe = sample;
        }
        return lastSafe;
    }

    private PortalRig createGroundPortalRig(Location center, boolean netherTheme) {
        World world = center.getWorld();
        if (world == null) return null;

        PortalRig rig = new PortalRig(center.clone());
        Material frameMat = netherTheme ? Material.MAGMA_BLOCK : Material.CRYING_OBSIDIAN;
        Material coreMat = netherTheme ? Material.GLOWSTONE : Material.AMETHYST_BLOCK;

        int segments = 8;
        double radius = 1.25;
        for (int i = 0; i < segments; i++) {
            double angle = (2.0 * Math.PI * i) / segments;
            double x = center.getX() + Math.cos(angle) * radius;
            double z = center.getZ() + Math.sin(angle) * radius;
            Location partLoc = new Location(world, x, center.getY(), z);

            Entity spawned = world.spawnEntity(partLoc, EntityType.BLOCK_DISPLAY);
            if (spawned instanceof BlockDisplay bd) {
                bd.setBlock((i % 2 == 0 ? frameMat : coreMat).createBlockData());
                bd.setInterpolationDuration(2);
                bd.setInterpolationDelay(0);
                bd.setTransformation(new Transformation(
                        new Vector3f(-0.22f, 0.0f, -0.22f),
                        new AxisAngle4f(0, 0, 1, 0),
                        new Vector3f(0.44f, 0.1f, 0.44f),
                        new AxisAngle4f(0, 0, 1, 0)
                ));
                rig.parts.add(bd);
            }
        }
        return rig;
    }

    private void updatePortalRigScale(PortalRig rig, float scaleFactor, int tick) {
        if (rig == null || rig.parts.isEmpty()) return;
        float clampedScale = Math.max(0.15f, Math.min(1.35f, scaleFactor));
        int count = rig.parts.size();

        for (int i = 0; i < count; i++) {
            BlockDisplay bd = rig.parts.get(i);
            if (bd == null || !bd.isValid()) continue;

            double baseAngle = (2.0 * Math.PI * i) / count + (tick * 0.06);
            double r = 1.25 * clampedScale;
            double x = rig.center.getX() + Math.cos(baseAngle) * r;
            double z = rig.center.getZ() + Math.sin(baseAngle) * r;
            double y = rig.center.getY() + (0.08 * Math.sin(tick * 0.2 + i));

            bd.teleport(new Location(rig.center.getWorld(), x, y, z));
            bd.setInterpolationDuration(2);
            bd.setInterpolationDelay(0);
            bd.setTransformation(new Transformation(
                    new Vector3f(-0.22f * clampedScale, 0.0f, -0.22f * clampedScale),
                    new AxisAngle4f((float) baseAngle, 0, 1, 0),
                    new Vector3f(0.44f * clampedScale, 0.75f * clampedScale, 0.44f * clampedScale),
                    new AxisAngle4f(0, 0, 1, 0)
            ));
        }
    }

    private void spawnGroundRingParticles(Location center, int tick) {
        World world = center.getWorld();
        if (world == null) return;
        Particle.DustOptions amber = new Particle.DustOptions(Color.fromRGB(255, 140, 20), 1.25f);
        int points = 16;
        double radius = 1.35;
        for (int i = 0; i < points; i++) {
            double angle = (2.0 * Math.PI * i) / points + (tick * 0.12);
            Location loc = center.clone().add(Math.cos(angle) * radius, 0.15, Math.sin(angle) * radius);
            world.spawnParticle(Particle.DUST, loc, 1, 0.02, 0.02, 0.02, 0.0, amber);
        }
    }

    private void spawnLavaBurst(Location center) {
        World world = center.getWorld();
        if (world == null) return;
        int count = Math.max(6, plugin.getConfig().getInt("portal.lava-burst-count", 14));
        world.spawnParticle(Particle.LAVA, center.clone().add(0, 0.4, 0), count, 0.65, 0.35, 0.65, 0.08);
        world.spawnParticle(Particle.FLAME, center.clone().add(0, 0.3, 0), count / 2, 0.55, 0.25, 0.55, 0.04);
    }

    private Location findGroundSpot(Location candidate) {
        World w = candidate.getWorld();
        if (w == null) return candidate;
        int x = candidate.getBlockX();
        int z = candidate.getBlockZ();
        int y = w.getHighestBlockYAt(x, z);
        if (w.getEnvironment() == World.Environment.NETHER) {
            y = findNetherFloorY(w, x, z);
        }
        return new Location(w, candidate.getX(), y + 1.0, candidate.getZ(), candidate.getYaw(), candidate.getPitch());
    }

    private String formatBiomeName(String raw) {
        String key = raw.contains(":") ? raw.substring(raw.indexOf(':') + 1) : raw;
        String[] parts = key.toLowerCase(Locale.ROOT).split("_");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return sb.toString();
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
                    && feet.getType().isAir() && head.getType().isAir()) {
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

        if ((session.phase == Phase.COUNTDOWN || session.phase == Phase.PORTAL_ACTIVE)
                && plugin.getConfig().getBoolean("portal.cancel-on-sneak", true)) {
            Location origin = session.originLocation.clone();
            cleanupPlayer(uuid);
            player.teleport(origin);
            playConfiguredSound(player, origin, "cancel-sound");
            sendTitle(player, "", "");
            player.sendMessage(prefix + plugin.colorize(
                    plugin.getConfig().getString("messages.cancelled-sneak", "&cRTP portal cancelled because you sneaked.")));
        } else if (session.phase == Phase.ARRIVAL_CAMERA && plugin.getConfig().getBoolean("portal.skip-arrival-on-sneak", true)) {
            Location dest = session.destinationLocation.clone();
            String biome = session.destinationBiome;
            for (BukkitTask task : session.tasks) {
                task.cancel();
            }
            session.tasks.clear();
            if (session.destinationPortal != null) {
                session.destinationPortal.remove();
                session.destinationPortal = null;
            }
            player.teleport(dest);
            sendTitle(player, "", "");
            player.sendMessage(prefix + plugin.colorize(
                    plugin.getConfig().getString("messages.skipped-landing", "&aSkipped portal camera! Enjoy &e%biome%&a.")
                            .replace("%biome%", biome)));
            cleanupPlayer(uuid);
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
            if (session.originPortal != null) {
                session.originPortal.remove();
                session.originPortal = null;
            }
            if (session.destinationPortal != null) {
                session.destinationPortal.remove();
                session.destinationPortal = null;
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
