package com.hfturay.battleplugin.ability.abilities.marcusabilities;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.abilityschedulerservice.ScheduledAbilityTask;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.targetingservice.Ground;
import com.hfturay.battleplugin.visualservice.BlockModel;

/**
 * Line of Action (mobility): lays a boost pad along the ground the way the caster faces, "width" blocks wide, which
 * shoots out to "length" blocks in "extend-ticks" and stays for "duration-ticks". While the caster is on it they have
 * Speed (level "amplifier" + 1), and keep it for "boost-ticks" after stepping off. Only the caster is boosted.
 *
 * The pad is drawn with flat display blocks lying on the ground, so nothing in the world changes. It climbs steps of
 * one block, follows the ground down, carries on level over a deeper gap, and ends at a wall.
 */
@RequiresSettings({ "cooldown", "length", "width", "extend-ticks", "duration-ticks", "amplifier", "boost-ticks" })
public class LineOfAction extends Ability {

    public LineOfAction(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Line of Action");
    }

    @Override
    protected Activation onActivate() {
        Player player = owner.getPlayer();
        Vector direction = player.getEyeLocation().getDirection().setY(0);
        if (direction.lengthSquared() < 1.0e-4) {       // looking straight up or down: the way their body faces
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

        Pad pad = new Pad(start, direction, Math.max(1, settingInt("length")),
            Math.max(1, (int) Math.round(setting("width"))), Math.max(1, settingInt("extend-ticks")),
            Math.max(1, settingInt("duration-ticks")));
        BattlePlugin.getInstance().getAbilityScheduler().schedule(pad);
        return Activation.USED;
    }

    /** One pad on the ground, from its laying to its end. */
    private final class Pad extends ScheduledAbilityTask {
        private static final double THICKNESS = 0.06;
        /** Stripes and gaps are this long together; the arrows move one block every this many ticks. */
        private static final int STRIPE = 4;
        private static final int MOVE_TICKS = 2;
        /** Purple motes over every square the pad boosts on, so where it works is plain to see. */
        private static final int MOTE_TICKS = 4;
        private final Particle.DustOptions purple = new Particle.DustOptions(Color.fromRGB(165, 55, 235), 1.4f);

        private final BlockData bright = Material.YELLOW_CONCRETE.createBlockData();
        private final BlockData dim = Material.ORANGE_CONCRETE.createBlockData();

        private final Location start;
        private final Vector direction;
        private final Vector side;
        private final int length;
        private final int width;
        private final int perTick;

        private final List<BlockDisplay> tiles = new ArrayList<>();
        /** Each tile's place in the arrows: how far along it is, plus how far out from the middle. */
        private final List<Double> arrow = new ArrayList<>();
        /** The middle of the top of each tile, where its motes rise from. */
        private final List<Location> squares = new ArrayList<>();
        /** The height of the ground along the middle, one for each block laid. */
        private final List<Double> heights = new ArrayList<>();
        private int age = 0;
        private boolean blocked = false;
        private boolean boosting = false;

        Pad(Location start, Vector direction, int length, int width, int extendTicks, int durationTicks) {
            super(extendTicks + durationTicks, LineOfAction.this);
            this.start = start;
            this.direction = direction;
            this.side = new Vector(-direction.getZ(), 0, direction.getX());
            this.length = length;
            this.width = width;
            this.perTick = (int) Math.ceil(length / (double) extendTicks);
        }

        @Override
        protected void onTick() {
            for (int i = 0; i < perTick && !blocked && heights.size() < length; i++) {
                lay();
            }
            if (age % MOVE_TICKS == 0) {
                animate();
            }
            if (age % MOTE_TICKS == 0) {
                for (Location square : squares) {
                    square.getWorld().spawnParticle(Particle.DUST, square, 2, 0.35, 0.12, 0.35, 0, purple);
                }
            }
            boost();
            age++;
        }

        /** Lays the next block of the pad across its width. */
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
                    display.setBlock(dim);
                    display.setTransformation(new Transformation(corner, turn, new Vector3f(1, (float) THICKNESS, 1),
                        new Quaternionf()));
                    display.setBrightness(new Display.Brightness(15, 15));
                    display.setViewRange(2f);
                    display.setShadowRadius(0f);
                    display.setPersistent(false);
                }));
                arrow.add(along + Math.abs(out));
                squares.add(at.clone().add(0, 0.25, 0));
            }
            if (along % 6 == 0) {
                world.playSound(middle, Sound.BLOCK_PISTON_EXTEND, SoundCategory.PLAYERS, 0.6f, 1.6f);
            }
        }

        /** Arrows of light running down the pad, pointing the way it was laid. */
        private void animate() {
            int moved = age / MOVE_TICKS;
            for (int i = 0; i < tiles.size(); i++) {
                BlockData want = Math.floorMod((int) Math.floor(arrow.get(i)) - moved, STRIPE) < STRIPE / 2 ? bright : dim;
                if (!tiles.get(i).getBlock().getMaterial().equals(want.getMaterial())) {
                    tiles.get(i).setBlock(want);
                }
            }
        }

        /** Speed for the caster while they are on the pad (jumping along it counts). */
        private void boost() {
            Player player = owner.getPlayer();
            boolean on = onPad(player.getLocation());
            if (on) {
                int lasts = Math.max(5, settingInt("boost-ticks"));
                int level = settingInt("amplifier");
                PotionEffect now = player.getPotionEffect(PotionEffectType.SPEED);
                if (now == null || now.getAmplifier() < level || now.getAmplifier() == level && now.getDuration() < lasts - 3) {
                    player.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, lasts, level, false, false, true));
                }
                if (!boosting) {
                    player.playSound(player.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, SoundCategory.PLAYERS, 1.0f, 1.2f);
                }
                player.getWorld().spawnParticle(Particle.DUST, player.getLocation().add(0, 0.2, 0), 6, 0.25, 0.1, 0.25, 0, purple);
            }
            boosting = on;
        }

        private boolean onPad(Location feet) {
            if (!feet.getWorld().equals(start.getWorld())) {
                return false;
            }
            Vector offset = feet.toVector().subtract(start.toVector());
            double along = offset.dot(direction);
            if (along < -0.3 || along >= heights.size() + 0.3 || heights.isEmpty()) {
                return false;
            }
            int block = Math.max(0, Math.min(heights.size() - 1, (int) along));
            double above = feet.getY() - heights.get(block);
            return Math.abs(offset.dot(side)) <= width / 2.0 + 0.3 && above >= -0.6 && above <= 2.2;
        }

        private void remove() {
            tiles.forEach(BlockDisplay::remove);
            tiles.clear();
        }

        @Override
        protected void onFinish() {
            remove();
        }

        @Override
        protected void onCancel() {
            remove();
        }
    }
}
