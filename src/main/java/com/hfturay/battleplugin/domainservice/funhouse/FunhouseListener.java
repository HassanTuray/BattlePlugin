package com.hfturay.battleplugin.domainservice.funhouse;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.PotionSplashEvent;

import com.hfturay.battleplugin.BattlePlugin;

/**
 * Keeps the Funhouse's TNT and monsters from wrecking things: their explosions never break blocks (the tent and the
 * wheel are temporary blocks), nothing the Funhouse spawned (TNT, monsters, their arrows, creeper blasts, witch potions)
 * ever targets or hurts the caster who rolled them, and the monsters drop nothing.
 */
public final class FunhouseListener implements Listener {

    /** Entity the Funhouse spawned -> the caster whose game it belongs to. */
    private static final Map<UUID, UUID> TRACKED = new ConcurrentHashMap<>();

    static void track(UUID entity, UUID caster) {
        TRACKED.put(entity, caster);
    }

    static void forget(UUID entity) {
        TRACKED.remove(entity);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onExplode(EntityExplodeEvent event) {
        UUID id = event.getEntity().getUniqueId();
        if (TRACKED.containsKey(id)) {
            event.blockList().clear();
            event.setYield(0);
            // the blast hurts people just after this event, so it stays tracked for a moment
            Bukkit.getScheduler().runTaskLater(BattlePlugin.getInstance(), () -> TRACKED.remove(id), 2L);
        }
    }

    /** The caster this thing belongs to: it is a Funhouse entity, or a projectile / blast one shot or lit. */
    private static UUID ownerOf(Entity entity) {
        if (entity == null) {
            return null;
        }
        UUID caster = TRACKED.get(entity.getUniqueId());
        if (caster == null && entity instanceof Projectile projectile
            && projectile.getShooter() instanceof Entity shooter) {
            caster = TRACKED.get(shooter.getUniqueId());
        }
        return caster;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        UUID victim = event.getEntity().getUniqueId();
        UUID caster = ownerOf(event.getDamager());
        if (caster == null) {
            caster = ownerOf(event.getDamageSource().getDirectEntity());
        }
        if (caster == null) {
            caster = ownerOf(event.getDamageSource().getCausingEntity());
        }
        if (caster != null && caster.equals(victim)) {
            event.setCancelled(true);
        }
    }

    /** Monsters spawned for a round never pick the caster as their target. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTarget(EntityTargetEvent event) {
        UUID caster = TRACKED.get(event.getEntity().getUniqueId());
        if (caster != null && event.getTarget() != null && caster.equals(event.getTarget().getUniqueId())) {
            event.setCancelled(true);
            event.setTarget(null);
        }
    }

    /** A witch's potion never touches the caster. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSplash(PotionSplashEvent event) {
        UUID caster = ownerOf(event.getEntity());
        if (caster == null) {
            return;
        }
        for (LivingEntity hit : event.getAffectedEntities().toArray(new LivingEntity[0])) {
            if (hit.getUniqueId().equals(caster)) {
                event.setIntensity(hit, 0);
            }
        }
    }

    /** While the dice are rolling nobody in the Funhouse takes damage, whatever it comes from (the void excepted). */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAnyDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && event.getCause() != EntityDamageEvent.DamageCause.VOID
            && event.getCause() != EntityDamageEvent.DamageCause.KILL
            && event.getCause() != EntityDamageEvent.DamageCause.SUICIDE && FunhouseGame.noDamage(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onDeath(EntityDeathEvent event) {
        if (TRACKED.remove(event.getEntity().getUniqueId()) != null) {
            event.getDrops().clear();
            event.setDroppedExp(0);
        }
    }
}
