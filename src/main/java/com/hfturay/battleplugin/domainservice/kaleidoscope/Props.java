package com.hfturay.battleplugin.domainservice.kaleidoscope;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * The display entities the domain shows (apples, meteors, the sun and moon, ice). They are made here, not through the
 * VisualService, so that the domain's many apples do not use up the cap other moves share. None is ever saved with the
 * world.
 */
final class Props {
    private Props() { }

    /** The custom model numbers the Kaleidoscope resource pack draws as the sun and the moon. */
    static final int SUN_MODEL = 7001;
    static final int MOON_MODEL = 7002;

    static ItemDisplay item(Location at, ItemStack stack, float size, Display.Billboard billboard) {
        return at.getWorld().spawn(flat(at), ItemDisplay.class, display -> {
            display.setItemStack(stack);
            display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            display.setBillboard(billboard);
            display.setTransformation(scaled(size, 0));
            common(display);
        });
    }

    /**
     * A sun or moon: an item the Kaleidoscope pack turns into a ball one block across (scale it up for size). Without
     * the pack it shows as a giant heart of the sea.
     */
    static ItemDisplay orb(Location at, int model, float size) {
        ItemStack stack = new ItemStack(Material.HEART_OF_THE_SEA);
        ItemMeta meta = stack.getItemMeta();
        meta.setCustomModelData(model);
        stack.setItemMeta(meta);
        return at.getWorld().spawn(flat(at), ItemDisplay.class, display -> {
            display.setItemStack(stack);
            display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            display.setTransformation(scaled(size, 0));
            common(display);
        });
    }

    /** A cube of this block, this big, centred (x, y, z) from the entity. */
    static BlockDisplay cube(Location at, Material material, float size, float x, float y, float z) {
        return at.getWorld().spawn(flat(at), BlockDisplay.class, display -> {
            display.setBlock(material.createBlockData());
            display.setTransformation(new Transformation(
                new Vector3f(x - size / 2, y - size / 2, z - size / 2), new Quaternionf(),
                new Vector3f(size, size, size), new Quaternionf()));
            common(display);
        });
    }

    /** An item's transformation at this size, turned `spin` radians round the upright axis. */
    static Transformation scaled(float size, float spin) {
        return new Transformation(new Vector3f(), new Quaternionf().rotationY(spin),
            new Vector3f(size, size, size), new Quaternionf());
    }

    /** The location with no rotation of its own. */
    static Location flat(Location at) {
        return new Location(at.getWorld(), at.getX(), at.getY(), at.getZ(), 0f, 0f);
    }

    static void common(Display display) {
        display.setBrightness(new Display.Brightness(15, 15));
        display.setTeleportDuration(1);
        display.setInterpolationDuration(1);
        display.setViewRange(4f);
        display.setShadowRadius(0f);
        display.setPersistent(false);
    }
}
