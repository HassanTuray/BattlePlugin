package com.hfturay.battleplugin.domainservice.kaleidoscope;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.combatservice.Knockback;
import com.hfturay.battleplugin.combatservice.PotionGrant;

/**
 * Those a tornado has thrown: they levitate, silenced, for "tornado-lift-ticks", then drop, and take
 * "tornado-fall-damage" as they hit the floor (in place of the game's fall damage). This carries on if green ends
 * while they are still in the air.
 */
final class Updrafts {

    /** Longest to wait for someone to land before the damage is dealt anyway (caught on a ledge, say). */
    private static final int FALL_LIMIT = 100;
    /** After landing, a moment in which no tornado can take them again. */
    private static final int SPARE_TICKS = 40;

    private static final class Flight {
        final LivingEntity victim;
        PotionGrant levitation;
        int age = 0;

        Flight(LivingEntity victim) {
            this.victim = victim;
        }
    }

    private final KaleidoscopeEffects effects;
    private final Map<LivingEntity, Flight> flights = new HashMap<>();
    private final Map<LivingEntity, Integer> spared = new HashMap<>();

    Updrafts(KaleidoscopeEffects effects) {
        this.effects = effects;
    }

    boolean holds(LivingEntity victim) {
        return flights.containsKey(victim);
    }

    boolean justLanded(LivingEntity victim) {
        return spared.containsKey(victim);
    }

    void lift(LivingEntity victim) {
        int ticks = effects.ticks("tornado-lift-ticks");
        Flight flight = new Flight(victim);
        flight.levitation = PotionGrant.give(victim, new PotionEffect(PotionEffectType.LEVITATION, ticks,
            effects.ticks("tornado-lift-amplifier"), false, false, true));
        flights.put(victim, flight);
        Knockback.set(victim, new Vector(0, 0.8, 0));
        effects.silence(victim, ticks);
        effects.sound(victim.getLocation(), Sound.ENTITY_BREEZE_WIND_BURST, 2.0f, 0.8f);
    }

    void tick() {
        spared.replaceAll((victim, left) -> left - 1);
        spared.values().removeIf(left -> left <= 0);
        int lift = effects.ticks("tornado-lift-ticks");
        for (Flight flight : new ArrayList<>(flights.values())) {
            LivingEntity victim = flight.victim;
            if (!victim.isValid() || victim.isDead() || !victim.getWorld().equals(effects.world())) {
                drop(flight);
                continue;
            }
            victim.setFallDistance(0);      // the tornado's damage is the fall damage
            if (++flight.age <= lift) {
                continue;
            }
            boolean down = victim.isOnGround() || victim.getLocation().getY() <= effects.floorY() + 0.1;
            if (down || flight.age > lift + FALL_LIMIT) {
                drop(flight);
                spared.put(victim, SPARE_TICKS);
                effects.hurt(victim, effects.number("tornado-fall-damage"));
                effects.sound(victim.getLocation(), Sound.ENTITY_PLAYER_BIG_FALL, 1.5f, 0.8f);
            }
        }
    }

    private void drop(Flight flight) {
        flight.levitation.take();
        flights.remove(flight.victim);
    }

    void clear() {
        for (Flight flight : new ArrayList<>(flights.values())) {
            flight.victim.setFallDistance(0);
            drop(flight);
        }
        spared.clear();
    }
}
