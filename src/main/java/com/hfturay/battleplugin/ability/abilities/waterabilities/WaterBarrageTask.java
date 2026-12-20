package com.hfturay.battleplugin.ability.abilities.waterabilities;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.abilityschedulerservice.ScheduledAbilityTask;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.projectileservice.VirtualProjectile;
import com.hfturay.battleplugin.targetingservice.HitScan;
import com.hfturay.battleplugin.targetingservice.Targets;
import com.hfturay.battleplugin.tempblockservice.TempBlocks;

/**
 * One Water Barrage: launches its blasts one after another. Each flies at a constant speed toward the spot the caster
 * is looking at right now, turning back if it has gone past it. A blast is a VirtualProjectile (so hits, walls and targetability work like every other projectile)
 * and looks like Water Prison's: real water in every block it passes through, gone a few ticks later.
 * The task ends when every blast has been launched and has finished flying.
 */
final class WaterBarrageTask extends ScheduledAbilityTask {

    /** Every number, already read from abilities.yml. `damage` is in health points (2 = one heart). */
    record Settings(double damage, double speed, double hitbox, int maxTicks, int intervalTicks, int count, int trailTicks, double turnRate,
                    double range) { }

    /** A blast in flight, and where its water trail last reached. */
    private static final class Blast {
        final VirtualProjectile projectile;
        Location last;

        Blast(VirtualProjectile projectile, Location last) {
            this.projectile = projectile;
            this.last = last;
        }
    }

    private final BattlePlayer owner;
    private final Settings settings;

    private final List<Blast> blasts = new ArrayList<>();
    private final List<TempBlocks> trail = new ArrayList<>();
    private int launched = 0;
    private int age = 0;

    WaterBarrageTask(BattlePlayer owner, Ability ability, Settings settings) {
        // The duration is only a backstop: the task ends itself once the last blast is over.
        super((settings.count() - 1) * settings.intervalTicks() + settings.maxTicks() + 10, ability);
        this.owner = owner;
        this.settings = settings;
    }

    @Override
    protected void onTick() {
        if (launched < settings.count() && age % settings.intervalTicks() == 0) {
            launch();
        }
        age++;

        Iterator<Blast> it = blasts.iterator();
        while (it.hasNext()) {
            Blast blast = it.next();
            if (blast.projectile.isFinished()) {
                it.remove();       // its last position is where it hit: nothing more to draw
                continue;
            }
            Location now = blast.projectile.getLocation().clone();
            trail.removeIf(t -> !t.isActive());
            trail.add(WaterTrail.leave(owner, blast.last, now, settings.trailTicks()));
            blast.last = now;
        }

        if (launched >= settings.count() && blasts.isEmpty()) {
            finishNow();
        }
    }

    /** Sends one blast from the caster's eyes, along where they are looking right now. */
    private void launch() {
        Location eye = owner.eyeLocation();
        VirtualProjectile projectile = new VirtualProjectile(
            eye, eye.getDirection(),
            settings.speed(), settings.maxTicks(),
            owner, settings.hitbox(),
            (result, shooter) -> {
                BattlePlugin plugin = BattlePlugin.getInstance();
                plugin.getParticleService().burst(shooter, WaterParticles.BARRAGE_HIT, result.getHitLocation());
                Entity entity = result.getHitEntity();
                if (entity instanceof LivingEntity) {
                    plugin.getDamageService().damage(shooter, entity, settings.damage());
                }
            },
            null);

        // The blast never slows down, but it always heads for the spot the caster is looking at NOW. Once past that
        // spot it turns back, so over open air it keeps swinging through it until the aim moves on.
        projectile.setMotionFunction((velocity, tick) -> {
            LivingEntity shooter = owner.body();
            if (shooter == null || !shooter.isValid()
                    || !shooter.getWorld().equals(projectile.getLocation().getWorld())) {
                return velocity;
            }
            Vector toSpot = lookedAt(shooter).subtract(projectile.getLocation().toVector());
            double speed = velocity.length();
            if (toSpot.lengthSquared() < 1.0E-8) {
                return velocity;      // right on the spot: carry on through it
            }
            Vector wanted = toSpot.normalize();
            Vector heading = velocity.clone().multiply(1.0 / speed);
            Vector bent = heading.add(wanted.clone().subtract(heading).multiply(settings.turnRate()));
            if (bent.lengthSquared() < 1.0E-8) {
                bent = wanted;        // the spot is dead behind: turn right round
            }
            return bent.normalize().multiply(speed);
        });

        BattlePlugin.getInstance().getProjectileService().add(projectile);
        blasts.add(new Blast(projectile, eye.clone()));
        launched++;
    }

    /**
     * The spot the caster is looking at: the middle of whoever is under their crosshair, else the point on the block
     * there, else the point `range` blocks out along their view.
     */
    private Vector lookedAt(LivingEntity shooter) {
        Location eye = shooter.getEyeLocation();
        Vector view = eye.getDirection();
        RayTraceResult aim = eye.getWorld().rayTrace(eye, view, settings.range(), FluidCollisionMode.NEVER, true,
            HitScan.PERFECT_RAY, entity -> Targets.isTargetable(owner, entity));
        if (aim == null) {
            return eye.toVector().add(view.multiply(settings.range()));
        }
        if (aim.getHitEntity() != null) {
            return aim.getHitEntity().getBoundingBox().getCenter();
        }
        return aim.getHitPosition();
    }

    @Override
    protected void onFinish() {
        release();
    }

    @Override
    protected void onCancel() {
        for (Blast blast : blasts) {
            blast.projectile.cancel();
        }
        release();
    }

    private void release() {
        for (TempBlocks t : trail) {
            t.remove();
        }
        trail.clear();
        blasts.clear();
    }
}
