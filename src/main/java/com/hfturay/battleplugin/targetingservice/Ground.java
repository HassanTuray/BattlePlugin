package com.hfturay.battleplugin.targetingservice;

import org.bukkit.World;
import org.bukkit.block.Block;

/** Finding the ground under a spot, for things that lie along it (boost pads, trails of fire). */
public final class Ground {
    private Ground() { }

    /**
     * The top of the ground at (x, z) within reach of height y: a block up, or four down. Null if there is nothing to
     * lie on there (a gap). The caller compares the height with y to tell a wall from a step.
     */
    public static Double topAt(World world, double x, double z, double y) {
        int blockX = (int) Math.floor(x);
        int blockZ = (int) Math.floor(z);
        for (int blockY = (int) Math.floor(y + 1.01); blockY >= (int) Math.floor(y) - 4; blockY--) {
            Block block = world.getBlockAt(blockX, blockY, blockZ);
            if (!block.isPassable()) {
                return block.getBoundingBox().getMaxY();
            }
        }
        return null;
    }
}
