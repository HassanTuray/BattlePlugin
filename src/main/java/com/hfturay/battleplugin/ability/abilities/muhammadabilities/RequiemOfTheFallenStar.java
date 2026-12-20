package com.hfturay.battleplugin.ability.abilities.muhammadabilities;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

import org.bukkit.FluidCollisionMode;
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
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.abilityschedulerservice.ScheduledAbilityTask;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * Movement 3, Requiem of the Fallen Star: rings of harmless flame mark the block the caster aims at ("requiem-range"
 * blocks at most). After "requiem-delay-ticks" a meteor strikes it: "requiem-inner-damage" to everyone within
 * "requiem-inner-radius", "requiem-outer-damage" to those farther out, up to "requiem-outer-radius". It lands if it hurt
 * anyone, and then the caster has Speed and Regeneration for "requiem-buff-ticks".
 *
 * With no block in range nothing happens, and the Sonata stays on this movement.
 */
final class RequiemOfTheFallenStar extends ScheduledAbilityTask {

    private static final float SIZE = 3f;
    private static final double HIGHEST = 28;

    static boolean begin(SonataForTheFallen sonata, Consumer<Boolean> done) {
        Player player = sonata.caster().getPlayer();
        RayTraceResult aim = player.getWorld().rayTraceBlocks(player.getEyeLocation(), player.getEyeLocation().getDirection(),
            sonata.number("requiem-range"), FluidCollisionMode.NEVER, true);
        if (aim == null || aim.getHitBlock() == null) {
            player.sendActionBar(Component.text("No block in range to aim at", NamedTextColor.RED));
            return false;
        }
        Location target = aim.getHitBlock().getLocation().add(0.5, 1.0, 0.5);
        BattlePlugin.getInstance().getAbilityScheduler().schedule(new RequiemOfTheFallenStar(sonata, target, done));
        return true;
    }

    private final SonataForTheFallen sonata;
    private final Consumer<Boolean> done;
    private final Location target;
    private final Location from;
    private final int delay;
    private final List<BlockDisplay> rock = new ArrayList<>();
    private final List<Vector> offsets = new ArrayList<>();
    private int age = 0;
    private boolean reported = false;

    private RequiemOfTheFallenStar(SonataForTheFallen sonata, Location target, Consumer<Boolean> done) {
        super(Math.max(1, sonata.ticks("requiem-delay-ticks")) + 1, sonata);
        this.sonata = sonata;
        this.done = done;
        this.target = target;
        this.delay = Math.max(1, sonata.ticks("requiem-delay-ticks"));

        // the meteor comes from as high as there is room (a roof stops it), a little to one side
        World world = target.getWorld();
        RayTraceResult roof = world.rayTraceBlocks(target.clone().add(0, 1, 0), new Vector(0, 1, 0), HIGHEST,
            FluidCollisionMode.NEVER, true);
        double height = roof == null ? HIGHEST : Math.max(6, roof.getHitPosition().getY() - target.getY() - 3);
        double angle = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
        this.from = target.clone().add(Math.cos(angle) * height * 0.3, height, Math.sin(angle) * height * 0.3);
        buildMeteor();
    }

    @Override
    protected void onTick() {
        double progress = Math.min(1.0, age / (double) delay);
        Location at = from.clone().add(target.clone().add(0, SIZE / 2, 0).subtract(from).toVector().multiply(progress));
        for (int i = 0; i < rock.size(); i++) {
            rock.get(i).teleport(at.clone().add(offsets.get(i)));
        }
        World world = target.getWorld();
        world.spawnParticle(Particle.FLAME, at, 20, SIZE / 3, SIZE / 3, SIZE / 3, 0.03, null, true);
        world.spawnParticle(Particle.LARGE_SMOKE, at, 5, SIZE / 4, SIZE / 4, SIZE / 4, 0.02, null, true);
        if (age % 2 == 0) {
            rings();
        }
        if (age == 0) {
            world.playSound(target, Sound.ENTITY_BLAZE_SHOOT, SoundCategory.PLAYERS, 3.0f, 0.5f);
        }
        age++;
        if (age >= delay) {
            strike();
            finishNow();
        }
    }

