package com.hfturay.battleplugin.dummyservice;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Pillager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.plugin.Plugin;

import com.hfturay.battleplugin.Keys;
import com.hfturay.battleplugin.shikigamiservice.EndReason;
import com.hfturay.battleplugin.shikigamiservice.ShikigamiService;

/**
 * The training dummies (see /dummy). This remembers each one (where it belongs and how it behaves) so it can be put
 * back: after it dies if it respawns, and after its chunk was unloaded. Dummies do not survive a server restart.
 */
public final class DummyService implements Listener {

    /**
     * How one dummy behaves. Health is in points (2 = a heart), speed is times a player's walking speed, and
     * resetTicks is how long it is left alone before it goes back to its spot (0 = never).
     */
    public record Settings(double health, double speed, boolean wander, int resetTicks, boolean respawn) { }

    /** One dummy, whether or not it is standing in the world right now. */
    static final class Dummy {
        final Settings settings;
        final Location home;
        final OfflinePlayer skin;
        DummyShikigami shikigami;
        int spawnAt = 0;            // server tick before which it is not put back
        boolean removed = false;

        Dummy(Settings settings, Location home, OfflinePlayer skin) {
            this.settings = settings;
            this.home = home;
            this.skin = skin;
        }

        Location location() {
            return shikigami != null ? shikigami.getMob().getLocation() : home;
        }
    }

    public static final int MAX_DUMMIES = 50;
    private static final int RESPAWN_TICKS = 60;
    private static final int CHECK_EVERY_TICKS = 10;

    private final ShikigamiService shikigami;
    private final List<Dummy> dummies = new ArrayList<>();

    public DummyService(ShikigamiService shikigami) {
        this.shikigami = shikigami;
    }

    public void start(Plugin plugin) {
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::putBack, CHECK_EVERY_TICKS, CHECK_EVERY_TICKS);
    }

    public static boolean isDummy(Entity entity) {
        return entity != null && entity.getPersistentDataContainer().has(Keys.dummy);
    }

    public int count() {
        return dummies.size();
    }

    /** Spawns a new dummy at `home`. False if a mob could not be spawned there. */
    public boolean spawn(Settings settings, Location home, OfflinePlayer skin) {
        Dummy dummy = new Dummy(settings, home.clone(), skin);
        if (!place(dummy)) {
            return false;
        }
        dummies.add(dummy);
        return true;
    }

    /** Removes the dummy nearest to `at`, within `range` blocks. False if there is none. */
    public boolean removeNearest(Location at, double range) {
        Dummy nearest = null;
        double best = range * range;
        for (Dummy dummy : dummies) {
            Location there = dummy.location();
            if (there.getWorld().equals(at.getWorld()) && there.distanceSquared(at) <= best) {
                best = there.distanceSquared(at);
                nearest = dummy;
            }
        }
        if (nearest == null) {
            return false;
        }
        remove(nearest);
        return true;
    }

    /** Removes every dummy and says how many there were. */
    public int removeAll() {
        List<Dummy> all = new ArrayList<>(dummies);
        all.forEach(this::remove);
        return all.size();
    }

    private void remove(Dummy dummy) {
        dummy.removed = true;
        dummies.remove(dummy);
        if (dummy.shikigami != null) {
            dummy.shikigami.kill();
        }
    }

    private boolean place(Dummy dummy) {
        World world = dummy.home.getWorld();
        Mob mob = world.spawn(dummy.home, Pillager.class, CreatureSpawnEvent.SpawnReason.CUSTOM, false,
            pillager -> pillager.setPersistent(false));
        if (!mob.isValid()) {
            return false;       // something on the server refused the spawn
        }
        dummy.shikigami = new DummyShikigami(mob, this, dummy, dummy.skin);
        shikigami.add(dummy.shikigami);
        return true;
    }

    /** Puts back any dummy that is due and whose spot is loaded. */
    private void putBack() {
        int now = Bukkit.getCurrentTick();
        for (Dummy dummy : new ArrayList<>(dummies)) {
            if (dummy.shikigami != null || now < dummy.spawnAt) {
                continue;
            }
            World world = dummy.home.getWorld();
            int x = dummy.home.getBlockX() >> 4;
            int z = dummy.home.getBlockZ() >> 4;
            if (world != null && world.isChunkLoaded(x, z)
                    && world.getChunkAt(x, z).getLoadLevel() == Chunk.LoadLevel.ENTITY_TICKING) {
                place(dummy);
            }
        }
    }

    /** A dummy's body is gone: it died, its chunk was unloaded, or it was removed. */
    void ended(DummyShikigami gone, EndReason reason) {
        Dummy dummy = gone.dummy;
        if (dummy.shikigami != gone) {
            return;
        }
        dummy.shikigami = null;
        if (dummy.removed || reason == EndReason.SHUTDOWN) {
            return;
        }
        if (gone.getMob().getHealth() > 0) {
            return;             // only unloaded: it comes back with its chunk
        }
        if (dummy.settings.respawn()) {
            dummy.spawnAt = Bukkit.getCurrentTick() + RESPAWN_TICKS;
        } else {
            dummies.remove(dummy);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!isDummy(event.getEntity())) {
            return;
        }
        for (Dummy dummy : dummies) {
            if (dummy.shikigami != null && dummy.shikigami.getMob().equals(event.getEntity())) {
                dummy.shikigami.hurt();
                event.getEntity().getWorld().playSound(event.getEntity().getLocation(), Sound.ENTITY_PLAYER_HURT,
                    SoundCategory.PLAYERS, 1.0f, 1.0f);
                return;
            }
        }
    }

    /** A dummy drops nothing. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(EntityDeathEvent event) {
        if (isDummy(event.getEntity())) {
            event.getDrops().clear();
            event.setDroppedExp(0);
        }
    }
}
