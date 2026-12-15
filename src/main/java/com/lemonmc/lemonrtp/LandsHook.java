package com.lemonmc.lemonrtp;

import me.angeschossen.lands.api.LandsIntegration;
import me.angeschossen.lands.api.land.Land;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;

public class LandsHook {

    private final LemonRTPPlugin plugin;
    private LandsIntegration landsIntegration;

    public LandsHook(LemonRTPPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        if (Bukkit.getPluginManager().getPlugin("Lands") != null) {
            try {
                this.landsIntegration = LandsIntegration.of(plugin);
            } catch (Throwable ex) {
                this.landsIntegration = null;
                plugin.getLogger().warning("Could not hook into LandsAPI: " + ex.getMessage());
            }
        } else {
            this.landsIntegration = null;
        }
    }

    public boolean isLocationSafeFromLands(Location loc) {
        if (!plugin.getConfig().getBoolean("settings.avoid-claimed-lands", true)) {
            return true;
        }
        if (landsIntegration == null || loc == null || loc.getWorld() == null) {
            return true;
        }

        World world = loc.getWorld();
        int radius = Math.max(0, plugin.getConfig().getInt("settings.lands-check-radius", 16));
        int baseX = loc.getBlockX();
        int baseY = loc.getBlockY();
        int baseZ = loc.getBlockZ();

        Land directLand = landsIntegration.getLandByLoc(new Location(world, baseX, baseY, baseZ));
        if (directLand != null) {
            return false;
        }

        if (radius <= 0) {
            return true;
        }

        int step = 8;
        for (int dx = -radius; dx <= radius; dx += step) {
            for (int dz = -radius; dz <= radius; dz += step) {
                if ((dx * dx) + (dz * dz) > (radius * radius)) {
                    continue;
                }
                Land nearby = landsIntegration.getLandByLoc(new Location(world, baseX + dx, baseY, baseZ + dz));
                if (nearby != null) {
                    return false;
                }
            }
        }
        return true;
    }
}
