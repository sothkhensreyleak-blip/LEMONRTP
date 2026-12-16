package com.lemonmc.lemonrtp;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Keyed;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

/**
 * Flow (matches the reference video):
 *   GUI click -> "LOADING CHUNKS..." -> find safe spot + preload chunks
 *   -> countdown 3/2/1 (title + actionbar + chat) -> lift & drop camera
 *   (bossbar "landing in <biome>", biome title, actionbar "height - Shift to skip")
 *   -> landing (2-line chat result with [Copy]).
 */
public class RtpManager implements Listener {
    private final LemonRTPPlugin plugin;
    private final MessageManager messages;
    private final SafeLocationFinder finder;
    private final Map<UUID, BukkitTask> activeTasks = new ConcurrentHashMap<>();
    private final Map<UUID, BukkitTask> swoopTasks = new ConcurrentHashMap<>();
    private final Map<UUID, BukkitTask> windTailTasks = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> previousAllowFlight = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> previousInvisible = new ConcurrentHashMap<>();
    private final Map<UUID, BossBar> bossBars = new ConcurrentHashMap<>();
    private final Set<UUID> searchingPlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> cooldowns = new ConcurrentHashMap<>();

    public RtpManager(LemonRTPPlugin plugin, MessageManager messages, SafeLocationFinder finder) {
        this.plugin = plugin;
        this.messages = messages;
        this.finder = finder;
    }

    private FileConfiguration cfg() {
        return plugin.getConfig();
    }

    private Component lit(String raw, Map<String, String> ph) {
        return messages.parseLiteral(raw, ph);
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
        return player.hasPermission("lemonrtp.admin") && cfg().getBoolean("settings.admin-bypass-cooldown", false);
    }

    public boolean canBypassDelay(Player player) {
        return player.hasPermission("lemonrtp.admin") && cfg().getBoolean("settings.admin-bypass-delay", false);
    }

    public long getCooldownSecondsLeft(UUID uuid) {
        Long expiresAt = cooldowns.get(uuid);
        if (expiresAt == null) {
            return 0L;
        }
        long left = (expiresAt - System.currentTimeMillis() + 999L) / 1000L;
        return Math.max(0L, left);
    }

    public String formatDuration(long totalSeconds) {
        if (totalSeconds <= 0L) {
            return "0\ua731";
        }
        long minutes = totalSeconds / 60L;
        long seconds = totalSeconds % 60L;
        if (minutes > 0L && seconds > 0L) {
            return minutes + "\u1d0d " + seconds + "\ua731";
        }
        if (minutes > 0L) {
            return minutes + "\u1d0d";
        }
        return seconds + "\ua731";
    }

