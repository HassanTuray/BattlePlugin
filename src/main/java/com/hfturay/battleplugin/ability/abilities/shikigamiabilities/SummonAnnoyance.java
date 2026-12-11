package com.hfturay.battleplugin.ability.abilities.shikigamiabilities;

import java.util.List;
import java.util.Map;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.Vex;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.shikigamiservice.BrainShikigami;
import com.hfturay.battleplugin.shikigamiservice.DespawnRules;
import com.hfturay.battleplugin.shikigamiservice.ShikigamiSpec;

/**
 * Summons Annoyance: a see-through, ominous puff of cloud no bigger than a block, of which nothing shows but a few
 * faint white wisps outlining it. It floats beside its owner until they hurt someone, then haunts that one like the
 * Bracken: it creeps up behind them while they are not looking and backs away while they stare at it, and it hurts them
 * whenever it gets close enough to touch (see AnnoyanceHelper). Its body is an invisible vex that passes through walls.
 * Every number comes from abilities.yml (SummonAnnoyance section), read when it is summoned.
 */
@RequiresSettings({ "cooldown", "health", "hover-range", "move-speed", "retreat-speed", "orbit-speed", "look-angle",
    "touch-range", "min-distance", "damage", "damage-interval-ticks", "catch-up-ticks", "lifetime-ticks", "max-active" })
public class SummonAnnoyance extends Ability {

    public SummonAnnoyance(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Annoyance");
    }

    @Override
    protected String blockedReason() {
        return BattlePlugin.getInstance().getShikigamiService()
            .summonBlockedReason(owner, "Annoyance", settingInt("max-active"));
    }

    @Override
    protected Activation onActivate() {
        Player player = owner.getPlayer();

        // at the owner's right shoulder, where it floats while it has nobody to haunt
        Vector forward = player.getLocation().getDirection().setY(0);
        if (forward.lengthSquared() < 1.0e-6) {
            forward = new Vector(0, 0, 1);
        }
        forward.normalize();
        Location where = player.getLocation().add(-forward.getZ() * 1.2, 1.3, forward.getX() * 1.2);

        Vex vex = where.getWorld().spawn(where, Vex.class);
        BrainShikigami annoyance = new BrainShikigami(vex, owner, spec());
        BattlePlugin.getInstance().getShikigamiService().add(annoyance);
        BattlePlugin.getInstance().getAnnoyanceHelper().register(annoyance, new AnnoyanceHelper.Settings(
            setting("hover-range"), setting("move-speed"), setting("retreat-speed"), setting("orbit-speed"),
            setting("look-angle"), setting("touch-range"), setting("min-distance"), setting("damage"), settingInt("damage-interval-ticks"),
            settingInt("catch-up-ticks")));
        // The cooldown starts when it is gone (its end reaction), not now.
        return Activation.USED_NO_COOLDOWN;
    }

    private ShikigamiSpec spec() {
        return new ShikigamiSpec(
            owner.getPlayer().getName() + "'s Annoyance",
            setting("health"),
            0,                      // no hits of its own: being close hurts (AnnoyanceHelper)
            0,
            20,
            0,
            self -> null,           // and AnnoyanceHelper decides who it haunts
            // it does not walk: AnnoyanceHelper moves it every tick
            self -> { },
            List.of(
                DespawnRules.timeout(settingInt("lifetime-ticks")),
                DespawnRules.ownerDied(),
                DespawnRules.ownerOffline()),
            (self, reason) -> startCooldown(),
            List.of(),
            mob -> {
                if (!(mob instanceof Vex vex)) {
                    return;
                }
                // nothing of the vex shows: no body, no sword, no name, no sound
                vex.setInvisible(true);
                vex.setSilent(true);
                vex.setCustomNameVisible(false);
                vex.setCharging(false);
                EntityEquipment gear = vex.getEquipment();
                if (gear != null) {
                    gear.clear();
                }
            },
            null,                   // no model: it is drawn as wisps (AnnoyanceHelper)
            Map.of(),
            0);
    }
}
