package com.hfturay.battleplugin.domainservice.seattlemist;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.combatservice.Knockback;
import com.hfturay.battleplugin.shikigamiservice.BrainShikigami;
import com.hfturay.battleplugin.shikigamiservice.ShikigamiTrigger;
import com.hfturay.battleplugin.stunservice.Stun;

/**
 * The Mist Stalker's three moves. Each has its own cooldown; while one runs the stalker's brain waits (setBusy) and the
 * move drives the mob itself, tick by tick.
 *
 *  - Despair (its prey within striking range, at random): it grabs them and hoists them into the air, where they hang
 *    silenced and unable to move while black shadows swirl round them; one heart every 10 ticks, three in all.
 *  - Impending Doom (its prey too far away, at random): it stands still and a black, wispy rope pulls them towards its
 *    mouth. The pull grows stronger every tick they resist, until they are latched on. Then it carries them, silenced
 *    and helpless, through six rapid, violent movements round the dome (leaps, slams, dashes, thrusts into the air,
 *    zig-zags), a heart each time a new one starts. The last one is always a slam back to the floor.
 *  - Darkness Dash (its prey too far away, at random): it dashes at them at lightning speed, trying to go right through
 *    them, catching them in its mouth on the way and carrying on until it hits a wall, where they are slammed for two
 *    hearts. Someone who dodges it is left alone.
 *
 * Only those who can see the stalker (the chosen one and its caster) see the rope, the dash's trail and its wind-up and
 * hear its sounds; everyone sees the shadows round its victim and the impacts.
 */
public final class StalkerMoves {

    /** Every number, read from abilities.yml (SeattleMist) when the domain is cast. Damage is in health points. */
    public record Settings(int despairCooldown, double despairChance, double despairHoist, int despairHoldTicks,
                           double despairDamage, int despairPulseTicks,
                           double farDistance, double farChance,
                           int doomCooldown, int doomMovements, double doomDamage, double doomPull,
                           double doomPullGrowth, int doomMaxPullTicks,
                           int dashCooldown, double dashSpeed, double dashDamage) { }

    /** How often (ticks) it considers using a move. */
    public static final int DECIDE_TICKS = 10;

    /** Where a held victim's feet are, from the stalker's feet: in front of its mouth (the model's skull). */
    private static final double HOLD_FORWARD = 2.4;
    private static final double HOLD_UP = 1.9;
    /** How tall the stalker is, to keep its head (and what it holds) under the dome's roof. */
    private static final double HEIGHT = 4.5;
    /** Ticks it takes to hoist a Despair victim up. */
    private static final int HOIST_TICKS = 8;
    /** Ticks the Darkness Dash winds up before it goes. */
    private static final int DASH_WINDUP_TICKS = 6;
    /** Ticks between Impending Doom's movements. */
    private static final int DOOM_GAP_TICKS = 3;
    /** The strongest Impending Doom's pull gets (blocks per tick). */
    private static final double MAX_PULL = 3.0;

    private static final Particle.DustOptions SHADOW = new Particle.DustOptions(Color.fromRGB(12, 10, 16), 1.6f);
    private static final Particle.DustOptions WISP = new Particle.DustOptions(Color.fromRGB(28, 24, 34), 0.9f);

    private final Settings settings;
    /** The middle of the dome, at floor level (the top of the floor blocks). */
    private final Location anchor;
    /** The dome's inside radius (to its wall). */
    private final double inner;

    private int despairReadyAt = 0;
    private int doomReadyAt = 0;
    private int dashReadyAt = 0;
    private Move current;

    public StalkerMoves(Settings settings, Location anchor, double inner) {
        this.settings = settings;
        this.anchor = anchor.clone();
        this.inner = inner;
    }

    /** The trigger the stalker's spec carries: every DECIDE_TICKS, if it has prey and no move running, maybe use one. */
    public ShikigamiTrigger trigger() {
        return new ShikigamiTrigger(self -> current == null && self.target() != null, DECIDE_TICKS, this::decide);
    }

    /** Ends whatever move is running and lets its victim go (the domain is ending). */
    public void stop() {
        if (current != null) {
            current.finish();
        }
    }

