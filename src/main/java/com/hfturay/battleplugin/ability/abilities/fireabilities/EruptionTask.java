package com.hfturay.battleplugin.ability.abilities.fireabilities;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.LivingEntity;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.abilityschedulerservice.ScheduledAbilityTask;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.targetingservice.Targets;

/**
 * One eruption. A shock of fire runs out from where the caster stood to the radius over blast-ticks; each target it
 * reaches is hurt once, thrown away from the middle and up (less so far out), and blinded. At the start, magma and other
 * scorched blocks are hurled out as falling blocks (see EruptionListener); they trail sparks while they fly, and the
 * task ends when they have all come down.
 */
final class EruptionTask extends ScheduledAbilityTask {

    record Settings(double radius, double damage, double knockback, double lift, int blindnessTicks, int blastTicks,
                    int debrisCount) { }

    /** What gets hurled: mostly magma, with the rest of a volcano's rock. */
    private static final Material[] ROCK = {
        Material.MAGMA_BLOCK, Material.MAGMA_BLOCK, Material.MAGMA_BLOCK, Material.MAGMA_BLOCK,
        Material.NETHERRACK, Material.NETHERRACK, Material.BLACKSTONE, Material.BASALT, Material.SMOOTH_BASALT,
        Material.OBSIDIAN, Material.CRYING_OBSIDIAN, Material.GILDED_BLACKSTONE };
    /** The longest the debris is left to fall before it is cleared away anyway (ticks). */
    private static final int DEBRIS_TICKS = 140;

    private final BattlePlayer owner;
    private final Settings settings;
    private final World world;
    private final Location origin;
    private final Set<UUID> hit = new HashSet<>();
    private final List<FallingBlock> debris = new ArrayList<>();
    private int age = 0;

    EruptionTask(BattlePlayer owner, Ability ability, Settings settings) {
        super(settings.blastTicks() + DEBRIS_TICKS, ability);
        this.owner = owner;
        this.settings = settings;
        this.origin = owner.location().add(0, 0.5, 0);
        this.world = origin.getWorld();
        erupt();
    }

    // The volcano has already gone off.
    @Override
    public boolean cancelOnOwnerDeath() {
        return false;
    }

