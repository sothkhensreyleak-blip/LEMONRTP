package dev.qeiwt.lemonrtp;

import com.destroystokyo.paper.event.player.PlayerStopSpectatingEntityEvent;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public final class RtpTeleportManager implements Listener {

    private enum Phase { COUNTDOWN, TAKEOFF, SEARCHING, LANDING }

    // How much of the screen (from the centre) stays clear between the black bars.
    private static final float OPEN = 0.24f;

    private static final class Session {
        Phase phase = Phase.COUNTDOWN;
        int tick;
        BukkitTask task;
        BossBar bar;
        Location origin, dest, cam;
        GameMode gameMode;
        boolean allowFlight, flying, releasing, black, ready;
        ItemDisplay camera;
        TextDisplay top, bottom;
        World.Environment target;
    }

    private final LemonRtpPlugin plugin;
    private final MiniMessage mm = MiniMessage.miniMessage();
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final NamespacedKey saveKey;

    public RtpTeleportManager(LemonRtpPlugin plugin) {
        this.plugin = plugin;
        this.saveKey = new NamespacedKey(plugin, "saved_state");
    }

    public boolean isRtpAllowed(World.Environment from, World.Environment to) {
        String path = null;
        boolean def = true;
        if (to == World.Environment.THE_END && from == World.Environment.NORMAL) { path = "allow-overworld-to-end"; def = false; }
        else if (to == World.Environment.THE_END && from == World.Environment.NETHER) { path = "allow-nether-to-end"; def = false; }
        else if (from == World.Environment.THE_END && to == World.Environment.NORMAL) path = "allow-end-to-overworld";
        else if (from == World.Environment.THE_END && to == World.Environment.NETHER) path = "allow-end-to-nether";
        else if (from == World.Environment.THE_END && to == World.Environment.THE_END) path = "allow-end-to-end";
        return path == null || plugin.getConfig().getBoolean("world-rules." + path, def);
    }

    public void startRtp(Player player, World.Environment targetEnv) {
        if (sessions.containsKey(player.getUniqueId())) return;
        if (!isRtpAllowed(player.getWorld().getEnvironment(), targetEnv)) {
            player.sendMessage(mm.deserialize("<red><bold>BLOCKED</bold> <gray>RTP to this world is disabled"));
            return;
        }
        Session s = new Session();
        s.target = targetEnv;
        s.origin = player.getLocation().clone();
        s.bar = BossBar.bossBar(mm.deserialize("<yellow>⚡ <bold>RTP</bold>  <white>Taking off from <yellow>" + worldName(player.getWorld())),
                0f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
        sessions.put(player.getUniqueId(), s);
        int seconds = Math.max(1, plugin.getConfig().getInt("rtp-countdown-seconds", 3));
        player.sendMessage(mm.deserialize("<green>Teleporting in " + seconds + " seconds! Don't move!"));
        s.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(player, s), 0L, 1L);
    }

    private void tick(Player p, Session s) {
        if (sessions.get(p.getUniqueId()) != s) return;
        boolean sneak = p.getCurrentInput().isSneak() || p.isSneaking();
        if (sneak && plugin.getConfig().getBoolean("cancel-on-sneak", true)) {
            if (s.phase == Phase.LANDING) { finish(p, s); return; }
            cancel(p, true);
            return;
        }
        switch (s.phase) {
            case COUNTDOWN -> countdown(p, s);
            case TAKEOFF -> takeoff(p, s);
            case SEARCHING -> searching(p, s);
            case LANDING -> landing(p, s);
        }
        s.tick++;
    }

    private void countdown(Player p, Session s) {
        Location now = p.getLocation();
        if (now.getWorld() != s.origin.getWorld() || now.distanceSquared(s.origin) > 0.25) {
            cancel(p, true);
            return;
        }
        int total = Math.max(1, plugin.getConfig().getInt("rtp-countdown-seconds", 3)) * 20;
        if (s.tick < total) {
            if (s.tick % 20 == 0) {
                int left = (total - s.tick) / 20;
                title(p, "<gold>⚡ <bold><underlined>TELEPORTING</underlined></bold> ⚡",
                        "<white>Teleporting in <yellow>" + left + "</yellow> seconds...", 25);
                p.playSound(now, Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 1.2f);
            }
            return;
        }
        if (!plugin.getConfig().getBoolean("takeoff.enabled", true)) {
            beginSearch(p, s);
            return;
        }
        saveState(p, s);
        s.cam = p.getEyeLocation().clone();
        p.setGameMode(GameMode.SPECTATOR);
        spawnRig(p, s, s.cam);
        p.showBossBar(s.bar);
        p.playSound(now, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1f, 0.8f);
        s.phase = Phase.TAKEOFF;
        s.tick = 0;
    }

    private void takeoff(Player p, Session s) {
        int duration = Math.max(20, plugin.getConfig().getInt("takeoff.duration-ticks", 80));
        double height = Math.max(25, plugin.getConfig().getInt("takeoff.max-lift-height", 160));
        float t = Math.min(1f, (float) s.tick / duration);
        float eased = t * t * (3 - 2 * t);

        Location cam = s.origin.clone().add(0, p.getEyeHeight(true) + height * eased, 0);
        float turn = Math.min(1f, t * 3);
        cam.setPitch(s.origin.getPitch() + (90f - s.origin.getPitch()) * turn);
        moveRig(p, s, cam);
        s.bar.progress(t);

        if (s.tick == 2) setBars(s, false);
        if (s.tick == 0) title(p, "<light_purple>⚡ <bold><underlined>TELEPORTING</underlined></bold> ⚡",
                "<white>SNEAK TO CANCEL TAKEOFF", 30);
        int metres = (int) (height * eased);
        p.sendActionBar(mm.deserialize("<yellow>⚡ " + (t > 0.7f ? "OVER THE CLOUDS" : metres + "m")
                + " <dark_gray>· <gray>SHIFT TO CANCEL"));

        if (t >= 1f) beginSearch(p, s);
    }

    private void beginSearch(Player p, Session s) {
        s.phase = Phase.SEARCHING;
        s.tick = 0;
        if (s.camera != null) { s.black = true; setBars(s, true); }
        else p.showBossBar(s.bar);
        search(p, s, 0);
    }

    private void searching(Player p, Session s) {
        p.sendActionBar(mm.deserialize("<yellow>⚡ <white>Loading chunks... please wait"));
        if (s.ready && s.tick >= 40) arriveAbove(p, s);
    }

    private void search(Player p, Session s, int attempt) {
        World world = Bukkit.getWorlds().stream().filter(w -> w.getEnvironment() == s.target).findFirst().orElse(null);
        if (world == null || attempt >= 30) {
            p.sendMessage(mm.deserialize("<red>No safe location found. Please try again."));
            cancel(p, false);
            return;
        }
        int radius = Math.max(200, plugin.getConfig().getInt("max-search-radius", 2500));
        Location center = world.getWorldBorder().getCenter();
        double limit = Math.min(radius, world.getWorldBorder().getSize() / 2 - 2);
        int x = center.getBlockX() + (int) ThreadLocalRandom.current().nextDouble(-limit, limit);
        int z = center.getBlockZ() + (int) ThreadLocalRandom.current().nextDouble(-limit, limit);

        world.getChunkAtAsync(x >> 4, z >> 4).thenAccept(chunk -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (sessions.get(p.getUniqueId()) != s) return;
            Location found = safeSpot(world, x, z);
            if (found == null) { search(p, s, attempt + 1); return; }
            found.setYaw(s.origin.getYaw());
            s.dest = found;
            s.ready = true;
        }));
    }

    private Location safeSpot(World w, int x, int z) {
        if (w.getEnvironment() == World.Environment.NETHER) {
            for (int y = 100; y > 32; y--) if (isSafe(w, x, y, z)) return new Location(w, x + 0.5, y, z + 0.5);
            return null;
        }
        int y = w.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1;
        return isSafe(w, x, y, z) ? new Location(w, x + 0.5, y, z + 0.5) : null;
    }

    private boolean isSafe(World w, int x, int y, int z) {
        if (y <= w.getMinHeight() + 1) return false;
        Block ground = w.getBlockAt(x, y - 1, z), feet = w.getBlockAt(x, y, z), head = w.getBlockAt(x, y + 1, z);
        Material g = ground.getType();
        return g.isSolid() && g != Material.MAGMA_BLOCK && g != Material.CACTUS && g != Material.CAMPFIRE
                && feet.isPassable() && !feet.isLiquid() && head.isPassable() && !head.isLiquid()
                && feet.getType() != Material.FIRE && feet.getType() != Material.POWDER_SNOW;
    }

    private void arriveAbove(Player p, Session s) {
        String biome = biomeName(s.dest);
        s.bar.name(mm.deserialize("<green>✔ <bold>RTP</bold>  <white>Landing in <green>" + biome));
        s.bar.color(BossBar.Color.GREEN);
        s.bar.progress(0f);

        if (s.camera == null) { finish(p, s); return; }

        release(p, s);
        removeRig(s);
        Location high = s.dest.clone().add(0, descent(), 0);
        high.setPitch(90f);
        s.phase = Phase.LANDING;
        s.tick = -15; // stay black while the client loads the new area
        p.teleportAsync(high).thenAccept(ok -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (sessions.get(p.getUniqueId()) != s) return;
            if (!ok) { cancel(p, false); return; }
            s.cam = high;
            spawnRig(p, s, high);
        }));
    }

    private void landing(Player p, Session s) {
        if (s.camera == null) { s.tick = Math.min(s.tick, -5); return; }
        if (s.tick < 0) { moveRig(p, s, s.cam); return; }
        if (s.tick == 0) { s.black = false; setBars(s, false); }

        float t = Math.min(1f, s.tick / 50f);
        float eased = 1 - (1 - t) * (1 - t);
        double height = descent() * (1 - eased);
        Location cam = s.dest.clone().add(0, p.getEyeHeight(true) + height, 0);
        cam.setPitch(t < 0.7f ? 90f : 90f * (1 - (t - 0.7f) / 0.3f));
        moveRig(p, s, cam);
        s.bar.progress(t);
        p.sendActionBar(mm.deserialize("<yellow>⚡ " + (int) height + "m <dark_gray>· <green>" + biomeName(s.dest)
                + " <dark_gray>· <gray>SHIFT TO SKIP"));
        if (t >= 1f) finish(p, s);
    }

    private int descent() {
        return Math.max(20, plugin.getConfig().getInt("landing.height", 120));
    }

    private void finish(Player p, Session s) {
        Location dest = s.dest;
        end(p, s);
        p.teleport(dest);
        restore(p, s);

        String biome = biomeName(dest);
        title(p, "<green>✔ <bold><underlined>TELEPORTED</underlined></bold> ✔",
                "<gray>You have been successfully teleported <dark_gray>· <green>" + biome, 50);
        String coords = dest.getBlockX() + " " + dest.getBlockY() + " " + dest.getBlockZ();
        String travelled = dest.getWorld() == s.origin.getWorld() ? " (" + (int) dest.distance(s.origin) + "m)" : "";
        p.sendMessage(mm.deserialize("<green>✔ <bold>" + biome + "</bold> ✔\n<white>You have been successfully teleported to <green>"
                + worldName(dest.getWorld()) + "<gray>" + travelled + "\n<aqua>X Y Z: " + coords
                + " <click:copy_to_clipboard:'" + coords + "'><yellow>[copy]</click>"));
        dest.getWorld().spawnParticle(Particle.CLOUD, dest.clone().add(0, 1, 0), 60, 1.2, 0.8, 1.2, 0.08);
        dest.getWorld().spawnParticle(Particle.FIREWORK, dest.clone().add(0, 1.5, 0), 40, 1, 1, 1, 0.08);
        p.playSound(dest, Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.2f);
    }

    public void cancel(Player player, boolean notify) {
        Session s = sessions.get(player.getUniqueId());
        if (s == null) return;
        end(player, s);
        if (s.gameMode != null) {
            player.teleport(s.origin);
            restore(player, s);
        }
        player.clearTitle();
        if (notify) player.sendMessage(mm.deserialize("<red><bold>CANCELLED</bold> <gray>RTP takeoff cancelled"));
    }

    public void shutdown() {
        for (UUID id : new ArrayList<>(sessions.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) cancel(p, false);
        }
    }

    private void end(Player p, Session s) {
        sessions.remove(p.getUniqueId());
        if (s.task != null) s.task.cancel();
        release(p, s);
        removeRig(s);
        p.hideBossBar(s.bar);
        p.sendActionBar(Component.empty());
    }

    private void release(Player p, Session s) {
        s.releasing = true;
        if (p.getGameMode() == GameMode.SPECTATOR && p.getSpectatorTarget() != null) p.setSpectatorTarget(null);
        s.releasing = false;
    }

    // ---- camera and black bars (display entities only, no resource pack) ----

    private void spawnRig(Player p, Session s, Location at) {
        s.camera = at.getWorld().spawn(at, ItemDisplay.class, d -> prepare(d));
        s.top = spawnBar(at);
        s.bottom = spawnBar(at);
        for (Display d : List.of(s.camera, s.top, s.bottom)) p.showEntity(plugin, d);
        if (s.black) setBars(s, true);
        else { place(s.top, 3f, 1.6f); place(s.bottom, -4.6f, 1.6f); }
        // wait until the client knows the camera entity
        ItemDisplay camera = s.camera;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (sessions.get(p.getUniqueId()) == s && camera.isValid()) p.setSpectatorTarget(camera);
        }, 2L);
    }

    private void prepare(Display d) {
        d.setPersistent(false);
        d.setVisibleByDefault(false);
        d.setTeleportDuration(2);
    }

    private TextDisplay spawnBar(Location at) {
        return at.getWorld().spawn(at, TextDisplay.class, d -> {
            prepare(d);
            d.text(Component.text(" "));
            d.setBackgroundColor(Color.fromARGB(255, 5, 6, 10));
            d.setBillboard(Display.Billboard.CENTER);
            d.setSeeThrough(true);
            d.setBrightness(new Display.Brightness(15, 15));
        });
    }

    /** A rectangle 1 block in front of the camera; y is its bottom edge, in camera space. */
    private void place(TextDisplay d, float bottomY, float height) {
        float width = 8f;
        d.setTransformation(new Transformation(
                new Vector3f(-0.1f * width, bottomY, -1f), new AxisAngle4f(),
                new Vector3f(8f * width, 4f * height, 1f), new AxisAngle4f()));
    }

    private void setBars(Session s, boolean full) {
        if (s.top == null) return;
        for (TextDisplay d : List.of(s.top, s.bottom)) {
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(8);
        }
        place(s.top, full ? -0.05f : OPEN, 1.6f);
        place(s.bottom, full ? -1.55f : -OPEN - 1.6f, 1.6f);
    }

    private void moveRig(Player p, Session s, Location to) {
        if (s.camera == null) return;
        s.cam = to;
        s.camera.teleport(to);
        s.top.teleport(to);
        s.bottom.teleport(to);
        if (p.getSpectatorTarget() == null && s.camera.getTicksLived() > 2) p.setSpectatorTarget(s.camera);
    }

    private void removeRig(Session s) {
        if (s.camera != null) s.camera.remove();
        if (s.top != null) s.top.remove();
        if (s.bottom != null) s.bottom.remove();
        s.camera = null;
        s.top = null;
        s.bottom = null;
    }

    // ---- saving the player, so nobody gets stuck in spectator ----

    private void saveState(Player p, Session s) {
        s.gameMode = p.getGameMode();
        s.allowFlight = p.getAllowFlight();
        s.flying = p.isFlying();
        Location o = s.origin;
        p.getPersistentDataContainer().set(saveKey, org.bukkit.persistence.PersistentDataType.STRING,
                String.join(";", o.getWorld().getName(), "" + o.getX(), "" + o.getY(), "" + o.getZ(), s.gameMode.name()));
    }

    private void restore(Player p, Session s) {
        if (s.gameMode == null) return;
        p.setGameMode(s.gameMode);
        p.setAllowFlight(s.allowFlight);
        p.setFlying(s.flying);
        p.setFallDistance(0f);
        p.getPersistentDataContainer().remove(saveKey);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        String saved = p.getPersistentDataContainer().get(saveKey, org.bukkit.persistence.PersistentDataType.STRING);
        if (saved == null) return;
        String[] a = saved.split(";");
        World w = Bukkit.getWorld(a[0]);
        if (w != null) p.teleport(new Location(w, Double.parseDouble(a[1]), Double.parseDouble(a[2]), Double.parseDouble(a[3])));
        p.setGameMode(GameMode.valueOf(a[4]));
        p.getPersistentDataContainer().remove(saveKey);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        cancel(e.getPlayer(), false);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p) {
            Session s = sessions.get(p.getUniqueId());
            if (s != null && s.phase == Phase.COUNTDOWN) cancel(p, true);
        }
    }

    @EventHandler
    public void onStopSpectating(PlayerStopSpectatingEntityEvent e) {
        Session s = sessions.get(e.getPlayer().getUniqueId());
        if (s != null && !s.releasing) e.setCancelled(true);
    }

    // ---- text ----

    private void title(Player p, String main, String sub, int stayTicks) {
        p.showTitle(Title.title(mm.deserialize(main), mm.deserialize(sub),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(stayTicks * 50L), Duration.ofMillis(200))));
    }

    private String worldName(World w) {
        return switch (w.getEnvironment()) {
            case NETHER -> "The Nether";
            case THE_END -> "The End";
            default -> "The Overworld";
        };
    }

    private String biomeName(Location l) {
        StringBuilder out = new StringBuilder();
        for (String part : l.getBlock().getBiome().getKey().value().split("_")) {
            out.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1)).append(' ');
        }
        return out.toString().trim();
    }
}
