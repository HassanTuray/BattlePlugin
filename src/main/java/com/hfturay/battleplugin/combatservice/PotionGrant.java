package com.hfturay.battleplugin.combatservice;

import org.bukkit.Bukkit;
import org.bukkit.entity.LivingEntity;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * A potion effect one ability gave, so that ability can take back its own effect and nothing else.
 *
 * take() only removes the effect if what the entity has now is still the one given: the same level, with no more time
 * left than the given one has. If something else has since given a stronger or longer effect of the same type, that
 * one is left alone (it simply runs its course).
 */
public final class PotionGrant {
    private final LivingEntity entity;
    private final PotionEffect given;
    private final int givenAt;

    private PotionGrant(LivingEntity entity, PotionEffect given) {
        this.entity = entity;
        this.given = given;
        this.givenAt = Bukkit.getCurrentTick();
    }

    /** Gives the effect and remembers it. */
    public static PotionGrant give(LivingEntity entity, PotionEffect effect) {
        entity.addPotionEffect(effect);
        return new PotionGrant(entity, effect);
    }

    public LivingEntity entity() {
        return entity;
    }

    public PotionEffectType type() {
        return given.getType();
    }

    /** True if the effect the entity has now is still this one (not replaced by a stronger or longer one). */
    public boolean isStillOurs() {
        PotionEffect now = entity.getPotionEffect(given.getType());
        if (now == null || now.getAmplifier() != given.getAmplifier()) {
            return false;
        }
        if (given.isInfinite()) {
            return now.isInfinite();
        }
        if (now.isInfinite()) {
            return false;
        }
        int expected = given.getDuration() - (Bukkit.getCurrentTick() - givenAt);
        return now.getDuration() <= expected + 2;
    }

    /** Takes the effect back, unless something else has given a stronger or longer one since. */
    public void take() {
        if (entity.isValid() && isStillOurs()) {
            entity.removePotionEffect(given.getType());
        }
    }
}
