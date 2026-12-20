package com.hfturay.battleplugin.cloneservice;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.ability.AbilityFactory;
import com.hfturay.battleplugin.ability.AbilityRegistry;
import com.hfturay.battleplugin.ability.AbilitySlot;
import com.hfturay.battleplugin.abilityschedulerservice.ScheduledAbilityTask;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.shikigamiservice.EndReason;
import com.hfturay.battleplugin.targetingservice.Targets;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

/**
 * Everything about clones. Casting Clones only arms it: the next player or mob the owner damages gets two clones round
 * them. Every tick each clone is put at its angle round that victim (from wherever the owner is) and turned to aim at
 * the spot the owner is looking at. When the owner uses an attack or elemental move, each clone casts its own copy.
 * Domains and maximum techniques are on the amethyst shard, so clones never cast them.
 *
 * A clone with a wall in the way walks round it (see CloneShikigami) and goes back to its place afterwards. A wall
 * between the victim and a clone's place pulls that place in to the near side of the wall.
 *
 * Once the victim is gone, the clones keep the same places relative to the owner and move with them.
 */
public final class CloneService implements Listener {

    /** The numbers from abilities.yml (Clones section), read when Clones is cast. Health is in points (2 = a heart). */
    public record Settings(double health, double angle1, double distance1, double angle2, double distance2,
                           double minDistance, double maxDistance, boolean stackDamage, double damageMultiplier) { }

    /** Clones is cast and waiting for a hit. */
    private record Armed(BattlePlayer owner, Ability ability, Settings settings, ScheduledAbilityTask timer) { }

    /** A player's clones that are out. */
    private static final class Group {
        final BattlePlayer owner;
        final Ability ability;
        final Settings settings;
        final CloneShikigami[] clones = new CloneShikigami[2];
        LivingEntity victim;
        /** From the owner to the middle of the formation. Kept up to date so it can carry on without a victim. */
        Vector offset = new Vector();

        Group(BattlePlayer owner, Ability ability, Settings settings) {
            this.owner = owner;
            this.ability = ability;
            this.settings = settings;
        }
    }

    private static final double AIM_RANGE = 64;
    /** How long one body's hit keeps that body from hitting the same victim again (the game's own delay). */
    private static final int HIT_WINDOW_TICKS = 10;

    private final Map<UUID, Armed> armed = new HashMap<>();
    private final Map<UUID, Group> groups = new HashMap<>();
    /** For each caster (the player or a clone): the tick it last got a fresh hit on each victim. */
    private final Map<BattlePlayer, Map<UUID, Integer>> hits = new HashMap<>();
    private final AbilityFactory factory = new AbilityFactory();

    // ---- arming ----

    public boolean isArmed(UUID owner) {
        return armed.containsKey(owner);
    }

    public boolean bothOut(UUID owner) {
        Group group = groups.get(owner);
        return group != null && group.clones[0] != null && group.clones[1] != null;
    }

    /** Whether this owner's clones are out with their hits set to add up with the owner's. */
    public boolean stacksDamage(UUID owner) {
        Group group = groups.get(owner);
        return group != null && group.settings.stackDamage();
    }

    public boolean isOut(UUID owner, int number) {
        Group group = groups.get(owner);
        return group != null && group.clones[number - 1] != null && group.clones[number - 1].getMob().isValid();
    }

    /** Waits `ticks` for the owner to hit someone. */
    public void arm(BattlePlayer owner, Ability ability, Settings settings, int ticks) {
        UUID id = owner.getPlayer().getUniqueId();
        ScheduledAbilityTask timer = new ScheduledAbilityTask(Math.max(1, ticks), ability) {
            @Override
            protected void onFinish() {
                armed.remove(id);
                tell(owner, "Your clones faded: you did not hit anyone");
            }

            @Override
            protected void onCancel() {
                armed.remove(id);
            }
        };
        armed.put(id, new Armed(owner, ability, settings, timer));
        BattlePlugin.getInstance().getAbilityScheduler().schedule(timer);
        tell(owner, "Clones ready: your next hit summons them");
    }

