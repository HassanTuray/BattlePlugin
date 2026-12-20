package com.hfturay.battleplugin.ability.abilities.marcusabilities;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Damageable;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.ability.ProjectileAbility;
import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.abilityschedulerservice.ScheduledAbilityTask;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.combatservice.Knockback;
import com.hfturay.battleplugin.projectileservice.ProjectileHitResult;
import com.hfturay.battleplugin.projectileservice.VirtualProjectile;
import com.hfturay.battleplugin.targetingservice.AOE;
import com.hfturay.battleplugin.targetingservice.Targets;
import com.hfturay.battleplugin.visualservice.PlusFlash;
import com.hfturay.battleplugin.visualservice.VisualAnchor;
import com.hfturay.battleplugin.visualservice.VisualHandle;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * A bomb lobbed in an arc. A foe it flies close enough to (hitbox) gets it stuck on top of their head, and fuse-ticks
 * later it blows up: it hurts them and every other foe within radius of them. One that hits a block first sticks to that
 * instead (floor, wall or ceiling) and hurts every foe within radius of the spot. A bomb that runs out of flight time is
 * wasted. Once stuck it goes off even if the thrower has died; if the one carrying it dies first, it stays where they
 * fell and goes off there. Refining makes one thrown while it lasts blow several times over, a moment apart. Every number comes from abilities.yml (StickyBomb section), read when the bomb is thrown.
 */
@RequiresSettings({ "cooldown", "speed", "gravity", "hitbox", "max-ticks", "fuse-ticks", "radius", "damage", "knockback" })
public class StickyBomb extends ProjectileAbility {
    public StickyBomb(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Sticky Bomb");
        this.particles = StickyBombVisuals.FUSE;
    }

    @Override
    protected Activation onActivate() {
        double gravity = setting("gravity");
        double radius = setting("radius");
        double damage = setting("damage") + getDamageBonus();
        double knockback = setting("knockback");
        int fuse = Math.max(1, settingInt("fuse-ticks"));
        Refining.Upgrades refined = Refining.upgrades(owner);
        int blasts = refined.stickyBlasts();
        int gap = refined.stickyGapTicks();

        VirtualProjectile bomb = new VirtualProjectile(
            setting("speed"),
            settingInt("max-ticks"),
            owner,
            setting("hitbox"),
            (result, thrower) -> onHit(result, fuse, radius, damage, knockback, blasts, gap),
            particles);
        bomb.setVisual(StickyBombVisuals.BOMB);
        bomb.setMotionFunction((v, t) -> v.setY(v.getY() - gravity));

        this.virtualProjectile = bomb;
        launch();
        Location from = owner.eyeLocation();
        from.getWorld().playSound(from, Sound.ENTITY_ENDER_PEARL_THROW, SoundCategory.PLAYERS, 1.0f, 0.6f);
        return Activation.USED;
    }

    private void onHit(ProjectileHitResult result, int fuse, double radius, double damage, double knockback,
                       int blasts, int gap) {
        Location at = result.getHitLocation();
        LivingEntity victim = result.getHitEntity() instanceof LivingEntity living ? living : null;
        if (victim == null && !result.hasHitBlock()) {
            return;
        }
        at.getWorld().playSound(at, Sound.ENTITY_SLIME_SQUISH, SoundCategory.PLAYERS, 1.5f, 0.8f);
        if (victim instanceof Player player) {
            player.sendActionBar(Component.text("A sticky bomb is stuck to you!", NamedTextColor.GREEN));
        }
        Fuse stuck = victim != null
            ? new Fuse(victim, fuse, radius, damage, knockback, blasts, gap)
            : new Fuse(at, restingSpot(result), fuse, radius, damage, knockback, blasts, gap);
        BattlePlugin.getInstance().getAbilityScheduler().schedule(stuck);
    }

    /** Where the middle of a bomb stuck to a block sits: out from the face it hit, so that it rests against it. */
    private static Location restingSpot(ProjectileHitResult result) {
        Location at = result.getHitLocation();
        Vector way = result.getVirtualProjectile().getVelocity().clone().normalize();
        RayTraceResult face = result.getHitBlock().rayTrace(at.clone().subtract(way), way, 2, FluidCollisionMode.NEVER);
        Vector out = face != null && face.getHitBlockFace() != null
            ? face.getHitBlockFace().getDirection()
            : way.clone().multiply(-1);
        return at.clone().add(out.multiply(StickyBombVisuals.BOTTOM - 0.05));
    }

    /** A stuck bomb: rides on its victim's head, or sits on its block, until the fuse runs out, then goes off. */
    private final class Fuse extends ScheduledAbilityTask {
        private final LivingEntity victim;      // null when it is stuck to a block
        private final Location resting;         // where it sits on a block; null when it is on someone
        private final double radius;
        private final double damage;
        private final double knockback;
        private final int blasts;
        private final int gap;          // ticks from one blast to the next
        private final int afterFirst;   // ticks from the first blast to the last
        private final VisualHandle visual;
        private Location origin;        // the blast is measured from here: the victim's feet, or the spot on the block
        private double height;
        private Vector facing = new Vector(0, 0, 1);
        private boolean fallenOff = false;

