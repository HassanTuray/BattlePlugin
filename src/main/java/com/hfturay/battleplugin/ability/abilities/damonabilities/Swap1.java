package com.hfturay.battleplugin.ability.abilities.damonabilities;

import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;

/** Swaps the caster with Clone 1. */
@RequiresSettings({ "cooldown" })
public class Swap1 extends SwapClone {

    public Swap1(BattlePlayer owner) {
        super(owner, 1);
    }
}
