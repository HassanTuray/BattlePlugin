package com.hfturay.battleplugin.domainservice.kaleidoscope;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.visualservice.BeamModel;

/**
 * Purple: night falls. The caster gets Haste (and keeps the domain's night vision); the enemies lose theirs, and are
 * blinded, silenced and weakened for a while. A moon hangs over the dome and sends down a beam that follows the
 * caster's crosshair, hurting whatever it touches.
 */
final class PurpleMoon implements Stage {

    private static final double BEAM_THICKNESS = 0.45;
    private static final int BEAM_DAMAGE_TICKS = 10;

    private final KaleidoscopeEffects effects;
    private final Set<UUID> darkened = new HashSet<>();
    private ItemDisplay moon;
    private BlockDisplay beam;
    private Location at;

    PurpleMoon(KaleidoscopeEffects effects) {
        this.effects = effects;
    }

    @Override
    public void start() {
        effects.during(effects.caster(), PotionEffectType.HASTE, effects.ticksLeft(), effects.ticks("haste-amplifier"));
        int night = effects.ticks("night-effect-ticks");
        for (LivingEntity enemy : effects.enemies()) {
            if (enemy instanceof Player player) {
                effects.domain().takeNightVision(player);      // given back when the colour ends
                darkened.add(player.getUniqueId());
            }
            KaleidoscopeEffects.afflict(enemy, PotionEffectType.BLINDNESS, night, 0);
            KaleidoscopeEffects.afflict(enemy, PotionEffectType.WEAKNESS, night, 0);
            effects.silence(enemy, night);
        }
        at = effects.middle().add(0, effects.number("moon-height"), 0);
        moon = Props.orb(at, Props.MOON_MODEL, (float) effects.number("moon-size"));
        effects.sound(at, Sound.BLOCK_END_PORTAL_SPAWN, 3.0f, 0.7f);
    }

    @Override
    public void tick(int tick) {
        if (tick % 3 == 0) {
            stars();
        }
        aim(tick);
    }

    /** Points the beam from the moon at what the caster is looking at, and hurts whatever is in it. */
    private void aim(int tick) {
        Player caster = effects.caster();
        Location eyes = caster.getEyeLocation();
        Vector look = eyes.getDirection();
        double range = effects.number("beam-range");
        RayTraceResult hit = effects.world().rayTrace(eyes, look, range, FluidCollisionMode.NEVER, true, 0.3,
            entity -> entity instanceof LivingEntity living && effects.enemies().contains(living));
        Vector target = hit != null ? hit.getHitPosition() : eyes.toVector().add(look.clone().multiply(range));

        Vector from = at.toVector();
        Vector along = target.clone().subtract(from);
        double length = along.length();
        if (length < 0.5) {
            return;
        }
        along.multiply(1 / length);
        if (beam == null || !beam.isValid()) {
            beam = at.getWorld().spawn(Props.flat(at), BlockDisplay.class, display -> {
                display.setBlock(Material.PEARLESCENT_FROGLIGHT.createBlockData());
                Props.common(display);
            });
        }
        beam.setInterpolationDelay(0);
        beam.setTransformation(BeamModel.transformation(BEAM_THICKNESS, BEAM_THICKNESS, length, along, 0));
        effects.world().spawnParticle(Particle.END_ROD, target.toLocation(effects.world()), 4, 0.25, 0.25, 0.25, 0.05);

        if (tick % BEAM_DAMAGE_TICKS == 0) {
            double width = effects.number("beam-width") / 2;
            double damage = effects.number("beam-damage") * BEAM_DAMAGE_TICKS / 20.0;    // beam-damage is per second
            for (LivingEntity enemy : effects.enemies()) {
                BoundingBox body = enemy.getBoundingBox().expand(width);
                if (body.contains(from) || body.rayTrace(from, along, length) != null) {
                    effects.hurt(enemy, damage);
                }
            }
        }
    }

    private void stars() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < 6; i++) {
            Location spot = effects.floorSpot(2);
            double roof = effects.roof(spot.getX(), spot.getZ());
            if (roof > 5) {
                spot.add(0, random.nextDouble(roof * 0.7, roof - 0.5), 0);
                effects.world().spawnParticle(Particle.END_ROD, spot, 1, 0, 0, 0, 0, null, true);
            }
        }
    }

    @Override
    public void end() {
        if (moon != null) {
            moon.remove();
        }
        if (beam != null) {
            beam.remove();
        }
        for (UUID id : darkened) {
            Player player = Bukkit.getPlayer(id);
            // the night vision the domain had given them, for what is left of it
            if (player != null && !player.isDead() && effects.domain().contains(player.getLocation())) {
                int left = Math.max(20, effects.domain().spec().durationTicks() - effects.domain().phaseTicks());
                effects.untilDomainEnds(player, PotionEffectType.NIGHT_VISION, left, 0);
            }
        }
        darkened.clear();
    }
}
