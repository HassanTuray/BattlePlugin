package com.hfturay.battleplugin.tempblockservice;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

/**
 * Moves that clear blocks put them back when they end (a domain's inside, an earth dome's inside ...), and the ground,
 * a tree or a wall can come back right where a player is standing. TempBlockService hands this every set of blocks it
 * puts back; anyone caught inside a block is lifted straight up onto the top of the restored blocks, with no fall
 * damage, instead of suffocating.
 */
public final class SuffocationGuard implements Consumer<Collection<BlockPos>> {

    @Override
    public void accept(Collection<BlockPos> restored) {
        if (restored.isEmpty()) {
            return;
        }
        // the area the blocks came back in, per world (a little bigger, for a player half in it)
        Map<UUID, BoundingBox> areas = new HashMap<>();
        for (BlockPos pos : restored) {
            BoundingBox block = new BoundingBox(pos.x(), pos.y(), pos.z(), pos.x() + 1, pos.y() + 1, pos.z() + 1);
            areas.merge(pos.world(), block, BoundingBox::union);
        }
        for (Map.Entry<UUID, BoundingBox> entry : areas.entrySet()) {
            World world = Bukkit.getWorld(entry.getKey());
            if (world == null) {
                continue;
            }
            BoundingBox area = entry.getValue().expand(1);
            for (Player player : world.getPlayers()) {
                if (player.getGameMode() == GameMode.SPECTATOR || player.isDead()) {
                    continue;
                }
                BoundingBox body = player.getBoundingBox().expand(-0.05);
                if (area.overlaps(body) && world.hasCollisionsIn(body)) {
                    lift(world, player, body);
                }
            }
        }
    }

    /** Straight up to the first spot where they fit: the top of the blocks that closed round them. */
    private static void lift(World world, Player player, BoundingBox body) {
        Location at = player.getLocation();
        int top = world.getMaxHeight() - 2;
        for (int y = at.getBlockY() + 1; y <= top; y++) {
            if (!world.hasCollisionsIn(body.clone().shift(0, y - at.getY(), 0))) {
                Location free = at.clone();
                free.setY(y);
                player.teleport(free);
                player.setFallDistance(0);
                return;
            }
        }
    }
}
