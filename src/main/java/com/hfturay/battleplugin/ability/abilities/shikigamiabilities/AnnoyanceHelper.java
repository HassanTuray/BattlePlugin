package com.hfturay.battleplugin.ability.abilities.shikigamiabilities;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.shikigamiservice.BrainShikigami;
import com.hfturay.battleplugin.targetingservice.Targets;

/**
 * What Annoyance does. It floats beside its owner until the owner hurts something; from then on it haunts that one
 * (the latest thing the owner hurt), like the Bracken: it creeps around behind them and closes in while they are not
 * looking at it, and backs away from them while they are, until it is hover-range away. So the one way to keep it off is
 * to keep turning round to face it, and it can end up in front of them while they stare it down. Within touch-range of
 * them it hurts them every damage-interval-ticks.
 *
 * It never lets them get more than hover-range away for long: every catch-up-ticks, if they have, it reappears
 * hover-range behind them. It moves at most move-speed blocks a tick (retreat-speed while backing off), so running does
 * shake it off, but only until the next catch-up.
 *
 * Its body is a small invisible vex that passes through walls. Everyone but its owner sees only a few faint white wisps
 * outlining a lumpy, shifting cloud about a block across (drawn here every tick). Its owner sees it as a thick, dark ball
 * of black particles, so they can always tell where it is.
 *
 * It never gets closer than min-distance to the target's body (edge to edge): its hitbox would otherwise overlap theirs
 * and cancel their swings and casts. It hurts from just outside that, so touch-range is never less than min-distance.
 */
public final class AnnoyanceHelper implements Listener {

    /** The numbers for one summoned Annoyance, read from abilities.yml when it is summoned. */
    public record Settings(double hoverRange, double moveSpeed, double retreatSpeed, double orbitSpeed,
                           double lookAngle, double touchRange, double minDistance, double damage, int damageInterval,
                           int catchUpTicks) { }

    /** Where it floats beside its owner when it has nobody to haunt: to their right, about shoulder height. */
    private static final double SIDE = 1.2, HEIGHT = 1.3;
    /** Beside its owner it eases to its spot; this far off it simply jumps there. */
    private static final double SNAP_DISTANCE = 12;
    private static final double SETTLE = 0.25;
    /** It only counts as being looked at from up to this far away. */
    private static final double LOOK_REACH = 48;
    /** It stops haunting someone this far away (another world, a teleport). */
    private static final double GIVE_UP = 64;
    /** It is behind its target once it is this many degrees round from where they face (180 = straight behind). */
    private static final double BEHIND = 120;

    /** The cloud: its rough radius and how many wisps a tick. */
    private static final double CLOUD_RADIUS = 0.45;
    private static final int WISPS = 7;
    private static final Particle.DustOptions WISP = new Particle.DustOptions(Color.fromRGB(232, 234, 240), 0.35f);
    /** What its owner sees: a dense black ball. */
    private static final int OWNER_WISPS = 40;
    private static final Particle.DustOptions SHADE = new Particle.DustOptions(Color.fromRGB(10, 8, 14), 1.6f);
    /** Who gets the cloud drawn for them: players this close. */
    private static final double VIEW_RANGE = 48;

    private final Map<UUID, Annoyance> annoyances = new HashMap<>();
    private BukkitTask task;

    private static final class Annoyance {
        final BrainShikigami brain;
        final Settings settings;
        UUID target;
        int lastCatchUp;
        int nextHurt;
        // its own lumpiness, so no two clouds look alike
        final double phaseA = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
        final double phaseB = ThreadLocalRandom.current().nextDouble(Math.PI * 2);

        Annoyance(BrainShikigami brain, Settings settings) {
            this.brain = brain;
            this.settings = settings;
        }

        LivingEntity target() {
            return target != null && Bukkit.getEntity(target) instanceof LivingEntity living ? living : null;
        }
    }

    /** Starts moving this Annoyance. A newer one replaces an older one of the same owner. */
    public void register(BrainShikigami brain, Settings settings) {
        brain.mob().setGravity(false);
        annoyances.put(brain.ownerId(), new Annoyance(brain, settings));
        if (task == null) {
            task = Bukkit.getScheduler().runTaskTimer(BattlePlugin.getInstance(), this::tick, 1L, 1L);
        }
    }

    // ---- choosing who to haunt ----

