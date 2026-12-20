package com.hfturay.battleplugin.ability.abilities.damonabilities;

import java.util.UUID;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.cloneservice.CloneService;

/**
 * Arms the clones: the next player or mob the caster damages gets two of them, forming a triangle with the caster round
 * the victim (see CloneService). Every number comes from abilities.yml (Clones section). The cooldown starts over every time
 * a clone is lost; casting again with one still out replaces it on the next hit.
 */
@RequiresSettings({ "cooldown", "arm-ticks", "health", "clone1-angle", "clone1-distance", "clone2-angle",
    "clone2-distance", "min-distance", "max-distance", "stack-damage",
    "damage-multiplier" })
public class Clones extends Ability {

    public Clones(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Clones");
    }

    @Override
    protected String blockedReason() {
        UUID id = owner.getPlayer().getUniqueId();
        CloneService clones = BattlePlugin.getInstance().getCloneService();
        if (clones.isArmed(id)) {
            return "Clones are ready: hit someone";
        }
        return clones.bothOut(id) ? "Your clones are still out" : null;
    }

    /** A clone never summons more clones. */
    @Override
    public boolean copiedByClones() {
        return false;
    }

    @Override
    protected Activation onActivate() {
        CloneService.Settings settings = new CloneService.Settings(
            setting("health"),
            setting("clone1-angle"),
            setting("clone1-distance"),
            setting("clone2-angle"),
            setting("clone2-distance"),
            setting("min-distance"),
            setting("max-distance"),
            setting("stack-damage") > 0,
            setting("damage-multiplier"));

        BattlePlugin.getInstance().getCloneService().arm(owner, this, settings, settingInt("arm-ticks"));
        return Activation.USED_NO_COOLDOWN;
    }

    /** Taken off the player: the clones go with it. */
    @Override
    public void cancel() {
        BattlePlugin plugin = BattlePlugin.getInstance();
        if (plugin != null && plugin.getCloneService() != null) {
            plugin.getCloneService().dismiss(owner.getPlayer().getUniqueId());
        }
    }
}
