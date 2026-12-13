package com.lemonmc.lemonrtp;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public class SafeLocationFinder {

    private static final Set<Material> UNSAFE_GROUND = EnumSet.of(
            Material.LAVA,
            Material.MAGMA_BLOCK,
            Material.WATER,
            Material.FIRE,
            Material.SOUL_FIRE,
            Material.CAMPFIRE,
            Material.SOUL_CAMPFIRE,
            Material.CACTUS,
            Material.SWEET_BERRY_BUSH,
            Material.POWDER_SNOW,
            Material.AIR,
            Material.CAVE_AIR,
            Material.VOID_AIR
    );

    private final LemonRTPPlugin plugin;
    private File lastRtpFile;
    private FileConfiguration lastRtpConfig;

    public SafeLocationFinder(LemonRTPPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        if (lastRtpFile == null) {
            lastRtpFile = new File(plugin.getDataFolder(), "last-rtp.yml");
        }
        if (!lastRtpFile.exists()) {
            try {
                lastRtpFile.getParentFile().mkdirs();
                lastRtpFile.createNewFile();
            } catch (IOException e) {
                plugin.getLogger().warning("Could not create last-rtp.yml: " + e.getMessage());
            }
        }
        lastRtpConfig = YamlConfiguration.loadConfiguration(lastRtpFile);
    }

    public Location findSafeLocation(World world, Location center) {
        int minDist = Math.max(10, plugin.getConfig().getInt("settings.min-distance", 100));
        int maxDist = Math.max(minDist + 10, plugin.getConfig().getInt("settings.max-distance", 10000));
        int attempts = Math.max(1, plugin.getConfig().getInt("settings.max-attempts", 40));

        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < attempts; i++) {
            double angle = random.nextDouble() * Math.PI * 2;
            int distance = random.nextInt(minDist, maxDist + 1);
            int x = center.getBlockX() + (int) Math.round(Math.cos(angle) * distance);
            int z = center.getBlockZ() + (int) Math.round(Math.sin(angle) * distance);

            int highestY = world.getHighestBlockYAt(x, z);
            if (highestY <= world.getMinHeight() + 2 || highestY >= world.getMaxHeight() - 3) {
                continue;
            }

            Block ground = world.getBlockAt(x, highestY, z);
            Block feet = world.getBlockAt(x, highestY + 1, z);
            Block head = world.getBlockAt(x, highestY + 2, z);
            Block belowGround = world.getBlockAt(x, highestY - 1, z);

            if (UNSAFE_GROUND.contains(ground.getType()) || UNSAFE_GROUND.contains(belowGround.getType())) {
                continue;
            }
            if (!ground.isSolid()) {
                continue;
            }
            if (!isPassableAir(feet) || !isPassableAir(head)) {
                continue;
            }

            return new Location(world, x + 0.5, highestY + 1.0, z + 0.5);
        }
        return null;
    }

    private boolean isPassableAir(Block block) {
        Material type = block.getType();
        return type == Material.AIR || type == Material.CAVE_AIR || type == Material.VOID_AIR;
    }

    public void saveLastLocation(UUID playerId, Location loc) {
        if (!plugin.getConfig().getBoolean("settings.save-last-location", true) || loc == null || loc.getWorld() == null) {
            return;
        }
        String base = "players." + playerId;
        lastRtpConfig.set(base + ".world", loc.getWorld().getName());
        lastRtpConfig.set(base + ".x", loc.getBlockX());
        lastRtpConfig.set(base + ".y", loc.getBlockY());
        lastRtpConfig.set(base + ".z", loc.getBlockZ());
        try {
            lastRtpConfig.save(lastRtpFile);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save last RTP location: " + e.getMessage());
        }
    }
}
