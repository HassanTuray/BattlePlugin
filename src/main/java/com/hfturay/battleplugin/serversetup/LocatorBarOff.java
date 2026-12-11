package com.hfturay.battleplugin.serversetup;

import java.util.logging.Logger;

import org.bukkit.GameRule;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.plugin.Plugin;

/**
 * Turns off the locator bar (Minecraft 1.21.6+): the "radar" that shows where other players are. It is drawn where
 * the experience bar is and replaces it whenever other players are near, which hid the chaos bar (ChaosService draws
 * chaos on the experience bar).
 *
 * The plugin is built against an older API that does not know the rule, so it is looked up by name. On a server
 * without it nothing happens.
 */
public final class LocatorBarOff implements Listener {
    private static final String RULE = "locatorBar";

    private final Logger logger;

    public LocatorBarOff(Logger logger) {
        this.logger = logger;
    }

    /** Every world loaded now. Later ones are handled as they load. */
    public void applyAll(Plugin plugin) {
        int changed = 0;
        for (World world : plugin.getServer().getWorlds()) {
            if (apply(world)) {
                changed++;
            }
        }
        if (changed > 0) {
            logger.info("Turned off the locator bar in " + changed + " world(s), so the chaos bar shows");
        }
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        apply(event.getWorld());
    }

    /** True if the rule was on and is now off. */
    @SuppressWarnings("unchecked")
    private static boolean apply(World world) {
        GameRule<?> rule = GameRule.getByName(RULE);
        if (rule == null || rule.getType() != Boolean.class) {
            return false;
        }
        GameRule<Boolean> locatorBar = (GameRule<Boolean>) rule;
        if (Boolean.FALSE.equals(world.getGameRuleValue(locatorBar))) {
            return false;
        }
        return world.setGameRule(locatorBar, false);
    }
}
