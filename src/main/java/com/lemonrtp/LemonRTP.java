package com.lemonrtp;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

public final class LemonRTP extends JavaPlugin {
    private final Set<java.util.UUID> active = new HashSet<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getLogger().info("§5§lLEMON §d§lRTP §7- Cinematic Portal enabled!");
    }

    @Override
    public void onDisable() {
        active.clear();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("This command can only be used by a player.");
            return true;
        }
        if (!player.hasPermission("lemonrtp.use")) {
            player.sendMessage(color("&cYou don't have permission."));
            return true;
        }
        if (!active.add(player.getUniqueId())) {
            player.sendMessage(color(getConfig().getString("messages.busy", "&cAlready running.")));
            return true;
        }

        player.sendMessage(color(getConfig().getString("messages.start", "&dPortal forming...")));
        Location portalAt = player.getLocation().clone().add(player.getLocation().getDirection().setY(0).normalize().multiply(2.2));
        portalAt.setY(player.getLocation().getY());
        faceToward(player, portalAt);
        risePortal(portalAt, () -> enterPortal(player, portalAt));
        return true;
    }

    private void enterPortal(Player player, Location sourcePortal) {
        if (!player.isOnline()) { active.remove(player.getUniqueId()); return; }
        playSound(sourcePortal, Sound.BLOCK_PORTAL_TRIGGER, 0.9f, 0.6f);
        Location start = player.getLocation().clone();
        Vector forward = sourcePortal.toVector().subtract(start.toVector()).setY(0).normalize();
        int duration = Math.max(1, getConfig().getInt("animation.player-enter", 45));
        new BukkitRunnable() {
            int tick = 0;
            @Override public void run() {
                if (!player.isOnline()) { active.remove(player.getUniqueId()); cancel(); return; }
                tick++;
                double t = Math.min(1.0, (double) tick / duration);
                // Smooth slow-motion easing toward the portal; small steps keep the movement cinematic.
                double eased = t * t * (3 - 2 * t);
                Location step = start.clone().add(forward.clone().multiply(1.25 * eased));
                step.setYaw(player.getLocation().getYaw());
                step.setPitch(player.getLocation().getPitch());
                player.teleport(step);
                portalParticles(sourcePortal, 0.85);
                if (tick >= duration) {
                    cancel();
                    playSound(sourcePortal, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.65f);
                    player.sendMessage(color(getConfig().getString("messages.searching", "&7Searching...")));
                    findDestination(player);
                }
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    private void findDestination(Player player) {
        World world = player.getWorld();
        int radius = Math.max(100, getConfig().getInt("rtp.radius", 5000));
        int maxAttempts = Math.max(10, getConfig().getInt("rtp.attempts", 120));
        new BukkitRunnable() {
            int attempts = 0;
            @Override public void run() {
                if (!player.isOnline()) { active.remove(player.getUniqueId()); cancel(); return; }
                for (int i = 0; i < 4 && attempts < maxAttempts; i++, attempts++) {
                    int x = ThreadLocalRandom.current().nextInt(-radius, radius + 1);
                    int z = ThreadLocalRandom.current().nextInt(-radius, radius + 1);
                    int y = world.getHighestBlockYAt(x, z);
                    Location candidate = new Location(world, x + 0.5, y + 1.0, z + 0.5);
                    if (isSafe(candidate)) {
                        cancel();
                        beginArrival(player, candidate);
                        return;
                    }
                }
                if (attempts >= maxAttempts) {
                    cancel();
                    player.sendMessage(color(getConfig().getString("messages.failed", "&cRTP failed.")));
                    active.remove(player.getUniqueId());
                }
            }
        }.runTaskTimer(this, 1L, 1L);
    }

    private boolean isSafe(Location loc) {
        Block floor = loc.clone().subtract(0, 1, 0).getBlock();
        Block feet = loc.getBlock();
        Block head = loc.clone().add(0, 1, 0).getBlock();
        return floor.getType().isSolid() && !floor.isLiquid()
                && feet.getType().isAir() && head.getType().isAir()
                && floor.getType() != Material.MAGMA_BLOCK
                && floor.getType() != Material.CACTUS
                && floor.getType() != Material.CAMPFIRE
                && floor.getType() != Material.SOUL_CAMPFIRE;
    }

    private void beginArrival(Player player, Location destination) {
        // Turn player toward the arrival portal. Bukkit's API can rotate the player view,
        // but cannot smoothly control a separate cinematic camera without a packet library/client mod.
        destination.setYaw(player.getLocation().getYaw() + 180f);
        destination.setPitch(0f);
        Location portal = destination.clone().add(destination.getDirection().setY(0).normalize().multiply(2.0));
        portal.setY(destination.getY());
        player.teleport(destination);
        risePortal(portal, () -> exitPortal(player, destination, portal));
    }

    private void exitPortal(Player player, Location destination, Location portal) {
        if (!player.isOnline()) { active.remove(player.getUniqueId()); return; }
        playSound(portal, Sound.BLOCK_PORTAL_AMBIENT, 1f, 0.7f);
        Vector outward = destination.toVector().subtract(portal.toVector()).setY(0).normalize();
        int duration = Math.max(1, getConfig().getInt("animation.player-exit", 45));
        new BukkitRunnable() {
            int tick = 0;
            @Override public void run() {
                if (!player.isOnline()) { active.remove(player.getUniqueId()); cancel(); return; }
                tick++;
                double t = Math.min(1.0, (double) tick / duration);
                double eased = t * t * (3 - 2 * t);
                Location step = destination.clone().add(outward.clone().multiply(1.15 * eased));
                step.setYaw(destination.getYaw());
                step.setPitch(0f);
                player.teleport(step);
                portalParticles(portal, 1.0);
                if (tick >= duration) {
                    cancel();
                    closePortal(portal, () -> {
                        if (player.isOnline()) player.sendMessage(color(getConfig().getString("messages.success", "&aArrived!")));
                        active.remove(player.getUniqueId());
                    });
                }
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    private void risePortal(Location portal, Runnable done) {
        int duration = Math.max(1, getConfig().getInt("animation.source-portal-rise", 30));
        new BukkitRunnable() {
            int tick = 0;
            @Override public void run() {
                tick++;
                double progress = Math.min(1.0, (double) tick / duration);
                portalParticles(portal, progress);
                groundBurst(portal, progress);
                if (tick == 1 || tick == duration / 2) playSound(portal, Sound.ENTITY_GENERIC_EXPLODE, 0.7f, tick == 1 ? 0.55f : 0.85f);
                if (tick >= duration) { cancel(); done.run(); }
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    private void closePortal(Location portal, Runnable done) {
        int duration = Math.max(1, getConfig().getInt("animation.portal-close", 25));
        new BukkitRunnable() {
            int tick = 0;
            @Override public void run() {
                tick++;
                double scale = 1.0 - Math.min(1.0, (double) tick / duration);
                portalParticles(portal, scale);
                if (tick >= duration) { cancel(); playSound(portal, Sound.BLOCK_PORTAL_CLOSE, 1f, 0.7f); done.run(); }
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    private void portalParticles(Location center, double scale) {
        World world = center.getWorld();
        if (world == null) return;
        int count = Math.max(10, getConfig().getInt("animation.particle-count", 35));
        double height = 2.8 * Math.max(0.1, scale);
        double radius = 0.75 * Math.max(0.1, scale);
        for (int i = 0; i < count; i++) {
            double angle = (Math.PI * 2 * i / count) + (System.currentTimeMillis() / 550.0);
            double y = (i % 20) / 20.0 * height;
            double x = Math.cos(angle) * radius;
            double z = Math.sin(angle) * 0.18;
            Location p = center.clone().add(x, y, z);
            world.spawnParticle(Particle.PORTAL, p, 2, 0.06, 0.08, 0.06, 0.02);
            world.spawnParticle(Particle.DRAGON_BREATH, p, 1, 0.025, 0.03, 0.025, 0.005, 1.0f);
            if (i % 3 == 0) world.spawnParticle(Particle.FLAME, p, 1, 0.04, 0.05, 0.04, 0.01);
        }
    }

    private void groundBurst(Location center, double progress) {
        World world = center.getWorld();
        if (world == null) return;
        // Crack-like ring of red/purple particles and flying magma sparks at ground level.
        for (int i = 0; i < 24; i++) {
            double angle = Math.PI * 2 * i / 24.0;
            double r = 1.0 + progress * 1.8;
            Location point = center.clone().add(Math.cos(angle) * r, 0.08, Math.sin(angle) * r);
            world.spawnParticle(Particle.LAVA, point, 1, 0.12, 0.08, 0.12, 0.02);
            world.spawnParticle(Particle.BLOCK, point, 2, 0.12, 0.06, 0.12, 0.15, Material.MAGMA_BLOCK.createBlockData());
            if (i % 2 == 0) world.spawnParticle(Particle.CRIT, point, 2, 0.2, 0.15, 0.2, 0.12);
        }
    }

    private void faceToward(Player player, Location target) {
        Location look = player.getLocation().clone();
        Vector direction = target.toVector().subtract(look.toVector()).normalize();
        look.setDirection(direction);
        player.teleport(look);
    }

    private void playSound(Location location, Sound sound, float volume, float pitch) {
        if (getConfig().getBoolean("animation.sounds", true) && location.getWorld() != null)
            location.getWorld().playSound(location, sound, volume, pitch);
    }

    private String color(String message) {
        return ChatColor.translateAlternateColorCodes('&', message == null ? "" : message);
    }
}
