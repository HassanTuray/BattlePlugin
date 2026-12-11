package com.hfturay.battleplugin.combatservice;

import java.util.UUID;
import java.util.function.IntSupplier;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;

/**
 * Who cannot be damaged right now, and who cannot be targeted right now.
 *
 * Two separate kinds of hold per entity. Damage immunity is enforced by DamageService (it blocks the damage only).
 * Untargetable is enforced by Targets (the one place every area attack, hit scan and projectile asks "can I hit
 * this?"), so an untargetable entity gets none of an ability's effects (knockback, potions, stuns, pulls) and
 * projectiles and beams pass through it. DamageService also stops mobs from picking it as an AI target.
 *
 * Holds overlap: each source's hold is kept on its own and the entity is immune until the longest ends. A source
 * ending its own hold early (release) never cuts short another source's. clear and clearAll end every hold: for
 * death, quitting and moves meant to strip immunity.
 */
public final class ImmunityService {
    private final TimedHolds immune;
    private final TimedHolds untargetable;

    public ImmunityService() {
        this(Bukkit::getCurrentTick);
    }

    public ImmunityService(IntSupplier clock) {
        this.immune = new TimedHolds(clock);
        this.untargetable = new TimedHolds(clock);
    }

    /** Immune for this many ticks from now, from no particular source (it simply runs out). */
    public void grant(UUID id, int ticks) {
        immune.hold(id, TimedHolds.ANONYMOUS, ticks);
    }

    public void grant(Entity entity, int ticks) {
        grant(entity.getUniqueId(), ticks);
    }

    /** Immune for this many ticks on behalf of this source, which can end it early with release(). */
    public void grant(UUID id, int ticks, Object source) {
        immune.hold(id, source, ticks);
    }

    public void grant(Entity entity, int ticks, Object source) {
        grant(entity.getUniqueId(), ticks, source);
    }

    public int remainingTicks(UUID id) {
        return immune.remaining(id);
    }

    public int remainingTicks(Entity entity) {
        return remainingTicks(entity.getUniqueId());
    }

    public boolean isImmune(UUID id) {
        return remainingTicks(id) > 0;
    }

    public boolean isImmune(Entity entity) {
        return isImmune(entity.getUniqueId());
    }

    /** Untargetable for this many ticks, from no particular source. */
    public void grantUntargetable(UUID id, int ticks) {
        untargetable.hold(id, TimedHolds.ANONYMOUS, ticks);
    }

    public void grantUntargetable(Entity entity, int ticks) {
        grantUntargetable(entity.getUniqueId(), ticks);
    }

    /** Untargetable for this many ticks on behalf of this source, which can end it early with release(). */
    public void grantUntargetable(UUID id, int ticks, Object source) {
        untargetable.hold(id, source, ticks);
    }

    public void grantUntargetable(Entity entity, int ticks, Object source) {
        grantUntargetable(entity.getUniqueId(), ticks, source);
    }

    public int untargetableRemainingTicks(UUID id) {
        return untargetable.remaining(id);
    }

    public boolean isUntargetable(UUID id) {
        return untargetableRemainingTicks(id) > 0;
    }

    public boolean isUntargetable(Entity entity) {
        return isUntargetable(entity.getUniqueId());
    }

    /** Ends this source's immunity and untargetable holds now. Everything else's stay. */
    public void release(UUID id, Object source) {
        immune.release(id, source);
        untargetable.release(id, source);
    }

    /** Ends every untargetable hold now, leaving damage immunity alone. */
    public void clearUntargetable(UUID id) {
        untargetable.clear(id);
    }

    public void clearUntargetable(Entity entity) {
        clearUntargetable(entity.getUniqueId());
    }

    /** Ends every damage immunity hold now (not the untargetable state; see clearAll). */
    public void clear(UUID id) {
        immune.clear(id);
    }

    /** Ends both kinds of hold, whoever gave them. Use on quit and death. */
    public void clearAll(UUID id) {
        immune.clear(id);
        untargetable.clear(id);
    }

    public void clear(Entity entity) {
        clear(entity.getUniqueId());
    }
}
