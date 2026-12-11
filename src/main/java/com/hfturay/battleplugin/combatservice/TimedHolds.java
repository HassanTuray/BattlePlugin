package com.hfturay.battleplugin.combatservice;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntSupplier;
import java.util.function.Predicate;

/**
 * Timed holds on players (silence, immunity ...), kept separately for every source that gave one. A player is held for
 * as long as the longest hold on them. Ending one source's hold early (release) never touches another source's, so a
 * short silence ending cannot cut a longer one short. clear() ends every hold at once: only for moves meant to cleanse,
 * and for death and quitting.
 *
 * Holds given without a source share one anonymous source: they merge (the longer one is kept) and are only ever
 * ended by running out or by clear().
 */
public final class TimedHolds {

    /** The source of holds given without one. */
    public static final Object ANONYMOUS = new Object() {
        @Override
        public String toString() {
            return "anonymous";
        }
    };

    private final IntSupplier clock;
    private final Map<UUID, Map<Object, Integer>> holds = new HashMap<>();

    public TimedHolds(IntSupplier clock) {
        this.clock = clock;
    }

    /** Holds the player for this many ticks from now, for this source (the later end wins if it already holds them). */
    public void hold(UUID id, Object source, int ticks) {
        if (ticks <= 0) {
            return;
        }
        Object key = source == null ? ANONYMOUS : source;
        holds.computeIfAbsent(id, k -> new HashMap<>()).merge(key, clock.getAsInt() + ticks, Math::max);
    }

    /** Ticks left on the longest hold. 0 if none. */
    public int remaining(UUID id) {
        return remaining(id, source -> true);
    }

    /** Ticks left on the longest hold whose source counts. 0 if none. */
    public int remaining(UUID id, Predicate<Object> counts) {
        Map<Object, Integer> mine = holds.get(id);
        if (mine == null) {
            return 0;
        }
        int now = clock.getAsInt();
        int best = 0;
        for (Iterator<Map.Entry<Object, Integer>> it = mine.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Object, Integer> entry = it.next();
            int left = entry.getValue() - now;
            if (left <= 0) {
                it.remove();
            } else if (counts.test(entry.getKey())) {
                best = Math.max(best, left);
            }
        }
        if (mine.isEmpty()) {
            holds.remove(id);
        }
        return best;
    }

    /** Ends this source's hold on the player now. Holds from other sources stay. */
    public void release(UUID id, Object source) {
        Map<Object, Integer> mine = holds.get(id);
        if (mine == null) {
            return;
        }
        mine.remove(source == null ? ANONYMOUS : source);
        if (mine.isEmpty()) {
            holds.remove(id);
        }
    }

    /** Ends every hold on the player, whoever gave it. */
    public void clear(UUID id) {
        holds.remove(id);
    }
}
