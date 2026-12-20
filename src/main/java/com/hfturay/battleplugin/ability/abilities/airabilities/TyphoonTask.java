package com.hfturay.battleplugin.ability.abilities.airabilities;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.abilityschedulerservice.ScheduledAbilityTask;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.targetingservice.Targets;

/**
 * One typhoon. Every tick the column sits on the caster wherever they are. Everything targetable within the radius is
 * pushed round it (swirl, counter-clockwise seen from above) and in towards it (pull), with a little lift so it leaves
 * the ground and spirals; it never gets pulled closer than core-radius, where it just keeps circling. Anyone who has been
 * within fling-radius for fling-delay-ticks is thrown out again, and then left alone for fling-free-ticks so they can get
 * clear before the wind takes them once more. Whoever is caught is hurt on first contact and then every
 * damage-interval-ticks, more if they are close, flung or not.
 */
final class TyphoonTask extends ScheduledAbilityTask {

    record Settings(double radius, double height, int duration, double farDamage, double nearDamage, double damageDistance,
                    int damageInterval, double pull, double swirl, double lift, double coreRadius,
                    double flingRadius, int flingDelay, double flingSpeed, double flingLift, int flingFree) { }

    /** How long someone has been close to the middle, and until when the wind leaves them alone after a fling. */
    private static final class Caught {
        int closeTicks = 0;
        int freeUntil = -1;
    }

    /** How quickly someone's velocity follows the wind (0..1 per tick). */
    private static final double GRIP = 0.4;
    /** The wind never flings anyone faster than this (blocks per tick, sideways). */
    private static final double TOP_SPEED = 1.1;
    private static final int ARMS = 4;
    /** The visible funnel is at most this tall, whatever the reach. */
    private static final double FUNNEL = 26;

    private final BattlePlayer owner;
    private final Settings settings;
    private final Map<UUID, Integer> nextHurt = new HashMap<>();
    private final Map<UUID, Caught> caught = new HashMap<>();
    private int age = 0;

    TyphoonTask(BattlePlayer owner, Ability ability, Settings settings) {
        super(settings.duration(), ability);
        this.owner = owner;
        this.settings = settings;
    }

    @Override
    protected void onTick() {
        Player caster = owner.getPlayer();
        if (caster == null || !caster.isOnline() || caster.isDead()) {
            cancel();
            return;
        }
        Location center = owner.location();
        blow(center);
        draw(center);
        sounds(center);
        age++;
    }

    /** Pulls, swirls and hurts everyone in range of the column. */
    private void blow(Location center) {
        World world = center.getWorld();
        double radius = settings.radius();
        for (Entity entity : world.getNearbyEntities(center, radius, settings.height(), radius,
            e -> e instanceof LivingEntity && Targets.isTargetable(owner, e))) {
            Location at = entity.getLocation();
            double dx = at.getX() - center.getX();
            double dz = at.getZ() - center.getZ();
            double flat = Math.hypot(dx, dz);
            if (flat > radius) {
                continue;
            }

            double ux = flat > 1.0E-3 ? dx / flat : 1;
            double uz = flat > 1.0E-3 ? dz / flat : 0;
            Caught state = caught.computeIfAbsent(entity.getUniqueId(), id -> new Caught());
            boolean free = age < state.freeUntil;
            if (!free) {
                // close to the middle for long enough: thrown out again
                state.closeTicks = flat <= settings.flingRadius() ? state.closeTicks + 1 : 0;
                if (settings.flingDelay() > 0 && state.closeTicks >= settings.flingDelay()) {
                    fling(entity, ux, uz);
                    state.closeTicks = 0;
                    state.freeUntil = age + settings.flingFree();
                    free = true;
                }
            }

            if (!free) {
                // the wind: round the column, and in towards it (out a little if too close to the middle)
                double inward = flat > settings.coreRadius() ? settings.pull() : -settings.pull() * 0.5;
                double wantX = -uz * settings.swirl() - ux * inward;
                double wantZ = ux * settings.swirl() - uz * inward;
                double speed = Math.hypot(wantX, wantZ);
                if (speed > TOP_SPEED) {
                    wantX *= TOP_SPEED / speed;
                    wantZ *= TOP_SPEED / speed;
                }
                Vector now = entity.getVelocity();
                entity.setVelocity(new Vector(now.getX() + (wantX - now.getX()) * GRIP,
                    now.getY() * 0.6 + settings.lift(), now.getZ() + (wantZ - now.getZ()) * GRIP));
            }
            // swept up and dropped: that fall is not meant to hurt
            BattlePlugin.getInstance().getFallImmunityService().grantFallImmunity(entity);

            Integer due = nextHurt.get(entity.getUniqueId());
            if (due == null || age >= due) {
                nextHurt.put(entity.getUniqueId(), age + settings.damageInterval());
                double damage = flat >= settings.damageDistance() ? settings.farDamage() : settings.nearDamage();
                BattlePlugin.getInstance().getDamageService().damage(owner, entity, damage);
            }
        }
    }

    /** Throws someone out of the column: mostly straight away from the middle, a little along the swirl, and up. */
    private void fling(Entity entity, double ux, double uz) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        double slant = random.nextDouble(-0.5, 0.5);                    // so they do not all leave on the same line
        double x = ux - uz * slant;
        double z = uz + ux * slant;
        double length = Math.hypot(x, z);
        entity.setVelocity(new Vector(x / length * settings.flingSpeed(), settings.flingLift(), z / length * settings.flingSpeed()));
        entity.getWorld().spawnParticle(Particle.CLOUD, entity.getLocation().add(0, 1, 0), 20, 0.3, 0.5, 0.3, 0.15);
        entity.getWorld().playSound(entity.getLocation(), Sound.ENTITY_BREEZE_WIND_BURST, SoundCategory.PLAYERS, 1.5f, 1.0f);
    }

    /** The great spiral: arms of cloud winding up a funnel that widens with height, and gusts across the ground. */
    private void draw(Location center) {
        World world = center.getWorld();
        double top = Math.min(settings.height(), FUNNEL);
        double turn = age * 0.4;
        for (int arm = 0; arm < ARMS; arm++) {
            double offset = arm * Math.PI * 2 / ARMS;
            for (double up = 0; up <= top; up += 1.25) {
                double angle = offset + up * 0.35 + turn;
                double r = 1.5 + up * 0.4;
                world.spawnParticle(Particle.CLOUD, center.getX() + Math.cos(angle) * r, center.getY() + up,
                    center.getZ() + Math.sin(angle) * r, 1, 0.15, 0.15, 0.15, 0.01);
            }
        }
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < 14; i++) {
            double r = random.nextDouble(4, settings.radius());
            double angle = random.nextDouble(Math.PI * 2);
            world.spawnParticle(Particle.POOF, center.getX() + Math.cos(angle) * r, center.getY() + random.nextDouble(0.3, 4),
                center.getZ() + Math.sin(angle) * r, 1, 0.2, 0.2, 0.2, 0.03);
        }
    }

    private void sounds(Location center) {
        if (age % 10 == 0) {
            center.getWorld().playSound(center, Sound.ENTITY_BREEZE_WIND_BURST, SoundCategory.PLAYERS, 3.0f, 0.6f);
            center.getWorld().playSound(center, Sound.ITEM_ELYTRA_FLYING, SoundCategory.PLAYERS, 2.0f, 0.5f);
        }
    }
}
