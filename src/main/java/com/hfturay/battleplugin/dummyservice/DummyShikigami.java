package com.hfturay.battleplugin.dummyservice;

import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Raider;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.Keys;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.shikigamiservice.Body;
import com.hfturay.battleplugin.shikigamiservice.EndReason;
import com.hfturay.battleplugin.shikigamiservice.Shikigami;
import com.hfturay.battleplugin.shikigamiservice.ShikigamiBodies;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

/**
 * A training dummy in the world: a shikigami that nobody owns, so everyone can hit it. It has no goals of its own and
 * never attacks; it only wanders (if asked to) and goes back to where it was spawned (if asked to). It keeps its AI
 * switched on so that knockback, launches and stuns move it the way they would move a player.
 */
final class DummyShikigami extends Shikigami {
    /** BetterModel player model (players/dummy.bbmodel): a player body with idle, walk and death animations. */
    private static final String MODEL = "dummy";
    /** How far from home a wandering dummy strolls. */
    private static final double WANDER_RADIUS = 6;

    final DummyService.Dummy dummy;
    private final DummyService service;
    private final Body body;

    private int untilReset;
    private int untilStroll = 20;
    private String shown = "";

    DummyShikigami(Mob mob, DummyService service, DummyService.Dummy dummy, OfflinePlayer skin) {
        super(mob, null);
        this.service = service;
        this.dummy = dummy;
        this.untilReset = dummy.settings.resetTicks();
        this.setDisplayName("Dummy");

        configureShikigami(mob, null);
        this.body = ShikigamiBodies.createPlayer(mob, MODEL, skin);
    }

    @Override
    public void configureShikigami(Mob mob, BattlePlayer owner) {
        DummyService.Settings settings = dummy.settings;
        mob.getPersistentDataContainer().set(Keys.dummy, PersistentDataType.BYTE, (byte) 1);

        Bukkit.getMobGoals().removeAllGoals(mob);
        mob.setSilent(true);
        mob.setRemoveWhenFarAway(false);
        mob.setPersistent(false);       // never saved: DummyService brings it back when its chunk loads
        mob.setCanPickupItems(false);
        mob.getEquipment().clear();
        if (mob instanceof Raider raider) {
            raider.setPatrolLeader(false);
            raider.setCanJoinRaid(false);
        }

        set(mob, Attribute.GENERIC_ARMOR, 0);
        // a mob's ground speed goes up with the square of this number; 0.1 squared-out is a walking player
        set(mob, Attribute.GENERIC_MOVEMENT_SPEED, Math.sqrt(0.1 * settings.speed()));
        AttributeInstance maxHealth = mob.getAttribute(Attribute.GENERIC_MAX_HEALTH);
        if (maxHealth != null) {
            maxHealth.setBaseValue(settings.health());
            mob.setHealth(maxHealth.getValue());
        }

        showHealth();
        mob.setCustomNameVisible(true);
    }

    private static void set(Mob mob, Attribute attribute, double value) {
        AttributeInstance instance = mob.getAttribute(attribute);
        if (instance != null) {
            instance.setBaseValue(value);
        }
    }

    /** The name above it carries its health. Only sent when the number changes. */
    private void showHealth() {
        Mob mob = getMob();
        AttributeInstance maxHealth = mob.getAttribute(Attribute.GENERIC_MAX_HEALTH);
        double max = maxHealth != null ? maxHealth.getValue() : mob.getHealth();
        String health = (int) Math.ceil(mob.getHealth()) + " / " + (int) Math.ceil(max);
        if (health.equals(shown)) {
            return;
        }
        shown = health;
        mob.customName(Component.text("Dummy ", NamedTextColor.GOLD).decorate(TextDecoration.BOLD)
            .append(Component.text(health + " ❤", NamedTextColor.RED)));
    }

    /** It was just hurt: the wait before going home starts again, so a combo is never interrupted. */
    void hurt() {
        untilReset = dummy.settings.resetTicks();
    }

    @Override
    public boolean tick() {
        showHealth();
        if (dummy.settings.resetTicks() > 0 && --untilReset <= 0) {
            untilReset = dummy.settings.resetTicks();
            goHome();
        }
        if (dummy.settings.wander()) {
            stroll();
        }
        return false;
    }

    private void goHome() {
        Mob mob = getMob();
        Location home = dummy.home;
        if (mob.getWorld().equals(home.getWorld()) && mob.getLocation().distanceSquared(home) < 0.25) {
            return;
        }
        mob.getPathfinder().stopPathfinding();
        mob.teleport(home);
        mob.setVelocity(new Vector());
        mob.setFallDistance(0);
    }

    private void stroll() {
        Mob mob = getMob();
        if (mob.getPathfinder().hasPath() || --untilStroll > 0) {
            return;
        }
        ThreadLocalRandom random = ThreadLocalRandom.current();
        untilStroll = random.nextInt(20, 60);       // a short stop between strolls
        if (mob.getWorld().equals(dummy.home.getWorld())) {
            mob.getPathfinder().moveTo(dummy.home.clone().add(
                random.nextDouble(-WANDER_RADIUS, WANDER_RADIUS), 0, random.nextDouble(-WANDER_RADIUS, WANDER_RADIUS)));
        }
    }

    @Override
    public boolean mayTarget(Entity entity) {
        return false;
    }

    @Override
    public boolean countsTowardLimit() {
        return false;
    }

    @Override
    protected void onEnded(EndReason reason) {
        body.remove();
        service.ended(this, reason);
    }
}
