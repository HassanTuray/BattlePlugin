package com.hfturay.battleplugin.stunservice;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.combatservice.ImmunityService;

/**
 * Keeps track of stunned entities and ticks their stuns.
 *
 * Stuns overlap: an entity can have several at once, each running out on its own, and it is held by all of them
 * together (an axis is locked if any stun locks it). A move ending its own stun (remove(stun)) never ends another
 * move's. removeStun / clear end every stun on the entity: only for moves meant to free someone, and for death
 * and quitting. A stun is dropped as soon as it is over, so only running stuns are kept.
 */
public final class StunService implements Listener {
    private final Map<UUID, List<Stun>> stuns = new HashMap<>();
    private final ImmunityService immunity;
    private final Logger logger;
    private BukkitTask loop;

    public StunService(ImmunityService immunity, Logger logger) {
        this.immunity = immunity;
        this.logger = logger;
    }

    public void start(Plugin plugin) {
        loop = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    /** Ends every stun and stops the loop. */
    public void shutdown() {
        if (loop != null) {
            loop.cancel();
            loop = null;
        }
        for (List<Stun> list : stuns.values()) {
            for (Stun stun : list) {
                safeCancel(stun);
            }
        }
        stuns.clear();
    }

    /** Advances every stun by one tick. Public so it can be driven without a server. */
    public void tick() {
        for (Map.Entry<UUID, List<Stun>> entry : new ArrayList<>(stuns.entrySet())) {
            for (Stun stun : new ArrayList<>(entry.getValue())) {
                boolean over;
                try {
                    over = stun.tick(immunity);
                } catch (RuntimeException e) {
                    logger.log(Level.WARNING, "Stun failed and was ended", e);
                    safeCancel(stun);
                    over = true;
                }
                if (over) {
                    entry.getValue().remove(stun);
                }
            }
            if (entry.getValue().isEmpty()) {
                stuns.remove(entry.getKey(), entry.getValue());
            }
        }
    }

    // ---- adding / removing ----

    public void add(BattlePlayer battlePlayer, Stun stun) {
        add(battlePlayer.getPlayer(), stun);
    }

    /** Adds a stun on top of any the entity already has. */
    public void add(Entity entity, Stun stun) {
        List<Stun> list = stuns.computeIfAbsent(entity.getUniqueId(), k -> new ArrayList<>());
        if (!list.contains(stun)) {
            list.add(stun);
        }
    }

    /** Ends this one stun (the move that gave it is done with it). Any other stuns on the entity carry on. */
    public void remove(Stun stun) {
        if (stun == null || stun.target == null) {
            return;
        }
        List<Stun> list = stuns.get(stun.target.getUniqueId());
        if (list != null && list.remove(stun)) {
            safeCancel(stun);
            if (list.isEmpty()) {
                stuns.remove(stun.target.getUniqueId());
            }
        }
    }

    /** Ends every stun on the entity, whoever gave it. For moves meant to free someone. */
    public void removeStun(BattlePlayer battlePlayer) {
        removeStun(battlePlayer.getPlayer());
    }

    /** Ends every stun on the entity, whoever gave it. For moves meant to free someone. */
    public void removeStun(Entity entity) {
        removeStun(entity.getUniqueId());
    }

    /** Ends every stun on the entity, whoever gave it. */
    public void removeStun(UUID id) {
        List<Stun> list = stuns.remove(id);
        if (list != null) {
            for (Stun stun : list) {
                safeCancel(stun);
            }
        }
    }

    /** Quit or death: every stun, and any immunity they gave, ends. */
    public void clear(UUID id) {
        removeStun(id);
    }

    // ---- asking ----

    public boolean isStunned(BattlePlayer battlePlayer) {
        return isStunned(battlePlayer.getPlayer());
    }

    public boolean isStunned(Entity entity) {
        return !active(entity.getUniqueId()).isEmpty();
    }

    /** True while this particular stun is still running. */
    public boolean isRunning(Stun stun) {
        if (stun == null || stun.target == null || !stun.isActive()) {
            return false;
        }
        List<Stun> list = stuns.get(stun.target.getUniqueId());
        return list != null && list.contains(stun);
    }

    public boolean velocityIsForced(BattlePlayer battlePlayer) {
        return velocityIsForced(battlePlayer.getPlayer());
    }

    public boolean velocityIsForced(Entity entity) {
        for (Stun stun : active(entity.getUniqueId())) {
            if (stun.forcedVelocity != null) {
                return true;
            }
        }
        return false;
    }

    public Stun getStun(BattlePlayer battlePlayer) {
        return getStun(battlePlayer.getPlayer());
    }

    /** The newest running stun on the entity, or null. */
    public Stun getStun(Entity entity) {
        List<Stun> list = active(entity.getUniqueId());
        return list.isEmpty() ? null : list.get(list.size() - 1);
    }

    public int activeCount() {
        int count = 0;
        for (List<Stun> list : stuns.values()) {
            count += list.size();
        }
        return count;
    }

    private List<Stun> active(UUID id) {
        List<Stun> list = stuns.get(id);
        if (list == null) {
            return List.of();
        }
        List<Stun> running = new ArrayList<>();
        for (Stun stun : list) {
            if (stun.isActive()) {
                running.add(stun);
            }
        }
        return running;
    }

    // ---- movement lock for players ----

    @EventHandler
    public void onPlayerMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        boolean lockX = false;
        boolean lockY = false;
        boolean lockZ = false;
        for (Stun stun : active(player.getUniqueId())) {
            if (stun.forcedVelocity != null) {
                continue;               // a throw moves them itself
            }
            lockX |= stun.lockX;
            lockY |= stun.lockY;
            lockZ |= stun.lockZ;
        }
        if (!lockX && !lockY && !lockZ) {
            return;
        }

        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) {
            return;
        }
        if (lockX) {
            to.setX(from.getX());
        }
        if (lockY) {
            to.setY(from.getY());
        }
        if (lockZ) {
            to.setZ(from.getZ());
        }
        event.setTo(to);
    }

    private void safeCancel(Stun stun) {
        try {
            stun.cancel(immunity);
        } catch (RuntimeException e) {
            logger.log(Level.WARNING, "Cleanup of a stun failed", e);
        }
    }
}
