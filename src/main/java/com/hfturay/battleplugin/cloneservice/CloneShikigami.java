package com.hfturay.battleplugin.cloneservice;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Zombie;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.Keys;
import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.battleplayer.CloneCaster;
import com.hfturay.battleplugin.shikigamiservice.Body;
import com.hfturay.battleplugin.shikigamiservice.EndReason;
import com.hfturay.battleplugin.shikigamiservice.Shikigami;
import com.hfturay.battleplugin.shikigamiservice.ShikigamiBodies;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

/**
 * One clone: a shikigami with no mind of its own, wearing the Funhouse clown model. CloneService puts it in its place
 * every tick and casts moves through it. When something is in the way it is given its legs for a while and walks round,
 * then carries on being put in its place. Being a shikigami means its owner can never hit it, it drops nothing, and it
 * is cleaned up when its owner dies or leaves, or after a restart.
 */
final class CloneShikigami extends Shikigami {
    private static final String MODEL = "clown";
    /** Ticks the walk carries on after the last step, so one still tick between two steps does not restart it. */
    private static final int WALK_LINGER_TICKS = 4;
    /** The farthest it is moved in one tick when going back to its place, so it runs there instead of popping up. */
    private static final double MAX_STEP = 0.8;
    /** Farther from its place than this (the owner teleported) it just appears there. */
    private static final double LOST = 24;
    /** Walking round something: it gives up and appears in place if it has not got a block further in this long ... */
    private static final int STUCK_TICKS = 40;
    /** ... or is still not there after this long. */
    private static final int MAX_DETOUR_TICKS = 160;
    /** How often it works out its way again, as its place moves. */
    private static final int REPATH_TICKS = 5;
    /** Its legs while walking round something: quicker than a sprinting player, to catch up. */
    private static final double DETOUR_SPEED = 0.42;

    final int number;
    final CloneCaster caster;
    /** This clone's own copy of each move it has cast, so combos and one-at-a-time rules work per clone. */
    final Map<Class<? extends Ability>, Ability> moves = new HashMap<>();
    final Body body;

    /** Degrees round the victim from the owner to this clone. */
    double angle;
    /** Blocks from the victim, or 0 to stay as far from them as the owner is. */
    final double distance;

    private final CloneService service;
    private int steppedAt = -WALK_LINGER_TICKS;
    private boolean walking = false;

    /** Set to put it straight in its place next time, walls or not (a swap). */
    boolean jump = false;
    private boolean detouring = false;
    private int detourTicks;
    private int stillTicks;
    private Location stillAt;
    private Location lastAt;

    CloneShikigami(Mob mob, BattlePlayer owner, CloneService service, int number, double angle, double distance,
                   double health, double damageMultiplier) {
        super(mob, owner);
        this.service = service;
        this.number = number;
        this.angle = angle;
        this.distance = distance;
        this.setDisplayName("Clone " + number);

        configureShikigami(mob, owner);
        AttributeInstance maxHealth = mob.getAttribute(Attribute.GENERIC_MAX_HEALTH);
        if (maxHealth != null) {
            maxHealth.setBaseValue(Math.max(1, health));
            mob.setHealth(maxHealth.getValue());
        }
        // The mob is set up first (a model copies its name for the name tag), then dressed in its body.
        this.body = ShikigamiBodies.create(mob, MODEL, Map.of("attack", List.of("attack")));
        if (body.providesNametag()) {
            mob.setCustomNameVisible(false);
        }
        this.caster = new CloneCaster(owner.getPlayer(), mob, damageMultiplier);
    }

