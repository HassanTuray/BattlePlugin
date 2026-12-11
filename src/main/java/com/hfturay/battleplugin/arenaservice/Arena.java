package com.hfturay.battleplugin.arenaservice;

import java.io.File;
import java.io.IOException;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Where the arena is: a circle of `radius` blocks round (centerX, centerZ) in one world. Its quartz floor is
 * `floorThickness` blocks deep, just under floorTop (the height people stand at). Round it is a barrier wall
 * `wallThickness` blocks thick, from the bottom of the floor to the top of the world.
 *
 * Kept in plugins/BattlePlugin/arena.yml, which only the plugin writes (/arena build saves it).
 */
public record Arena(String world, int centerX, int floorTop, int centerZ, int radius, int floorThickness,
                    int wallThickness) {

    public static final int DEFAULT_RADIUS = 75;
    public static final int DEFAULT_FLOOR = 5;
    public static final int DEFAULT_WALL = 3;

    /** An arena centred on the block someone stands in: the floor goes under their feet. */
    public static Arena at(Location feet) {
        return at(feet, DEFAULT_RADIUS);
    }

    /** The same, with a radius of its own. */
    public static Arena at(Location feet, int radius) {
        return new Arena(feet.getWorld().getName(), feet.getBlockX(), feet.getBlockY(), feet.getBlockZ(),
            radius, DEFAULT_FLOOR, DEFAULT_WALL);
    }

    public World bukkitWorld() {
        return Bukkit.getWorld(world);
    }

    /** The lowest layer of the floor (and of the wall). */
    public int floorBottom() {
        return floorTop - floorThickness;
    }

    /** The middle of the floor, standing on it. */
    public Location center() {
        World w = bukkitWorld();
        return w == null ? null : new Location(w, centerX + 0.5, floorTop, centerZ + 0.5);
    }

    /** Horizontal distance squared from the middle of the centre block to the middle of this block. */
    private double blockDistanceSq(int x, int z) {
        double dx = x - centerX;
        double dz = z - centerZ;
        return dx * dx + dz * dz;
    }

    /** True if the column at (x, z) is inside the circle (floor and open space). */
    public boolean insideColumn(int x, int z) {
        return blockDistanceSq(x, z) <= (double) radius * radius;
    }

    /** True if the column at (x, z) is part of the wall ring. */
    public boolean wallColumn(int x, int z) {
        double distanceSq = blockDistanceSq(x, z);
        double outer = radius + wallThickness;
        return distanceSq > (double) radius * radius && distanceSq <= outer * outer;
    }

    /** True if someone here is inside the arena (inside the circle, at any height, in its world). */
    public boolean inside(Location at) {
        if (at == null || at.getWorld() == null || !at.getWorld().getName().equals(world)) {
            return false;
        }
        double dx = at.getX() - (centerX + 0.5);
        double dz = at.getZ() - (centerZ + 0.5);
        return dx * dx + dz * dz <= (double) radius * radius;
    }

    public boolean isFloor(Block block) {
        return block.getWorld().getName().equals(world) && block.getY() >= floorBottom() && block.getY() < floorTop
            && insideColumn(block.getX(), block.getZ());
    }

    public boolean isWall(Block block) {
        return block.getWorld().getName().equals(world) && block.getY() >= floorBottom()
            && wallColumn(block.getX(), block.getZ());
    }

    // ---- arena.yml ----

    /** The saved arena, or null if there is none (or it cannot be read). */
    public static Arena load(File file, Logger logger) {
        if (!file.exists()) {
            return null;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        String world = yaml.getString("world");
        if (world == null || !yaml.contains("center-x") || !yaml.contains("floor-top") || !yaml.contains("center-z")) {
            logger.warning("arena.yml is missing world, center-x, floor-top or center-z; no arena is set");
            return null;
        }
        return new Arena(world, yaml.getInt("center-x"), yaml.getInt("floor-top"), yaml.getInt("center-z"),
            Math.max(1, yaml.getInt("radius", DEFAULT_RADIUS)),
            Math.max(1, yaml.getInt("floor-thickness", DEFAULT_FLOOR)),
            Math.max(1, yaml.getInt("wall-thickness", DEFAULT_WALL)));
    }

    public boolean save(File file, Logger logger) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().setHeader(java.util.List.of(
            "The arena, written by /arena build. People stand at floor-top; the floor is the floor-thickness",
            "blocks under it. Players cannot leave the circle, and nobody but creative players can break its",
            "floor or barrier wall."));
        yaml.set("world", world);
        yaml.set("center-x", centerX);
        yaml.set("floor-top", floorTop);
        yaml.set("center-z", centerZ);
        yaml.set("radius", radius);
        yaml.set("floor-thickness", floorThickness);
        yaml.set("wall-thickness", wallThickness);
        try {
            yaml.save(file);
            return true;
        } catch (IOException e) {
            logger.log(Level.WARNING, "Could not save arena.yml", e);
            return false;
        }
    }
}
