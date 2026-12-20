package com.hfturay.battleplugin.ability.abilities.muhammadabilities;

import org.bukkit.Color;
import org.bukkit.Particle;

import com.hfturay.battleplugin.particleservice.DirectSpec;
import com.hfturay.battleplugin.particleservice.ParticleSpec;


/** All of Muhammad's particle effects, one constant per effect. (He has no block-based effects, so no visuals file.) */
final class MuhammadParticles {
    private MuhammadParticles() {}

    // ---- Pipebomb ----

    /** A few small flames trailing off the pipe (the pipe itself is the iron block in MuhammadVisuals.PIPE_BOMB). */
    static final ParticleSpec PIPE_BOMB = DirectSpec.of(Particle.FLAME)
        .shape(DirectSpec.Shape.POINT)
        .count(3)
        .spread(0.08, 0.08, 0.08)
        .build();

    /** Two explosion puffs a block above the impact point. */
    static final ParticleSpec PIPE_BOMB_EXPLOSION = DirectSpec.of(Particle.EXPLOSION)
        .shape(DirectSpec.Shape.POINT)
        .count(2)
        .offset(0, 1, 0)
        .build();

    // ---- Anthrax Package ----

    private static final ParticleSpec ANTHRAX_BLACK = DirectSpec.of(Particle.DUST)
        .dust(1.0f, Color.BLACK)
        .shape(DirectSpec.Shape.POINT)
        .count(8)
        .spread(0.08, 0.08, 0.08)
        .build();

    private static final ParticleSpec ANTHRAX_GREEN = DirectSpec.of(Particle.DUST)
        .dust(1.0f, Color.LIME)
        .shape(DirectSpec.Shape.POINT)
        .count(8)
        .spread(0.08, 0.08, 0.08)
        .build();

    /** A black and green ball of dust around the package in flight. */
    static final ParticleSpec ANTHRAX_PACKAGE = ParticleSpec.all(ANTHRAX_BLACK, ANTHRAX_GREEN);

    /**
     * The poison cloud on the ground after impact: one flat ring of radius 4 (matches the damage radius),
     * alternating black and green points. Played once for the whole cloud, drawn every other tick.
     */
    static final ParticleSpec ANTHRAX_ZONE = DirectSpec.of(Particle.DUST)
        .dust(1.5f, Color.BLACK, Color.LIME)
        .shape(DirectSpec.Shape.RING)
        .radius(4)
        .count(30)
        .offset(0, 0.65, 0)
        .interval(2)
        .build();

    // ---- Shortcut ----

    /** Portal swirl marking the saved shortcut location. Played once for the time it stays valid. */
    static final ParticleSpec SHORTCUT_MARKER = DirectSpec.of(Particle.PORTAL)
        .shape(DirectSpec.Shape.POINT)
        .count(6)
        .spread(0.3, 0.5, 0.3)
        .offset(0, 1, 0)
        .interval(2)
        .build();

    // ---- Revolutionary Spirit ----

    /** A red burst that expands out of the player. */
    static final ParticleSpec REVOLUTIONARY_BURST = DirectSpec.of(Particle.DUST)
        .dust(1.0f, Color.RED)
        .shape(DirectSpec.Shape.SPHERE)
        .count(40)
        .expanding(1.0, 4.2, 16)
        .offset(0, 1, 0)
        .build();

    /** The red aura the burst settles into for the length of the buff. */
    static final ParticleSpec REVOLUTIONARY_AURA = DirectSpec.of(Particle.DUST)
        .dust(1.0f, Color.RED)
        .shape(DirectSpec.Shape.SPHERE)
        .count(40)
        .radius(4)
        .offset(0, 1, 0)
        .interval(2)
        .build();
}
