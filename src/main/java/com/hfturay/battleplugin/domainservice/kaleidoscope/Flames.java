package com.hfturay.battleplugin.domainservice.kaleidoscope;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.LivingEntity;

/**
 * The circles of fire the meteors leave. They burn for "flame-ticks", even after orange has gone, and hurt each enemy
 * standing in any of them once a second.
 */
final class Flames {

    private static final class Circle {
        final Location middle;
        int left;

        Circle(Location middle, int left) {
            this.middle = middle;
            this.left = left;
        }
    }

    private final KaleidoscopeEffects effects;
    private final List<Circle> circles = new ArrayList<>();
    private int tick = 0;

    Flames(KaleidoscopeEffects effects) {
        this.effects = effects;
    }

    void light(Location middle) {
        circles.add(new Circle(middle, effects.ticks("flame-ticks")));
    }

    void tick() {
        tick++;
        circles.removeIf(circle -> --circle.left <= 0);
        if (circles.isEmpty()) {
            return;
        }
        double radius = effects.number("flame-radius");
        if (tick % 4 == 0) {
            circles.forEach(circle -> draw(circle.middle, radius));
        }
        if (tick % 20 == 0) {
            for (LivingEntity enemy : effects.enemies()) {
                if (circles.stream().anyMatch(circle -> standingIn(enemy.getLocation(), circle.middle, radius))) {
                    effects.hurt(enemy, effects.number("flame-damage"));
                }
            }
        }
    }

    private static boolean standingIn(Location feet, Location middle, double radius) {
        double dx = feet.getX() - middle.getX();
        double dz = feet.getZ() - middle.getZ();
        return dx * dx + dz * dz <= radius * radius && Math.abs(feet.getY() - middle.getY()) <= 2;
    }

    private void draw(Location middle, double radius) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int rim = (int) (radius * 7);
        for (int i = 0; i < rim; i++) {
            double angle = Math.PI * 2 * i / rim;
            flame(middle.clone().add(Math.cos(angle) * radius, 0.15, Math.sin(angle) * radius));
        }
        for (int i = 0; i < rim / 2; i++) {
            double angle = random.nextDouble(Math.PI * 2);
            double out = radius * Math.sqrt(random.nextDouble());
            flame(middle.clone().add(Math.cos(angle) * out, 0.1, Math.sin(angle) * out));
        }
    }

    private void flame(Location at) {
        if (effects.domain().contains(at)) {
            effects.world().spawnParticle(Particle.FLAME, at, 1, 0.05, 0.05, 0.05, 0.01);
        }
    }

    void clear() {
        circles.clear();
    }
}
