package com.hfturay.battleplugin.ability.abilities.airabilities;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.ability.MaximumTechnique;
import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;

/**
 * Typhoon, air's natural disaster (on the elemental item, costs chaos-cost chaos). A great spiral of wind stands on the
 * caster and moves with them for duration-ticks. Everyone within radius blocks of it (and within height blocks up or
 * down) is drawn in towards it and swirled round it until they have been close for fling-delay-ticks, when they are
 * flung out again (and left alone for fling-free-ticks before the wind takes them again). They are hurt every damage-interval-ticks: damage if they are
 * damage-distance or more away from the caster, near-damage if they are closer. The caster is never affected. Every
 * number comes from abilities.yml (Typhoon section).
 */
@RequiresSettings({ "cooldown", "chaos-cost", "radius", "height", "duration-ticks", "damage", "near-damage",
    "damage-distance", "damage-interval-ticks", "pull", "swirl", "lift", "core-radius", "fling-radius", "fling-delay-ticks", "fling-speed", "fling-lift",
    "fling-free-ticks" })
public class Typhoon extends MaximumTechnique {

    public Typhoon(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Typhoon");
    }

    @Override
    protected Activation cast() {
        TyphoonTask.Settings settings = new TyphoonTask.Settings(
            Math.max(5, Math.min(100, setting("radius"))),
            Math.max(3, Math.min(100, setting("height"))),
            Math.max(1, settingInt("duration-ticks")),
            setting("damage"),
            setting("near-damage"),
            setting("damage-distance"),
            Math.max(1, settingInt("damage-interval-ticks")),
            Math.max(0, setting("pull")),
            Math.max(0, setting("swirl")),
            setting("lift"),
            Math.max(0, setting("core-radius")),
            Math.max(0, setting("fling-radius")),
            Math.max(0, settingInt("fling-delay-ticks")),
            Math.max(0, setting("fling-speed")),
            setting("fling-lift"),
            Math.max(0, settingInt("fling-free-ticks")));

        BattlePlugin.getInstance().getAbilityScheduler().schedule(new TyphoonTask(owner, this, settings));
        return Activation.USED;
    }
}
