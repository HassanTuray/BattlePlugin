package com.hfturay.battleplugin.ability.abilities.marcusabilities;

import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;

import com.hfturay.battleplugin.particleservice.ParticleInstance;
import com.hfturay.battleplugin.particleservice.ParticleSpec;
import com.hfturay.battleplugin.particleservice.PlayContext;

/**
 * Nauseous Gas round the anchor (the caster's feet): puffs of several greens along curved arms that turn about the
 * caster and bob up and down, with a low ring at the edge to show how far the gas reaches.
 */
final class NauseousGasSpec implements ParticleSpec {

    private static final Color[] GREENS = {
        Color.fromRGB(45, 90, 25), Color.fromRGB(80, 135, 30), Color.fromRGB(120, 175, 40),
        Color.fromRGB(165, 215, 55), Color.fromRGB(105, 150, 85)
    };

    private static final int ARMS = 8;
    private static final int PUFFS_PER_ARM = 6;
    private static final int EDGE_PUFFS = 14;
    /** Radians the cloud turns each tick. */
    private static final double SPIN = 0.16;
    /** How far, in radians, an arm trails behind between the middle and the edge. */
    private static final double TWIST = 1.6;
    /** The arms start this far from the caster, so their own view is not filled with gas. */
    private static final double INNER = 1.0;

    private final double radius;

    NauseousGasSpec(double radius) {
        this.radius = radius;
    }

    @Override
    public ParticleInstance create(PlayContext context) {
        return new ParticleInstance() {
            @Override
            public void tick(int age) {
                Location at = context.anchor().location();
                if (at == null || at.getWorld() == null) {
                    return;
                }
                ThreadLocalRandom random = ThreadLocalRandom.current();
                int puffs = Math.max(1, (int) Math.round(PUFFS_PER_ARM * context.density()));

                for (int arm = 0; arm < ARMS; arm++) {
                    for (int i = 0; i < puffs; i++) {
                        double out = (i + random.nextDouble()) / puffs;         // 0 (inside) .. 1 (edge)
                        double reach = Math.min(INNER, radius) + out * Math.max(0, radius - INNER);
                        double angle = arm * (Math.PI * 2 / ARMS) + age * SPIN - out * TWIST;
                        double height = 1.0 + 0.6 * Math.sin(age * 0.2 + arm + out * 4) + random.nextDouble(-0.4, 0.4);
                        puff(at, angle, reach, height, random);
                    }
                }
                for (int i = 0; i < EDGE_PUFFS; i++) {
                    puff(at, i * (Math.PI * 2 / EDGE_PUFFS) + age * SPIN, radius, 0.2, random);
                }
            }

            @Override
            public void stop() {
            }
        };
    }

    private static void puff(Location at, double angle, double reach, double height, ThreadLocalRandom random) {
        World world = at.getWorld();
        Particle.DustOptions green = new Particle.DustOptions(
            GREENS[random.nextInt(GREENS.length)], (float) random.nextDouble(1.0, 2.0));
        world.spawnParticle(Particle.DUST, at.getX() + Math.cos(angle) * reach, at.getY() + height,
            at.getZ() + Math.sin(angle) * reach, 1, 0.08, 0.08, 0.08, 0, green);
    }
}
