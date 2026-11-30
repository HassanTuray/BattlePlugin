package com.hfturay.battleplugin.visualservice;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import com.hfturay.battleplugin.BattlePlugin;

/**
 * A bright white plus sign that flashes where something explodes: a vertical and a horizontal bar, each a flat white
 * block display that always turns to face whoever is looking, so everyone sees a "+". It appears at full size and
 * shrinks away to nothing over a few ticks (the client smooths the shrinking), with a firework flash behind it.
 */
public final class PlusFlash {
    private PlusFlash() {}

    private static final BlockData WHITE = Material.WHITE_CONCRETE.createBlockData();
    /** How long it takes to shrink away, in ticks. */
    private static final int SHRINK_TICKS = 6;
    /** The bars' thickness, as a share of the plus's size. */
    private static final float BAR = 0.18f;

    /** Flashes a plus `size` blocks tall and wide, centred on `at`. */
    public static void at(Location at, double size) {
        World world = at.getWorld();
        Plugin plugin = BattlePlugin.getInstance();
        if (world == null || plugin == null) {
            return;
        }
        float length = (float) size;
        float thick = length * BAR;

        List<BlockDisplay> bars = new ArrayList<>(2);
        bars.add(bar(at, length, thick));      // across
        bars.add(bar(at, thick, length));      // up and down
        world.spawnParticle(Particle.FLASH, at, 1);

        // next tick: shrink to nothing (smoothly, over SHRINK_TICKS); then remove
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            for (BlockDisplay display : bars) {
                if (display.isValid()) {
                    display.setInterpolationDelay(0);
                    display.setInterpolationDuration(SHRINK_TICKS);
                    display.setTransformation(centred(0, 0));
                }
            }
        }, 2L);
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            for (BlockDisplay display : bars) {
                display.remove();
            }
        }, 2L + SHRINK_TICKS + 1);
    }

    /** One flat white bar, `width` by `height` blocks, facing the viewer, centred on the spot. */
    private static BlockDisplay bar(Location at, float width, float height) {
        Location flat = new Location(at.getWorld(), at.getX(), at.getY(), at.getZ());
        return at.getWorld().spawn(flat, BlockDisplay.class, display -> {
            display.setBlock(WHITE);
            display.setBillboard(Display.Billboard.CENTER);
            display.setBrightness(new Display.Brightness(15, 15));
            display.setShadowRadius(0f);
            display.setPersistent(false);
            display.setTransformation(centred(width, height));
        });
    }

    /** A block squashed to width x height x (almost nothing), with its middle on the entity. */
    private static Transformation centred(float width, float height) {
        float depth = 0.01f;
        return new Transformation(new Vector3f(-width / 2, -height / 2, -depth / 2), new AxisAngle4f(),
            new Vector3f(width, height, depth), new AxisAngle4f());
    }
}
