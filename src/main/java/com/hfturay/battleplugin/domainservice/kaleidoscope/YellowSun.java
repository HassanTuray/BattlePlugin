package com.hfturay.battleplugin.domainservice.kaleidoscope;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.potion.PotionEffectType;

/**
 * Yellow: a sun swells up over the middle of the dome, burning every enemy once a second. When its fuse runs out it
 * explodes, hurting, weakening and blinding them all.
 */
final class YellowSun implements Stage {

    private static final int GROW_STEP = 4;

    private final KaleidoscopeEffects effects;
    private ItemDisplay sun;
    private Location at;

    YellowSun(KaleidoscopeEffects effects) {
        this.effects = effects;
    }

    @Override
    public void start() {
        at = effects.middle().add(0, effects.number("sun-height"), 0);
        sun = Props.orb(at, Props.SUN_MODEL, 1f);
        effects.sound(at, Sound.BLOCK_BEACON_ACTIVATE, 6.0f, 0.6f);
    }

    @Override
    public void tick(int tick) {
        if (sun == null) {
            return;
        }
        int fuse = Math.max(1, effects.ticks("sun-fuse-ticks"));
        float size = (float) effects.number("sun-size");
        if (tick % GROW_STEP == 1) {
            float grown = 1f + (size - 1f) * Math.min(1f, (tick + GROW_STEP) / (float) fuse);
            sun.setInterpolationDelay(0);
            sun.setInterpolationDuration(GROW_STEP);
            sun.setTransformation(Props.scaled(grown, tick * 0.03f));
        }
        if (tick % 2 == 0) {
            double out = size * 0.35 * Math.min(1.0, tick / (double) fuse) + 0.5;
            effects.world().spawnParticle(Particle.FLAME, at, 30, out, out, out, 0.05, null, true);
        }
        if (tick > 0 && tick % 20 == 0 && tick < fuse) {
            for (LivingEntity enemy : effects.enemies()) {
                effects.hurt(enemy, effects.number("sun-damage"));
            }
            effects.sound(at, Sound.BLOCK_FIRE_EXTINGUISH, 4.0f, 0.5f);
        }
        if (tick >= fuse) {
            explode();
        }
    }

    private void explode() {
        effects.world().spawnParticle(Particle.EXPLOSION_EMITTER, at, 8, 4, 3, 4, 0, null, true);
        effects.world().spawnParticle(Particle.FLAME, at, 600, 0.5, 0.5, 0.5, 1.2, null, true);
        effects.world().spawnParticle(Particle.FLASH, at, 4, 2, 2, 2, 0, null, true);
        effects.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 8.0f, 0.5f);
        for (LivingEntity enemy : effects.enemies()) {
            effects.hurt(enemy, effects.number("sun-blast-damage"));
            KaleidoscopeEffects.afflict(enemy, PotionEffectType.WEAKNESS, effects.ticks("sun-weakness-ticks"), 0);
            KaleidoscopeEffects.afflict(enemy, PotionEffectType.BLINDNESS, effects.ticks("sun-blindness-ticks"), 0);
        }
        end();
    }

    @Override
    public void end() {
        if (sun != null) {
            sun.remove();
            sun = null;
        }
    }
}
