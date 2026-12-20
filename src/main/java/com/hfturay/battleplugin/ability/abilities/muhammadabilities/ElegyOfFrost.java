package com.hfturay.battleplugin.ability.abilities.muhammadabilities;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.abilityschedulerservice.ScheduledAbilityTask;
import com.hfturay.battleplugin.visualservice.BeamModel;

/**
 * Movement 1, Elegy of Frost: a cone of ice, "frost-range" blocks long, in front of the caster. Everything in it takes
 * "frost-damage" and is slowed (Slowness "frost-slow-amplifier" + 1) for "frost-slow-ticks". It lands if it hurt anyone.
 * The cone is struck all at once; the ice spikes that show it are only for looks.
 */
final class ElegyOfFrost extends ScheduledAbilityTask {

    private static final int SPIKES = 18;
    private static final int LIVES = 16;
    private static final Material[] ICE = { Material.BLUE_ICE, Material.PACKED_ICE, Material.ICE };

    static boolean begin(SonataForTheFallen sonata, Consumer<Boolean> done) {
        Player player = sonata.caster().getPlayer();
        Location origin = player.getEyeLocation();
        Vector direction = origin.getDirection().normalize();
        double range = sonata.number("frost-range");
        double halfAngle = Math.toRadians(sonata.number("frost-angle"));

        boolean landed = false;
        for (LivingEntity near : player.getWorld().getNearbyLivingEntities(origin, range + 2)) {
            if (inCone(near.getBoundingBox(), origin, direction, range, halfAngle) && sonata.hurt(near, sonata.number("frost-damage"))) {
                landed = true;
                near.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, sonata.ticks("frost-slow-ticks"),
                    sonata.ticks("frost-slow-amplifier"), false, true, true));
                near.getWorld().spawnParticle(Particle.SNOWFLAKE, near.getBoundingBox().getCenter().toLocation(near.getWorld()),
                    25, 0.3, 0.5, 0.3, 0.05);
            }
        }

        player.getWorld().playSound(origin, Sound.BLOCK_GLASS_BREAK, SoundCategory.PLAYERS, 1.5f, 0.6f);
        player.getWorld().playSound(origin, Sound.ENTITY_PLAYER_HURT_FREEZE, SoundCategory.PLAYERS, 1.5f, 0.8f);
        BattlePlugin.getInstance().getAbilityScheduler().schedule(new ElegyOfFrost(sonata, origin, direction, range, halfAngle));
        done.accept(landed);
        return true;
    }

    /** True if the head, middle or feet of this body are inside the cone. */
    private static boolean inCone(BoundingBox body, Location origin, Vector direction, double range, double halfAngle) {
        double centreX = body.getCenterX();
        double centreZ = body.getCenterZ();
        double[] heights = { body.getMinY() + 0.1, body.getCenterY(), body.getMaxY() - 0.1 };
        double cosine = Math.cos(halfAngle);
        for (double height : heights) {
            Vector to = new Vector(centreX - origin.getX(), height - origin.getY(), centreZ - origin.getZ());
            double distance = to.length();
            if (distance <= range + 0.3 && (distance < 0.5 || to.dot(direction) / distance >= cosine)) {
                return true;
            }
        }
        return false;
    }

    private final Location origin;
    private final Vector direction;
    private final double range;
    private final double halfAngle;
    private final List<BlockDisplay> spikes = new ArrayList<>();
    private final List<Vector> aims = new ArrayList<>();
    private final List<Double> lengths = new ArrayList<>();
    private final List<Float> rolls = new ArrayList<>();

    private ElegyOfFrost(SonataForTheFallen sonata, Location origin, Vector direction, double range, double halfAngle) {
        super(LIVES, sonata);
        this.origin = origin;
        this.direction = direction;
        this.range = range;
        this.halfAngle = halfAngle;
    }

    @Override
    protected void onTick() {
        if (spikes.isEmpty() && getTicksRemaining() == LIVES) {
            spawnSpikes();
        } else if (getTicksRemaining() == LIVES - 1) {
            for (int i = 0; i < spikes.size(); i++) {      // they shoot out to full length
                spikes.get(i).setInterpolationDelay(0);
                spikes.get(i).setInterpolationDuration(3);
                spikes.get(i).setTransformation(BeamModel.transformation(0.32, 0.32, lengths.get(i), aims.get(i), rolls.get(i)));
            }
        }
        if (getTicksRemaining() > LIVES - 4) {
            snow();
        }
    }

    private void spawnSpikes() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        Vector right = direction.clone().crossProduct(new Vector(0, 1, 0));
        if (right.lengthSquared() < 1.0e-6) {
            right = new Vector(1, 0, 0);
        }
        right.normalize();
        Vector up = right.clone().crossProduct(direction).normalize();

        Location start = origin.clone().add(direction.clone().multiply(0.5)).subtract(0, 0.35, 0);
        for (int i = 0; i < SPIKES; i++) {
            double spread = Math.tan(halfAngle * 0.85) * Math.sqrt(random.nextDouble());
            double turn = random.nextDouble(Math.PI * 2);
            Vector aim = direction.clone().add(right.clone().multiply(Math.cos(turn) * spread))
                .add(up.clone().multiply(Math.sin(turn) * spread)).normalize();
            double length = range * (0.6 + 0.4 * random.nextDouble());
            float roll = (float) random.nextDouble(Math.PI);
            Material ice = ICE[random.nextInt(ICE.length)];
            spikes.add(start.getWorld().spawn(new Location(start.getWorld(), start.getX(), start.getY(), start.getZ()),
                BlockDisplay.class, display -> {
                    display.setBlock(ice.createBlockData());
                    display.setTransformation(BeamModel.transformation(0.32, 0.32, 0.1, aim, roll));
                    display.setBrightness(new Display.Brightness(15, 15));
                    display.setViewRange(2f);
                    display.setShadowRadius(0f);
                    display.setPersistent(false);
                }));
            aims.add(aim);
            lengths.add(length);
            rolls.add(roll);
        }
    }

    /** Snow and chips of ice filling the cone. */
    private void snow() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < 30; i++) {
            double along = range * Math.sqrt(random.nextDouble());
            double spread = Math.tan(halfAngle) * along * random.nextDouble();
            double turn = random.nextDouble(Math.PI * 2);
            Vector right = direction.clone().crossProduct(new Vector(0, 1, 0));
            if (right.lengthSquared() < 1.0e-6) {
                right = new Vector(1, 0, 0);
            }
            right.normalize();
            Vector up = right.clone().crossProduct(direction).normalize();
            Location at = origin.clone().add(direction.clone().multiply(along))
                .add(right.multiply(Math.cos(turn) * spread)).add(up.multiply(Math.sin(turn) * spread));
            if (random.nextBoolean()) {
                origin.getWorld().spawnParticle(Particle.SNOWFLAKE, at, 1, 0.1, 0.1, 0.1, 0.02);
            } else {
                origin.getWorld().spawnParticle(Particle.BLOCK, at, 1, 0.1, 0.1, 0.1, 0.02, Material.BLUE_ICE.createBlockData());
            }
        }
    }

    @Override
    protected void onFinish() {
        remove();
    }

    @Override
    protected void onCancel() {
        remove();
    }

    private void remove() {
        spikes.forEach(BlockDisplay::remove);
        spikes.clear();
    }
}
