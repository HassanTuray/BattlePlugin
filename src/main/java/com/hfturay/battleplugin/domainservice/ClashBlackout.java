package com.hfturay.battleplugin.domainservice;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.combatservice.PotionGrant;

import io.papermc.paper.math.Position;

/**
 * The look of a domain clash: for everyone in range, the world goes pitch black and only players can be seen.
 *
 * Done on each viewer's screen alone (the real world is untouched):
 *  - every block surface in range is shown as black concrete, and a black shell closes over the whole area, so the
 *    sky, the sun and the clouds are gone too;
 *  - every entity in range that is not a player (mobs, shikigami, displays, items) is hidden from them;
 *  - they get night vision, so the players stand out bright against the black.
 * end() puts the real blocks back on their screens, shows the hidden entities again and takes back the night vision.
 */
final class ClashBlackout {

    private static final BlockData BLACK = Material.BLACK_CONCRETE.createBlockData();
    private static final BlockFace[] SIDES = {
        BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST };
    /** Real block updates (a block placed, a dome block appearing) can show through, so the black is sent again now and then. */
    private static final int RESEND_TICKS = 40;
    private static final int RESCAN_TICKS = 10;

    private final World world;
    private final Location center;
    private final double range;
    private final Map<Position, BlockData> black = new LinkedHashMap<>();
    private final Set<UUID> viewers = new HashSet<>();
    private final Map<UUID, Set<Entity>> hidden = new HashMap<>();
    private final Map<UUID, PotionGrant> nightVision = new HashMap<>();
    private int age = 0;
    private boolean ended = false;

    ClashBlackout(Location center, double range) {
        this.world = center.getWorld();
        this.center = center.clone();
        this.range = range;
        build();
    }

    /** The black shell round the area, and every block surface inside it that can be seen. */
    private void build() {
        int cx = center.getBlockX();
        int cy = center.getBlockY();
        int cz = center.getBlockZ();
        int reach = (int) Math.ceil(range);
        double outerSq = range * range;
        double innerSq = (range - 1.5) * (range - 1.5);
        int minY = world.getMinHeight();
        int maxY = world.getMaxHeight() - 1;
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                for (int dy = -reach; dy <= reach; dy++) {
                    int y = cy + dy;
                    double distanceSq = dx * dx + dy * dy + dz * dz;
                    if (distanceSq > outerSq || y < minY || y > maxY) {
                        continue;
                    }
                    Block block = world.getBlockAt(cx + dx, y, cz + dz);
                    if (distanceSq > innerSq) {
                        black.put(Position.block(block.getX(), block.getY(), block.getZ()), BLACK);    // the shell
                    } else if (!block.getType().isAir() && exposed(block)) {
                        black.put(Position.block(block.getX(), block.getY(), block.getZ()), BLACK);    // a surface
                    }
                }
            }
        }
    }

    private static boolean exposed(Block block) {
        for (BlockFace side : SIDES) {
            if (!block.getRelative(side).getType().isOccluding()) {
                return true;
            }
        }
        return false;
    }

    /** Once a tick while the clash lasts: brings in anyone who has come into range, and keeps the black up. */
    void tick() {
        if (ended) {
            return;
        }
        age++;
        double rangeSq = range * range;
        for (Player player : world.getPlayers()) {
            if (!viewers.contains(player.getUniqueId()) && player.getLocation().distanceSquared(center) <= rangeSq) {
                addViewer(player);
            }
        }
        for (UUID id : viewers) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline()) {
                continue;
            }
            if (age % RESEND_TICKS == 0) {
                player.sendMultiBlockChange(black);
            }
            if (age % RESCAN_TICKS == 0) {
                hideEntities(player);
            }
        }
    }

    private void addViewer(Player player) {
        viewers.add(player.getUniqueId());
        player.sendMultiBlockChange(black);
        nightVision.put(player.getUniqueId(), PotionGrant.give(player,
            new PotionEffect(PotionEffectType.NIGHT_VISION, 20 * 60, 0, false, false, false)));
        hideEntities(player);
    }

    /** Hides every entity in range that is not a player and that the viewer can see now (so it can be shown again). */
    private void hideEntities(Player viewer) {
        Set<Entity> mine = hidden.computeIfAbsent(viewer.getUniqueId(), k -> new HashSet<>());
        for (Entity entity : world.getNearbyEntities(center, range, range, range)) {
            if (entity instanceof Player || mine.contains(entity) || !viewer.canSee(entity)) {
                continue;
            }
            viewer.hideEntity(BattlePlugin.getInstance(), entity);
            mine.add(entity);
            // a shikigami's model is drawn separately from its mob: hide that too
            com.hfturay.battleplugin.shikigamiservice.BrainShikigami brain =
                BattlePlugin.getInstance().getShikigamiService().brainOf(entity);
            if (brain != null) {
                brain.body().setVisibleTo(viewer, false);
            }
        }
    }

    /** The clash is over: the real world comes back on everyone's screen. Safe to call twice. */
    void end() {
        if (ended) {
            return;
        }
        ended = true;
        Map<Position, BlockData> real = new LinkedHashMap<>();
        for (Position position : black.keySet()) {
            real.put(position, world.getBlockAt(position.blockX(), position.blockY(), position.blockZ()).getBlockData());
        }
        for (UUID id : viewers) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline()) {
                continue;
            }
            player.sendMultiBlockChange(real);
            for (Entity entity : hidden.getOrDefault(id, Set.of())) {
                if (entity.isValid()) {
                    player.showEntity(BattlePlugin.getInstance(), entity);
                    com.hfturay.battleplugin.shikigamiservice.BrainShikigami brain =
                        BattlePlugin.getInstance().getShikigamiService().brainOf(entity);
                    if (brain != null) {
                        brain.body().setVisibleTo(player, true);
                    }
                }
            }
        }
        for (PotionGrant grant : nightVision.values()) {
            grant.take();
        }
        nightVision.clear();
        hidden.clear();
        viewers.clear();
    }

    /** Everyone watching it right now. */
    List<Player> viewers() {
        List<Player> players = new ArrayList<>();
        for (UUID id : viewers) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.isOnline()) {
                players.add(player);
            }
        }
        return players;
    }
}
