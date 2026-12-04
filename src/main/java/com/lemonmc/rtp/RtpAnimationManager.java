package com.lemonmc.rtp;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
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
import org.bukkit.util.Vector;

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
        TAKING_OFF,
        LOADING_CHUNKS,
        LANDING_CAMERA,
        SETTLING
    }

    private static class RtpSession {
        final UUID playerId;
        Phase phase;
        final Location originLocation;
        final World targetWorld;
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
            case COUNTDOWN -> "COUNTDOWN";
            case TAKING_OFF -> "TAKING_OFF";
            case LOADING_CHUNKS -> "LOADING_CHUNKS";
            case LANDING_CAMERA -> "LANDING";
            case SETTLING -> "SETTLING";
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
        RtpSession session = new RtpSession(uuid, origin, targetWorld);
        sessions.put(uuid, session);
        activePlayers.add(uuid);

        int countdownSec = Math.max(1, plugin.getConfig().getInt("cinematic.countdown-seconds", 3));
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
                    String title = plugin.getConfig().getString("titles.countdown-title", "&e&lTELEPORTING");
                    String sub = plugin.getConfig().getString("titles.countdown-subtitle", "&fTELEPORTING IN &e&l%seconds%&f SECONDS...")
                            .replace("%seconds%", String.valueOf(secLeft));
                    sendTitle(p, title, sub);
                    playConfiguredSound(p, p.getLocation(), "countdown-tick");
                }

                sendActionBar(p,
                        plugin.getConfig().getString("actionbar.countdown", "&eTeleporting in &6%seconds%s&e! Don't move!"),
                        secLeft, targetWorld.getName(), "");

                spawnCountdownRing(p.getLocation(), session.tickCounter);

                session.tickCounter++;
                if (session.tickCounter >= totalTicks) {
                    cancel();
                    startTakeoffPhase(p, session);
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);

        session.tasks.add(task);
    }

    private void startTakeoffPhase(Player player, RtpSession session) {
        UUID uuid = player.getUniqueId();
        session.phase = Phase.TAKING_OFF;
        session.tickCounter = 0;

        int takeoffTicks = Math.max(10, plugin.getConfig().getInt("cinematic.takeoff-ticks", 45));
        double takeoffHeight = plugin.getConfig().getDouble("cinematic.takeoff-height", 24.0);
        Location baseLoc = player.getLocation().clone();

        String title = plugin.getConfig().getString("titles.takeoff-title", "&d&lTELEPORTING");
        String sub = plugin.getConfig().getString("titles.takeoff-subtitle", "&7SNEAK TO CANCEL TAKEOFF");
        sendTitle(player, title, sub);
        playConfiguredSound(player, baseLoc, "takeoff-start");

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
                double progress = Math.min(1.0, (double) session.tickCounter / takeoffTicks);
                double eased = 1.0 - Math.pow(1.0 - progress, 2.0);
                double currentY = baseLoc.getY() + (takeoffHeight * eased);

                Location camLoc = new Location(
                        baseLoc.getWorld(),
                        baseLoc.getX(),
                        currentY,
                        baseLoc.getZ(),
                        baseLoc.getYaw(),
                        Math.min(85.0f, baseLoc.getPitch() + (float) (progress * 35.0))
                );
                p.teleport(camLoc);
                p.setVelocity(new Vector(0, 0, 0));

                sendActionBar(p,
                        plugin.getConfig().getString("actionbar.takeoff", "&a&lRTP &7TAKING OFF FROM THE &e%world_upper%"),
                        0, session.targetWorld.getName(), "");

                spawnTakeoffTrail(p.getLocation(), session.tickCounter);

                if (session.tickCounter >= takeoffTicks) {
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

        Location safeDest = findSafeRandomLocation(session.targetWorld);
        session.destinationLocation = safeDest.clone();
        session.destinationBiome = formatBiomeName(safeDest.getWorld().getBiome(
                safeDest.getBlockX(), safeDest.getBlockY(), safeDest.getBlockZ()).toString());

        safeDest.getChunk().load(true);

        double startHeight = plugin.getConfig().getDouble("cinematic.landing-start-height", 28.0);
        Location highEntry = safeDest.clone().add(0, startHeight, 0);
        highEntry.setPitch(65.0f);
        player.teleport(highEntry);
        player.setVelocity(new Vector(0, 0, 0));
        grantArrivalProtection(player, session.targetWorld);
        playConfiguredSound(player, safeDest, "teleport-whoosh");

        int loadingTicks = 12;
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
                    startLandingCameraPhase(p, session);
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);

        session.tasks.add(task);
    }

    private void startLandingCameraPhase(Player player, RtpSession session) {
        UUID uuid = player.getUniqueId();
        session.phase = Phase.LANDING_CAMERA;
        session.tickCounter = 0;

        int landingTicks = Math.max(15, plugin.getConfig().getInt("cinematic.landing-ticks", 45));
        double startHeight = plugin.getConfig().getDouble("cinematic.landing-start-height", 28.0);
        Location groundDest = session.destinationLocation.clone();

        String title = plugin.getConfig().getString("titles.landing-title", "&a&lTELEPORTED");
        String sub = plugin.getConfig().getString("titles.landing-subtitle", "&7YOU HAVE BEEN SUCCESSFULLY TELEPORTED &8- &e%biome%")
                .replace("%biome%", session.destinationBiome);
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
                double progress = Math.min(1.0, (double) session.tickCounter / landingTicks);
                double eased = 1.0 - Math.pow(1.0 - progress, 3.0);
                double yOffset = startHeight * (1.0 - eased);

                float pitch = 65.0f * (1.0f - (float) eased);
                Location camLoc = groundDest.clone().add(0, yOffset, 0);
                camLoc.setYaw(groundDest.getYaw());
                camLoc.setPitch(pitch);
                p.teleport(camLoc);
                p.setVelocity(new Vector(0, 0, 0));

                long secLeft = Math.max(1L, ((landingTicks - session.tickCounter) + 19L) / 20L);
                sendActionBar(p,
                        plugin.getConfig().getString("actionbar.landing-skip", "&a&l%seconds%s &e%biome% &8| &7SHIFT TO SKIP"),
                        secLeft, session.targetWorld.getName(), session.destinationBiome);

                if (session.tickCounter >= landingTicks) {
                    cancel();
                    p.teleport(groundDest);
                    startSettlingPhase(p, session);
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);

        session.tasks.add(task);
    }

    private void startSettlingPhase(Player player, RtpSession session) {
        UUID uuid = player.getUniqueId();
        session.phase = Phase.SETTLING;
        session.tickCounter = 0;
        int settleTicks = Math.max(10, plugin.getConfig().getInt("cinematic.settle-ticks", 30));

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
                if (session.tickCounter >= settleTicks) {
                    cleanupPlayer(uuid);
                    cancel();
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);

        session.tasks.add(task);
    }

    private void spawnCountdownRing(Location center, int tick) {
        World world = center.getWorld();
        if (world == null) return;
        Particle.DustOptions gold = new Particle.DustOptions(Color.fromRGB(255, 215, 0), 1.2f);
        double radius = 1.25;
        int points = 16;
        for (int i = 0; i < points; i++) {
            double angle = (2 * Math.PI * i) / points + (tick * 0.15);
            Location loc = center.clone().add(Math.cos(angle) * radius, 0.25, Math.sin(angle) * radius);
            world.spawnParticle(Particle.DUST, loc, 1, 0.02, 0.02, 0.02, 0.0, gold);
        }
    }

    private void spawnTakeoffTrail(Location loc, int tick) {
        World world = loc.getWorld();
        if (world == null) return;
        Particle.DustOptions magenta = new Particle.DustOptions(Color.fromRGB(235, 64, 150), 1.35f);
        for (int i = 0; i < 8; i++) {
            double angle = (2 * Math.PI * i) / 8 + (tick * 0.25);
            Location pLoc = loc.clone().add(Math.cos(angle) * 1.1, -0.5, Math.sin(angle) * 1.1);
            world.spawnParticle(Particle.DUST, pLoc, 1, 0.03, 0.05, 0.03, 0.0, magenta);
        }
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

        if (session.phase == Phase.TAKING_OFF && plugin.getConfig().getBoolean("cinematic.cancel-on-sneak", true)) {
            Location origin = session.originLocation.clone();
            cleanupPlayer(uuid);
            player.teleport(origin);
            playConfiguredSound(player, origin, "cancel-sound");
            sendTitle(player, "", "");
            player.sendMessage(prefix + plugin.colorize(
                    plugin.getConfig().getString("messages.cancelled-sneak", "&cRTP takeoff cancelled because you sneaked.")));
        } else if (session.phase == Phase.LANDING_CAMERA && plugin.getConfig().getBoolean("cinematic.skip-landing-on-sneak", true)) {
            Location dest = session.destinationLocation.clone();
            String biome = session.destinationBiome;
            for (BukkitTask task : session.tasks) {
                task.cancel();
            }
            session.tasks.clear();
            player.teleport(dest);
            sendTitle(player, "", "");
            player.sendMessage(prefix + plugin.colorize(
                    plugin.getConfig().getString("messages.skipped-landing", "&aSkipped landing camera! Enjoy &e%biome%&a.")
                            .replace("%biome%", biome)));
            startSettlingPhase(player, session);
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
