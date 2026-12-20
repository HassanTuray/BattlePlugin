package com.hfturay.battleplugin.domainservice.kaleidoscope;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.LivingEntity;

/**
 * Blue: a snowstorm fills the dome and hurts the enemies over "snow-damage-ticks", then freezes them solid and
 * silences them for "freeze-ticks".
 */
final class BlueSnowstorm implements Stage {

    /** The storm's damage comes in this many pieces. */
    private static final int PIECES = 4;

    private final KaleidoscopeEffects effects;
    private final Map<LivingEntity, BlockDisplay> ice = new HashMap<>();
    private int thaw = 0;

    BlueSnowstorm(KaleidoscopeEffects effects) {
        this.effects = effects;
    }

    @Override
    public void start() {
        effects.sound(effects.middle(), Sound.ITEM_ELYTRA_FLYING, 4.0f, 0.5f);
    }

    @Override
    public void tick(int tick) {
        snow();
        int gap = Math.max(1, effects.ticks("snow-damage-ticks") / PIECES);
        if (tick > 0 && tick % gap == 0 && tick <= gap * PIECES) {
            for (LivingEntity enemy : effects.enemies()) {
                effects.hurt(enemy, effects.number("snow-damage") / PIECES);
            }
        }
        if (tick == gap * PIECES) {
            freeze(tick);
        }
        if (tick % 30 == 0) {
            effects.sound(effects.middle(), Sound.WEATHER_RAIN, 2.0f, 0.5f);
        }
        hold(tick);
    }

    private void freeze(int tick) {
        int ticks = effects.ticks("freeze-ticks");
        thaw = tick + ticks;
        for (LivingEntity enemy : effects.enemies()) {
            effects.stun(enemy, ticks);
            effects.silence(enemy, ticks);
            float size = (float) Math.max(enemy.getHeight(), enemy.getWidth()) + 0.3f;
            ice.put(enemy, Props.cube(enemy.getLocation().add(0, enemy.getHeight() / 2, 0), Material.ICE, size, 0, 0, 0));
            effects.sound(enemy.getLocation(), Sound.BLOCK_GLASS_BREAK, 1.5f, 0.6f);
        }
    }

    /** Keeps the frost on the frozen, just short of the point where the game would hurt them for it. */
    private void hold(int tick) {
        ice.entrySet().removeIf(entry -> {
            LivingEntity frozen = entry.getKey();
            if (tick < thaw && frozen.isValid() && !frozen.isDead()) {
                frozen.setFreezeTicks(frozen.getMaxFreezeTicks() - 1);
                entry.getValue().teleport(Props.flat(frozen.getLocation().add(0, frozen.getHeight() / 2, 0)));
                return false;
            }
            entry.getValue().remove();
            return true;
        });
    }

    private void snow() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < 40; i++) {
            Location at = effects.floorSpot(1);
            at.add(0, random.nextDouble(Math.max(1, Math.min(12, effects.roof(at.getX(), at.getZ())))), 0);
            effects.world().spawnParticle(Particle.SNOWFLAKE, at, 6, 1.2, 1.2, 1.2, 0.08);
        }
        for (LivingEntity enemy : effects.enemies()) {
            effects.world().spawnParticle(Particle.SNOWFLAKE, enemy.getEyeLocation(), 8, 2, 1.5, 2, 0.15);
        }
    }

    @Override
    public void end() {
        ice.values().forEach(BlockDisplay::remove);
        ice.clear();
    }
}