    /** Whatever the owner hurts (with a hit, an arrow or an ability) becomes the one their Annoyance haunts. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOwnerHits(EntityDamageByEntityEvent event) {
        Entity damager = event.getDamager();
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) {
            damager = shooter;
        }
        if (!(damager instanceof Player owner) || !(event.getEntity() instanceof LivingEntity victim)) {
            return;
        }
        Annoyance annoyance = annoyances.get(owner.getUniqueId());
        if (annoyance == null || victim.equals(annoyance.brain.mob()) || victim.getUniqueId().equals(annoyance.target)
            || !Targets.isTargetable(annoyance.brain.getOwner(), victim)) {
            return;
        }
        annoyance.target = victim.getUniqueId();
        appearBehind(annoyance, victim);           // it starts hover-range behind its new victim
    }

    // ---- every tick ----

    private void tick() {
        int now = Bukkit.getCurrentTick();
        for (Annoyance annoyance : annoyances.values().toArray(new Annoyance[0])) {
            Mob mob = annoyance.brain.mob();
            if (!mob.isValid()) {
                annoyances.remove(annoyance.brain.ownerId(), annoyance);
                continue;
            }
            LivingEntity target = annoyance.target();
            if (target != null && !stillHaunting(mob, target)) {
                annoyance.target = null;
                target = null;
            }
            if (target == null) {
                floatBesideOwner(annoyance);
            } else {
                haunt(annoyance, target, now);
            }
            mob.setVelocity(new Vector());
            mob.setFallDistance(0);
            drawCloud(annoyance, now);
        }
        if (annoyances.isEmpty() && task != null) {
            task.cancel();
            task = null;
        }
    }

    private static boolean stillHaunting(Mob mob, LivingEntity target) {
        return target.isValid() && !target.isDead() && target.getWorld().equals(mob.getWorld())
            && target.getLocation().distanceSquared(mob.getLocation()) <= GIVE_UP * GIVE_UP
            && !(target instanceof Player player && (!player.isOnline() || player.getGameMode() == org.bukkit.GameMode.SPECTATOR));
    }

    /** With nobody to haunt it floats at its owner's right shoulder. */
    private static void floatBesideOwner(Annoyance annoyance) {
        Mob mob = annoyance.brain.mob();
        Player owner = annoyance.brain.getOwner().getPlayer();
        if (owner == null || !owner.isOnline()) {
            return;
        }
        Location at = owner.getLocation();
        Vector forward = at.getDirection().setY(0);
        if (forward.lengthSquared() < 1.0E-6) {
            forward = new Vector(0, 0, 1);
        }
        forward.normalize();
        Vector right = new Vector(-forward.getZ(), 0, forward.getX());
        Location goal = at.clone().add(right.multiply(SIDE)).add(0, HEIGHT, 0);
        Location here = mob.getLocation();
        boolean far = !here.getWorld().equals(goal.getWorld()) || here.distanceSquared(goal) > SNAP_DISTANCE * SNAP_DISTANCE;
        mob.teleport(far ? goal : here.clone().add(goal.toVector().subtract(here.toVector()).multiply(SETTLE)));
    }

    /**
     * One step of the haunting. Its spot is described around the target: how far it is from them (flat), and how far
     * round from the way they face (0 in front, 180 behind). Watched: it backs straight away until hover-range. Not
     * watched: it circles round towards their back, and once behind them it closes in. It moves at a capped speed
     * towards that spot, so it can be outrun, and catches up by reappearing behind them every so often.
     */
    private void haunt(Annoyance annoyance, LivingEntity target, int now) {
        Settings s = annoyance.settings;
        Mob mob = annoyance.brain.mob();
        Location here = mob.getLocation();
        Location feet = target.getLocation();
        double chest = target.getHeight() * 0.6;
        Vector fromTarget = here.toVector().subtract(feet.toVector()).setY(0);
        double distance = fromTarget.length();

        // too far away for too long: it reappears hover-range behind them
        if (distance > s.hoverRange() + 0.5 && now - annoyance.lastCatchUp >= s.catchUpTicks()) {
            appearBehind(annoyance, target);
            return;
        }

        boolean watched = isWatching(target, mob, s.lookAngle());
        Vector facing = feet.getDirection().setY(0);
        if (facing.lengthSquared() < 1.0E-6) {
            facing = new Vector(0, 0, 1);
        }
        facing.normalize();
        Vector toward = distance < 1.0E-3 ? facing.clone().multiply(-1) : fromTarget.clone().multiply(1 / distance);

        Vector goalOffset;
        double speed;
        if (watched) {
            // stared down: straight back, away from them, up to hover-range
            goalOffset = toward.clone().multiply(Math.max(distance, Math.min(s.hoverRange(), distance + s.retreatSpeed())));
            speed = s.retreatSpeed();
        } else {
            // unseen: swing round towards their back, and close in once it is behind them
            double round = signedAngle(facing, toward);                 // -180..180, 0 = in front of them
            double behind = Math.abs(round);
            double turn = Math.copySign(Math.min(s.orbitSpeed(), 180 - behind), round == 0 ? 1 : round);
            Vector around = rotate(toward, turn);
            double radius = behind >= BEHIND ? Math.max(0, distance - s.moveSpeed()) : Math.min(distance, s.hoverRange());
            goalOffset = around.multiply(radius);
            speed = s.moveSpeed();
        }

        Location goal = feet.clone().add(goalOffset).add(0, chest, 0);
        Vector step = goal.toVector().subtract(here.toVector());
        double length = step.length();
        if (length > speed) {
            step.multiply(speed / length);
        }
        Location next = here.clone().add(step);
        keepClear(next, target.getBoundingBox(), s.minDistance());
        // it always faces them, so its (invisible) body never turns its back
        next.setDirection(feet.clone().add(0, chest, 0).toVector().subtract(next.toVector()));
        mob.teleport(next);

        // close enough to touch: it hurts them every damage-interval-ticks
        double reach = Math.max(s.touchRange(), s.minDistance() + 0.1);
        if (distanceTo(target.getBoundingBox(), next.toVector()) <= reach && now >= annoyance.nextHurt) {
            annoyance.nextHurt = now + Math.max(1, s.damageInterval());
            BattlePlugin.getInstance().getDamageService().damage(annoyance.brain.getOwner(), target, s.damage());
        }
    }

