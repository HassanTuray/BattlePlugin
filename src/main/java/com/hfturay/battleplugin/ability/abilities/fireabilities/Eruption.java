package com.hfturay.battleplugin.ability.abilities.fireabilities;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.ability.MaximumTechnique;
import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;

/**
 * Eruption, fire's natural disaster (on the elemental item, costs chaos-cost chaos). A volcanic blast centred where the
 * caster stands: a shock of fire races out to radius blocks, hurting everyone it reaches once, throwing them back and
 * up and blinding them, while magma and other scorched blocks are hurled out and rain down around it. The caster is never
 * hurt. Every number comes from abilities.yml (Eruption section).
 */
@RequiresSettings({ "cooldown", "chaos-cost", "radius", "damage", "knockback", "lift", "blindness-ticks", "blast-ticks",
    "debris-count" })
public class Eruption extends MaximumTechnique {

    public Eruption(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Eruption");
    }

    @Override
    protected Activation cast() {
        EruptionTask.Settings settings = new EruptionTask.Settings(
            Math.max(3, Math.min(64, setting("radius"))),
            setting("damage"),
            setting("knockback"),
            setting("lift"),
            Math.max(0, settingInt("blindness-ticks")),
            Math.max(1, settingInt("blast-ticks")),
            Math.max(0, Math.min(300, settingInt("debris-count"))));

        BattlePlugin.getInstance().getAbilityScheduler().schedule(new EruptionTask(owner, this, settings));
        return Activation.USED;
    }
}
