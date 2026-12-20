package com.hfturay.battleplugin.ability.abilities.marcusabilities;

import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.particleservice.ParticleInstance;
import com.hfturay.battleplugin.particleservice.ParticleSpec;
import com.hfturay.battleplugin.visualservice.BlockModel;
import com.hfturay.battleplugin.visualservice.VisualSpec;

/** What Touch a Shadow looks like: a red eyeball, looking where it flies, in a thin dark mist. */
final class TouchAShadowVisuals {
    private TouchAShadowVisuals() {}

    /** The eye is about 0.7 blocks across. */
    private static final double SCALE = 1.4;

    static final VisualSpec EYE = eye();

    private static VisualSpec eye() {
        BlockModel.Builder eye = BlockModel.builder().scale(SCALE);

        // the ball: a cube with a slab bulging out of each pair of sides, which reads as round
        eye.part(Material.RED_CONCRETE, 0, 0, 0, 0.42, 0.42, 0.42);
        eye.part(Material.RED_CONCRETE, 0, 0, 0, 0.50, 0.30, 0.30);
        eye.part(Material.RED_CONCRETE, 0, 0, 0, 0.30, 0.50, 0.30);
        eye.part(Material.RED_CONCRETE, 0, 0, 0, 0.30, 0.30, 0.50);

        // the iris, a slit pupil and a glint, on the front
        eye.part(Material.REDSTONE_BLOCK, 0, 0, 0.253, 0.22, 0.16, 0.012);
        eye.part(Material.REDSTONE_BLOCK, 0, 0, 0.253, 0.16, 0.22, 0.012);
        eye.part(Material.BLACK_CONCRETE, 0, 0, 0.262, 0.045, 0.18, 0.012);
        eye.part(Material.WHITE_CONCRETE, 0.055, 0.055, 0.264, 0.03, 0.03, 0.012);
        return eye.build();
    }

    /** The mist: wisps of dark purple-black and a little smoke, left round and just behind the eye. */
    static final ParticleSpec MIST = context -> new ParticleInstance() {
        private Location last;

        @Override
        public void tick(int age) {
            Location at = context.anchor().location();
            if (at == null || at.getWorld() == null) {
                return;
            }
            Location from = last == null ? at.clone() : last;
            last = at.clone();
            if (age < 2) {
                return;         // not in the thrower's face
            }
            World world = at.getWorld();
            ThreadLocalRandom random = ThreadLocalRandom.current();
            Vector step = at.toVector().subtract(from.toVector());
            // it flies more than a block a tick, so the mist is filled in along the way
            for (int i = 0; i < 3; i++) {
                Location here = from.clone().add(step.clone().multiply((i + random.nextDouble()) / 3));
                Particle.DustOptions dark = new Particle.DustOptions(
                    random.nextBoolean() ? Color.fromRGB(20, 8, 28) : Color.fromRGB(45, 25, 55),
                    (float) random.nextDouble(0.8, 1.4));
                world.spawnParticle(Particle.DUST, here, 3, 0.28, 0.28, 0.28, 0, dark);
                world.spawnParticle(Particle.SMOKE, here, 1, 0.2, 0.2, 0.2, 0.005);
            }
        }

        @Override
        public void stop() {
        }
    };
}
