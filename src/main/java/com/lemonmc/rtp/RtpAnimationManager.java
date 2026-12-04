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
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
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
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public class RtpAnimationManager implements Listener {

    private enum Phase {
        SPAWNING_SOURCE_PORTAL,
        WAITING_TO_ENTER,
        ARRIVAL_CAMERA_PAN,
        EXIT_SETTLING
    }

    private static class RtpSession {
        final UUID playerId;
        Phase phase;
        Location sourcePortalCenter;
        Location destPortalCenter;
        World targetWorld;
        int tickCounter = 0;
        final List<Location> edgeLavaBlocks = new ArrayList<>();
        final List<Entity> displayEntities = new ArrayList<>();
        final List<BukkitTask> tasks = new ArrayList<>();
        boolean leftPortalArea = false;

        RtpSession(UUID playerId, Location sourcePortalCenter, World targetWorld) {
            this.playerId = playerId;
            this.sourcePortalCenter = sourcePortalCenter;
            this.targetWorld = targetWorld;
            this.phase = Phase.SPAWNING_SOURCE_PORTAL;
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

    private String getBanner() {
        return plugin.colorize(plugin.getConfig().getString("header.banner",
                "&8&m------------------&r &8[ &f&lLemon RTP &8] &8&m------------------"));
    }

    private String getPrefix() {
        return plugin.colorize(plugin.getConfig().getString("header.prefix", "&8[&fLemon RTP&8] &7» "));
    }

    private void sendActionBar(Player player, String rawTemplate, int percent, long seconds, String worldName) {
        if (!plugin.getConfig().getBoolean("actionbar.enabled", true)) {
            return;
        }
        String formatted = rawTemplate
                .replace("%percent%", String.valueOf(percent))
                .replace("%seconds%", String.valueOf(seconds))
                .replace("%world%", worldName);
        player.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(plugin.colorize(formatted)));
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
        long endMillis = System.currentTimeMillis() + (durationSec * 1000L);
        damageProtectionEndMillis.put(player.getUniqueId(), endMillis);

        player.setFireTicks(0);
        player.sendMessage(getPrefix() + plugin.colorize("&fការពារ Damage ពេលមកដល់: &f&l" + durationSec + "s"));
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

    private void renderShieldAura3D(Player player, int tick) {
        if (!plugin.getConfig().getBoolean("protection.shield-3d-aura", true)) {
            return;
        }
        World world = player.getWorld();
        Location center = player.getLocation().add(0, 1.0, 0);
        Particle.DustOptions whiteShield = new Particle.DustOptions(Color.fromRGB(245, 245, 255), 1.15f);
        Particle.DustOptions purpleGlow = new Particle.DustOptions(Color.fromRGB(168, 25, 255), 1.15f);

        double radius = 1.05;
        double angle = tick * 0.25;
        for (int i = 0; i < 2; i++) {
            double a = angle + (i * Math.PI);
            double x = Math.cos(a) * radius;
            double z = Math.sin(a) * radius;
            double y = Math.sin(angle * 0.7 + i) * 0.45;
            world.spawnParticle(Particle.DUST, center.clone().add(x, y, z), 1, 0.02, 0.02, 0.02, 0.0,
                    (i == 0) ? whiteShield : purpleGlow);
        }
    }

    private void playConfiguredSound(Player player, Location loc, String path) {
        boolean enabled = plugin.getConfig().getBoolean("sounds." + path + ".enabled", true);
        if (!enabled) return;

        String soundName = plugin.getConfig().getString("sounds." + path + ".sound", "");
        if (soundName == null || soundName.isBlank()) return;

        float volume = (float) plugin.getConfig().getDouble("sounds." + path + ".volume", 1.0);
        float pitch = (float) plugin.getConfig().getDouble("sounds." + path + ".pitch", 1.0);

        player.playSound(loc, soundName, volume, pitch);
    }

    private void spawnPortal3DModels(RtpSession session, Location center) {
        clearDisplayEntities(session);
        if (!plugin.getConfig().getBoolean("model-3d.enabled", true)) {
            return;
        }
        World world = center.getWorld();
        if (world == null) return;

        Material blockMat = Material.matchMaterial(plugin.getConfig().getString("model-3d.portal-block", "CRYING_OBSIDIAN"));
        if (blockMat == null || !blockMat.isBlock()) {
            blockMat = Material.CRYING_OBSIDIAN;
        }
        final Material finalBlockMat = blockMat;

        for (int i = 0; i < 4; i++) {
            BlockDisplay bd = world.spawn(center.clone().add(0, -0.5, 0), BlockDisplay.class, display -> {
                display.setBlock(finalBlockMat.createBlockData());
                display.setBillboard(Display.Billboard.FIXED);
                display.setInterpolationDuration(2);
                display.setInterpolationDelay(-1);
                display.setTransformation(new Transformation(
                        new Vector3f(-0.2f, 0f, -0.2f),
                        new AxisAngle4f(0f, 0f, 1f, 0f),
                        new Vector3f(0.4f, 0.4f, 0.4f),
                        new AxisAngle4f(0f, 0f, 1f, 0f)
                ));
            });
            session.displayEntities.add(bd);
        }

        Material itemMat = Material.matchMaterial(plugin.getConfig().getString("model-3d.center-item", "AMETHYST_SHARD"));
        if (itemMat == null || itemMat == Material.AIR) {
            itemMat = Material.AMETHYST_SHARD;
        }
        int cmd = plugin.getConfig().getInt("model-3d.center-item-custom-model-data", 0);
        ItemStack stack = new ItemStack(itemMat);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null && cmd > 0) {
            meta.setCustomModelData(cmd);
            stack.setItemMeta(meta);
        }

        ItemDisplay id = world.spawn(center.clone().add(0, 1.35, 0), ItemDisplay.class, display -> {
            display.setItemStack(stack);
            display.setBillboard(Display.Billboard.FIXED);
            display.setInterpolationDuration(2);
            display.setInterpolationDelay(-1);
            display.setTransformation(new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    new AxisAngle4f(0f, 0f, 1f, 0f),
                    new Vector3f(0.85f, 0.85f, 0.85f),
                    new AxisAngle4f(0f, 0f, 1f, 0f)
            ));
        });
        session.displayEntities.add(id);
    }

    private void updatePortal3DModels(RtpSession session, Location center, double progress, int tick) {
        if (session.displayEntities.isEmpty()) return;
        float speed = (float) plugin.getConfig().getDouble("model-3d.spin-speed", 0.14);
        boolean pulse = plugin.getConfig().getBoolean("model-3d.pulse-scale", true);
        double radius = plugin.getConfig().getDouble("effect-3d.radius", 1.45) * 1.15;

        float baseScale = (float) (0.25 + 0.35 * progress);
        if (pulse) {
            baseScale *= (float) (1.0 + 0.15 * Math.sin(tick * 0.25));
        }

        int idx = 0;
        for (Entity entity : session.displayEntities) {
            if (!entity.isValid()) continue;

            if (entity instanceof BlockDisplay bd) {
                double angle = (tick * speed) + (idx * Math.PI / 2.0);
                double x = Math.cos(angle) * radius;
                double z = Math.sin(angle) * radius;
                double y = 0.2 + (1.6 * progress) + Math.sin(tick * 0.18 + idx) * 0.25;

                Location loc = center.clone().add(x, y, z);
                bd.teleport(loc);
                bd.setInterpolationDelay(-1);
                bd.setTransformation(new Transformation(
                        new Vector3f(-baseScale * 0.5f, 0f, -baseScale * 0.5f),
                        new AxisAngle4f(tick * speed * 1.6f, 0.5f, 1.0f, 0.3f),
                        new Vector3f(baseScale, baseScale, baseScale),
                        new AxisAngle4f(0f, 0f, 1f, 0f)
                ));
                idx++;
            } else if (entity instanceof ItemDisplay id) {
                double hoverY = 1.35 + Math.sin(tick * 0.16) * 0.22;
                Location loc = center.clone().add(0, hoverY, 0);
                id.teleport(loc);
                id.setInterpolationDelay(-1);
                float itemScale = (float) (0.75 + 0.35 * progress);
                id.setTransformation(new Transformation(
                        new Vector3f(0f, 0f, 0f),
                        new AxisAngle4f(tick * speed * 2.0f, 0f, 1f, 0f),
                        new Vector3f(itemScale, itemScale, itemScale),
                        new AxisAngle4f(0f, 0f, 1f, 0f)
                ));
            }
        }
    }

    private void updateOverhead3DModels(RtpSession session, Location center, double progress, int tick) {
        if (!plugin.getConfig().getBoolean("model-3d.overhead-model", true)) return;
        if (session.displayEntities.isEmpty()) return;

        float speed = (float) plugin.getConfig().getDouble("model-3d.spin-speed", 0.14);
        double startY = 7.5;
        double currentY = startY * (1.0 - progress);
        double radius = plugin.getConfig().getDouble("effect-3d.radius", 1.45) * 1.15;

        int idx = 0;
        for (Entity entity : session.displayEntities) {
            if (!entity.isValid()) continue;

            if (entity instanceof BlockDisplay bd) {
                double angle = (tick * speed * 1.2) + (idx * Math.PI / 2.0);
                double x = Math.cos(angle) * radius;
                double z = Math.sin(angle) * radius;
                Location loc = center.clone().add(x, currentY, z);
                bd.teleport(loc);
                bd.setInterpolationDelay(-1);
                float s = 0.45f;
                bd.setTransformation(new Transformation(
                        new Vector3f(-s * 0.5f, 0f, -s * 0.5f),
                        new AxisAngle4f(tick * speed * 2.0f, 1f, 0.6f, 0f),
                        new Vector3f(s, s, s),
                        new AxisAngle4f(0f, 0f, 1f, 0f)
                ));
                idx++;
            } else if (entity instanceof ItemDisplay id) {
                Location loc = center.clone().add(0, currentY + 0.4, 0);
                id.teleport(loc);
                id.setInterpolationDelay(-1);
                id.setTransformation(new Transformation(
                        new Vector3f(0f, 0f, 0f),
                        new AxisAngle4f(tick * speed * 2.4f, 0f, 1f, 0f),
                        new Vector3f(1.0f, 1.0f, 1.0f),
                        new AxisAngle4f(0f, 0f, 1f, 0f)
                ));
            }
        }
    }

    private void clearDisplayEntities(RtpSession session) {
        for (Entity entity : session.displayEntities) {
            if (entity != null && entity.isValid()) {
                entity.remove();
            }
        }
        session.displayEntities.clear();
    }

    public void requestRtp(Player player, World targetWorld) {
        UUID uuid = player.getUniqueId();
        String prefix = getPrefix();

        if (activePlayers.contains(uuid)) {
            player.sendMessage(prefix + plugin.colorize("&fអ្នកកំពុងស្ថិតក្នុង RTP animation រួចហើយ!"));
            return;
        }

        long remaining = getRemainingCooldownSeconds(player);
        if (remaining > 0L) {
            String cdBar = plugin.getConfig().getString("actionbar.cooldown-active",
                    "&8[&fLemon RTP&8] &7Cooldown: &f&l%seconds%s &8| &7សូមរង់ចាំម្តងទៀត");
            sendActionBar(player, cdBar, 0, remaining, targetWorld.getName());
            player.sendMessage(prefix + plugin.colorize("&fសូមរង់ចាំ &8&l" + remaining + "s &fទៀតមុនពេលប្រើ RTP ម្តងទៀត!"));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.9f, 1.0f);
            return;
        }

        int cooldownSec = plugin.getConfig().getInt("settings.cooldown-seconds", 30);
        if (cooldownSec > 0 && !player.hasPermission("lemonrtp.bypass.cooldown")) {
            cooldownEndMillis.put(uuid, System.currentTimeMillis() + (cooldownSec * 1000L));
        }

        startRtpSequence(player, targetWorld);
    }

    public void startRtpSequence(Player player, World targetWorld) {
        UUID uuid = player.getUniqueId();
        cleanupPlayer(uuid);

        Location baseLoc = player.getLocation().clone();
        Location portalCenter = findGroundLocation(baseLoc);
        RtpSession session = new RtpSession(uuid, portalCenter, targetWorld);
        sessions.put(uuid, session);
        activePlayers.add(uuid);

        int spawnTicks = plugin.getConfig().getInt("settings.portal-spawn-ticks", 50);
        int enterWaitTicks = plugin.getConfig().getInt("settings.enter-wait-ticks", 160);
        boolean spawnLavaEdges = plugin.getConfig().getBoolean("settings.spawn-lava-edges", true);

        player.sendMessage(getBanner());
        player.sendMessage(getPrefix() + plugin.colorize("&fPortal កំពុងផុសចេញពីដី... កុំទាន់ដើរចូល!"));

        playConfiguredSound(player, portalCenter, "portal-spawn");
        spawnPortal3DModels(session, portalCenter);

        if (spawnLavaEdges) {
            createCrackedLavaRing(portalCenter, session.edgeLavaBlocks);
        }

        BukkitTask mainTask = new BukkitRunnable() {
            @Override
            public void run() {
                Player currentPlayer = Bukkit.getPlayer(uuid);
                if (currentPlayer == null || !currentPlayer.isOnline()) {
                    cleanupPlayer(uuid);
                    cancel();
                    return;
                }

                session.tickCounter++;

                if (session.phase == Phase.SPAWNING_SOURCE_PORTAL) {
                    double progress = Math.min(1.0, (double) session.tickCounter / spawnTicks);
                    int percent = (int) Math.round(progress * 100.0);
                    renderPurpleRedPortal3D(portalCenter, progress, true, session.tickCounter);
                    updatePortal3DModels(session, portalCenter, progress, session.tickCounter);

                    String spawnBar = plugin.getConfig().getString("actionbar.spawning-portal",
                            "&8[&fLemon RTP&8] &fPortal ផុសពីដី &f&l%percent%% &8| &7កុំទាន់ដើរចូល");
                    sendActionBar(currentPlayer, spawnBar, percent, 0L, targetWorld.getName());

                    if (session.tickCounter >= spawnTicks) {
                        session.phase = Phase.WAITING_TO_ENTER;
                        session.tickCounter = 0;
                        currentPlayer.sendMessage(getPrefix() + plugin.colorize("&f&lPortal ផុសពេញលេញហើយ! &7ដើរចូល Portal ដើម្បី Teleport!"));
                        playConfiguredSound(currentPlayer, portalCenter, "portal-ready");
                    }
                    return;
                }

                if (session.phase == Phase.WAITING_TO_ENTER) {
                    renderPurpleRedPortal3D(portalCenter, 1.0, false, session.tickCounter);
                    updatePortal3DModels(session, portalCenter, 1.0, session.tickCounter);

                    long leftSec = Math.max(0L, (enterWaitTicks - session.tickCounter + 19L) / 20L);
                    String waitBar = plugin.getConfig().getString("actionbar.waiting-enter",
                            "&8[&fLemon RTP&8] &f&lPortal ផុសពេញលេញ &8| &7ដើរចូលដើម្បីទៅ &f%world% &8(&7%seconds%s&8)");
                    sendActionBar(currentPlayer, waitBar, 100, leftSec, targetWorld.getName());

                    if (currentPlayer.getLocation().distanceSquared(portalCenter) <= 2.5) {
                        cancel();
                        restoreLavaRing(session.edgeLavaBlocks);
                        teleportToDestination(currentPlayer, session);
                        return;
                    }

                    if (session.tickCounter >= enterWaitTicks) {
                        currentPlayer.sendMessage(getPrefix() + plugin.colorize("&8ផុតពេលរង់ចាំចូល Portal ហើយ។"));
                        cleanupPlayer(uuid);
                        cancel();
                    }
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);

        session.tasks.add(mainTask);
    }

    private void teleportToDestination(Player player, RtpSession session) {
        UUID uuid = player.getUniqueId();
        Location safeDest = findSafeRandomLocation(session.targetWorld);
        session.destPortalCenter = safeDest.clone();
        session.phase = Phase.ARRIVAL_CAMERA_PAN;
        session.tickCounter = 0;
        session.leftPortalArea = false;

        player.teleport(safeDest);
        spawnPortal3DModels(session, safeDest);
        grantArrivalProtection(player, session.targetWorld);
        playConfiguredSound(player, safeDest, "arrival-teleport");
        playConfiguredSound(player, safeDest, "camera-pan");
        player.sendMessage(getBanner());
        player.sendMessage(getPrefix() + plugin.colorize("&fបានមកដល់ &f&l" + session.targetWorld.getName()
                + " &7— កំពុងបង្វែរកាមេរ៉ាមើល Portal ផុសពីលើ!"));

        int cameraTicks = plugin.getConfig().getInt("settings.arrival-camera-ticks", 40);
        int settleTicks = plugin.getConfig().getInt("settings.exit-settle-ticks", 50);

        BukkitTask arrivalTask = new BukkitRunnable() {
            @Override
            public void run() {
                Player p = Bukkit.getPlayer(uuid);
                if (p == null || !p.isOnline()) {
                    cleanupPlayer(uuid);
                    cancel();
                    return;
                }

                if (hasActiveProtection(uuid)) {
                    p.setFireTicks(0);
                    renderShieldAura3D(p, session.tickCounter);
                }

                session.tickCounter++;

                if (session.phase == Phase.ARRIVAL_CAMERA_PAN) {
                    double progress = Math.min(1.0, (double) session.tickCounter / cameraTicks);
                    int percent = (int) Math.round(progress * 100.0);
                    renderOverheadDescendingPortal3D(safeDest, progress, session.tickCounter);
                    updateOverhead3DModels(session, safeDest, progress, session.tickCounter);
                    panCameraTowardPortal(p, safeDest.clone().add(0, 4.0, 0), progress);

                    String camBar = plugin.getConfig().getString("actionbar.arrival-camera",
                            "&8[&fLemon RTP&8] &fបង្វែរកាមេរ៉ាមើល Portal លើ &f&l%percent%% &8| &7%world%");
                    sendActionBar(p, camBar, percent, 0L, session.targetWorld.getName());

                    if (session.tickCounter % 10 == 0) {
                        playConfiguredSound(p, safeDest, "camera-pan");
                    }

                    if (session.tickCounter >= cameraTicks) {
                        session.phase = Phase.EXIT_SETTLING;
                        session.tickCounter = 0;
                        p.sendMessage(getPrefix() + plugin.colorize("&fPortal ផុសរួចរាល់! &7ដើរចេញមួយស្ទុះ ដើម្បីលេងធម្មតាវិញ។"));
                    }
                    return;
                }

                if (session.phase == Phase.EXIT_SETTLING) {
                    renderPurpleRedPortal3D(safeDest, 1.0, false, session.tickCounter);
                    updatePortal3DModels(session, safeDest, 1.0, session.tickCounter);

                    double distSq = p.getLocation().distanceSquared(safeDest);
                    if (distSq > 9.0) {
                        session.leftPortalArea = true;
                    }

                    long remSec = Math.max(0L, (settleTicks - session.tickCounter + 19L) / 20L);
                    String settleBar = plugin.getConfig().getString("actionbar.exit-settling",
                            "&8[&fLemon RTP&8] &fដើរចេញមួយស្ទុះ &8| &7រង់ចាំ &f%seconds%s &7ដើម្បីលេងធម្មតា");
                    sendActionBar(p, settleBar, 100, remSec, session.targetWorld.getName());

                    if (session.leftPortalArea && session.tickCounter >= settleTicks) {
                        p.sendMessage(getPrefix() + plugin.colorize("&f&lអ្នកអាចដើរលេងបានធម្មតាវិញហើយ!"));
                        playConfiguredSound(p, p.getLocation(), "settle-complete");
                        cleanupPlayer(uuid);
                        cancel();
                    }
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);

        session.tasks.add(arrivalTask);
    }

    private void panCameraTowardPortal(Player player, Location focusPoint, double progress) {
        Location eyeLoc = player.getEyeLocation();
        Vector direction = focusPoint.toVector().subtract(eyeLoc.toVector()).normalize();
        Location targetLook = eyeLoc.clone().setDirection(direction);

        float currentYaw = player.getLocation().getYaw();
        float targetYaw = targetLook.getYaw();
        float currentPitch = player.getLocation().getPitch();
        float targetPitch = targetLook.getPitch();

        float newYaw = currentYaw + (float) ((targetYaw - currentYaw) * Math.min(1.0, progress * 0.45 + 0.15));
        float newPitch = currentPitch + (float) ((targetPitch - currentPitch) * Math.min(1.0, progress * 0.45 + 0.15));

        Location updated = player.getLocation().clone();
        updated.setYaw(newYaw);
        updated.setPitch(newPitch);
        player.teleport(updated);
    }

    private Material getCrackMaterialForWorld(World world) {
        if (world != null && world.getEnvironment() == World.Environment.NETHER) {
            return Material.NETHERRACK;
        }
        return Material.COARSE_DIRT;
    }

    private void renderPurpleRedPortal3D(Location center, double progress, boolean eruptingFromGround, int tick) {
        World world = center.getWorld();
        if (world == null) return;

        boolean use3d = plugin.getConfig().getBoolean("effect-3d.enabled", true);
        int strands = Math.max(1, plugin.getConfig().getInt("effect-3d.spiral-strands", 2));
        double radius = plugin.getConfig().getDouble("effect-3d.radius", 1.45);
        double maxHeight = plugin.getConfig().getDouble("effect-3d.height", 3.1) * progress;
        boolean tiltRings = plugin.getConfig().getBoolean("effect-3d.tilt-rings", true);

        Particle.DustOptions purpleDust = new Particle.DustOptions(Color.fromRGB(168, 25, 255), 1.55f);
        Particle.DustOptions crimsonDust = new Particle.DustOptions(Color.fromRGB(235, 24, 65), 1.55f);

        for (double y = 0.0; y <= maxHeight; y += 0.22) {
            double heightRatio = y / Math.max(0.1, maxHeight);
            double currentRadius = use3d ? radius * (0.85 + 0.25 * Math.sin(heightRatio * Math.PI)) : radius;

            for (int s = 0; s < strands; s++) {
                double baseAngle = (2 * Math.PI * s) / strands;
                double angle = baseAngle + (y * 1.45) + (tick * 0.12);
                double x = Math.cos(angle) * currentRadius;
                double z = Math.sin(angle) * currentRadius;
                Location pLoc = center.clone().add(x, y, z);

                world.spawnParticle(Particle.DUST, pLoc, 1, 0.02, 0.02, 0.02, 0.0,
                        (s % 2 == 0) ? purpleDust : crimsonDust);
            }
        }

        if (use3d && tiltRings) {
            double tiltAngle = tick * 0.14;
            int ringPoints = 18;
            for (int i = 0; i < ringPoints; i++) {
                double theta = (2 * Math.PI * i) / ringPoints + (tick * 0.08);
                double rx = Math.cos(theta) * (radius * 1.25);
                double rz = Math.sin(theta) * (radius * 1.25);

                double ry = rz * Math.sin(tiltAngle);
                double rotZ = rz * Math.cos(tiltAngle);

                Location ringPt = center.clone().add(rx, 1.35 * progress + ry, rotZ);
                world.spawnParticle(Particle.DUST, ringPt, 1, 0.02, 0.02, 0.02, 0.0,
                        (i % 2 == 0) ? purpleDust : crimsonDust);
            }
        }

        if (plugin.getConfig().getBoolean("settings.enable-vortex-ring", true)) {
            double ringRadius = radius + 0.55;
            double ringAngle = tick * 0.22;
            for (int k = 0; k < 2; k++) {
                double a = ringAngle + (k * Math.PI);
                Location ringLoc = center.clone().add(Math.cos(a) * ringRadius, 0.35 + (0.2 * progress), Math.sin(a) * ringRadius);
                world.spawnParticle(Particle.DUST, ringLoc, 2, 0.04, 0.04, 0.04, 0.0,
                        (k == 0) ? purpleDust : crimsonDust);
            }
        }

        if (eruptingFromGround) {
            world.spawnParticle(Particle.BLOCK, center.clone().add(0, 0.2, 0), 20, 1.45, 0.35, 1.45, 0.16,
                    getCrackMaterialForWorld(world).createBlockData());
            world.spawnParticle(Particle.LAVA, center.clone().add(0, 0.25, 0), 5, 1.2, 0.15, 1.2, 0.02);
        } else {
            world.spawnParticle(Particle.PORTAL, center.clone().add(0, 1.25, 0), 14, 0.9, 1.0, 0.9, 0.06);
        }
    }

    private void renderOverheadDescendingPortal3D(Location center, double progress, int tick) {
        World world = center.getWorld();
        if (world == null) return;

        double startY = 7.5;
        double currentY = startY * (1.0 - progress);
        double radius = plugin.getConfig().getDouble("effect-3d.radius", 1.45) * 1.15;

        Particle.DustOptions purpleDust = new Particle.DustOptions(Color.fromRGB(160, 20, 255), 1.65f);
        Particle.DustOptions crimsonDust = new Particle.DustOptions(Color.fromRGB(240, 25, 60), 1.65f);

        for (int i = 0; i < 24; i++) {
            double angle = (2 * Math.PI * i) / 24 + (tick * 0.14);
            double x = Math.cos(angle) * radius;
            double z = Math.sin(angle) * radius;
            double waveY = Math.sin(angle * 2 + tick * 0.2) * 0.25;
            Location loc = center.clone().add(x, currentY + waveY, z);
            world.spawnParticle(Particle.DUST, loc, 1, 0.03, 0.03, 0.03, 0.0,
                    (i % 2 == 0) ? purpleDust : crimsonDust);
        }

        for (double y = currentY; y >= 0.2; y -= 0.45) {
            double beamAngle = tick * 0.25 + y;
            double bx = Math.cos(beamAngle) * 0.55;
            double bz = Math.sin(beamAngle) * 0.55;
            world.spawnParticle(Particle.DUST, center.clone().add(bx, y, bz), 1, 0.02, 0.02, 0.02, 0.0,
                    (((int) Math.round(y * 2)) % 2 == 0) ? purpleDust : crimsonDust);
        }

        world.spawnParticle(Particle.DRAGON_BREATH, center.clone().add(0, currentY, 0), 8, 0.8, 0.4, 0.8, 0.02);
    }

    private void createCrackedLavaRing(Location center, List<Location> trackedBlocks) {
        World world = center.getWorld();
        if (world == null) return;

        int[][] offsets = {
                {2, 0}, {-2, 0}, {0, 2}, {0, -2},
                {2, 1}, {-2, -1}, {1, 2}, {-1, -2}
        };

        for (int[] off : offsets) {
            Block ground = world.getHighestBlockAt(center.getBlockX() + off[0], center.getBlockZ() + off[1]);
            Block target = ground.getRelative(0, 1, 0);
            if (target.getType().isAir()) {
                target.setType(Material.LAVA, false);
                trackedBlocks.add(target.getLocation());
            }
        }
    }

    private void restoreLavaRing(List<Location> trackedBlocks) {
        for (Location loc : trackedBlocks) {
            Block b = loc.getBlock();
            if (b.getType() == Material.LAVA) {
                b.setType(Material.AIR, false);
            }
        }
        trackedBlocks.clear();
    }

    private Location findGroundLocation(Location loc) {
        World world = loc.getWorld();
        if (world == null) return loc;
        int y = world.getHighestBlockYAt(loc.getBlockX(), loc.getBlockZ());
        return new Location(world, loc.getBlockX() + 0.5, y + 1.0, loc.getBlockZ() + 0.5);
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
    public void onPlayerMove(PlayerMoveEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        RtpSession session = sessions.get(uuid);
        if (session == null) return;

        if (session.phase == Phase.SPAWNING_SOURCE_PORTAL) {
            if (event.getFrom().getX() != event.getTo().getX() || event.getFrom().getZ() != event.getTo().getZ()) {
                Location lock = event.getFrom().clone();
                lock.setYaw(event.getTo().getYaw());
                lock.setPitch(event.getTo().getPitch());
                event.setTo(lock);
            }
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
            clearDisplayEntities(session);
            restoreLavaRing(session.edgeLavaBlocks);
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
