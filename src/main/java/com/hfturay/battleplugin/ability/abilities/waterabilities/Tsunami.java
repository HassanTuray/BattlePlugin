package com.hfturay.battleplugin.ability.abilities.waterabilities;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.ability.MaximumTechnique;
import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;

/**
 * Tsunami, water's natural disaster (on the elemental item, costs chaos-cost chaos). A curling wave of real water,
 * width wide, height tall and depth thick, rises in front of the caster, rolls travel blocks the way they face and
 * then crashes down. Anyone else inside the water is hurt every damage-interval-ticks and carried along. Every number
 * comes from abilities.yml (Tsunami section).
 */
@RequiresSettings({ "cooldown", "chaos-cost", "damage", "damage-interval-ticks", "width", "height", "depth", "travel",
    "ticks-per-block", "push" })
public class Tsunami extends MaximumTechnique {

    public Tsunami(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Tsunami");
    }

    @Override
    protected Activation cast() {
        TsunamiTask.Settings settings = new TsunamiTask.Settings(
            setting("damage"),
            Math.max(1, settingInt("damage-interval-ticks")),
            Math.max(3, Math.min(48, settingInt("width"))),
            Math.max(3, Math.min(32, settingInt("height"))),
            Math.max(3, Math.min(32, settingInt("depth"))),
            Math.max(1, Math.min(64, settingInt("travel"))),
            Math.max(1, settingInt("ticks-per-block")),
            setting("push"));

        BattlePlugin.getInstance().getAbilityScheduler().schedule(new TsunamiTask(owner, this, settings));
        return Activation.USED;
    }
}