    @Override
    public void configureShikigami(Mob mob, BattlePlayer owner) {
        mob.customName(Component.text(getDisplayName(), NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        mob.setCustomNameVisible(true);
        mob.getPersistentDataContainer().set(Keys.shikigamiOwner, PersistentDataType.STRING,
            owner.getPlayer().getUniqueId().toString());

        Bukkit.getMobGoals().removeAllGoals(mob);
        mob.setAI(false);               // it only goes where it is put, except when walking round something
        mob.setSilent(true);
        mob.setCollidable(false);
        mob.setRemoveWhenFarAway(false);
        mob.setCanPickupItems(false);
        mob.getEquipment().clear();
        if (mob instanceof Zombie zombie) {
            zombie.setAdult();
            zombie.setShouldBurnInDay(false);
        }
        // the health in the settings is all it has: no zombie armour, and no calling for help when hurt
        zero(mob, Attribute.GENERIC_ARMOR);
        zero(mob, Attribute.ZOMBIE_SPAWN_REINFORCEMENTS);
        zero(mob, Attribute.GENERIC_BURNING_TIME);
        AttributeInstance speed = mob.getAttribute(Attribute.GENERIC_MOVEMENT_SPEED);
        if (speed != null) {
            speed.setBaseValue(DETOUR_SPEED);
        }
    }

    private static void zero(Mob mob, Attribute attribute) {
        AttributeInstance instance = mob.getAttribute(attribute);
        if (instance != null) {
            instance.setBaseValue(0);
        }
    }

    @Override
    public boolean mayTarget(Entity entity) {
        return false;
    }

    /** Clones never stop their owner summoning real shikigami. */
    @Override
    public boolean countsTowardLimit() {
        return false;
    }

    /**
     * One tick towards its place: put straight there (or a long stride nearer) when nothing is in the way, on foot round
     * it when something is.
     */
    void goTo(Location place) {
        Mob mob = getMob();
        Location here = mob.getLocation();
        if (jump || !here.getWorld().equals(place.getWorld()) || here.distanceSquared(place) > LOST * LOST) {
            jump = false;
            stopDetour();
            mob.teleport(place);
        } else if (CloneService.clearWay(here, place)) {
            stopDetour();
            Location next = place;
            Vector step = place.toVector().subtract(here.toVector());
            if (step.lengthSquared() > MAX_STEP * MAX_STEP) {
                next = here.clone().add(step.normalize().multiply(MAX_STEP));
                next.setYaw(place.getYaw());
                next.setPitch(place.getPitch());
            }
            animate(here, next);
            mob.teleport(next);
        } else {
            detour(place);
        }
        mob.setFallDistance(0);
    }

    /** Something is in the way: walk (the game finds the way round), and give up if that gets nowhere. */
    private void detour(Location place) {
        Mob mob = getMob();
        Location here = mob.getLocation();
        if (!detouring) {
            detouring = true;
            detourTicks = 0;
            stillTicks = 0;
            stillAt = here;
            lastAt = here;
            mob.setAI(true);
        }
        animate(lastAt, here);
        lastAt = here;

        if (here.distanceSquared(stillAt) > 1) {
            stillAt = here;
            stillTicks = 0;
        } else {
            stillTicks++;
        }
        if (stillTicks >= STUCK_TICKS || detourTicks >= MAX_DETOUR_TICKS) {
            stopDetour();
            CloneService.poof(here);
            mob.teleport(place);
            CloneService.poof(place);
            return;
        }
        if (detourTicks++ % REPATH_TICKS == 0) {
            mob.getPathfinder().moveTo(place, 1.0);
        }
    }

    private void stopDetour() {
        if (!detouring) {
            return;
        }
        detouring = false;
        Mob mob = getMob();
        mob.getPathfinder().stopPathfinding();
        mob.setAI(false);
        mob.setVelocity(new Vector());
    }

    /**
     * BetterModel only walks mobs that move by themselves, and a clone is mostly put in its place, so the walk is started
     * and stopped here.
     */
    private void animate(Location from, Location to) {
        int now = Bukkit.getCurrentTick();
        double x = to.getX() - from.getX();
        double z = to.getZ() - from.getZ();
        if (x * x + z * z > 0.02 * 0.02) {
            steppedAt = now;
        }
        boolean moving = now - steppedAt < WALK_LINGER_TICKS;
        if (moving != walking) {
            walking = moving;
            if (moving) {
                body.playLooping("walk");
            } else {
                body.stop("walk");
            }
        }
    }

    @Override
    public boolean tick() {
        service.place(this);
        return false;
    }

    @Override
    protected void onEnded(EndReason reason) {
        body.remove();
        service.ended(this, reason);
    }
}
