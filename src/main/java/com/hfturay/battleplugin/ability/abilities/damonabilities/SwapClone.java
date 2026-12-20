package com.hfturay.battleplugin.ability.abilities.damonabilities;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;

/** Trades places with one of your clones. Swap1 and Swap2 each have their own section in abilities.yml. */
@RequiresSettings({ "cooldown" })
public abstract class SwapClone extends Ability {
    private final int number;

    protected SwapClone(BattlePlayer owner, int number) {
        super(owner);
        this.number = number;

        this.setDisplayName("Swap " + number);
    }

    @Override
    protected String blockedReason() {
        boolean out = BattlePlugin.getInstance().getCloneService().isOut(owner.getPlayer().getUniqueId(), number);
        return out ? null : "Clone " + number + " is not out";
    }

    @Override
    protected Activation onActivate() {
        return BattlePlugin.getInstance().getCloneService().swap(owner, number) ? Activation.USED : Activation.FAILED;
    }
}