    private void decide(BrainShikigami self) {
        LivingEntity prey = self.target();
        Mob mob = self.mob();
        if (prey == null || !prey.isValid() || prey.isDead() || !prey.getWorld().equals(mob.getWorld())) {
            return;
        }
        int now = Bukkit.getCurrentTick();
        ThreadLocalRandom random = ThreadLocalRandom.current();
        boolean inReach = mob.getBoundingBox().expand(self.spec().attackRange()).overlaps(prey.getBoundingBox());
        if (inReach) {
            if (now >= despairReadyAt && random.nextDouble() < settings.despairChance()) {
                despairReadyAt = now + settings.despairCooldown();
                new Despair(self, prey).begin();
            }
            return;
        }
        double distance = prey.getLocation().distance(mob.getLocation());
        if (distance < settings.farDistance() || random.nextDouble() >= settings.farChance()) {
            return;
        }
        boolean doom = now >= doomReadyAt;
        boolean dash = now >= dashReadyAt;
        if (doom && dash) {
            doom = random.nextBoolean();
            dash = !doom;
        }
        if (doom) {
            doomReadyAt = now + settings.doomCooldown();
            new ImpendingDoom(self, prey).begin();
        } else if (dash) {
            dashReadyAt = now + settings.dashCooldown();
            new DarknessDash(self, prey).begin();
        }
    }

    // ============================================================================================ the shared parts

    /** One run of a move: drives the stalker (and its victim) every tick until step() says it is done. */
    private abstract class Move extends BukkitRunnable {
        final BrainShikigami self;
        final Mob mob;
        final LivingEntity victim;
        private final boolean gravityBefore;
        private Stun stun;
        private boolean holding = false;
        private boolean finished = false;
        private int tick = 0;

        Move(BrainShikigami self, LivingEntity victim) {
            this.self = self;
            this.mob = self.mob();
            this.victim = victim;
            this.gravityBefore = mob.hasGravity();
        }

        void begin() {
            current = this;
            self.setBusy(true);
            mob.setGravity(false);
            mob.setVelocity(new Vector());
            runTaskTimer(BattlePlugin.getInstance(), 0L, 1L);
        }

        /** One tick of the move (t counts from 0). Returns true when it is over. */
        abstract boolean step(int t);

        @Override
        public final void run() {
            if (finished) {
                return;
            }
            if (!mob.isValid() || self.isDead() || !victim.isValid() || victim.isDead()
                || !victim.getWorld().equals(mob.getWorld())
                || (victim instanceof Player player && !player.isOnline())) {
                finish();
                return;
            }
            try {
                if (step(tick++)) {
                    finish();
                }
            } catch (RuntimeException e) {
                BattlePlugin.getInstance().getLogger().log(Level.WARNING, "A Mist Stalker move failed; ending it", e);
                finish();
            }
        }

        /** The victim can no longer move or use abilities until let go. */
        void hold() {
            if (holding) {
                return;
            }
            holding = true;
            stun = new Stun(victim, 20 * 60);
            stun.lockX = true;
            stun.lockY = true;
            stun.lockZ = true;
            stun.showSparks = false;
            BattlePlugin.getInstance().getStunService().add(victim, stun);
            if (victim instanceof Player) {
                BattlePlugin.getInstance().getSilenceService().silence(victim.getUniqueId(), 20 * 60, this);
            }
        }

        void letGo() {
            if (!holding) {
                return;
            }
            holding = false;
            BattlePlugin.getInstance().getStunService().remove(stun);
            BattlePlugin.getInstance().getSilenceService().release(victim.getUniqueId(), this);
            victim.setFallDistance(0);
            if (victim instanceof Player player && player.isOnline()) {
                BattlePlugin.getInstance().getFallImmunityService().grantFallImmunity(player);
            }
        }

        boolean holding() {
            return holding;
        }

        /** Over: the victim is let go, and the stalker's brain takes over again. Safe to call twice. */
        void finish() {
            if (finished) {
                return;
            }
            finished = true;
            try {
                cancel();
            } catch (IllegalStateException e) {
                // never scheduled
            }
            letGo();
            if (mob.isValid()) {
                mob.setGravity(gravityBefore);
                mob.setFallDistance(0);
                mob.setVelocity(new Vector());
                self.setBusy(false);
            }
            if (current == this) {
                current = null;
            }
        }

        // ---- moving things ----