    public boolean canSelectTarget(Player player, World.Environment requestedEnv) {
        World.Environment currentEnv = player.getWorld().getEnvironment();
        if (currentEnv == World.Environment.NORMAL) {
            if (!cfg().getBoolean("settings.allow-rtp-in-overworld", true)) {
                return false;
            }
            if (requestedEnv == World.Environment.NORMAL || requestedEnv == World.Environment.NETHER) {
                return true;
            }
            if (requestedEnv == World.Environment.THE_END) {
                return cfg().getBoolean("settings.allow-rtp-to-end-from-overworld", false);
            }
            return false;
        }
        if (currentEnv == World.Environment.NETHER) {
            if (!cfg().getBoolean("settings.allow-rtp-in-nether", true)) {
                return false;
            }
            if (requestedEnv == World.Environment.NORMAL || requestedEnv == World.Environment.NETHER) {
                return true;
            }
            if (requestedEnv == World.Environment.THE_END) {
                return cfg().getBoolean("settings.allow-rtp-to-end-from-nether", false);
            }
            return false;
        }
        if (currentEnv == World.Environment.THE_END) {
            if (requestedEnv == World.Environment.THE_END) {
                return cfg().getBoolean("settings.allow-rtp-within-end", false);
            }
            if (!cfg().getBoolean("settings.allow-rtp-out-of-end", true)) {
                return false;
            }
            String mode = cfg().getString("settings.end-exit-target", "BOTH").toUpperCase(Locale.ROOT);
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

    public void startRtp(Player player) {
        World.Environment currentEnv = player.getWorld().getEnvironment();
        if (currentEnv == World.Environment.THE_END) {
            if (!cfg().getBoolean("settings.allow-rtp-out-of-end", true)) {
                player.sendMessage(messages.parse("wrong-world", Map.of()));
                return;
            }
            String mode = cfg().getString("settings.end-exit-target", "BOTH").toUpperCase(Locale.ROOT);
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

    // ------------------------------------------------------------------
    // Step 1: validate -> "loading chunks" -> search -> preload -> countdown
    // ------------------------------------------------------------------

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
        if (!bypassCd && cdLeft > 0L) {
            String formattedTime = formatDuration(cdLeft);
            player.sendMessage(messages.parse("cooldown-active", Map.of("time", formattedTime)));
            showCooldownScreen(player, formattedTime);
            Sound cancelSound = parseSound(cfg().getString("sounds.cancel-sound", "ENTITY_VILLAGER_NO"), Sound.ENTITY_VILLAGER_NO);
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
        int delaySec = canBypassDelay(player) ? 0 : Math.max(0, cfg().getInt("settings.delay-seconds", 3));
        beginSearch(player, targetWorld, targetLabel, bypassCd, delaySec);
    }

    private void beginSearch(Player player, World targetWorld, String targetLabel, boolean bypassCd, int delaySec) {
        UUID uuid = player.getUniqueId();
        searchingPlayers.add(uuid);
        showLoadingChunks(player);
        Location center = targetWorld.getSpawnLocation();
        finder.findSafeLocationAsync(targetWorld, center, safeLoc -> {
            if (!player.isOnline()) {
                searchingPlayers.remove(uuid);
                return;
            }
            if (safeLoc == null) {
                searchingPlayers.remove(uuid);
                player.sendMessage(messages.parse("no-safe-location", Map.of()));
                return;
            }
            preloadAround(safeLoc, () -> {
                searchingPlayers.remove(uuid);
                if (!player.isOnline()) {
                    return;
                }
                if (delaySec <= 0) {
                    launch(player, targetWorld, targetLabel, center, safeLoc, bypassCd);
                } else {
                    startCountdown(player, targetWorld, targetLabel, center, safeLoc, bypassCd, delaySec);
                }
            });
        });
    }

    private void showLoadingChunks(Player player) {
        String raw = cfg().getString("loading-screen.actionbar",
                "<yellow>\u26a1 RTP</yellow> <dark_gray>\u00bb</dark_gray> <white>LOADING CHUNKS... PLEASE WAIT</white>");
        if (cfg().getBoolean("loading-screen.enabled", true)) {
            player.sendActionBar(lit(raw, Map.of()));
        }
    }

    /** Loads (and keeps loaded) the chunks around the landing spot so the camera drop is not empty. */
    private void preloadAround(Location loc, Runnable done) {
        int radius = Math.max(0, Math.min(6, cfg().getInt("settings.preload-radius", 3)));
        World world = loc.getWorld();
        if (radius == 0 || world == null) {
            done.run();
            return;
        }
        int cx = loc.getBlockX() >> 4;
        int cz = loc.getBlockZ() >> 4;
        List<CompletableFuture<?>> futures = new ArrayList<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                final int x = cx + dx;
                final int z = cz + dz;
                futures.add(world.getChunkAtAsync(x, z, true).thenAccept(chunk -> Bukkit.getScheduler().runTask(plugin, () -> {
                    world.addPluginChunkTicket(x, z, plugin);
                    Bukkit.getScheduler().runTaskLater(plugin, () -> world.removePluginChunkTicket(x, z, plugin), 1200L);
                })));
            }
        }
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                .whenComplete((v, ex) -> Bukkit.getScheduler().runTask(plugin, done));
    }

    private void startCountdown(Player player, World targetWorld, String targetLabel, Location center,
                                Location safeLoc, boolean bypassCd, int delaySec) {
        UUID uuid = player.getUniqueId();
        player.sendMessage(messages.parse("delay-start", Map.of("target", targetLabel, "seconds", String.valueOf(delaySec))));
        int[] secondsLeft = {delaySec};
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!player.isOnline()) {
                cancelTask(uuid);
                return;
            }
            if (secondsLeft[0] > 0) {
                showCountdownScreen(player, String.valueOf(secondsLeft[0]), targetLabel);
                playCountdownSound(player, delaySec - secondsLeft[0]);
                secondsLeft[0]--;
            } else {
                cancelTask(uuid);
                launch(player, targetWorld, targetLabel, center, safeLoc, bypassCd);
            }
        }, 0L, 20L);
        activeTasks.put(uuid, task);
    }

    private void launch(Player player, World targetWorld, String targetLabel, Location center,
                        Location safeLoc, boolean bypassCd) {
        UUID uuid = player.getUniqueId();
        safeLoc.setYaw(player.getLocation().getYaw());
        safeLoc.setPitch(player.getLocation().getPitch());
        finder.saveLastLocation(uuid, safeLoc);
        int cooldownSec = cfg().getInt("settings.cooldown-seconds", 300);
        if (!bypassCd && cooldownSec > 0) {
            cooldowns.put(uuid, System.currentTimeMillis() + (long) cooldownSec * 1000L);
        }
        if (cfg().getBoolean("animation.enabled", true)) {
            startCameraLiftAndDrop(player, targetWorld, targetLabel, center, safeLoc);
        } else {
            completeLanding(player, targetLabel, center, safeLoc, true);
        }
    }

    // ------------------------------------------------------------------
    // Screens
    // ------------------------------------------------------------------

    private Title buildTitle(Component top, Component sub, int fadeInTicks, int stayTicks, int fadeOutTicks) {
        return Title.title(top, sub, Title.Times.times(
                Duration.ofMillis(fadeInTicks * 50L),
                Duration.ofMillis(stayTicks * 50L),
                Duration.ofMillis(fadeOutTicks * 50L)));
    }

    private void showCooldownScreen(Player player, String formattedTime) {
        if (!cfg().getBoolean("cooldown-screen.enabled", true)) {
            return;
        }
        Map<String, String> ph = Map.of("time", formattedTime);
        Component top = lit(cfg().getString("cooldown-screen.title-top", "<bold><gradient:#FF5555:#FFAA00>COOLDOWN</gradient></bold>"), ph);
        Component sub = lit(cfg().getString("cooldown-screen.subtitle-text", "<white>Please wait <yellow>{time}</yellow> before RTP again</white>"), ph);
        Component action = lit(cfg().getString("cooldown-screen.actionbar-text", "<red>RTP cooldown: <yellow>{time}</yellow></red>"), ph);
        player.showTitle(buildTitle(top, sub,
                cfg().getInt("cooldown-screen.fade-in-ticks", 3),
                cfg().getInt("cooldown-screen.stay-ticks", 40),
                cfg().getInt("cooldown-screen.fade-out-ticks", 5)));
        player.sendActionBar(action);
    }

    private void showCountdownScreen(Player player, String countValue, String targetLabel) {
        if (!cfg().getBoolean("countdown-screen.enabled", true)) {
            return;
        }
        Map<String, String> ph = Map.of("count", countValue, "target", targetLabel);
        Component top = lit(cfg().getString("countdown-screen.title-top", "<bold><gradient:#FFE600:#FF9900>\u26a1 TELEPORTING \u26a1</gradient></bold>"), ph);
        Component sub = lit(cfg().getString("countdown-screen.subtitle-countdown", "<white>TELEPORTING IN <yellow>{count}</yellow> SECONDS...</white>"), ph);
        Component action = lit(cfg().getString("countdown-screen.actionbar-countdown", "<yellow>\u26a1 RTP</yellow> <dark_gray>\u00bb</dark_gray> <white>TELEPORTING IN <yellow>{count}</yellow> SECONDS... <red>(Don't move!)</red></white>"), ph);
        player.showTitle(buildTitle(top, sub,
                cfg().getInt("countdown-screen.fade-in-ticks", 1),
                cfg().getInt("countdown-screen.stay-ticks", 22),
                cfg().getInt("countdown-screen.fade-out-ticks", 2)));
        player.sendActionBar(action);
    }

    private void playCountdownSound(Player player, int step) {
        Sound tickSound = parseSound(cfg().getString("sounds.countdown-tick", "BLOCK_NOTE_BLOCK_PLING"), Sound.BLOCK_NOTE_BLOCK_PLING);
        float volume = (float) cfg().getDouble("sounds.countdown-volume", 0.7);
        float basePitch = (float) cfg().getDouble("sounds.countdown-pitch", 1.2);
        float pitch = Math.min(2.0f, basePitch + (float) step * 0.08f);
        player.playSound(player.getLocation(), tickSound, volume, pitch);
    }

    // ------------------------------------------------------------------
    // Camera lift & drop
    // ------------------------------------------------------------------

    private Map<String, String> biomePlaceholders(Location loc, Location center, String targetLabel) {
        String rawBiomeKey = resolveBiomeName(loc);
        String pretty = toTitleCase(rawBiomeKey.replace('_', ' '));
        Map<String, String> ph = new HashMap<>();
        ph.put("target", targetLabel);
        ph.put("biome", pretty);
        ph.put("biome_upper", pretty.toUpperCase(Locale.ROOT));
        ph.put("biome_color", resolveBiomeColor(rawBiomeKey));
        ph.put("x", String.valueOf(loc.getBlockX()));
        ph.put("y", String.valueOf(loc.getBlockY()));
        ph.put("z", String.valueOf(loc.getBlockZ()));
        int dist = (int) Math.round(Math.hypot(loc.getBlockX() - center.getBlockX(), loc.getBlockZ() - center.getBlockZ()));
        ph.put("distance", String.valueOf(dist));
        return ph;
    }

    private void startCameraLiftAndDrop(Player player, World targetWorld, String targetLabel, Location center, Location finalLoc) {
        UUID uuid = player.getUniqueId();
        cancelSwoop(uuid, player, false);
        int liftTicks = Math.max(6, cfg().getInt("animation.lift-ticks", 18));
        int dropTicks = Math.max(8, cfg().getInt("animation.drop-ticks", 22));
        int totalTicks = liftTicks + dropTicks;
        int heightOffset = Math.max(30, cfg().getInt("animation.start-height-offset", 147));
        float lookPitch = Math.max(60.0f, Math.min(90.0f, (float) cfg().getDouble("animation.look-pitch", 88.0)));
        boolean allowSkip = cfg().getBoolean("animation.allow-shift-skip", true);
        int windInterval = Math.max(2, cfg().getInt("animation.wind-interval-ticks", 6));
        double groundY = finalLoc.getY();
        double maxAllowedY = (double) targetWorld.getMaxHeight() - 8.0;
        double peakY = Math.min(maxAllowedY, Math.max(groundY + 35.0, groundY + (double) heightOffset));
        double liftDistance = Math.max(1.0, peakY - groundY);

        Map<String, String> basePh = biomePlaceholders(finalLoc, center, targetLabel);

        previousAllowFlight.put(uuid, player.getAllowFlight());
        previousInvisible.put(uuid, player.isInvisible());
        player.setAllowFlight(true);
        player.setFlying(true);
        player.setInvisible(true);
        player.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, totalTicks + 25, 0, false, false, false));
        player.setFallDistance(0.0f);

        Location startLoc = new Location(targetWorld, finalLoc.getX(), groundY, finalLoc.getZ(), finalLoc.getYaw(), lookPitch);
        player.teleport(startLoc);

        // Top bossbar: "RTP landing in <biome>" with a shrinking progress bar.
        BossBar bar = null;
        if (cfg().getBoolean("animation.bossbar.enabled", true)) {
            String text = cfg().getString("animation.bossbar.text",
                    "<aqua>\u25a3 RTP</aqua> <gray>landing in</gray> <white>{biome}</white>");
            BossBar.Color color;
            try {
                color = BossBar.Color.valueOf(cfg().getString("animation.bossbar.color", "BLUE").toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                color = BossBar.Color.BLUE;
            }
            bar = BossBar.bossBar(lit(text, basePh), 1.0f, color, BossBar.Overlay.PROGRESS);
            player.showBossBar(bar);
            bossBars.put(uuid, bar);
        }

        // Big biome title shown for the whole flight (not only at landing).
        if (cfg().getBoolean("biome-alert.show-title", true)) {
            Component top = messages.parseWithoutPrefix("biome-title", basePh);
            Component sub = messages.parseWithoutPrefix("biome-subtitle", basePh);
            player.showTitle(buildTitle(top, sub, 6, totalTicks, 10));
        }

        String actionRaw = cfg().getString("animation.actionbar-flight",
                "<yellow>\u25bc {height_meters} m</yellow> <dark_gray>\u00b7</dark_gray> <gray>Shift to skip</gray>");
        final BossBar flightBar = bar;
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, new Runnable() {
            int tick = 0;

            @Override
            public void run() {
                if (!player.isOnline()) {
                    cancelSwoop(uuid, null, false);
                    return;
                }
                if (allowSkip && player.isSneaking() && tick >= 3) {
                    cancelSwoop(uuid, player, true);
                    player.clearTitle();
                    completeLanding(player, targetLabel, center, finalLoc, false);
                    return;
                }
                if (tick >= totalTicks) {
                    cancelSwoop(uuid, player, true);
                    completeLanding(player, targetLabel, center, finalLoc, false);
                    return;
                }
                double currentY;
                if (tick < liftTicks) {
                    double liftProgress = (double) tick / (double) liftTicks;
                    double easedLift = 1.0 - Math.pow(1.0 - liftProgress, 2.0);
                    currentY = groundY + liftDistance * easedLift;
                } else {
                    double dropProgress = (double) (tick - liftTicks) / (double) dropTicks;
                    double easedDrop = Math.pow(dropProgress, 2.1);
                    currentY = peakY - liftDistance * easedDrop;
                }
                int remainingMeters = Math.max(0, (int) Math.round(currentY - groundY));
                Location stepLoc = new Location(targetWorld, finalLoc.getX(), currentY, finalLoc.getZ(), finalLoc.getYaw(), lookPitch);
                player.setFallDistance(0.0f);
                player.teleport(stepLoc);
                if (tick % windInterval == 0) {
                    Sound windSound = parseSound(cfg().getString("animation.wind-sound", "ITEM_ELYTRA_FLYING"), Sound.ITEM_ELYTRA_FLYING);
                    float windVol = (float) cfg().getDouble("animation.wind-volume", 0.75);
                    float windPitch = (float) cfg().getDouble("animation.wind-pitch", 1.15);
                    player.playSound(stepLoc, windSound, windVol, windPitch);
                }
                Map<String, String> ph = new HashMap<>(basePh);
                ph.put("height_meters", String.valueOf(remainingMeters));
                player.sendActionBar(lit(actionRaw, ph));
                if (flightBar != null) {
                    flightBar.progress(Math.max(0.0f, Math.min(1.0f, 1.0f - (float) tick / (float) totalTicks)));
                }
                tick++;
            }
        }, 0L, 1L);
        swoopTasks.put(uuid, task);
    }

    private void completeLanding(Player player, String targetLabel, Location center, Location safeLoc, boolean showLandingTitle) {
        safeLoc.setYaw(player.getLocation().getYaw());
        safeLoc.setPitch(0.0f);
        player.setFallDistance(0.0f);
        player.teleport(safeLoc);

        Sound arriveSound = parseSound(cfg().getString("animation.landing-sound",
                cfg().getString("sounds.teleport-sound", "ENTITY_ENDERMAN_TELEPORT")), Sound.ENTITY_ENDERMAN_TELEPORT);
        float arriveVol = (float) cfg().getDouble("animation.landing-volume", cfg().getDouble("sounds.teleport-volume", 1.0));
        float arrivePitch = (float) cfg().getDouble("animation.landing-pitch", cfg().getDouble("sounds.teleport-pitch", 1.0));
        player.playSound(safeLoc, arriveSound, arriveVol, arrivePitch);

        double tailSeconds = Math.max(0.0, cfg().getDouble("animation.wind-stop-after-landing-seconds", 1.0));
        UUID playerUuid = player.getUniqueId();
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

        Map<String, String> ph = biomePlaceholders(safeLoc, center, targetLabel);

        // Only when there was no flight (animation disabled): show the biome title now.
        if (showLandingTitle && cfg().getBoolean("biome-alert.show-title", true)) {
            Component top = messages.parseWithoutPrefix("biome-title", ph);
            Component sub = messages.parseWithoutPrefix("biome-subtitle", ph);
            player.showTitle(buildTitle(top, sub,
                    cfg().getInt("biome-alert.title-fade-in-ticks", 6),
                    cfg().getInt("biome-alert.title-stay-ticks", 55),
                    cfg().getInt("biome-alert.title-fade-out-ticks", 12)));
        }

        // Two-line chat result with a [Copy] button (as in the video).
        if (cfg().getBoolean("biome-alert.show-chat-details", true)) {
            String coordsText = safeLoc.getBlockX() + " " + safeLoc.getBlockY() + " " + safeLoc.getBlockZ();
            String line1 = cfg().getString("chat-result.line-1", "<aqua>\u25a3</aqua> {biome_color}<bold>{biome_upper}</bold>");
            String line2 = cfg().getString("chat-result.line-2",
                    "<gray>You landed in the <white>{target}</white> far away.</gray>");
            String line3 = cfg().getString("chat-result.line-3",
                    "<gray>X <white>{x}</white> Y <white>{y}</white> Z <white>{z}</white></gray>");
            player.sendMessage(lit(line1, ph));
            player.sendMessage(lit(line2, ph));
            Component copyBtn = Component.text(" [Copy]", NamedTextColor.AQUA)
                    .clickEvent(ClickEvent.copyToClipboard(coordsText))
                    .hoverEvent(HoverEvent.showText(Component.text("Click to copy: " + coordsText)));
            player.sendMessage(lit(line3, ph).append(copyBtn));
        }
    }

    private void cancelSwoop(UUID uuid, Player player, boolean restoreFlight) {
        BukkitTask task = swoopTasks.remove(uuid);
        if (task != null) {
            task.cancel();
        }
        BossBar bar = bossBars.remove(uuid);
        if (bar != null) {
            Player viewer = player != null ? player : Bukkit.getPlayer(uuid);
            if (viewer != null) {
                viewer.hideBossBar(bar);
            }
        }
        Boolean prevInvisible = previousInvisible.remove(uuid);
        Boolean prevFlight = previousAllowFlight.remove(uuid);
        if (player != null && player.isOnline() && restoreFlight) {
            player.removePotionEffect(PotionEffectType.INVISIBILITY);
            player.setInvisible(prevInvisible != null && prevInvisible);
            player.setFlying(false);
            if (prevFlight != null && player.getGameMode() != GameMode.CREATIVE && player.getGameMode() != GameMode.SPECTATOR) {
                player.setAllowFlight(prevFlight);
            }
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private World resolveWorldByEnv(World.Environment env) {
        String path;
        String def;
        switch (env) {
            case NORMAL -> {
                path = "settings.overworld-name";
                def = "world";
            }
            case NETHER -> {
                path = "settings.nether-world-name";
                def = "world_nether";
            }
            case THE_END -> {
                path = "settings.end-world-name";
                def = "world_the_end";
            }
            default -> {
                return null;
            }
        }
        World w = Bukkit.getWorld(cfg().getString(path, def));
        if (w != null && w.getEnvironment() == env) {
            return w;
        }
        for (World c : Bukkit.getWorlds()) {
            if (c.getEnvironment() == env) {
                return c;
            }
        }
        return null;
    }

    private String resolveBiomeName(Location loc) {
        try {
            Biome biome = loc.getBlock().getBiome();
            Registry<Biome> registry = RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME);
            NamespacedKey key = registry.getKey((Keyed) biome);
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
        } catch (Throwable t) {
            return "plains";
        }
    }

    private String resolveBiomeColor(String biomeKey) {
        String configured = cfg().getString("biome-alert.biome-colors." + biomeKey);
        if (configured != null && !configured.isEmpty()) {
            return configured;
        }
        return cfg().getString("biome-alert.default-color", "<gradient:#55FF55:#55FFFF>");
    }

    private String toTitleCase(String input) {
        StringBuilder sb = new StringBuilder();
        for (String word : input.toLowerCase(Locale.ROOT).split(" ")) {
            if (word.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return sb.toString();
    }

    private Sound parseSound(String name, Sound fallback) {
        if (name == null) {
            return fallback;
        }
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

    // ------------------------------------------------------------------
    // Listeners
    // ------------------------------------------------------------------

    @EventHandler
    public void onPlayerMove(PlayerMoveEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        if (swoopTasks.containsKey(uuid)) {
            return;
        }
        if (!cfg().getBoolean("settings.cancel-on-move", true)) {
            return;
        }
        if (!activeTasks.containsKey(uuid)) {
            return;
        }
        Location from = event.getFrom();
        Location to = event.getTo();
        if (from.getBlockX() != to.getBlockX() || from.getBlockY() != to.getBlockY() || from.getBlockZ() != to.getBlockZ()) {
            cancelTask(uuid);
            Sound cancelSound = parseSound(cfg().getString("sounds.cancel-sound", "ENTITY_VILLAGER_NO"), Sound.ENTITY_VILLAGER_NO);
            event.getPlayer().playSound(event.getPlayer().getLocation(), cancelSound, 0.9f, 1.0f);
            event.getPlayer().sendMessage(messages.parse("cancelled-move", Map.of()));
        }
    }

    @EventHandler
    public void onEntityDamage(EntityDamageEvent event) {
        Entity entity = event.getEntity();
        if (!(entity instanceof Player player)) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (swoopTasks.containsKey(uuid)) {
            event.setCancelled(true);
            return;
        }
        if (!cfg().getBoolean("settings.cancel-on-damage", true)) {
            return;
        }
        if (activeTasks.containsKey(uuid)) {
            cancelTask(uuid);
            Sound cancelSound = parseSound(cfg().getString("sounds.cancel-sound", "ENTITY_VILLAGER_NO"), Sound.ENTITY_VILLAGER_NO);
            player.playSound(player.getLocation(), cancelSound, 0.9f, 1.0f);
            player.sendMessage(messages.parse("cancelled-damage", Map.of()));
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        cancelTask(uuid);
        searchingPlayers.remove(uuid);
        BukkitTask tail = windTailTasks.remove(uuid);
        if (tail != null) {
            tail.cancel();
        }
        cancelSwoop(uuid, event.getPlayer(), true);
    }
}
