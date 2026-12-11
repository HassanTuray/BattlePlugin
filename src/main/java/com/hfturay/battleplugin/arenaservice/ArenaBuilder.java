package com.hfturay.battleplugin.arenaservice;

import java.util.UUID;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitRunnable;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * Builds an arena a little every tick, so the server never freezes:
 *   1. the barrier wall (first, so no water or lava outside can flow in while the inside is cleared),
 *   2. the quartz floor,
 *   3. everything above the floor inside the circle cleared to air, up to the top of the world (top down).
 *
 * Or, to delete one (remove = true): every barrier of its wall and every quartz block of its floor still where the
 * arena put them becomes air. Anything else (blocks placed since, the cleared space) is left as it is.
 *
 * It walks column by column with a cursor, so nothing big is held in memory. Blocks are set without physics. The
 * chunks it works in are kept loaded until it is done.
 */
public final class ArenaBuilder extends BukkitRunnable {

    private enum Phase { WALL, FLOOR, CLEAR, DONE }

    private final Plugin plugin;
    private final Logger logger;
    private final Arena arena;
    private final World world;
    private final UUID admin;
    private final int budget;
    private final Runnable onDone;
    private final boolean remove;

    private final BlockData barrier = Material.BARRIER.createBlockData();
    private final BlockData quartz = Material.QUARTZ_BLOCK.createBlockData();
    private final BlockData air = Material.AIR.createBlockData();

    private final int minX;
    private final int maxX;
    private final int minZ;
    private final int maxZ;
    private final int top;            // the highest block y in the world

    private Phase phase = Phase.WALL;
    private int x;
    private int z;
    private int y;
    private boolean columnStarted = false;

    private final long total;
    private long done = 0;
    private long changed = 0;
    private int reportedTenth = 0;
    private boolean ticketsHeld = false;
    private boolean finished = false;

    public ArenaBuilder(Plugin plugin, Arena arena, World world, UUID admin, int blocksPerTick, Runnable onDone) {
        this(plugin, arena, world, admin, blocksPerTick, onDone, false);
    }

    /** @param remove true to take the arena's wall and floor away instead of building them */
    public ArenaBuilder(Plugin plugin, Arena arena, World world, UUID admin, int blocksPerTick, Runnable onDone,
                        boolean remove) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
        this.arena = arena;
        this.world = world;
        this.admin = admin;
        this.budget = Math.max(500, blocksPerTick);
        this.onDone = onDone;
        this.remove = remove;

        int reach = arena.radius() + arena.wallThickness();
        this.minX = arena.centerX() - reach;
        this.maxX = arena.centerX() + reach;
        this.minZ = arena.centerZ() - reach;
        this.maxZ = arena.centerZ() + reach;
        this.top = world.getMaxHeight() - 1;
        this.x = minX;
        this.z = minZ;

