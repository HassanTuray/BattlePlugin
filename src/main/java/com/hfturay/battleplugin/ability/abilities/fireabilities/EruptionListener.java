package com.hfturay.battleplugin.ability.abilities.fireabilities;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.bukkit.Particle;
import org.bukkit.entity.FallingBlock;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityChangeBlockEvent;

/**
 * The blocks an eruption hurls out are falling blocks. When one comes down it must not turn into a real block: it
 * crumbles into a puff of sparks and smoke where it lands, and the world is left as it was.
 */
public final class EruptionListener implements Listener {

    private static final Set<UUID> DEBRIS = ConcurrentHashMap.newKeySet();

    static void track(UUID debris) {
        DEBRIS.add(debris);
    }

    static void forget(UUID debris) {
        DEBRIS.remove(debris);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onLand(EntityChangeBlockEvent event) {
        if (!(event.getEntity() instanceof FallingBlock debris) || !DEBRIS.remove(debris.getUniqueId())) {
            return;
        }
        event.setCancelled(true);
        debris.getWorld().spawnParticle(Particle.LAVA, debris.getLocation(), 3, 0.2, 0.2, 0.2, 0);
        debris.getWorld().spawnParticle(Particle.LARGE_SMOKE, debris.getLocation(), 4, 0.2, 0.2, 0.2, 0.02);
        debris.remove();
    }
}