        /** Puts the stalker here, facing that way (horizontally). */
        void place(Location at, Vector facing) {
            Location to = at.clone();
            Vector flat = facing == null ? null : facing.clone().setY(0);
            if (flat != null && flat.lengthSquared() > 1.0e-6) {
                to.setDirection(flat);
            } else {
                to.setYaw(mob.getLocation().getYaw());
            }
            to.setPitch(0);
            mob.teleport(to);
            mob.setRotation(to.getYaw(), 0);
            mob.setVelocity(new Vector());
            mob.setFallDistance(0);
        }

        /** Turns the stalker (where it stands) to face the victim. */
        void faceVictim() {
            place(mob.getLocation(), victim.getLocation().toVector().subtract(mob.getLocation().toVector()));
        }

        /** Where a held victim's feet go, for the stalker standing here. */
        Location holdPoint(Location stalker) {
            return stalker.clone().add(forward(stalker.getYaw()).multiply(HOLD_FORWARD)).add(0, HOLD_UP, 0);
        }

        /** Moves the victim here, keeping the way they look (a player can still look round). */
        void carry(Location at) {
            Location to = at.clone();
            if (victim instanceof Player player) {
                to.setYaw(player.getLocation().getYaw());
                to.setPitch(player.getLocation().getPitch());
            }
            victim.teleport(to);
            victim.setVelocity(new Vector());
            victim.setFallDistance(0);
        }

        /** Who can see the stalker: the chosen one (if a player) and its caster. Its own effects are only for them. */
        List<Player> seers() {
            List<Player> seers = new ArrayList<>();
            if (victim instanceof Player player && player.isOnline()) {
                seers.add(player);
            }
            Player owner = self.getOwner().getPlayer();
            if (owner != null && owner.isOnline() && !seers.contains(owner)) {
                seers.add(owner);
            }
            return seers;
        }

        void soundToSeers(Location at, Sound sound, float volume, float pitch) {
            for (Player seer : seers()) {
                seer.playSound(at, sound, SoundCategory.HOSTILE, volume, pitch);
            }
        }

        void dustToSeers(Location at, Particle.DustOptions dust, int count, double spread) {
            for (Player seer : seers()) {
                seer.spawnParticle(Particle.DUST, at, count, spread, spread, spread, 0, dust);
            }
        }

        void particleToSeers(Particle particle, Location at, int count, double spread, double speed) {
            for (Player seer : seers()) {
                seer.spawnParticle(particle, at, count, spread, spread, spread, speed);
            }
        }

        /** Hurts the victim, the stalker's caster credited. */
        void hurt(double amount) {
            BattlePlugin.getInstance().getDamageService().damage(self.getOwner(), victim, amount);
        }
    }

    /** The way a yaw faces, flat. */
    private static Vector forward(float yaw) {
        double radians = Math.toRadians(yaw);
        return new Vector(-Math.sin(radians), 0, Math.cos(radians));
    }

    /**
     * The nearest spot to this one where the stalker fits inside the dome with whatever it holds in front of it: not
     * below the floor, not through the wall, and its head under the roof.
     */
    private Location insideForStalker(Location at) {
        double room = inner - 1.5;
        Vector flat = at.toVector().subtract(anchor.toVector()).setY(0);
        double distance = flat.length();
        double farthest = Math.max(0, room - HOLD_FORWARD - 0.5);
        if (distance > farthest && distance > 1.0e-6) {
            flat.multiply(farthest / distance);
            distance = farthest;
        }
        double reach = distance + HOLD_FORWARD;
        double highest = Math.max(0, Math.sqrt(Math.max(0, room * room - reach * reach)) - HEIGHT);
        double height = Math.max(0, Math.min(highest, at.getY() - anchor.getY()));
        Location inside = anchor.clone().add(flat).add(0, height, 0);
        inside.setYaw(at.getYaw());
        return inside;
    }

