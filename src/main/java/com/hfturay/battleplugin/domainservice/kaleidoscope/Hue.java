package com.hfturay.battleplugin.domainservice.kaleidoscope;

import org.bukkit.Color;
import org.bukkit.Material;

import net.kyori.adventure.text.format.TextColor;

/** The seven colours of Kaleidoscope, in the order it turns through them. */
enum Hue {
    RED("Red", Material.RED_CONCRETE, Color.fromRGB(230, 45, 45)),
    ORANGE("Orange", Material.ORANGE_CONCRETE, Color.fromRGB(245, 135, 20)),
    YELLOW("Yellow", Material.YELLOW_CONCRETE, Color.fromRGB(250, 215, 45)),
    GREEN("Green", Material.LIME_CONCRETE, Color.fromRGB(95, 215, 45)),
    BLUE("Blue", Material.LIGHT_BLUE_CONCRETE, Color.fromRGB(90, 185, 245)),
    INDIGO("Indigo", Material.BLUE_CONCRETE, Color.fromRGB(70, 55, 190)),
    PURPLE("Purple", Material.PURPLE_CONCRETE, Color.fromRGB(150, 50, 200));

    final String title;
    final Material block;
    final Color color;

    Hue(String title, Material block, Color color) {
        this.title = title;
        this.block = block;
        this.color = color;
    }

    TextColor text() {
        return TextColor.color(color.asRGB());
    }
}
