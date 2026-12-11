package com.hfturay.battleplugin.ability.abilities.domainabilities;

import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.domainservice.funhouse.FunhouseGame;

/**
 * Let it roll: lent to the caster of Domain: Funhouse for as long as it lasts. Throws the five dice. It is the one
 * ability that works while the caster is silenced (everyone, the caster too, is silenced while waiting for a roll).
 */
public class LetItRoll extends Ability {

    public LetItRoll(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Let it roll");
        this.markTemporary();           // lent for the domain, never saved
    }

    @Override
    protected boolean ignoresSilence() {
        return true;
    }

    @Override
    protected String blockedReason() {
        FunhouseGame game = FunhouseGame.of(owner.getPlayer().getUniqueId());
        return game == null ? "Only inside your Funhouse" : game.rollBlockedReason();
    }

    @Override
    protected Activation onActivate() {
        FunhouseGame game = FunhouseGame.of(owner.getPlayer().getUniqueId());
        return game != null && game.roll() ? Activation.USED_NO_COOLDOWN : Activation.FAILED;
    }
}