    /** Moves a spot out until it is at least `min` blocks from the box (straight away from the box). */
    private static void keepClear(Location spot, BoundingBox box, double min) {
        if (min <= 0) {
            return;
        }
        double cx = Math.max(box.getMinX(), Math.min(spot.getX(), box.getMaxX()));
        double cy = Math.max(box.getMinY(), Math.min(spot.getY(), box.getMaxY()));
        double cz = Math.max(box.getMinZ(), Math.min(spot.getZ(), box.getMaxZ()));
        double dx = spot.getX() - cx, dy = spot.getY() - cy, dz = spot.getZ() - cz;
        double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (d >= min) {
            return;
        }
        if (d < 1.0E-6) {
            // inside their box: out sideways, from their middle
            double mx = spot.getX() - box.getCenterX(), mz = spot.getZ() - box.getCenterZ();
            double flat = Math.sqrt(mx * mx + mz * mz);
            if (flat < 1.0E-6) {
                mx = 1;
                mz = 0;
                flat = 1;
            }
            double out = Math.max(box.getWidthX(), box.getWidthZ()) / 2 + min;
            spot.setX(box.getCenterX() + mx / flat * out);
            spot.setZ(box.getCenterZ() + mz / flat * out);
            return;
        }
        spot.setX(cx + dx / d * min);
        spot.setY(cy + dy / d * min);
        spot.setZ(cz + dz / d * min);
    }

    /** Puts it hover-range straight behind the target, at their chest height. */
    private static void appearBehind(Annoyance annoyance, LivingEntity target) {
        Location feet = target.getLocation();
        Vector back = feet.getDirection().setY(0);
        if (back.lengthSquared() < 1.0E-6) {
            back = new Vector(0, 0, 1);
        }
        back.normalize().multiply(-annoyance.settings.hoverRange());
        Location at = feet.clone().add(back).add(0, target.getHeight() * 0.6, 0);
        at.setDirection(back.clone().multiply(-1));
        annoyance.brain.mob().teleport(at);
        annoyance.lastCatchUp = Bukkit.getCurrentTick();
    }

    /**
     * True if the target is looking roughly at it (within lookAngle degrees of where their eyes point, up to
     * LOOK_REACH away) with nothing in between.
     */
    private static boolean isWatching(LivingEntity target, Mob mob, double lookAngle) {
        Location eyes = target.getEyeLocation();
        Vector toIt = mob.getLocation().add(0, mob.getHeight() / 2, 0).toVector().subtract(eyes.toVector());
        double distance = toIt.length();
        if (distance < 1.0E-3) {
            return true;
        }
        if (distance > LOOK_REACH) {
            return false;
        }
        double angle = Math.toDegrees(eyes.getDirection().angle(toIt));
        return angle <= lookAngle && target.hasLineOfSight(mob);
    }

    /** The signed flat angle (degrees, -180..180) from `from` to `to`, both horizontal. */
    private static double signedAngle(Vector from, Vector to) {
        double cross = from.getX() * to.getZ() - from.getZ() * to.getX();
        double dot = from.getX() * to.getX() + from.getZ() * to.getZ();
        return Math.toDegrees(Math.atan2(cross, dot));
    }

