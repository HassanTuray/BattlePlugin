package com.hfturay.battleplugin.commandservice;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.ability.abilities.airabilities.AirDome;
import com.hfturay.battleplugin.ability.abilities.airabilities.SonicBoom;
import com.hfturay.battleplugin.ability.abilities.airabilities.Typhoon;
import com.hfturay.battleplugin.ability.abilities.earthabilities.EarthDome;
import com.hfturay.battleplugin.ability.abilities.earthabilities.Earthquake;
import com.hfturay.battleplugin.ability.abilities.earthabilities.StubbornEarth;
import com.hfturay.battleplugin.ability.abilities.fireabilities.BlastOff;
import com.hfturay.battleplugin.ability.abilities.fireabilities.Eruption;
import com.hfturay.battleplugin.ability.abilities.fireabilities.MajesticDestroyerFlame;
import com.hfturay.battleplugin.ability.abilities.waterabilities.Tsunami;
import com.hfturay.battleplugin.ability.abilities.waterabilities.WaterBarrage;
import com.hfturay.battleplugin.ability.abilities.waterabilities.WaterPrison;

/**
 * The elements, and the abilities (all on the elemental item, the blaze rod) that make up each one. /element gives or
 * takes a whole element at once (/load water me, /remove water me). A new elemental ability goes in its element's list here.
 */
final class Elements {
    private Elements() { }

    private static final Map<String, List<Class<? extends Ability>>> ALL = new LinkedHashMap<>();

    static {
        ALL.put("water", List.of(WaterPrison.class, WaterBarrage.class, Tsunami.class));
        ALL.put("earth", List.of(EarthDome.class, StubbornEarth.class, Earthquake.class));
        ALL.put("fire", List.of(BlastOff.class, MajesticDestroyerFlame.class, Eruption.class));
        ALL.put("air", List.of(AirDome.class, SonicBoom.class, Typhoon.class));
    }

    /** The abilities of the element with this name (any case), or null if there is no such element. */
    static List<Class<? extends Ability>> of(String name) {
        return ALL.get(name.toLowerCase(Locale.ROOT));
    }

    static List<String> names() {
        return List.copyOf(ALL.keySet());
    }
}