    /** Disarms, and ends any clones out. */
    public void dismiss(UUID owner) {
        Armed waiting = armed.remove(owner);
        if (waiting != null) {
            waiting.timer().cancel();
        }
        Group group = groups.get(owner);
        if (group != null) {
            for (CloneShikigami clone : group.clones) {
                if (clone != null) {
                    clone.kill();
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        if (armed.isEmpty()) {
            return;
        }
        Entity damager = event.getDamager();
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) {
            damager = shooter;
        }
        Armed waiting = armed.get(damager.getUniqueId());
        if (waiting == null || !(event.getEntity() instanceof LivingEntity victim)
            || !Targets.isTargetable(waiting.owner(), victim)) {
            return;
        }
        armed.remove(damager.getUniqueId());
        waiting.timer().cancel();
        Location where = victim.getLocation();
        // Next tick: the hit (and whatever it does to them) finishes first.
        Bukkit.getScheduler().runTask(BattlePlugin.getInstance(), () -> spawn(waiting, victim, where));
    }

    private void spawn(Armed waiting, LivingEntity victim, Location where) {
        BattlePlayer owner = waiting.owner();
        Player player = owner.getPlayer();
        UUID id = player.getUniqueId();
        if (!player.isOnline() || player.isDead() || !where.getWorld().equals(player.getWorld())) {
            return;
        }
        // Cast again with one still out: the new pair replaces it.
        Group old = groups.remove(id);
        if (old != null) {
            for (CloneShikigami clone : old.clones) {
                if (clone != null) {
                    clone.kill();
                }
            }
        }
        Settings settings = waiting.settings();
        Group group = new Group(owner, waiting.ability(), settings);
        group.victim = victim.isValid() && !victim.isDead() ? victim : null;
        group.offset = where.toVector().subtract(player.getLocation().toVector());
        groups.put(id, group);

        for (int number = 1; number <= 2; number++) {
            double angle = number == 1 ? settings.angle1() : settings.angle2();
            double distance = number == 1 ? settings.distance1() : settings.distance2();
            Location at = spot(player, middle(group, player.getLocation()), angle, distance, settings);
            Zombie mob = at.getWorld().spawn(at, Zombie.class, CreatureSpawnEvent.SpawnReason.CUSTOM, false, zombie -> { });
            CloneShikigami clone = new CloneShikigami(mob, owner, this, number, angle, distance, settings.health(),
                settings.damageMultiplier());
            group.clones[number - 1] = clone;
            BattlePlugin.getInstance().getShikigamiService().add(clone);
            place(clone);
            poof(mob.getLocation());
        }
    }

    // ---- where they stand and look ----

    /** The middle of the formation: the victim, or once they are gone, the same place relative to the owner. */
    private Location middle(Group group, Location ownerAt) {
        LivingEntity victim = group.victim;
        if (victim != null) {
            if (victim.isValid() && !victim.isDead() && victim.getWorld().equals(ownerAt.getWorld())) {
                group.offset = victim.getLocation().toVector().subtract(ownerAt.toVector());
                return victim.getLocation();
            }
            group.victim = null;
        }
        return ownerAt.clone().add(group.offset);
    }

    /** Where a clone should stand: the owner's place turned `angle` degrees round the middle, as near as there is room. */
    private Location spot(Player owner, Location middle, double angle, double distance, Settings settings) {
        Location ownerAt = owner.getLocation();
        Vector out = ownerAt.toVector().subtract(middle.toVector()).setY(0);
        double ownerDistance = out.length();
        if (ownerDistance < 1.0E-3) {
            out = ownerAt.getDirection().setY(0).multiply(-1);
            if (out.lengthSquared() < 1.0E-6) {
                out = new Vector(0, 0, 1);
            }
        }
        out.normalize().rotateAroundY(Math.toRadians(angle));
        double radius = distance > 0 ? distance : ownerDistance;
        radius = Math.max(settings.minDistance(), Math.min(radius, Math.max(settings.minDistance(), settings.maxDistance())));

        @SuppressWarnings("deprecation")
        boolean grounded = owner.isOnGround();
        // As far out as the formation says, or nearer: somewhere with no wall between it and the victim. Failing that
        // (a victim up on something), somewhere the owner has a clear way to.
        Location fromOwner = null;
        for (double part = 1.0; part > 0.2; part -= 0.25) {
            Location wanted = middle.clone().add(out.clone().multiply(radius * part));
            wanted.setY(ownerAt.getY());
            Location free = freeSpot(wanted, grounded);
            if (free == null) {
                continue;
            }
            if (clearWay(middle, free)) {
                return free;
            }
            if (fromOwner == null && clearWay(ownerAt, free)) {
                fromOwner = free;
            }
        }
        return fromOwner != null ? fromOwner : ownerAt;
    }

    /**
     * Whether someone could go straight from one place to the other. Looked at above knee height, so a single block in
     * the way is only a step, while a wall, a fence, a pane or a barrier is not.
     */
    static boolean clearWay(Location from, Location to) {
        Vector way = to.toVector().subtract(from.toVector());
        double length = way.length();
        if (length < 0.05) {
            return true;
        }
        way.multiply(1 / length);
        for (double height : new double[] { 1.1, 1.7 }) {
            if (from.getWorld().rayTraceBlocks(from.clone().add(0, height, 0), way, length,
                    FluidCollisionMode.NEVER, true) != null) {
                return false;
            }
        }
        return true;
    }

    /** The wanted spot, or one a little above or below it, with room to stand; null if there is none. */
    private static Location freeSpot(Location wanted, boolean grounded) {
        World world = wanted.getWorld();
        if (!world.isChunkLoaded(wanted.getBlockX() >> 4, wanted.getBlockZ() >> 4)) {
            return null;
        }
        // on the ground at most a step up (not on top of a wall); in the air it follows the owner higher
        for (int up : grounded ? new int[] { 0, 1, -1, -2 } : new int[] { 0, 1, 2, -1, -2 }) {
            Location at = wanted.clone().add(0, up, 0);
            if (at.getBlock().isPassable() && at.clone().add(0, 1, 0).getBlock().isPassable()) {
                return grounded ? onGround(at) : at;
            }
        }
        return null;
    }

    /** Down to the ground if it is close below, so a clone does not hang in the air off a step while you walk. */
    private static Location onGround(Location at) {
        Location down = at.clone();
        for (int i = 0; i < 4; i++) {
            Block below = down.clone().add(0, -0.01, 0).getBlock();
            if (!below.isPassable()) {
                return down;
            }
            down.setY(below.getY());
        }
        return at;      // a drop: stay level with the owner
    }

    /** The point the owner is looking at. */
    private static Vector aimPoint(BattlePlayer owner) {
        Location eye = owner.eyeLocation();
        Vector direction = eye.getDirection();
        RayTraceResult hit = eye.getWorld().rayTrace(eye, direction, AIM_RANGE, FluidCollisionMode.NEVER, true, 0.15,
            entity -> Targets.isTargetable(owner, entity));
        return hit != null ? hit.getHitPosition() : eye.toVector().add(direction.multiply(AIM_RANGE));
    }

    /** Takes one clone a tick towards where it belongs right now, aiming where the owner aims. */
    void place(CloneShikigami clone) {
        BattlePlayer owner = clone.getOwner();
        Player player = owner.getPlayer();
        Group group = groups.get(player.getUniqueId());
        Mob mob = clone.getMob();
        if (group == null || group.clones[clone.number - 1] != clone || player.isDead() || !mob.isValid()) {
            return;
        }
        Location at = spot(player, middle(group, player.getLocation()), clone.angle, clone.distance, group.settings);
        face(at, owner, mob.getEyeHeight());
        clone.goTo(at);
    }

    /** Turns a place so that eyes at this height above it look at what the owner is looking at. */
    private static void face(Location at, BattlePlayer owner, double eyeHeight) {
        Vector look = aimPoint(owner).subtract(at.toVector().add(new Vector(0, eyeHeight, 0)));
        if (look.lengthSquared() > 1.0E-6) {
            at.setDirection(look);
        } else {
            at.setYaw(owner.getPlayer().getLocation().getYaw());
            at.setPitch(owner.getPlayer().getLocation().getPitch());
        }
    }

    // ---- moves ----

    /** The owner used a move: every clone casts its own copy, if it is one clones copy. */
    public void mirror(BattlePlayer owner, Ability used) {
        Group group = groups.get(owner.getPlayer().getUniqueId());
        if (group == null || !used.copiedByClones() || !onCopiedItem(used)) {
            return;
        }
        for (CloneShikigami clone : group.clones) {
            if (clone == null || !clone.getMob().isValid()) {
                continue;
            }
            // aim from wherever it is (it may be off walking round something)
            Location facing = clone.getMob().getLocation();
            face(facing, owner, clone.getMob().getEyeHeight());
            clone.getMob().setRotation(facing.getYaw(), facing.getPitch());
            try {
                Ability copy = clone.moves.computeIfAbsent(used.getClass(), type -> factory.create(type, clone.caster));
                copy.copyStateFrom(used);
                copy.castAsClone();
                clone.body.play("attack");
            } catch (RuntimeException e) {
                BattlePlugin.getInstance().getLogger().log(Level.WARNING,
                    "A clone could not cast " + used.getId(), e);
            }
        }
    }

    /** Only moves on the attack (magma cream) and elemental (blaze rod) items are copied. */
    private static boolean onCopiedItem(Ability ability) {
        return AbilityRegistry.of(ability.getClass())
            .map(entry -> entry.slot() == AbilitySlot.ATTACK || entry.slot() == AbilitySlot.ELEMENTAL)
            .orElse(false);
    }

    /**
     * Just before a hit lands. The game ignores a second hit on someone for half a second, which would swallow the
     * clones' hits, so while clones are out each of the three casters gets its own half second.
     */
    public void beforeHit(BattlePlayer attacker, Entity victim) {
        if (attacker == null || !(victim instanceof LivingEntity living)) {
            return;
        }
        Group group = groups.get(attacker.getPlayer().getUniqueId());
        if (group == null || !group.settings.stackDamage()) {
            return;
        }
        Map<UUID, Integer> own = hits.computeIfAbsent(attacker, caster -> new HashMap<>());
        int now = Bukkit.getCurrentTick();
        Integer last = own.get(victim.getUniqueId());
        if (last == null || now - last >= HIT_WINDOW_TICKS) {
            living.setNoDamageTicks(0);
            own.put(victim.getUniqueId(), now);
        }
    }

    // ---- swapping ----

    /** The owner and clone `number` trade places. False if that clone is not there. */
    public boolean swap(BattlePlayer owner, int number) {
        Player player = owner.getPlayer();
        Group group = groups.get(player.getUniqueId());
        if (group == null || !isOut(player.getUniqueId(), number)) {
            return false;
        }
        CloneShikigami clone = group.clones[number - 1];
        Location mine = player.getLocation();
        Location theirs = clone.getMob().getLocation();
        if (!theirs.getWorld().equals(mine.getWorld())) {
            return false;
        }
        Location middle = middle(group, mine);
        double turned = clone.angle;

        // Turned with the move, so what was in front of you still is.
        Location to = theirs.clone();
        to.setYaw(mine.getYaw() - (float) turned);
        to.setPitch(mine.getPitch());
        if (!player.teleport(to)) {
            return false;
        }
        player.setFallDistance(0);

        // Each clone keeps its number; the angles are now measured from where you stand.
        clone.angle = -turned;
        CloneShikigami other = group.clones[2 - number];
        if (other != null) {
            other.angle -= turned;
        }
        group.offset = middle.toVector().subtract(to.toVector());

        clone.jump = true;          // it takes your old place at once, walls or not
        place(clone);
        if (other != null) {
            place(other);
        }
        poof(mine);
        poof(to);
        return true;
    }

    // ---- ending ----

    /** A clone is over (killed, or its owner died or left). Every one lost starts the cooldown afresh. */
    void ended(CloneShikigami clone, EndReason reason) {
        hits.remove(clone.caster);
        // what it was still doing (a typhoon round it, a beam) stops with it
        BattlePlugin.getInstance().getAbilityScheduler()
            .cancelWhere(task -> task.cancelOnOwnerDeath() && clone.moves.containsValue(task.getAbility()));

        UUID id = clone.getOwner().getPlayer().getUniqueId();
        Group group = groups.get(id);
        if (group == null || group.clones[clone.number - 1] != clone) {
            return;     // already replaced by a new pair
        }
        group.clones[clone.number - 1] = null;
        if (reason != EndReason.SHUTDOWN) {
            group.ability.startCooldown();
        }
        if (group.clones[0] == null && group.clones[1] == null) {
            groups.remove(id);
            hits.remove(group.owner);
        }
    }

    // ---- small things ----

    static void poof(Location at) {
        Location middle = at.clone().add(0, 1, 0);
        middle.getWorld().spawnParticle(Particle.LARGE_SMOKE, middle, 20, 0.3, 0.6, 0.3, 0.02);
        middle.getWorld().playSound(middle, Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, SoundCategory.PLAYERS, 1.0f, 1.2f);
    }

    private static void tell(BattlePlayer owner, String message) {
        owner.getPlayer().sendActionBar(Component.text(message, NamedTextColor.AQUA).decorate(TextDecoration.BOLD));
    }
}