    /** A horizontal vector turned by this many degrees (the same sense as signedAngle). */
    private static Vector rotate(Vector v, double degrees) {
        double r = Math.toRadians(degrees);
        double cos = Math.cos(r), sin = Math.sin(r);
        return new Vector(v.getX() * cos - v.getZ() * sin, 0, v.getX() * sin + v.getZ() * cos);
    }

    /** How far a point is from a box (0 inside it). */
    private static double distanceTo(BoundingBox box, Vector point) {
        double dx = Math.max(Math.max(box.getMinX() - point.getX(), 0), point.getX() - box.getMaxX());
        double dy = Math.max(Math.max(box.getMinY() - point.getY(), 0), point.getY() - box.getMaxY());
        double dz = Math.max(Math.max(box.getMinZ() - point.getZ(), 0), point.getZ() - box.getMaxZ());
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    // ---- what it looks like ----

    /**
     * A few faint white wisps on the edge of a lumpy, slowly shifting cloud about a block across, centred on its body.
     * The edge is a ball whose radius wobbles with direction and time, so the outline is irregular and never still;
     * each tick only a handful of points on it are drawn, so it is barely there. Now and then a breath of white smoke.
     */
    private static void drawCloud(Annoyance annoyance, int now) {
        Mob mob = annoyance.brain.mob();
        World world = mob.getWorld();
        Location center = mob.getLocation().add(0, mob.getHeight() / 2, 0);
        Player owner = annoyance.brain.getOwner().getPlayer();
        ThreadLocalRandom random = ThreadLocalRandom.current();
        double t = now * 0.06;
        boolean smoke = now % 6 == 0;
        for (Player viewer : world.getPlayers()) {
            if (viewer.getLocation().distanceSquared(center) > VIEW_RANGE * VIEW_RANGE) {
                continue;
            }
            if (viewer.equals(owner)) {
                drawForOwner(viewer, annoyance, center, t);
            } else {
                drawForOthers(viewer, annoyance, center, t, smoke);
            }
        }
    }

    /** The owner's view: a thick, dark, lumpy ball of black dust with a few black wisps of smoke. */
    private static void drawForOwner(Player viewer, Annoyance annoyance, Location center, double t) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < OWNER_WISPS; i++) {
            double y = random.nextDouble(-1, 1);
            double around = random.nextDouble(Math.PI * 2);
            double flat = Math.sqrt(1 - y * y);
            double x = flat * Math.cos(around), z = flat * Math.sin(around);
            double lump = 1 + 0.28 * Math.sin(3 * x + 2 * z + t + annoyance.phaseA)
                + 0.18 * Math.sin(4 * y - 3 * x + t * 0.7 + annoyance.phaseB);
            // a solid body: points all through the ball, not only on its skin
            double r = CLOUD_RADIUS * lump * Math.cbrt(random.nextDouble(0.15, 1));
            viewer.spawnParticle(Particle.DUST, center.getX() + x * r, center.getY() + y * r * 0.8, center.getZ() + z * r,
                1, 0, 0, 0, 0, SHADE);
        }
        viewer.spawnParticle(Particle.LARGE_SMOKE, center, 1, 0.2, 0.15, 0.2, 0.002);
    }

    /** Everyone else's view: a few faint white wisps on the edge of the cloud, and now and then a breath of smoke. */
    private static void drawForOthers(Player viewer, Annoyance annoyance, Location center, double t, boolean smoke) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < WISPS; i++) {
            // a random direction on the ball
            double y = random.nextDouble(-1, 1);
            double around = random.nextDouble(Math.PI * 2);
            double flat = Math.sqrt(1 - y * y);
            double x = flat * Math.cos(around), z = flat * Math.sin(around);
            // the lumps: bigger one way, smaller another, all drifting
            double lump = 1 + 0.28 * Math.sin(3 * x + 2 * z + t + annoyance.phaseA)
                + 0.18 * Math.sin(4 * y - 3 * x + t * 0.7 + annoyance.phaseB);
            double r = CLOUD_RADIUS * lump;
            viewer.spawnParticle(Particle.DUST, center.getX() + x * r, center.getY() + y * r * 0.8, center.getZ() + z * r,
                1, 0, 0, 0, 0, WISP);
        }
        if (smoke) {
            viewer.spawnParticle(Particle.WHITE_SMOKE, center, 1, 0.18, 0.12, 0.18, 0.002);
        }
    }
}
