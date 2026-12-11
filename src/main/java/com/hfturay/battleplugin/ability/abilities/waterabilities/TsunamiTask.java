package com.hfturay.battleplugin.ability.abilities.waterabilities;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.abilityschedulerservice.ScheduledAbilityTask;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.targetingservice.Targets;
import com.hfturay.battleplugin.tempblockservice.BlockPos;
import com.hfturay.battleplugin.tempblockservice.TempBlocks;

/**
 * One tsunami. The wave moves one block every ticks-per-block ticks (a "step"). Its whole path is worked out when it is
 * cast: for every block it will pass through, the step the water arrives and how many steps it stays. So each block is
 * placed once and removes itself, and a step only has to place the new front of the wave, not rebuild all of it.
 *
 * Water is only put where there is air or something like grass: terrain is never replaced, and the temporary block
 * service stops it flowing and puts everything back, even after a crash.
 */
final class TsunamiTask extends ScheduledAbilityTask {

    record Settings(double damage, int damageInterval, int width, int height, int depth, int travel, int ticksPerBlock,
                    double push) { }

    /**
     * The side view of the wave, top row first, front on the right: a long back that rises to a crest, a lip curling
     * forward over a hollow, and a foot running out in front. Stretched to whatever height and depth are set.
     */
    private static final String[] SHAPE = {
        "......#####...",
        "....#########.",
        "...###########",
        "..######...###",
        "..#####.....##",
        ".######.....##",
        ".######......#",
        ".######.......",
        "#######.......",
        "########......",
        "########......",
        "#########.....",
        "##########....",
        "############..",
        "##############",
    };

    /** The gap between the caster and the back of the wave as it rises (blocks). */
    private static final int START_GAP = 2;
    /** The steps it takes to rise to full height, and to crash down at the end. */
    private static final int RISE_STEPS = 5, CRASH_STEPS = 8;
    /** How far the sides of the wave are lower than the middle (0.3 = the very edges are 70% as tall). */
    private static final double EDGE_DROP = 0.3;

    private final BattlePlayer owner;
    private final Settings settings;
    private final World world;
    private final Vector forward;
    private final int originX, floorY, originZ;

    /** step -> how many steps the water stays -> the blocks that fill then. */
    private final Map<Integer, Map<Integer, List<BlockPos>>> schedule = new HashMap<>();
    /** Every block that has had water, and the step at which it goes: what "in the wave" means. */
    private final Map<BlockPos, Integer> wet = new HashMap<>();
    private final List<TempBlocks> placed = new ArrayList<>();
    private final Map<UUID, Integer> nextHurt = new HashMap<>();
    private int age = 0;

    TsunamiTask(BattlePlayer owner, Ability ability, Settings settings) {
        super((settings.travel() + CRASH_STEPS + 1) * settings.ticksPerBlock() + 1, ability);
        this.owner = owner;
        this.settings = settings;

        Location at = owner.getPlayer().getLocation();
        this.world = at.getWorld();
        Vector look = at.getDirection().setY(0);
        if (look.lengthSquared() < 1.0E-6) {
            look = new Vector(0, 0, 1);
        }
        this.forward = look.normalize();
        this.originX = at.getBlockX();
        this.originZ = at.getBlockZ();
        this.floorY = groundBelow(at);
        plan();
    }

    /** The wave stands on the ground even if it is cast in mid-jump. */
    private static int groundBelow(Location at) {
        int y = at.getBlockY();
        for (int i = 0; i < 12; i++) {
            if (!at.getWorld().getBlockAt(at.getBlockX(), y - 1, at.getBlockZ()).isPassable()) {
                return y;
            }
            y--;
        }
        return at.getBlockY();
    }

    // A wave that has been let loose keeps going.
    @Override
    public boolean cancelOnOwnerDeath() {
        return false;
    }

    // ---- the shape over time ----

    /** True if the wave fills this spot at this step. f is blocks ahead of the caster, side blocks off the middle line. */
    private boolean fills(int step, double f, double side, int up) {
        int crash = Math.max(0, step - settings.travel());
        double depth = settings.depth() + crash;                       // crashing: it spreads out forwards
        double back = START_GAP + Math.min(step, settings.travel());
        double along = (f - back) / depth;
        if (along < 0 || along >= 1) {
            return false;
        }
        double rise = Math.min(1.0, (step + 1.0) / RISE_STEPS);
        double fall = 1.0 - crash / (CRASH_STEPS + 1.0);
        double edge = side / (settings.width() / 2.0);
        double height = settings.height() * rise * fall * (1.0 - EDGE_DROP * edge * edge * edge * edge);
        if (up >= height) {
            return false;
        }
        int row = SHAPE.length - 1 - (int) (up / height * SHAPE.length);
        int column = (int) (along * SHAPE[0].length());
        return SHAPE[row].charAt(column) == '#';
    }

