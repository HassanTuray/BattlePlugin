package com.hfturay.battleplugin.ability.abilities.muhammadabilities;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.abilityschedulerservice.ScheduledAbilityTask;
import com.hfturay.battleplugin.targetingservice.Ground;
import com.hfturay.battleplugin.visualservice.BlockModel;

/**
 * Movement 2, Pyroclastic Dirge: a trail of magma "dirge-width" blocks wide shoots out along the ground the way the
 * caster faces, "dirge-length" blocks long in "dirge-extend-ticks". Whoever it runs over takes "dirge-damage" and is set
 * on fire for "dirge-fire-ticks", once each. It lands if it hurt anyone (known when it has finished shooting out). The
 * trail stays to be seen for "dirge-linger-ticks" more.
 *
 * It is drawn with flat display blocks lying on the ground, so nothing in the world changes. It climbs steps of one
 * block, follows the ground down, carries on level over a deeper gap, and stops at a wall.
 */
final class PyroclasticDirge extends ScheduledAbilityTask {

    private static final double THICKNESS = 0.14;

    static boolean begin(SonataForTheFallen sonata, Consumer<Boolean> done) {
        Player player = sonata.caster().getPlayer();
        Vector direction = player.getEyeLocation().getDirection().setY(0);
        if (direction.lengthSquared() < 1.0e-4) {
            double yaw = Math.toRadians(player.getLocation().getYaw());
            direction = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
        }
        direction.normalize();

        Location start = player.getLocation();
        Double ground = null;
        for (int drop = 0; drop <= 6 && ground == null; drop++) {       // cast from the air: the ground below
            ground = Ground.topAt(start.getWorld(), start.getX(), start.getZ(), start.getY() - drop);
        }
        if (ground != null) {
            start.setY(ground);
        }
        BattlePlugin.getInstance().getAbilityScheduler().schedule(new PyroclasticDirge(sonata, start, direction, done));
        player.getWorld().playSound(start, Sound.ITEM_FIRECHARGE_USE, SoundCategory.PLAYERS, 1.5f, 0.6f);
        return true;
    }

    private final SonataForTheFallen sonata;
    private final Consumer<Boolean> done;
    private final Location start;
    private final Vector direction;
    private final Vector side;
    private final int length;
    private final int width;
    private final int perTick;
    private final double damage;
    private final int fireTicks;

    private final List<BlockDisplay> tiles = new ArrayList<>();
    private final List<Location> squares = new ArrayList<>();
    /** The height of the ground along the middle, one for each block laid. */
    private final List<Double> heights = new ArrayList<>();
    private final Set<UUID> burned = new HashSet<>();
    private boolean blocked = false;
    private boolean reported = false;
    private int age = 0;

    private PyroclasticDirge(SonataForTheFallen sonata, Location start, Vector direction, Consumer<Boolean> done) {
        super(Math.max(1, sonata.ticks("dirge-extend-ticks")) + Math.max(0, sonata.ticks("dirge-linger-ticks")) + 1, sonata);
        this.sonata = sonata;
        this.done = done;
        this.start = start;
        this.direction = direction;
        this.side = new Vector(-direction.getZ(), 0, direction.getX());
        this.length = Math.max(1, sonata.ticks("dirge-length"));
        this.width = Math.max(1, (int) Math.round(sonata.number("dirge-width")));
        this.perTick = (int) Math.ceil(length / (double) Math.max(1, sonata.ticks("dirge-extend-ticks")));
        this.damage = sonata.number("dirge-damage");
        this.fireTicks = sonata.ticks("dirge-fire-ticks");
    }

    @Override
    protected void onTick() {
        boolean shooting = !reported;
        for (int i = 0; shooting && i < perTick && !blocked && heights.size() < length; i++) {
            lay();
        }
        if (shooting) {
            scorch();
            if (blocked || heights.size() >= length) {
                reported = true;
                done.accept(!burned.isEmpty());
            }
        }
        if (age++ % 3 == 0) {
            for (Location square : squares) {
                square.getWorld().spawnParticle(Particle.FLAME, square, 1, 0.4, 0.1, 0.4, 0.01);
                if (Math.random() < 0.12) {
                    square.getWorld().spawnParticle(Particle.LAVA, square, 1, 0.3, 0.1, 0.3, 0);
                }
            }
        }
    }

    /** Lays the next block of the trail across its width. */
    private void lay() {
        World world = start.getWorld();
        int along = heights.size();
        double before = along == 0 ? start.getY() : heights.get(along - 1);
        Location middle = start.clone().add(direction.clone().multiply(along + 0.5));
        Double ground = Ground.topAt(world, middle.getX(), middle.getZ(), before);
        if (ground != null && ground - before > 1.05) {
            blocked = true;     // a wall
            return;
        }
        double height = ground == null ? before : ground;
        heights.add(height);

        Quaternionf turn = BlockModel.orientation(direction);
        for (int i = 0; i < width; i++) {
            double out = i - (width - 1) / 2.0;
            Location at = middle.clone().add(side.clone().multiply(out));
            Double under = Ground.topAt(world, at.getX(), at.getZ(), height);
            at.setY((under == null || under - height > 1.05 ? height : under) + 0.02);
            Vector3f corner = turn.transform(new Vector3f(-0.5f, 0, -0.5f));
            tiles.add(world.spawn(new Location(world, at.getX(), at.getY(), at.getZ()), BlockDisplay.class, display -> {
                display.setBlock(Material.MAGMA_BLOCK.createBlockData());
                display.setTransformation(new Transformation(corner, turn, new Vector3f(1, (float) THICKNESS, 1),
                    new Quaternionf()));
                display.setBrightness(new Display.Brightness(15, 15));
                display.setViewRange(2f);
                display.setShadowRadius(0f);
                display.setPersistent(false);
            }));
            squares.add(at.clone().add(0, 0.2, 0));
        }
        if (along % 3 == 0) {
            world.playSound(middle, Sound.BLOCK_LAVA_POP, SoundCategory.PLAYERS, 1.0f, 0.8f);
        }
    }

    /** Burns whoever stands on the part of the trail laid so far. */
    private void scorch() {
        if (heights.isEmpty()) {
            return;
        }
        double reach = heights.size() + 0.5;
        for (LivingEntity near : start.getWorld().getNearbyLivingEntities(start, length + width + 2)) {
            if (burned.contains(near.getUniqueId())) {
                continue;
            }
            Vector offset = near.getLocation().toVector().subtract(start.toVector());
            double along = offset.dot(direction);
            if (along < -0.3 || along > reach) {
                continue;
            }
            int block = Math.max(0, Math.min(heights.size() - 1, (int) along));
            double above = near.getLocation().getY() - heights.get(block);
            double across = Math.abs(offset.dot(side));
            if (across > width / 2.0 + 0.3 + near.getWidth() / 2 || above < -1 || above > 2.5) {
                continue;
            }
            if (sonata.hurt(near, damage)) {
                burned.add(near.getUniqueId());
                near.setFireTicks(Math.max(near.getFireTicks(), fireTicks));
                near.getWorld().playSound(near.getLocation(), Sound.ENTITY_BLAZE_HURT, SoundCategory.PLAYERS, 1.0f, 0.8f);
            }
        }
    }

    private void remove() {
        tiles.forEach(BlockDisplay::remove);
        tiles.clear();
    }

    @Override
    protected void onFinish() {
        remove();
        if (!reported) {
            reported = true;
            done.accept(!burned.isEmpty());
        }
    }

    @Override
    protected void onCancel() {
        remove();
        if (!reported) {
            reported = true;
            sonata.abandon();
        }
    }
}
