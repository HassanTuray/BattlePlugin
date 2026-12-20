package com.hfturay.battleplugin.battleplayer;

import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

/**
 * A clone casting its owner's move. Everything that belongs to a person (who gets the credit, chaos, messages) is still
 * the real player; only the place and direction the move comes from are the clone's.
 *
 * Its hits are the player's times damage-multiplier, but a multiplier never takes a hit below half a heart (a hit that
 * was already smaller than that stays as it is).
 */
public final class CloneCaster extends BattlePlayer {
    /** Health points: half a heart. */
    private static final double HALF_A_HEART = 1.0;

    private final LivingEntity clone;
    private final double damageMultiplier;

    public CloneCaster(Player owner, LivingEntity clone, double damageMultiplier) {
        super(owner, false);
        this.clone = clone;
        this.damageMultiplier = damageMultiplier;
    }

    @Override
    public double scaleDamage(double amount) {
        return Math.max(amount * damageMultiplier, Math.min(amount, HALF_A_HEART));
    }

    @Override
    public LivingEntity body() {
        return clone;
    }

    @Override
    public boolean isClone() {
        return true;
    }
}
