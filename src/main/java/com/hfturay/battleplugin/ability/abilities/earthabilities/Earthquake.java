package com.hfturay.battleplugin.ability.abilities.earthabilities;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.ability.MaximumTechnique;
import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;

/**
 * Earthquake, earth's natural disaster (on the elemental item, costs chaos-cost chaos). Jagged pillars of earth burst
 * out of the ground, spreading from the caster to radius blocks. The screens of the caster and of everyone caught in it
 * shake, and everyone the quake reaches takes damage once and is thrown back (knockback) and up (lift). It reaches anyone no more than "height" blocks off the ground, and anyone lower than that
 * relative to the caster (below them too, down to radius blocks). Every number comes from abilities.yml (Earthquake
 * section).
 */
@RequiresSettings({ "cooldown", "chaos-cost", "damage", "radius", "height", "spread-ticks", "duration-ticks",
    "spike-height", "spike-spacing", "shake", "caster-shake", "knockback", "lift" })
public class Earthquake extends MaximumTechnique {

    public Earthquake(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Earthquake");
    }

    @Override
    protected Activation cast() {
        EarthquakeTask.Settings settings = new EarthquakeTask.Settings(
            setting("damage"),
            Math.max(4, Math.min(64, setting("radius"))),
            Math.max(0, setting("height")),
            Math.max(1, settingInt("spread-ticks")),
            Math.max(1, settingInt("duration-ticks")),
            Math.max(2, Math.min(16, settingInt("spike-height"))),
            Math.max(3, setting("spike-spacing")),
            Math.max(0, Math.min(20, setting("shake"))),
            Math.max(0, Math.min(20, setting("caster-shake"))),
            setting("knockback"),
            setting("lift"));

        BattlePlugin.getInstance().getAbilityScheduler().schedule(new EarthquakeTask(owner, this, settings));
        return Activation.USED;
    }
}
