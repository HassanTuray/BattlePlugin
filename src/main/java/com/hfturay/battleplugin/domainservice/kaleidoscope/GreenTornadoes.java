package com.hfturay.battleplugin.domainservice.kaleidoscope;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.combatservice.Knockback;

/**
 * Green: the caster has Haste and the enemies Slowness, while tornadoes chase the nearest of them, pulling in those
 * close by. One that reaches an enemy throws them into the air (see Updrafts).
 */
final class GreenTornadoes implements Stage {

    private static final double HEIGHT = 6;
    /** A player's movement is their own, so the pull comes as a tug now and then rather than every tick. */
    private static final int PULL_TICKS = 4;

    private static final Particle.DustOptions LIGHT = new Particle.DustOptions(Color.fromRGB(130, 255, 90), 1.6f);
    private static final Particle.DustOptions DARK = new Particle.DustOptions(Color.fromRGB(30, 140, 50), 2.0f);

    private final KaleidoscopeEffects effects;
    private final Updrafts updrafts;
    private final List<Location> tornadoes = new ArrayList<>();

    GreenTornadoes(KaleidoscopeEffects effects, Updrafts updrafts) {
        this.effects = effects;
        this.updrafts = updrafts;
    }

    @Override
    public void start() {
        effects.during(effects.caster(), PotionEffectType.HASTE, effects.ticksLeft(), effects.ticks("haste-amplifier"));
        for (int i = 0; i < effects.ticks("tornado-count"); i++) {
            tornadoes.add(effects.floorSpot(3));
        }
    }

    @Override
    public void tick(int tick) {
        if (tick % 20 == 0) {       // again each second, for anyone who was not here when the colour came up
            for (LivingEntity enemy : effects.enemies()) {
                if (!enemy.hasPotionEffect(PotionEffectType.SLOWNESS)) {
                    effects.during(enemy, PotionEffectType.SLOWNESS, effects.ticksLeft(), effects.ticks("slowness-amplifier"));
                }
            }
        }
        Set<LivingEntity> chased = new HashSet<>();
        for (Location tornado : tornadoes) {
            chase(tornado, chased);
            act(tornado, tick);
            draw(tornado, tick);
        }
    }

    /** Toward the nearest enemy on the ground that no other tornado is after (or failing that, the nearest). */
    private void chase(Location tornado, Set<LivingEntity> chased) {
        LivingEntity prey = null;
        double best = Double.MAX_VALUE;
        for (LivingEntity enemy : effects.enemies()) {
            if (updrafts.holds(enemy)) {
                continue;
            }
            double distance = enemy.getLocation().distanceSquared(tornado) + (chased.contains(enemy) ? 1.0e6 : 0);
            if (distance < best) {
                best = distance;
                prey = enemy;
            }
        }
        if (prey == null) {
            return;
        }
        chased.add(prey);
        Vector toward = prey.getLocation().toVector().subtract(tornado.toVector()).setY(0);
        double distance = toward.length();
        if (distance > 0.05) {
            tornado.add(toward.multiply(Math.min(distance, effects.number("tornado-speed")) / distance));
        }
    }

    private void act(Location tornado, int tick) {
        double catches = effects.number("tornado-catch-radius");
        double pulls = effects.number("tornado-pull-radius");
        for (LivingEntity enemy : effects.enemies()) {
            if (updrafts.holds(enemy) || updrafts.justLanded(enemy)) {
                continue;
            }
            Location at = enemy.getLocation();
            Vector toward = tornado.toVector().subtract(at.toVector()).setY(0);
            double distance = toward.length();
            if (distance <= catches && at.getY() - tornado.getY() <= HEIGHT) {
                updrafts.lift(enemy);
            } else if (distance <= pulls && tick % PULL_TICKS == 0) {
                Knockback.add(enemy, toward.multiply(effects.number("tornado-pull") / distance));
            }
        }
    }

    private void draw(Location tornado, int tick) {
        if (tick % 2 != 0) {
            return;
        }
        for (int step = 0; step < 16; step++) {
            double up = HEIGHT * step / 15;
            double radius = 0.3 + up * 0.32;
            for (int strand = 0; strand < 3; strand++) {
                double angle = tick * 0.45 + step * 0.55 + strand * Math.PI * 2 / 3;
                effects.world().spawnParticle(Particle.DUST,
                    tornado.clone().add(Math.cos(angle) * radius, up, Math.sin(angle) * radius),
                    1, 0.05, 0.05, 0.05, 0, strand == 0 ? DARK : LIGHT);
            }
        }
        effects.world().spawnParticle(Particle.CLOUD, tornado.clone().add(0, 0.2, 0), 3, 0.5, 0.05, 0.5, 0.02);
        if (tick % 20 == 0) {
            effects.sound(tornado, Sound.ITEM_ELYTRA_FLYING, 0.5f, 1.6f);
        }
    }
}
