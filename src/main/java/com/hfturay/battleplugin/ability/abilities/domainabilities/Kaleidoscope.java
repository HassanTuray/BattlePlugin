package com.hfturay.battleplugin.ability.abilities.domainabilities;

import java.util.HashMap;
import java.util.Map;

import org.bukkit.Material;

import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.domainservice.DomainService;
import com.hfturay.battleplugin.domainservice.kaleidoscope.KaleidoscopeEffects;

/**
 * Domain: Kaleidoscope (on the amethyst shard). A dome that turns through the seven colours of the rainbow, each with
 * its own effect (see KaleidoscopeEffects and the classes beside it). It ends after "rotations" full turns. The sun
 * and moon are drawn by the Kaleidoscope resource pack (resourcepack/kaleidoscope).
 *
 * Every number comes from abilities.yml (Kaleidoscope section), read when it is cast.
 */
@RequiresSettings({ "cooldown", "chaos-cost", "radius", "thickness", "form-ticks",
    "phase-ticks", "rotations", "paint-ticks", "mist-density",
    "regen-ticks", "regen-amplifier", "apple-interval-ticks", "apple-damage", "apple-stun-ticks", "apple-hit-radius",
    "apple-size",
    "meteor-count", "meteor-volleys", "meteor-speed", "meteor-size", "meteor-radius", "meteor-damage", "flame-radius",
    "flame-damage", "flame-ticks",
    "sun-height", "sun-size", "sun-fuse-ticks", "sun-damage", "sun-blast-damage", "sun-weakness-ticks",
    "sun-blindness-ticks",
    "haste-amplifier", "slowness-amplifier", "tornado-count", "tornado-speed", "tornado-pull", "tornado-pull-radius",
    "tornado-catch-radius", "tornado-lift-ticks", "tornado-lift-amplifier", "tornado-fall-damage",
    "snow-damage", "snow-damage-ticks", "freeze-ticks",
    "water-height", "poison-amplifier", "water-slowness-amplifier",
    "night-effect-ticks", "moon-height", "moon-size", "beam-damage", "beam-width", "beam-range" })
public class Kaleidoscope extends DomainAbility {

    public Kaleidoscope(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Domain: Kaleidoscope");
    }

    @Override
    protected DomainService.Spec buildSpec() {
        Map<String, Double> numbers = new HashMap<>();
        for (String name : Kaleidoscope.class.getAnnotation(RequiresSettings.class).value()) {
            numbers.put(name, setting(name));
        }
        int seven = 7;      // the colours of the rainbow
        int duration = Math.max(20, settingInt("phase-ticks")) * seven * Math.max(1, settingInt("rotations"));

        return new DomainService.Spec("Kaleidoscope", setting("radius"), setting("thickness"),
            settingInt("form-ticks"), duration, Material.RED_CONCRETE,
            (int) tuning().number(getId(), "night-vision-amplifier", 0), null, new KaleidoscopeEffects(owner, numbers));
    }
}
