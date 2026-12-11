package com.hfturay.battleplugin.ability.abilities.domainabilities;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.domainservice.DomainService;

/**
 * The shared rules of a domain expansion ability: it needs "chaos-cost" chaos (100 for a real domain), only one
 * domain per player at a time, and casting empties the player's chaos bar. The chaos they had when they cast it
 * decides any clash (see DomainService). It can be cast inside another player's domain: a domain's silence does not
 * stop it (any other silence does).
 * A subclass says what its domain is like by building a Spec, and must list "chaos-cost" in @RequiresSettings.
 */
public abstract class DomainAbility extends Ability {

    protected DomainAbility(BattlePlayer owner) {
        super(owner);
    }

    /** Builds this cast's domain from the numbers in abilities.yml (read now, so a reload applies). */
    protected abstract DomainService.Spec buildSpec();

    @Override
    protected String blockedReason() {
        BattlePlugin plugin = BattlePlugin.getInstance();
        if (plugin.getDomainService().isActive(owner.getPlayer().getUniqueId())) {
            return "Your domain is already up";
        }
        double cost = setting("chaos-cost");
        double have = plugin.getChaosService().get(owner.getPlayer().getUniqueId());
        if (have < cost) {
            return "Not enough chaos (" + (int) have + "/" + (int) cost + ")";
        }
        return null;
    }

    /** A domain can be expanded inside someone else's domain: that domain's silence does not stop it. */
    @Override
    protected boolean silencedBy(Object source) {
        return !(source instanceof DomainService.Domain);
    }

    @Override
    protected Activation onActivate() {
        BattlePlugin plugin = BattlePlugin.getInstance();
        // the chaos they had at the moment of casting decides any clash
        double chaos = plugin.getChaosService().get(owner.getPlayer().getUniqueId());
        if (!plugin.getDomainService().cast(owner.getPlayer(), buildSpec(), chaos)) {
            return Activation.FAILED;
        }
        plugin.getChaosService().set(owner.getPlayer().getUniqueId(), 0);     // casting a domain empties the bar
        return Activation.USED;
    }
}