    /** Works out, for every block along the path, when water arrives there and how long it stays. */
    private void plan() {
        UUID worldId = world.getUID();
        double fx = forward.getX(), fz = forward.getZ();
        double half = settings.width() / 2.0;
        double reach = START_GAP + settings.travel() + settings.depth() + CRASH_STEPS;
        int span = (int) Math.ceil(reach + half);
        int lastStep = settings.travel() + CRASH_STEPS;

        for (int dx = -span; dx <= span; dx++) {
            for (int dz = -span; dz <= span; dz++) {
                double f = dx * fx + dz * fz;
                double side = dz * fx - dx * fz;
                if (f < START_GAP || f >= reach || side < -half || side >= half) {
                    continue;
                }
                for (int up = 0; up < settings.height(); up++) {
                    int since = -1;
                    for (int step = 0; step <= lastStep + 1; step++) {
                        boolean full = step <= lastStep && fills(step, f, side, up);
                        if (full && since < 0) {
                            since = step;
                        } else if (!full && since >= 0) {
                            schedule.computeIfAbsent(since, k -> new HashMap<>())
                                .computeIfAbsent(step - since, k -> new ArrayList<>())
                                .add(new BlockPos(worldId, originX + dx, floorY + up, originZ + dz));
                            since = -1;
                        }
                    }
                }
            }
        }
    }

    // ---- running ----

    @Override
    protected void onTick() {
        int step = age / settings.ticksPerBlock();
        if (age % settings.ticksPerBlock() == 0) {
            pour(step);
            sounds(step);
        }
        affect(step);
        age++;
    }

    /** Places the water that arrives at this step. */
    private void pour(int step) {
        Map<Integer, List<BlockPos>> arriving = schedule.remove(step);
        if (arriving == null) {
            return;
        }
        BlockData water = Material.WATER.createBlockData();
        for (Map.Entry<Integer, List<BlockPos>> batch : arriving.entrySet()) {
            List<BlockPos> open = new ArrayList<>();
            for (BlockPos pos : batch.getValue()) {
                Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
                if (block.isReplaceable() && !block.isLiquid()) {
                    open.add(pos);
                    wet.put(pos, step + batch.getKey());
                }
            }
            if (!open.isEmpty()) {
                placed.add(BattlePlugin.getInstance().getTempBlockService()
                    .place(open, water, batch.getKey() * settings.ticksPerBlock()));
            }
        }
    }

    /** Whether the wave's water is in the block at this spot. */
    private boolean isWet(double x, double y, double z, int step) {
        Integer until = wet.get(new BlockPos(world.getUID(), (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z)));
        return until != null && until > step;
    }

    /** Hurts and carries everyone in the water. */
    private void affect(int step) {
        double middle = START_GAP + Math.min(step, settings.travel()) + settings.depth() / 2.0;
        Location center = new Location(world, originX + 0.5 + forward.getX() * middle, floorY + settings.height() / 2.0,
            originZ + 0.5 + forward.getZ() * middle);
        double around = settings.width() / 2.0 + settings.depth() / 2.0 + CRASH_STEPS;

        for (Entity entity : world.getNearbyEntities(center, around, settings.height() / 2.0 + 2, around,
            e -> e instanceof LivingEntity && Targets.isTargetable(owner, e))) {
            BoundingBox box = entity.getBoundingBox();
            double x = box.getCenterX(), z = box.getCenterZ();
            if (!isWet(x, box.getMinY() + 0.1, z, step) && !isWet(x, box.getCenterY(), z, step)
                && !isWet(x, box.getMaxY() - 0.1, z, step)) {
                continue;
            }
            // the water may leave them high up: that fall is not meant to hurt
            BattlePlugin.getInstance().getFallImmunityService().grantFallImmunity(entity);
            if (settings.push() > 0) {
                Vector velocity = entity.getVelocity();
                entity.setVelocity(new Vector(forward.getX() * settings.push(), velocity.getY(),
                    forward.getZ() * settings.push()));
            }
            Integer due = nextHurt.get(entity.getUniqueId());
            if (due == null || age >= due) {
                nextHurt.put(entity.getUniqueId(), age + settings.damageInterval());
                BattlePlugin.getInstance().getDamageService().damage(owner, entity, settings.damage());
            }
        }
    }

    /** Roaring water, spray off the crest, and one great crash when it comes down. */
    private void sounds(int step) {
        if (step > settings.travel() + CRASH_STEPS) {
            return;
        }
        double front = START_GAP + Math.min(step, settings.travel()) + settings.depth();
        double fall = 1.0 - Math.max(0, step - settings.travel()) / (CRASH_STEPS + 1.0);
        Location crest = new Location(world, originX + 0.5 + forward.getX() * (front - 2),
            floorY + settings.height() * fall, originZ + 0.5 + forward.getZ() * (front - 2));
        for (int i = -2; i <= 2; i++) {
            double side = i * settings.width() / 5.0;
            Location spray = crest.clone().add(-forward.getZ() * side, 0, forward.getX() * side);
            world.spawnParticle(Particle.SPLASH, spray, 25, 1.5, 0.5, 1.5, 0.2);
            world.spawnParticle(Particle.CLOUD, spray, 3, 1.0, 0.4, 1.0, 0.05);
        }
        if (step % 3 == 0) {
            world.playSound(crest, Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, SoundCategory.PLAYERS, 3.0f, 0.5f);
            world.playSound(crest, Sound.WEATHER_RAIN_ABOVE, SoundCategory.PLAYERS, 3.0f, 0.5f);
        }
        if (step == settings.travel() + 1) {
            world.playSound(crest, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.PLAYERS, 3.0f, 0.5f);
        }
    }

    // ---- ending ----

    @Override
    protected void onFinish() {
        drain();
    }

    @Override
    protected void onCancel() {
        drain();
    }

    private void drain() {
        for (TempBlocks water : placed) {
            water.remove();
        }
        placed.clear();
        wet.clear();
        schedule.clear();
    }
}
