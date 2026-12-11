package com.hfturay.battleplugin.cooldownservice;

import java.util.UUID;
import java.util.function.IntSupplier;
import java.util.function.Predicate;

import org.bukkit.Bukkit;

import com.hfturay.battleplugin.combatservice.TimedHolds;

/**
 * Who is silenced (cannot use abilities) and until when. Silences overlap: every move's silence is kept on its own,
 * and the player is silenced until the longest one ends. A move ending its own silence early (release) cannot cut
 * short a longer silence from another move. clear() ends every silence: only for moves meant to unsilence, and for
 * death and quitting.
 */
public final class SilenceService {
    private final TimedHolds holds;

    public SilenceService() {
        this(Bukkit::getCurrentTick);
    }

    /** @param clock the current tick. Passing your own is for testing without a server. */
    public SilenceService(IntSupplier clock) {
        this.holds = new TimedHolds(clock);
    }

    /** Silences for the given ticks, from no particular source (it simply runs out). */
    public void silence(UUID player, int ticks) {
        holds.hold(player, TimedHolds.ANONYMOUS, ticks);
    }

    /** Silences for the given ticks on behalf of this source, which can end it early with release(). */
    public void silence(UUID player, int ticks, Object source) {
        holds.hold(player, source, ticks);
    }

    /** Ticks of silence left. 0 if not silenced. */
    public int remainingTicks(UUID player) {
        return holds.remaining(player);
    }

    /** Ticks of silence left, counting only the silences whose source counts. */
    public int remainingTicks(UUID player, Predicate<Object> counts) {
        return holds.remaining(player, counts);
    }

    public boolean isSilenced(UUID player) {
        return remainingTicks(player) > 0;
    }

    /** Ends this source's silence now. Silences from anything else stay. */
    public void release(UUID player, Object source) {
        holds.release(player, source);
    }

    /** Ends every silence now, whoever gave it (an unsilencing move, death, quitting). */
    public void clear(UUID player) {
        holds.clear(player);
    }
}