    /** A random spot on the floor of the dome where the stalker fits. */
    private Location randomFloorSpot() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        double radius = Math.max(1, inner - 1.5 - HOLD_FORWARD - 1.5) * Math.sqrt(random.nextDouble());
        double angle = random.nextDouble() * Math.PI * 2;
        return anchor.clone().add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
    }

    private static Location lerp(Location from, Location to, double p) {
        return from.clone().add(to.toVector().subtract(from.toVector()).multiply(p));
    }

    /** Black shadows swirling round someone (everyone sees these). */
    private static void swirl(LivingEntity victim, int t) {
        World world = victim.getWorld();
        Location base = victim.getLocation();
        for (int i = 0; i < 4; i++) {
            double angle = t * 0.45 + i * Math.PI / 2;
            double height = (t * 0.12 + i * 0.5) % 2.2;
            double radius = 0.9 - height * 0.15;
            Location at = base.clone().add(Math.cos(angle) * radius, height, Math.sin(angle) * radius);
            world.spawnParticle(Particle.DUST, at, 2, 0.05, 0.05, 0.05, 0, SHADOW);
        }
        if (t % 3 == 0) {
            world.spawnParticle(Particle.SMOKE, base.clone().add(0, 1, 0), 3, 0.4, 0.6, 0.4, 0.01);
        }
        if (t % 5 == 0) {
            world.spawnParticle(Particle.SQUID_INK, base.clone().add(0, 1, 0), 2, 0.3, 0.5, 0.3, 0.02);
        }
    }

    /** A heavy landing or hit against a wall (everyone sees and hears it). */
    private static void impact(Location at, float volume) {
        World world = at.getWorld();
        world.spawnParticle(Particle.EXPLOSION, at, 2, 0.6, 0.3, 0.6, 0);
        world.spawnParticle(Particle.LARGE_SMOKE, at, 20, 1.2, 0.3, 1.2, 0.05);
        world.spawnParticle(Particle.DUST, at, 30, 1.5, 0.4, 1.5, 0, SHADOW);
        world.playSound(at, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.HOSTILE, volume, 0.6f);
    }

    // ============================================================================================ Despair

    /** Grabs its prey, hoists them into the air and holds them there in swirling shadow: a heart every pulse. */
    private final class Despair extends Move {
        private final Location from;
        private final Location to;

        Despair(BrainShikigami self, LivingEntity victim) {
            super(self, victim);
            this.from = victim.getLocation();
            Location up = from.clone().add(0, settings.despairHoist(), 0);
            // under the roof, inside the wall
            double room = inner - 2.5;
            Vector off = up.toVector().subtract(anchor.toVector());
            if (off.length() > room) {
                up = anchor.clone().add(off.multiply(room / off.length()));
                up.setY(Math.max(up.getY(), from.getY()));
            }
            this.to = up;
        }

        @Override
        void begin() {
            super.begin();
            hold();
            faceVictim();
            self.body().play("attack");
            soundToSeers(mob.getEyeLocation(), Sound.ENTITY_WARDEN_ROAR, 1.5f, 0.6f);
            victim.getWorld().playSound(victim.getLocation(), Sound.ENTITY_PHANTOM_SWOOP, SoundCategory.HOSTILE, 1.2f, 0.5f);
        }

        @Override
        boolean step(int t) {
            faceVictim();
            if (t < HOIST_TICKS) {
                double p = (t + 1) / (double) HOIST_TICKS;
                carry(lerp(from, to, 1 - (1 - p) * (1 - p)));       // fast at first, easing into the top
                swirl(victim, t);
                return false;
            }
            int held = t - HOIST_TICKS;
            carry(to);
            swirl(victim, t);
            if (held > 0 && held % Math.max(1, settings.despairPulseTicks()) == 0) {
                hurt(settings.despairDamage());
                victim.getWorld().playSound(victim.getLocation(), Sound.ENTITY_WITHER_HURT, SoundCategory.HOSTILE, 0.8f, 0.5f);
                victim.getWorld().spawnParticle(Particle.SQUID_INK, victim.getLocation().add(0, 1, 0), 15, 0.4, 0.6, 0.4, 0.05);
            }
            return held >= settings.despairHoldTicks();
        }
    }

    // ============================================================================================ Impending Doom

    private enum Style { LEAP, SLAM, DASH, THRUST, ZIGZAG }

    /**
     * Pulls its prey to its mouth with a black rope (stronger every tick they resist), then carries them through rapid,
     * violent movements round the dome: a heart each time a new one starts.
     */
    private final class ImpendingDoom extends Move {
        private boolean latched = false;
        private int pullTicks = 0;
        /** The stalker's position for each tick of the movement under way. */
        private final List<Location> path = new ArrayList<>();
        private int movementsDone = 0;
        private Style lastStyle;

        ImpendingDoom(BrainShikigami self, LivingEntity victim) {
            super(self, victim);
        }

        @Override
        void begin() {
            super.begin();
            faceVictim();
            soundToSeers(mob.getEyeLocation(), Sound.ENTITY_WARDEN_SONIC_CHARGE, 1.5f, 0.5f);
        }

        @Override
        boolean step(int t) {
            if (!latched) {
                pull();
                return false;
            }
            if (path.isEmpty()) {
                if (movementsDone >= settings.doomMovements()) {
                    throwOff();
                    return true;
                }
                plan(movementsDone == settings.doomMovements() - 1);
                movementsDone++;
                hurt(settings.doomDamage());
                victim.getWorld().playSound(victim.getLocation(), Sound.ENTITY_PLAYER_ATTACK_STRONG, SoundCategory.HOSTILE, 1.0f, 0.6f);
            }
            Location before = mob.getLocation();
            Location next = path.remove(0);
            Vector travel = next.toVector().subtract(before.toVector());
            place(next, travel.lengthSquared() > 0.01 ? travel : null);
            carry(holdPoint(mob.getLocation()));
            trail(before, mob.getLocation());
            swirl(victim, t);
            return false;
        }

        /** The rope: the victim is drawn to the mouth, harder every tick they hold out, until latched on. */
        private void pull() {
            faceVictim();
            Location mouth = holdPoint(mob.getLocation());
            Vector toMouth = mouth.toVector().subtract(victim.getLocation().toVector());
            double distance = toMouth.length();
            rope(mouth.clone().add(0, 0.9, 0), victim.getLocation().add(0, 1.0, 0));
            if (distance < 1.3 || pullTicks >= settings.doomMaxPullTicks()) {
                latch();
                return;
            }
            double strength = Math.min(MAX_PULL, settings.doomPull() + settings.doomPullGrowth() * pullTicks);
            Knockback.set(victim, toMouth.normalize().multiply(Math.min(strength, distance)));
            victim.setFallDistance(0);
            if (pullTicks % 6 == 0) {
                soundToSeers(mob.getEyeLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 1.2f, 0.5f + pullTicks * 0.01f);
                victim.getWorld().playSound(victim.getLocation(), Sound.BLOCK_SCULK_CATALYST_BLOOM, SoundCategory.HOSTILE, 0.8f, 0.5f);
            }
            pullTicks++;
        }

        private void latch() {
            latched = true;
            hold();
            carry(holdPoint(mob.getLocation()));
            self.body().play("attack");
            soundToSeers(mob.getEyeLocation(), Sound.ENTITY_EVOKER_FANGS_ATTACK, 1.5f, 0.5f);
            victim.getWorld().playSound(victim.getLocation(), Sound.ENTITY_PHANTOM_BITE, SoundCategory.HOSTILE, 1.2f, 0.5f);
        }

        /** The black, wispy rope from the mouth to the victim (only those who see the stalker see it). */
        private void rope(Location from, Location to) {
            Vector line = to.toVector().subtract(from.toVector());
            double length = line.length();
            if (length < 0.1) {
                return;
            }
            Vector step = line.clone().multiply(0.35 / length);
            ThreadLocalRandom random = ThreadLocalRandom.current();
            Location at = from.clone();
            for (double d = 0; d < length; d += 0.35) {
                // wispy: a little sway, a few strands drifting off
                double sway = Math.sin(d * 1.3 + pullTicks * 0.6) * 0.12;
                dustToSeers(at.clone().add(sway, sway * 0.5, -sway), SHADOW, 1, 0.02);
                if (random.nextInt(4) == 0) {
                    dustToSeers(at, WISP, 1, 0.18);
                }
                at.add(step);
            }
            if (pullTicks % 2 == 0) {
                particleToSeers(Particle.SMOKE, to, 2, 0.2, 0.01);
            }
        }

        /** The next movement: somewhere in the dome, and a violent way of getting there. The last is always a slam. */
        private void plan(boolean last) {
            Location start = mob.getLocation();
            Style style;
            if (last) {
                style = Style.SLAM;
            } else {
                Style[] styles = Style.values();
                do {
                    style = styles[ThreadLocalRandom.current().nextInt(styles.length)];
                } while (style == lastStyle && styles.length > 1);
            }
            lastStyle = style;
            ThreadLocalRandom random = ThreadLocalRandom.current();
            Location floor = randomFloorSpot();
            switch (style) {
                case DASH -> line(start, floor, Math.max(3, (int) Math.ceil(start.distance(floor) / 2.4)));
                case LEAP -> {
                    int ticks = 10 + random.nextInt(4);
                    double apex = 4 + random.nextDouble() * 4;
                    for (int i = 1; i <= ticks; i++) {
                        double p = i / (double) ticks;
                        path.add(insideForStalker(lerp(start, floor, p).add(0, 4 * apex * p * (1 - p), 0)));
                    }
                }
                case SLAM -> {
                    Location top = insideForStalker(start.clone().add(0, 5 + random.nextDouble() * 3, 0));
                    line(start, top, 4);
                    for (int i = 0; i < 2; i++) {
                        path.add(top.clone());
                    }
                    line(top, floor, 3);
                }
                case THRUST -> {
                    Location air = insideForStalker(floor.clone().add(0, 4 + random.nextDouble() * 4, 0));
                    line(start, air, 4);
                }
                case ZIGZAG -> {
                    Vector across = floor.toVector().subtract(start.toVector()).setY(0);
                    Vector side = across.lengthSquared() < 1.0e-6 ? new Vector(1, 0, 0)
                        : new Vector(-across.getZ(), 0, across.getX()).normalize();
                    Location a = insideForStalker(lerp(start, floor, 0.33).add(side.clone().multiply(3)));
                    Location b = insideForStalker(lerp(start, floor, 0.66).add(side.clone().multiply(-3)));
                    line(start, a, 2);
                    line(a, b, 2);
                    line(b, floor, 2);
                }
            }
            slamming = style == Style.SLAM;
            Location end = path.isEmpty() ? start : path.get(path.size() - 1);
            for (int i = 0; i < DOOM_GAP_TICKS; i++) {
                path.add(end.clone());
            }
            soundToSeers(start, Sound.ENTITY_ENDER_DRAGON_FLAP, 1.2f, 0.6f);
        }

        /** This movement is a slam: its landing (the last step before the pause) hits the floor with an impact. */
        private boolean slamming = false;

        /** From one spot to another in a straight line over this many ticks (both kept inside the dome). */
        private void line(Location from, Location to, int ticks) {
            for (int i = 1; i <= ticks; i++) {
                path.add(insideForStalker(lerp(from, to, i / (double) ticks)));
            }
        }

        /** A smear of shadow behind the stalker; the slam's impact when it lands. */
        private void trail(Location from, Location to) {
            Vector line = to.toVector().subtract(from.toVector());
            double length = line.length();
            for (double d = 0; d < length; d += 0.7) {
                dustToSeers(from.clone().add(line.clone().multiply(d / length)).add(0, 1.5, 0), SHADOW, 2, 0.3);
            }
            if (slamming && path.size() == DOOM_GAP_TICKS) {
                impact(to, 1.2f);
                slamming = false;
            }
        }

        private void throwOff() {
            Vector away = forward(mob.getLocation().getYaw()).multiply(0.8).setY(0.5);
            letGo();
            Knockback.set(victim, away);
            victim.getWorld().playSound(victim.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, SoundCategory.HOSTILE, 1.0f, 0.6f);
        }
    }

    // ============================================================================================ Darkness Dash

    /** A lightning-fast dash through its prey: caught in its mouth on the way and slammed into the wall at the end. */
    private final class DarknessDash extends Move {
        private Location start;
        private Vector direction;
        private double length;
        private double travelled = 0;

        DarknessDash(BrainShikigami self, LivingEntity victim) {
            super(self, victim);
        }

        @Override
        void begin() {
            super.begin();
            faceVictim();
            soundToSeers(mob.getEyeLocation(), Sound.ENTITY_WARDEN_SONIC_CHARGE, 1.5f, 1.4f);
        }

        @Override
        boolean step(int t) {
            if (t < DASH_WINDUP_TICKS) {
                faceVictim();
                // shadow gathering round it
                particleToSeers(Particle.LARGE_SMOKE, mob.getLocation().add(0, 2, 0), 4, 0.8, 0.02);
                dustToSeers(mob.getLocation().add(0, 2, 0), SHADOW, 6, 1.0);
                return false;
            }
            if (t == DASH_WINDUP_TICKS) {
                aim();
                soundToSeers(mob.getEyeLocation(), Sound.ENTITY_WARDEN_SONIC_BOOM, 1.5f, 1.6f);
            }
            double speed = Math.max(0.5, settings.dashSpeed());
            Location before = mob.getLocation();
            Location holdBefore = holdPoint(before);
            travelled = Math.min(length, travelled + speed);
            Location next = start.clone().add(direction.clone().multiply(travelled));
            place(next, direction);
            Location holdNow = holdPoint(mob.getLocation());

            // straight through them: anyone the mouth sweeps past this tick is caught
            if (!holding() && distanceToSegment(victim.getLocation().toVector(), holdBefore.toVector(), holdNow.toVector()) < 1.8) {
                hold();
                self.body().play("attack");
                victim.getWorld().playSound(victim.getLocation(), Sound.ENTITY_PHANTOM_BITE, SoundCategory.HOSTILE, 1.2f, 0.5f);
            }
            if (holding()) {
                carry(holdNow);
            }
            Vector line = next.toVector().subtract(before.toVector());
            double moved = line.length();
            for (double d = 0; d < moved; d += 0.6) {
                Location at = before.clone().add(line.clone().multiply(d / moved));
                dustToSeers(at.clone().add(0, 2, 0), SHADOW, 3, 0.4);
                particleToSeers(Particle.SMOKE, at.clone().add(0, 1, 0), 1, 0.3, 0.0);
            }

            if (travelled < length) {
                return false;
            }
            // the wall
            Location wall = holdNow.clone().add(0, 0.9, 0);
            if (holding()) {
                hurt(settings.dashDamage());
                impact(wall, 2.0f);
                Vector bounce = direction.clone().setY(0).multiply(-0.6).setY(0.4);
                letGo();
                Knockback.set(victim, bounce);
            } else {
                impact(wall, 1.0f);
            }
            return true;
        }

        /**
         * Straight at the prey and on through them, as far as the stalker can go: to the first block in the way, or
         * the dome's wall (whichever comes first).
         */
        private void aim() {
            start = mob.getLocation();
            Vector toPrey = victim.getLocation().toVector().subtract(start.toVector());
            toPrey.setY(Math.max(0, toPrey.getY()));      // level, or up at someone in the air; never into the floor
            if (toPrey.lengthSquared() < 1.0e-6) {
                toPrey = forward(start.getYaw());
            }
            direction = toPrey.normalize();
            World world = mob.getWorld();
            double most = inner * 2;
            double blocked = most;
            // from its feet, its middle and what it holds at its mouth
            for (double up : new double[] { 0.3, 1.5, 2.9 }) {
                RayTraceResult hit = world.rayTraceBlocks(start.clone().add(0, up, 0), direction, most,
                    FluidCollisionMode.NEVER, true);
                if (hit != null) {
                    blocked = Math.min(blocked, hit.getHitPosition().distance(start.toVector().add(new Vector(0, up, 0))));
                }
            }
            double stop = Math.max(0, blocked - HOLD_FORWARD - 0.8);
            // and never through the dome's wall
            double inside = 0;
            for (double s = 0.5; s <= stop; s += 0.5) {
                Location at = start.clone().add(direction.clone().multiply(s));
                if (insideForStalker(at).distanceSquared(at) > 0.04) {
                    break;
                }
                inside = s;
            }
            length = Math.max(1, inside);
        }
    }

    /** Distance from a point to the line segment a-b. */
    private static double distanceToSegment(Vector point, Vector a, Vector b) {
        Vector ab = b.clone().subtract(a);
        double lengthSq = ab.lengthSquared();
        if (lengthSq < 1.0e-9) {
            return point.distance(a);
        }
        double t = Math.max(0, Math.min(1, point.clone().subtract(a).dot(ab) / lengthSq));
        return point.distance(a.clone().add(ab.multiply(t)));
    }

    /** For tests and logs. */
    @Override
    public String toString() {
        return "StalkerMoves[" + (current == null ? "idle" : current.getClass().getSimpleName()) + "]";
    }
}