        long wallColumns = 0;
        long insideColumns = 0;
        for (int cx = minX; cx <= maxX; cx++) {
            for (int cz = minZ; cz <= maxZ; cz++) {
                if (arena.wallColumn(cx, cz)) {
                    wallColumns++;
                } else if (arena.insideColumn(cx, cz)) {
                    insideColumns++;
                }
            }
        }
        this.total = wallColumns * (top - arena.floorBottom() + 1)
            + insideColumns * arena.floorThickness()
            + (remove ? 0 : insideColumns * (top - arena.floorTop() + 1));
    }

    /** Roughly how many blocks it will look at. */
    public long totalBlocks() {
        return total;
    }

    public void begin() {
        holdChunks(true);
        runTaskTimer(plugin, 1L, 1L);
    }

    /** Stops where it is (what is built stays). */
    public void stop() {
        if (finished) {
            return;
        }
        finished = true;
        try {
            cancel();
        } catch (IllegalStateException e) {
            // never started
        }
        holdChunks(false);
    }

    public boolean isRunning() {
        return !finished;
    }

    @Override
    public void run() {
        if (finished) {
            return;
        }
        int work = 0;
        while (work < budget && phase != Phase.DONE) {
            if (!columnApplies()) {
                nextColumn();
                continue;
            }
            if (!columnStarted) {
                y = phase == Phase.CLEAR ? top : arena.floorBottom();
                columnStarted = true;
            }
            Block block = world.getBlockAt(x, y, z);
            if (remove) {
                // only what the arena put there
                Material arenaBlock = phase == Phase.WALL ? Material.BARRIER : Material.QUARTZ_BLOCK;
                if (block.getType() == arenaBlock) {
                    block.setBlockData(air, false);
                    changed++;
                }
            } else {
                BlockData want = phase == Phase.WALL ? barrier : phase == Phase.FLOOR ? quartz : air;
                boolean already = phase == Phase.CLEAR ? block.getType().isAir() : block.getType() == want.getMaterial();
                if (!already) {
                    block.setBlockData(want, false);
                    changed++;
                }
            }
            work++;
            done++;
            if (!stepY()) {
                nextColumn();
            }
        }
        report();
        if (phase == Phase.DONE) {
            stop();
            if (remove) {
                tell(Component.text("Arena deleted: " + changed + " barrier and quartz blocks removed.", NamedTextColor.GREEN));
                logger.info("Arena deleted (" + changed + " blocks removed)");
            } else {
                tell(Component.text("Arena built: " + changed + " blocks changed. Radius " + arena.radius() + " round "
                    + arena.centerX() + ", " + arena.floorTop() + ", " + arena.centerZ() + ".", NamedTextColor.GREEN));
                logger.info("Arena built (" + changed + " blocks changed)");
            }
            if (onDone != null) {
                onDone.run();
            }
        }
    }

    private boolean columnApplies() {
        return switch (phase) {
            case WALL -> arena.wallColumn(x, z);
            case FLOOR, CLEAR -> arena.insideColumn(x, z);
            case DONE -> false;
        };
    }

    /** Moves to the next block up (or down, while clearing) in this column. False when the column is finished. */
    private boolean stepY() {
        switch (phase) {
            case WALL -> {
                y++;
                return y <= top;
            }
            case FLOOR -> {
                y++;
                return y < arena.floorTop();
            }
            case CLEAR -> {
                y--;
                return y >= arena.floorTop();
            }
            default -> {
                return false;
            }
        }
    }

    private void nextColumn() {
        columnStarted = false;
        z++;
        if (z <= maxZ) {
            return;
        }
        z = minZ;
        x++;
        if (x <= maxX) {
            return;
        }
        x = minX;
        phase = Phase.values()[phase.ordinal() + 1];
        if (remove && phase == Phase.CLEAR) {
            phase = Phase.DONE;                 // deleting leaves the open space as it is
        }
        if (phase != Phase.DONE) {
            tell(Component.text("Arena: " + switch (phase) {
                case FLOOR -> remove ? "wall removed, removing the floor ..." : "wall done, laying the floor ...";
                case CLEAR -> "floor done, clearing the inside up to the sky ...";
                default -> "";
            }, NamedTextColor.GRAY));
        }
    }

    private void report() {
        if (total <= 0) {
            return;
        }
        int tenth = (int) Math.min(10, done * 10 / total);
        if (tenth > reportedTenth && tenth < 10) {
            reportedTenth = tenth;
            tell(Component.text("Arena: " + tenth * 10 + "% ...", NamedTextColor.GRAY));
        }
    }

    private void tell(Component message) {
        Player player = admin == null ? null : Bukkit.getPlayer(admin);
        if (player != null && player.isOnline()) {
            player.sendMessage(message);
        }
    }

    /** Keeps every chunk the arena touches loaded while building (true), or lets them go (false). */
    private void holdChunks(boolean hold) {
        if (hold == ticketsHeld) {
            return;
        }
        ticketsHeld = hold;
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                if (hold) {
                    world.addPluginChunkTicket(cx, cz, plugin);
                } else {
                    world.removePluginChunkTicket(cx, cz, plugin);
                }
            }
        }
    }
}
