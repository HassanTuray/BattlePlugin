package com.hfturay.battleplugin.arenaservice;

import java.io.File;
import java.util.UUID;
import java.util.logging.Logger;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * The arena, once built (/arena build):
 *  - Nobody inside it can get out: walking, flying or being thrown past its edge is stopped, and so is any teleport
 *    from inside to outside (abilities, ender pearls ...). The barrier wall does this too; this catches anything that
 *    goes over it. Admin commands (/tp) still work, and creative and spectator players are free.
 *  - People outside it are never touched.
 *  - Its quartz floor and barrier wall cannot be broken (except by creative players) or blown up.
 */
public final class ArenaService implements Listener {

    private final Plugin plugin;
    private final Logger logger;
    private final File file;
    private Arena arena;
    private ArenaBuilder builder;

    public ArenaService(Plugin plugin, File file) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
        this.file = file;
    }

    public void load() {
        arena = Arena.load(file, logger);
        if (arena != null) {
            logger.info("Arena: radius " + arena.radius() + " round " + arena.centerX() + ", " + arena.floorTop()
                + ", " + arena.centerZ() + " in " + arena.world());
        }
    }

    /** The arena, or null if none has been built. */
    public Arena arena() {
        return arena;
    }

    public boolean isBuilding() {
        return builder != null && builder.isRunning();
    }

    /**
     * Saves this arena and starts building it. The boundary and protection apply from now on. Returns the builder,
     * or null if it could not start (another build is running, the world is gone, or arena.yml could not be saved).
     */
    public ArenaBuilder build(Arena next, UUID admin, int blocksPerTick) {
        World world = next.bukkitWorld();
        if (isBuilding() || world == null || !next.save(file, logger)) {
            return null;
        }
        arena = next;
        builder = new ArenaBuilder(plugin, next, world, admin, blocksPerTick, () -> builder = null);
        builder.begin();
        logger.info("Building the arena round " + next.centerX() + ", " + next.floorTop() + ", " + next.centerZ()
            + " (about " + builder.totalBlocks() + " blocks)");
        return builder;
    }

    /**
     * Deletes the arena: from now on it keeps nobody in and protects nothing, arena.yml is removed, and its barrier
     * wall and quartz floor are taken away a little every tick. Returns the remover, or null if there is no arena,
     * a build is running or its world is gone.
     */
    public ArenaBuilder delete(UUID admin, int blocksPerTick) {
        Arena old = arena;
        World world = old == null ? null : old.bukkitWorld();
        if (isBuilding() || world == null) {
            return null;
        }
        arena = null;
        if (file.exists() && !file.delete()) {
            logger.warning("Could not delete arena.yml; delete it by hand or the arena comes back on restart");
        }
        builder = new ArenaBuilder(plugin, old, world, admin, blocksPerTick, () -> builder = null, true);
        builder.begin();
        logger.info("Deleting the arena round " + old.centerX() + ", " + old.floorTop() + ", " + old.centerZ());
        return builder;
    }

    /** Stops a running build where it is. Returns false if none was running. */
    public boolean cancelBuild() {
        if (!isBuilding()) {
            return false;
        }
        builder.stop();
        builder = null;
        return true;
    }

    public void shutdown() {
        if (builder != null) {
            builder.stop();
            builder = null;
        }
    }

    // ---- keeping people in ----

    private static boolean free(Player player) {
        return player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location to = event.getTo();
        Location from = event.getFrom();
        if (arena == null || to == null || (to.getX() == from.getX() && to.getZ() == from.getZ())) {
            return;
        }
        if (free(event.getPlayer()) || !arena.inside(from) || arena.inside(to)) {
            return;
        }
        Location back = from.clone();
        back.setYaw(to.getYaw());
        back.setPitch(to.getPitch());
        event.setTo(back);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (arena == null || event.getTo() == null
            || event.getCause() == PlayerTeleportEvent.TeleportCause.COMMAND
            || event.getCause() == PlayerTeleportEvent.TeleportCause.SPECTATE) {
            return;                                     // admins, and the cutscene camera
        }
        Player player = event.getPlayer();
        if (free(player) || !arena.inside(event.getFrom()) || arena.inside(event.getTo())) {
            return;
        }
        event.setCancelled(true);
        player.sendActionBar(Component.text("You cannot leave the arena", NamedTextColor.RED));
    }

    // ---- keeping the arena whole ----

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (arena != null && event.getPlayer().getGameMode() != GameMode.CREATIVE
            && (arena.isFloor(event.getBlock()) || arena.isWall(event.getBlock()))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (arena != null) {
            event.blockList().removeIf(block -> arena.isFloor(block) || arena.isWall(block));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (arena != null) {
            event.blockList().removeIf(block -> arena.isFloor(block) || arena.isWall(block));
        }
    }
}
