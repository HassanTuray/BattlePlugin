package com.hfturay.battleplugin.ability.abilities.marcusabilities;

import org.bukkit.Material;
import org.bukkit.Particle;

import com.hfturay.battleplugin.ability.abilities.shikigamiabilities.PinkVisuals;
import com.hfturay.battleplugin.particleservice.DirectSpec;
import com.hfturay.battleplugin.particleservice.ParticleSpec;
import com.hfturay.battleplugin.visualservice.BlockModel;
import com.hfturay.battleplugin.visualservice.VisualSpec;

/** What Sticky Bomb looks like: Pink!'s bomb without the face, smaller, with light green slime on it. */
final class StickyBombVisuals {
    private StickyBombVisuals() {}

    /** Pink!'s bomb is 2.2; this one is a bit smaller so it sits sensibly on a head. */
    static final double SCALE = 1.6;
    /** How far below the bomb's middle the slime reaches, in blocks: what rests on the head. */
    static final double BOTTOM = 0.33 * SCALE;
    /** How far above the bomb's middle the tip of the fuse is, in blocks. */
    static final double FUSE_HEIGHT = PinkVisuals.FUSE_TIP * SCALE;

    static final VisualSpec BOMB = bomb();

    /** The lit fuse while it flies. In world space, so the flame stays on top however it is travelling. */
    static final ParticleSpec FUSE = DirectSpec.of(Particle.FLAME)
        .shape(DirectSpec.Shape.POINT)
        .count(2)
        .spread(0.03, 0.03, 0.03)
        .speed(0.01)
        .offset(0, FUSE_HEIGHT, 0)
        .orient(false)
        .build();

    private static VisualSpec bomb() {
        BlockModel.Builder bomb = PinkVisuals.bombShape(SCALE);

        // the slime it sticks with: a blob over the bottom of the ball ...
        bomb.part(Material.SLIME_BLOCK, 0, -0.245, 0, 0.40, 0.16, 0.40);
        // ... drips running up the sides and back ...
        bomb.part(Material.SLIME_BLOCK, 0.245, -0.11, 0.04, 0.08, 0.18, 0.12);
        bomb.part(Material.SLIME_BLOCK, -0.245, -0.14, -0.05, 0.08, 0.14, 0.12);
        bomb.part(Material.SLIME_BLOCK, 0.03, -0.10, -0.245, 0.12, 0.20, 0.08);
        // ... and a splat on top, beside the fuse
        bomb.part(Material.SLIME_BLOCK, -0.11, 0.245, 0.05, 0.16, 0.07, 0.16);
        return bomb.build();
    }
}