    /** Two circles of flame on the ground: the near one is where it hurts most, the far one is the edge. */
    private void rings() {
        World world = target.getWorld();
        double[] radii = { sonata.number("requiem-inner-radius"), sonata.number("requiem-outer-radius") };
        for (double radius : radii) {
            int points = (int) Math.max(16, radius * 8);
            for (int i = 0; i < points; i++) {
                double angle = Math.PI * 2 * i / points;
                world.spawnParticle(Particle.FLAME, target.clone().add(Math.cos(angle) * radius, 0.15, Math.sin(angle) * radius),
                    1, 0, 0, 0, 0);
            }
        }
    }

    private void buildMeteor() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        addRock(Material.MAGMA_BLOCK, SIZE * 0.8f, new Vector());
        Material[] kinds = { Material.BLACKSTONE, Material.MAGMA_BLOCK, Material.NETHERRACK };
        for (int i = 0; i < 7; i++) {
            double reach = SIZE * 0.33;
            addRock(kinds[i % kinds.length], SIZE * (0.35f + random.nextFloat() * 0.25f),
                new Vector((random.nextDouble() * 2 - 1) * reach, (random.nextDouble() * 2 - 1) * reach,
                    (random.nextDouble() * 2 - 1) * reach));
        }
    }

    private void addRock(Material material, float size, Vector offset) {
        rock.add(from.getWorld().spawn(from.clone(), BlockDisplay.class, display -> {
            display.setBlock(material.createBlockData());
            display.setTransformation(new Transformation(new Vector3f(-size / 2, -size / 2, -size / 2), new Quaternionf(),
                new Vector3f(size, size, size), new Quaternionf()));
            display.setBrightness(new Display.Brightness(15, 15));
            display.setTeleportDuration(1);
            display.setViewRange(4f);
            display.setShadowRadius(0f);
            display.setPersistent(false);
        }));
        offsets.add(offset);
    }

    private void strike() {
        World world = target.getWorld();
        world.spawnParticle(Particle.EXPLOSION_EMITTER, target, 3, 1.5, 0.5, 1.5, 0, null, true);
        world.spawnParticle(Particle.FLAME, target, 150, 1.5, 0.3, 1.5, 0.4, null, true);
        world.playSound(target, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.PLAYERS, 5.0f, 0.6f);
        world.playSound(target, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, SoundCategory.PLAYERS, 3.0f, 0.7f);

        double inner = sonata.number("requiem-inner-radius");
        double outer = sonata.number("requiem-outer-radius");
        boolean landed = false;
        for (LivingEntity near : world.getNearbyLivingEntities(target, outer + 3)) {
            BoundingBox body = near.getBoundingBox();
            Vector closest = new Vector(
                Math.max(body.getMinX(), Math.min(target.getX(), body.getMaxX())),
                Math.max(body.getMinY(), Math.min(target.getY(), body.getMaxY())),
                Math.max(body.getMinZ(), Math.min(target.getZ(), body.getMaxZ())));
            double distance = closest.distance(target.toVector());
            if (distance <= outer && sonata.hurt(near, sonata.number(distance <= inner ? "requiem-inner-damage" : "requiem-outer-damage"))) {
                landed = true;
            }
        }
        if (landed) {
            Player player = sonata.caster().getPlayer();
            int ticks = sonata.ticks("requiem-buff-ticks");
            int level = sonata.ticks("requiem-buff-amplifier");
            player.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, ticks, level, false, true, true));
            player.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, ticks, level, false, true, true));
        }
        reported = true;
        done.accept(landed);
    }

    private void remove() {
        rock.forEach(BlockDisplay::remove);
        rock.clear();
    }

    @Override
    protected void onFinish() {
        remove();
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