    /** The first moment: the great bang, and the rock thrown into the sky. */
    private void erupt() {
        for (int i = 0; i < 4; i++) {
            world.spawnParticle(Particle.EXPLOSION_EMITTER, origin, 1, settings.radius() * 0.05, 0.3, settings.radius() * 0.05, 0);
        }
        world.spawnParticle(Particle.LAVA, origin, 120, 3, 1.5, 3, 0);
        world.spawnParticle(Particle.FLAME, origin, 200, 2.5, 1.5, 2.5, 0.35);
        world.spawnParticle(Particle.LARGE_SMOKE, origin, 80, 2, 2, 2, 0.3);
        world.playSound(origin, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.PLAYERS, 5.0f, 0.5f);
        world.playSound(origin, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, SoundCategory.PLAYERS, 5.0f, 0.5f);
        world.playSound(origin, Sound.ENTITY_WITHER_BREAK_BLOCK, SoundCategory.PLAYERS, 3.0f, 0.5f);
        world.playSound(origin, Sound.BLOCK_LAVA_POP, SoundCategory.PLAYERS, 5.0f, 0.5f);

        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < settings.debrisCount(); i++) {
            double angle = random.nextDouble(Math.PI * 2);
            double out = random.nextDouble(0.25, 1.1);
            Vector velocity = new Vector(Math.cos(angle) * out, random.nextDouble(0.8, 1.6), Math.sin(angle) * out);
            FallingBlock block = world.spawnFallingBlock(origin.clone().add(0, 0.5, 0),
                ROCK[random.nextInt(ROCK.length)].createBlockData());
            block.setDropItem(false);
            block.setHurtEntities(false);
            block.setPersistent(false);
            block.setVelocity(velocity);
            EruptionListener.track(block.getUniqueId());
            debris.add(block);
        }
    }

    @Override
    protected void onTick() {
        double reached = settings.radius() * Math.min(1.0, (age + 1.0) / settings.blastTicks());
        if (age < settings.blastTicks()) {
            shock(reached);
            strike(reached);
        }
        trail();
        age++;
        if (age >= settings.blastTicks() && debris.isEmpty()) {
            finishNow();
        }
    }

    /** The shock itself: a ring of fire and blasts along its edge. */
    private void shock(double reached) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int points = (int) Math.max(16, reached * 4);
        for (int i = 0; i < points; i++) {
            double angle = 2 * Math.PI * i / points;
            world.spawnParticle(Particle.FLAME, origin.getX() + Math.cos(angle) * reached, origin.getY() - 0.3,
                origin.getZ() + Math.sin(angle) * reached, 1, 0.2, 0.3, 0.2, 0.05);
        }
        for (int i = 0; i < 5; i++) {
            Vector spot = new Vector(random.nextDouble(-1, 1), random.nextDouble(-0.2, 1), random.nextDouble(-1, 1));
            if (spot.lengthSquared() < 1.0E-6) {
                continue;
            }
            spot.normalize().multiply(reached);
            world.spawnParticle(Particle.EXPLOSION, origin.getX() + spot.getX(), origin.getY() + spot.getY(),
                origin.getZ() + spot.getZ(), 1, 0, 0, 0, 0);
        }
        world.spawnParticle(Particle.LARGE_SMOKE, origin, 10, reached * 0.3, reached * 0.15, reached * 0.3, 0.05);
    }

    /** Everyone the shock has reached for the first time: hurt, thrown back and up, blinded. */
    private void strike(double reached) {
        double radius = settings.radius();
        for (Entity entity : world.getNearbyEntities(origin, radius, radius, radius,
            e -> e instanceof LivingEntity && Targets.isTargetable(owner, e))) {
            if (hit.contains(entity.getUniqueId())) {
                continue;
            }
            Location at = entity.getBoundingBox().getCenter().toLocation(world);
            double distance = at.distance(origin);
            if (distance > reached) {
                continue;
            }
            hit.add(entity.getUniqueId());
            BattlePlugin.getInstance().getDamageService().damage(owner, entity, settings.damage());

            // thrown straight away from the middle, up a little; the farther out, the weaker
            Vector away = at.toVector().subtract(origin.toVector()).setY(0);
            if (away.lengthSquared() < 1.0E-6) {
                double angle = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
                away = new Vector(Math.cos(angle), 0, Math.sin(angle));
            }
            double power = 1.0 - 0.6 * distance / radius;
            away.normalize().multiply(settings.knockback() * power);
            entity.setVelocity(new Vector(away.getX(), settings.lift() * power, away.getZ()));
            // blown clear and dropped: that fall is not meant to hurt
            BattlePlugin.getInstance().getFallImmunityService().grantFallImmunity(entity);

            if (settings.blindnessTicks() > 0 && entity instanceof LivingEntity living) {
                living.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, settings.blindnessTicks(), 0, false, false, true));
            }
            world.spawnParticle(Particle.FLAME, at, 30, 0.4, 0.6, 0.4, 0.1);
            world.playSound(at, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.PLAYERS, 1.5f, 0.8f);
        }
    }

    /** Sparks and smoke behind every flying rock; the ones that have come down are dropped from the list. */
    private void trail() {
        Iterator<FallingBlock> each = debris.iterator();
        while (each.hasNext()) {
            FallingBlock block = each.next();
            if (!block.isValid() || block.isDead()) {
                EruptionListener.forget(block.getUniqueId());
                each.remove();
                continue;
            }
            Location at = block.getLocation();
            world.spawnParticle(Particle.FLAME, at, 1, 0.1, 0.1, 0.1, 0.01);
            if (age % 2 == 0) {
                world.spawnParticle(Particle.SMOKE, at, 1, 0.1, 0.1, 0.1, 0.01);
            }
        }
    }

    // ---- ending ----

    @Override
    protected void onFinish() {
        clearDebris();
    }

    @Override
    protected void onCancel() {
        clearDebris();
    }

    /** Anything still in the air when the eruption is over is taken away. */
    private void clearDebris() {
        for (FallingBlock block : debris) {
            EruptionListener.forget(block.getUniqueId());
            block.remove();
        }
        debris.clear();
    }
}
