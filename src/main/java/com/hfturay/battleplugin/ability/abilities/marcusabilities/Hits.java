package com.hfturay.battleplugin.ability.abilities.marcusabilities;

import org.bukkit.entity.LivingEntity;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;

/** Damage that comes in quick pieces (poison, repeated blasts). */
public final class Hits {
    private Hits() {}

    /**
     * Hurts without the pause the game puts after a hit getting in the way: this hit is not swallowed by it, and does not
     * swallow the next one anyone lands. The pause is set aside for the hit and put back afterwards.
     */
    public static boolean through(BattlePlayer attacker, LivingEntity victim, double amount) {
        int pause = victim.getNoDamageTicks();
        double last = victim.getLastDamage();
        victim.setNoDamageTicks(0);
        boolean dealt = BattlePlugin.getInstance().getDamageService().damage(attacker, victim, amount);
        victim.setNoDamageTicks(pause);
        victim.setLastDamage(last);
        return dealt;
    }
}