        /** Stuck to someone. */
        Fuse(LivingEntity victim, int fuse, double radius, double damage, double knockback, int blasts, int gap) {
            this(victim, null, null, fuse, radius, damage, knockback, blasts, gap);
        }

        /** Stuck to a block: origin is the point it hit, resting where its middle sits. */
        Fuse(Location origin, Location resting, int fuse, double radius, double damage, double knockback, int blasts,
             int gap) {
            this(null, origin, resting, fuse, radius, damage, knockback, blasts, gap);
        }

        private Fuse(LivingEntity victim, Location origin, Location resting, int fuse, double radius, double damage,
                     double knockback, int blasts, int gap) {
            super(fuse + (blasts - 1) * gap, StickyBomb.this);
            this.blasts = blasts;
            this.gap = gap;
            this.afterFirst = (blasts - 1) * gap;
            this.victim = victim;
            this.origin = origin;
            this.resting = resting;
            this.radius = radius;
            this.damage = damage;
            this.knockback = knockback;
            follow();
            // no owner: the thrower dying must not make a stuck bomb invisible. This task removes it.
            this.visual = BattlePlugin.getInstance().getVisualService().follow(null, StickyBombVisuals.BOMB, new VisualAnchor() {
                @Override public Location location() { return center(); }
                @Override public Vector direction() { return facing; }
                @Override public boolean isValid() { return isActive(); }
            });
        }

        /** The thrower dying does not defuse it. */
        @Override
        public boolean cancelOnOwnerDeath() {
            return false;
        }

        /** Keeps up with the victim. Once they die or leave, the bomb stays where it last was. */
        private void follow() {
            if (victim == null || fallenOff) {
                return;
            }
            if (!victim.isValid() || victim.isDead() || (victim instanceof Player player && !player.isOnline())) {
                fallenOff = true;
                return;
            }
            origin = victim.getLocation();
            height = victim.getHeight();
            facing = origin.getDirection();
        }

        /** The middle of the bomb, its slime resting on top of the head or against the block. */
        private Location center() {
            if (resting != null) {
                return resting.clone();
            }
            return origin.clone().add(0, height + StickyBombVisuals.BOTTOM - 0.05, 0);
        }

        @Override
        protected void onTick() {
            follow();
            Location tip = center().add(0, StickyBombVisuals.FUSE_HEIGHT, 0);
            World world = tip.getWorld();
            world.spawnParticle(Particle.FLAME, tip, 2, 0.04, 0.04, 0.04, 0.01);
            // ticking: twice a second, then four times a second in the last one, rising
            int left = getTicksRemaining() - afterFirst;        // until the first blast
            if (left > 0 && left % (left > 20 ? 10 : 5) == 0) {
                world.spawnParticle(Particle.ITEM_SLIME, center(), 3, 0.2, 0.1, 0.2, 0);
                world.playSound(tip, Sound.BLOCK_NOTE_BLOCK_BIT, SoundCategory.PLAYERS, 1.0f, left > 20 ? 1.0f : 1.6f);
            }
            // every blast but the last, which is when the task finishes
            int beforeLast = getTicksRemaining() - 1;
            if (beforeLast > 0 && beforeLast <= afterFirst && beforeLast % gap == 0) {
                explode();
            }
        }

        @Override
        protected void onFinish() {
            follow();
            visual.cancel();
            explode();
        }

        @Override
        protected void onCancel() {
            visual.cancel();
        }

        private void explode() {
            Location middle = center();
            World world = middle.getWorld();
            world.spawnParticle(Particle.EXPLOSION, middle, 2, 0.3, 0.3, 0.3, 0);
            world.spawnParticle(Particle.ITEM_SLIME, middle, 30, 0.4, 0.3, 0.4, 0.1);
            world.playSound(middle, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.PLAYERS, 1.5f, 1.2f);
            PlusFlash.at(middle, radius * 0.75);

            // the one carrying it is always caught; then everyone else within radius
            if (victim != null && !fallenOff) {
                hurt(victim);
            }
            for (Entity entity : caught()) {
                if (!entity.equals(victim) && entity instanceof Damageable) {
                    hurt(entity);
                }
            }
        }

        /** The foes in the blast. */
        private List<Entity> caught() {
            if (resting == null) {
                return AOE.getTargets(owner, origin, radius);       // within radius of the one carrying it
            }
            // on a block it may be head high or higher up, so it reaches anyone whose body is within radius of it
            Vector spot = origin.toVector();
            return new ArrayList<>(origin.getWorld().getNearbyEntities(origin, radius, radius, radius, entity -> {
                if (!Targets.isTargetable(owner, entity)) {
                    return false;
                }
                BoundingBox body = entity.getBoundingBox();
                Vector nearest = Vector.getMaximum(body.getMin(), Vector.getMinimum(spot, body.getMax()));
                return nearest.distanceSquared(spot) <= radius * radius;
            }));
        }

        private void hurt(Entity entity) {
            if (blasts > 1 && entity instanceof LivingEntity living) {
                Hits.through(owner, living, damage);         // so that every blast counts
            } else {
                BattlePlugin.getInstance().getDamageService().damage(owner, entity, damage);
            }
            if (knockback > 0) {
                Knockback.away(origin, entity, knockback);   // straight up for the one it was stuck to
            }
        }
    }
}
