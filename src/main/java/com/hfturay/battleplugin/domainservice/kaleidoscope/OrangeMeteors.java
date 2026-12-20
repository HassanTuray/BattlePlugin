package com.hfturay.battleplugin.domainservice.kaleidoscope;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

/**
 * Orange: large meteors come down together at random places. One explodes when it reaches an enemy or a surface,
 * hurting every enemy round it, and leaves a circle of flames behind (see Flames).
 */
final class OrangeMeteors implements Stage {

    private static final double HIGHEST = 21;
    /** The first volley comes this long after orange does. */
    private static final int FIRST_TICK = 10;

    private static final class Meteor {
        final List<BlockDisplay> parts = new ArrayList<>();
        final Location at;
        final Vector step;

        Meteor(Location at, Vector step) {
            this.at = at;
            this.step = step;
        }

        void remove() {
            parts.forEach(BlockDisplay::remove);
        }
    }

    private final KaleidoscopeEffects effects;
    private final Flames flames;
    private final List<Meteor> meteors = new ArrayList<>();

    OrangeMeteors(KaleidoscopeEffects effects, Flames flames) {
        this.effects = effects;
        this.flames = flames;
    }

    @Override
    public void tick(int tick) {
        int volleys = Math.max(1, effects.ticks("meteor-volleys"));
        int gap = Math.max(1, effects.ticks("phase-ticks") / volleys);
        if (tick >= FIRST_TICK && (tick - FIRST_TICK) % gap == 0 && (tick - FIRST_TICK) / gap < volleys) {
            for (int i = 0; i < effects.ticks("meteor-count"); i++) {
                launch();
            }
        }

        double size = effects.number("meteor-size");
        Iterator<Meteor> falling = meteors.iterator();
        while (falling.hasNext()) {
            Meteor meteor = falling.next();
            meteor.at.add(meteor.step);
            effects.world().spawnParticle(Particle.FLAME, meteor.at, 25, size / 3, size / 3, size / 3, 0.03, null, true);
            effects.world().spawnParticle(Particle.LARGE_SMOKE, meteor.at, 6, size / 4, size / 4, size / 4, 0.02, null, true);
            if (hasHit(meteor, size)) {
                explode(meteor.at);
                meteor.remove();
                falling.remove();
            } else {
                meteor.parts.forEach(part -> part.teleport(meteor.at));
            }
        }
    }

    private void launch() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        Location target = effects.floorSpot(3);
        double height = Math.max(6, Math.min(HIGHEST, effects.roof(target.getX(), target.getZ()) - 3));
        // it comes in at a slant, from the middle's side of the target so that it starts inside the dome
        Vector inward = effects.middle().toVector().subtract(target.toVector()).setY(0).multiply(0.35);
        Location from = target.clone().add(inward).add(0, height, 0);
        Vector step = target.toVector().subtract(from.toVector()).normalize().multiply(effects.number("meteor-speed"));

        float size = (float) effects.number("meteor-size");
        Meteor meteor = new Meteor(from, step);
        meteor.parts.add(Props.cube(from, Material.MAGMA_BLOCK, size * 0.8f, 0, 0, 0));
        Material[] rock = { Material.BLACKSTONE, Material.MAGMA_BLOCK, Material.NETHERRACK };
        float reach = size * 0.33f;
        for (int i = 0; i < 7; i++) {
            meteor.parts.add(Props.cube(from, rock[i % rock.length], size * (0.35f + random.nextFloat() * 0.25f),
                (random.nextFloat() * 2 - 1) * reach, (random.nextFloat() * 2 - 1) * reach,
                (random.nextFloat() * 2 - 1) * reach));
        }
        meteors.add(meteor);
        effects.sound(from, Sound.ENTITY_BLAZE_SHOOT, 3.0f, 0.5f);
    }

    private boolean hasHit(Meteor meteor, double size) {
        Location at = meteor.at;
        if (at.getY() - size / 2 <= effects.floorY() || !effects.domain().contains(at)
            || at.getBlock().getType().isSolid()) {
            return true;
        }
        for (LivingEntity enemy : effects.enemies()) {
            if (KaleidoscopeEffects.middleOf(enemy).distance(at.toVector()) <= size / 2 + 0.6) {
                return true;
            }
        }
        return false;
    }

    private void explode(Location at) {
        double radius = effects.number("meteor-radius");
        effects.world().spawnParticle(Particle.EXPLOSION_EMITTER, at, 4, radius / 4, 1, radius / 4, 0, null, true);
        effects.world().spawnParticle(Particle.FLAME, at, 200, 0.5, 0.5, 0.5, 0.5, null, true);
        effects.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 5.0f, 0.6f);
        for (LivingEntity enemy : effects.enemies()) {
            if (KaleidoscopeEffects.middleOf(enemy).distance(at.toVector()) <= radius) {
                effects.hurt(enemy, effects.number("meteor-damage"));
            }
        }
        Location ground = at.clone();
        ground.setY(effects.floorY());
        flames.light(ground);
    }

    @Override
    public void end() {
        meteors.forEach(Meteor::remove);
        meteors.clear();
    }
}
