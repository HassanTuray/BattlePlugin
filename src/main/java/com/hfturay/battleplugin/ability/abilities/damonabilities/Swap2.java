package com.hfturay.battleplugin.ability.abilities.damonabilities;

import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;

/** Swaps the caster with Clone 2. */
@RequiresSettings({ "cooldown" })
public class Swap2 extends SwapClone {

    public Swap2(BattlePlayer owner) {
        super(owner, 2);
    }
}
