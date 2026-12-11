package com.hfturay.battleplugin.ability.abilities.hassanabilities;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.block.Block;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.abilityschedulerservice.ScheduledAbilityTask;
import com.hfturay.battleplugin.shikigamiservice.Body;
import com.hfturay.battleplugin.shikigamiservice.ShikigamiBodies;

/**
 * Hysteria's hallucinations for one player. Every so often another move seems to go off around them: a Pharah rocket
 * flies at them, a land mine blows up beside them, a black hole swells above them, TNT drops at their feet, a soccer
 * ball is kicked into their face, a Homebrew bottle smashes at them, a laser fires at them, Funhouse clown clones run at
 * them and swing. Only they see and hear any of
 * it (entities hidden from everyone else, particles and sounds sent to them alone), and none of it does
 * anything.
 */
final class HysteriaIllusionTask extends ScheduledAbilityTask {

    /** One hallucination playing out. */
    private interface Illusion {
        /** One tick. True when it is over. */
        boolean tick(Player viewer, int age);

        /** Takes away anything it left (entities, fake blocks). */
        void clear(Player viewer);
    }

    private final UUID viewerId;
    private final int minGap;
    private final int maxGap;
    private final List<Illusion> playing = new ArrayList<>();
    private final Map<Illusion, Integer> ages = new HashMap<>();
    private int nextIn = 10;
    private int last = -1;

    HysteriaIllusionTask(Ability ability, Player viewer, int ticks, int minGap, int maxGap) {
        super(ticks, ability);
        this.viewerId = viewer.getUniqueId();
        this.minGap = Math.max(1, minGap);
        this.maxGap = Math.max(this.minGap, maxGap);
    }

    @Override
    public boolean cancelOnOwnerDeath() {
        return false;
    }

    @Override
    protected void onTick() {
        Player viewer = Bukkit.getPlayer(viewerId);
        if (viewer == null || !viewer.isOnline() || viewer.isDead()) {
            cancel();
            return;
        }
        if (--nextIn <= 0) {
            nextIn = ThreadLocalRandom.current().nextInt(minGap, maxGap + 1);
            Illusion illusion = pick(viewer);
            playing.add(illusion);
            ages.put(illusion, 0);
        }
        for (Illusion illusion : new ArrayList<>(playing)) {
            int age = ages.merge(illusion, 1, Integer::sum);
            boolean done;
            try {
                done = illusion.tick(viewer, age);
            } catch (RuntimeException e) {
                done = true;
            }
            if (done) {
                illusion.clear(viewer);
                playing.remove(illusion);
                ages.remove(illusion);
            }
        }
    }

    @Override
    protected void onFinish() {
        clearAll();
    }

    @Override
    protected void onCancel() {
        clearAll();
    }

    private void clearAll() {
        Player viewer = Bukkit.getPlayer(viewerId);
        for (Illusion illusion : playing) {
            illusion.clear(viewer);
        }
        playing.clear();
        ages.clear();
    }

    /** A random hallucination, never the same one twice in a row. */
    private Illusion pick(Player viewer) {
        List<Supplier<Illusion>> kinds = List.of(
            () -> new Rocket(viewer), () -> new Mine(viewer), () -> new BlackHole(viewer), () -> new Tnt(viewer),
            () -> new Ball(viewer), () -> new Brew(viewer), () -> new Laser(viewer), () -> new Clowns(viewer));
        int index;
        do {
            index = ThreadLocalRandom.current().nextInt(kinds.size());
        } while (index == last && kinds.size() > 1);
        last = index;
        return kinds.get(index).get();
    }

    // ------------------------------------------------------------------------------------------------ helpers

    /** A block display only this player can see. */
    private static BlockDisplay privateBlock(Player viewer, Location at, Material material) {
        BlockDisplay display = at.getWorld().spawn(at, BlockDisplay.class, d -> {
            d.setVisibleByDefault(false);
            d.setPersistent(false);
            d.setBlock(material.createBlockData());
            d.setTeleportDuration(1);
            d.setBrightness(new Display.Brightness(15, 15));
        });
        viewer.showEntity(BattlePlugin.getInstance(), display);
        return display;
    }

    private static void remove(Player viewer, List<? extends Display> displays) {
        for (Display display : displays) {
            display.remove();
        }
        displays.clear();
    }

    private static void boom(Player viewer, Location at, float pitch) {
        viewer.spawnParticle(Particle.EXPLOSION, at, 1);
        viewer.spawnParticle(Particle.LARGE_SMOKE, at, 15, 0.6, 0.6, 0.6, 0.05);
        viewer.playSound(at, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.MASTER, 2.0f, pitch);
    }

    /** A point around the player: this far away, at a random angle. */
    private static Location around(Player viewer, double distance, double up) {
        double angle = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
        return viewer.getLocation().add(Math.cos(angle) * distance, up, Math.sin(angle) * distance);
    }

    /** The turn that points +Z along this direction. */
    private static Quaternionf facing(Vector direction) {
        Vector3f to = new Vector3f((float) direction.getX(), (float) direction.getY(), (float) direction.getZ()).normalize();
        return new Quaternionf().rotationTo(new Vector3f(0, 0, 1), to);
    }

    // ------------------------------------------------------------------------------------------------ the illusions

    /** Ali's Pharah rocket (the same red and white body and flame) flies in from far off and blows up on them. */
    private static final class Rocket implements Illusion {
        /** The parts of the rocket, as in AliVisuals: material, centre x y z, size x y z. Drawn 1.6 times bigger. */
        private static final Object[][] PARTS = {
            { Material.RED_CONCRETE, 0, 0, -0.15, 0.30, 0.30, 0.30 },
            { Material.WHITE_CONCRETE, 0, 0, -0.70, 0.36, 0.36, 0.80 },
            { Material.GRAY_CONCRETE, 0, 0, -1.175, 0.26, 0.26, 0.15 },
            { Material.RED_CONCRETE, 0, 0, -0.95, 0.05, 0.80, 0.35 },
            { Material.RED_CONCRETE, 0, 0, -0.95, 0.80, 0.05, 0.35 } };
        private static final float SCALE = 1.6f;
        private static final double SPEED = 0.9;

        private final List<BlockDisplay> parts = new ArrayList<>();
        private final Location nose;
        private final Vector step;
        private final int flightTicks;

        Rocket(Player viewer) {
            Location target = viewer.getLocation().add(0, 1, 0);
            nose = around(viewer, 18, 3);
            Vector direction = target.toVector().subtract(nose.toVector());
            flightTicks = (int) Math.ceil(direction.length() / SPEED);
            step = direction.normalize().multiply(SPEED);
            nose.setYaw(0);
            nose.setPitch(0);
            Quaternionf turn = facing(step);
            for (Object[] part : PARTS) {
                BlockDisplay display = privateBlock(viewer, nose, (Material) part[0]);
                Vector3f size = new Vector3f(((Number) part[4]).floatValue(), ((Number) part[5]).floatValue(),
                    ((Number) part[6]).floatValue()).mul(SCALE);
                Vector3f corner = new Vector3f(((Number) part[1]).floatValue(), ((Number) part[2]).floatValue(),
                    ((Number) part[3]).floatValue()).mul(SCALE).sub(new Vector3f(size).div(2));
                display.setTransformation(new Transformation(turn.transform(corner), new Quaternionf(turn), size, new Quaternionf()));
                parts.add(display);
            }
            viewer.playSound(nose, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, SoundCategory.MASTER, 2.0f, 0.8f);
        }

        @Override
        public boolean tick(Player viewer, int age) {
            nose.add(step);
            for (BlockDisplay part : parts) {
                part.teleport(nose);
            }
            Location flame = nose.clone().subtract(step.clone().normalize().multiply(2.1 * SCALE / 1.6));
            viewer.spawnParticle(Particle.FLAME, flame, 4, 0.05, 0.05, 0.05, 0.01);
            if (age >= flightTicks) {
                boom(viewer, nose, 1.0f);
                return true;
            }
            return false;
        }

        @Override
        public void clear(Player viewer) {
            remove(viewer, parts);
        }
    }

    /** Damon's land mine (the grey disc with the red button) arms next to them, clicks, and goes off. */
    private static final class Mine implements Illusion {
        private static final Particle.DustOptions DISC = new Particle.DustOptions(Color.GRAY, 1.0f);
        private static final Particle.DustOptions BUTTON = new Particle.DustOptions(Color.RED, 0.5f);
        private final Location at;

        Mine(Player viewer) {
            Location spot = around(viewer, ThreadLocalRandom.current().nextDouble(1.2, 2.5), 0);
            Block ground = spot.getBlock();
            for (int i = 0; i < 4 && !ground.getType().isSolid(); i++) {
                ground = ground.getRelative(0, -1, 0);
            }
            at = ground.getLocation().add(0.5, 1.0, 0.5);
        }

        @Override
        public boolean tick(Player viewer, int age) {
            if (age % 2 == 0) {
                for (int i = 0; i < 12; i++) {
                    double angle = Math.PI * 2 * i / 12;
                    for (double r = 0.15; r <= 0.5; r += 0.175) {
                        viewer.spawnParticle(Particle.DUST, at.clone().add(Math.cos(angle) * r, 0.05, Math.sin(angle) * r), 1, 0, 0, 0, 0, DISC);
                    }
                }
                viewer.spawnParticle(Particle.DUST, at.clone().add(0, 0.18, 0), 3, 0.08, 0.02, 0.08, 0, BUTTON);
            }
            if (age % 10 == 0 && age < 40) {
                viewer.playSound(at, Sound.BLOCK_STONE_PRESSURE_PLATE_CLICK_ON, SoundCategory.MASTER, 1.5f, 1.8f);
            }
            if (age >= 40) {
                boom(viewer, at, 1.0f);
                return true;
            }
            return false;
        }

        @Override
        public void clear(Player viewer) { }
    }

    /** Hassan's Explosive Gravity Bomb: a black hole with a purple rim swells over their head, beats, and bursts. */
    private static final class BlackHole implements Illusion {
        private static final Particle.DustOptions HOLE = new Particle.DustOptions(Color.fromRGB(8, 0, 16), 2.0f);
        private static final Particle.DustOptions RIM = new Particle.DustOptions(Color.fromRGB(120, 40, 200), 1.2f);
        private static final int LIFE = 70;
        private final Location ball;

        BlackHole(Player viewer) {
            ball = viewer.getLocation().add(0, 5, 0);
            viewer.playSound(ball, Sound.BLOCK_END_PORTAL_SPAWN, SoundCategory.MASTER, 1.5f, 0.6f);
        }

        @Override
        public boolean tick(Player viewer, int age) {
            double radius = 3.0 - 2.5 * age / LIFE;
            ThreadLocalRandom random = ThreadLocalRandom.current();
            for (int i = 0; i < 40; i++) {
                double y = random.nextDouble(-1, 1);
                double ring = Math.sqrt(1 - y * y);
                double angle = random.nextDouble(Math.PI * 2);
                viewer.spawnParticle(Particle.DUST, ball.getX() + Math.cos(angle) * ring * radius, ball.getY() + y * radius,
                    ball.getZ() + Math.sin(angle) * ring * radius, 1, 0, 0, 0, 0, i % 5 == 0 ? RIM : HOLE);
            }
            viewer.spawnParticle(Particle.PORTAL, ball, 20, 4, 4, 4, 0.6);
            if (age % 15 == 0) {
                viewer.playSound(ball, Sound.ENTITY_WARDEN_HEARTBEAT, SoundCategory.MASTER, 2.0f, 0.6f + age / (float) LIFE);
            }
            if (age >= LIFE) {
                viewer.spawnParticle(Particle.EXPLOSION_EMITTER, ball, 2, 1.5, 1.5, 1.5, 0);
                viewer.spawnParticle(Particle.CLOUD, ball, 120, 2.5, 2.5, 2.5, 1.0);
                viewer.spawnParticle(Particle.REVERSE_PORTAL, ball, 120, 1.5, 1.5, 1.5, 1.5);
                viewer.playSound(ball, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.MASTER, 2.5f, 0.6f);
                viewer.playSound(ball, Sound.ENTITY_WARDEN_SONIC_BOOM, SoundCategory.MASTER, 2.5f, 0.5f);
                return true;
            }
            return false;
        }

        @Override
        public void clear(Player viewer) { }
    }

    /** Funhouse TNT: a lit block of TNT drops out of the air next to them, flashes, and explodes. */
    private static final class Tnt implements Illusion {
        private static final int FUSE = 40;
        private final List<BlockDisplay> block = new ArrayList<>();
        private final Location at;
        private final double floor;
        private double fall = 0;

        Tnt(Player viewer) {
            at = around(viewer, ThreadLocalRandom.current().nextDouble(1.5, 3.0), 6);
            at.setYaw(0);
            at.setPitch(0);
            floor = viewer.getLocation().getY();
            BlockDisplay display = privateBlock(viewer, at, Material.TNT);
            display.setTransformation(new Transformation(new Vector3f(-0.5f, 0, -0.5f), new Quaternionf(),
                new Vector3f(1, 1, 1), new Quaternionf()));
            block.add(display);
            viewer.playSound(at, Sound.ENTITY_TNT_PRIMED, SoundCategory.MASTER, 1.5f, 1.0f);
        }

        @Override
        public boolean tick(Player viewer, int age) {
            BlockDisplay display = block.get(0);
            if (at.getY() > floor) {
                fall += 0.04;
                at.setY(Math.max(floor, at.getY() - fall));
                display.teleport(at);
            }
            if (age % 4 == 0) {
                display.setBlock((age / 4 % 2 == 0 ? Material.WHITE_CONCRETE : Material.TNT).createBlockData());
            }
            viewer.spawnParticle(Particle.SMOKE, at.clone().add(0, 1.1, 0), 1, 0.05, 0, 0.05, 0);
            if (age >= FUSE) {
                boom(viewer, at.clone().add(0, 0.5, 0), 0.9f);
                return true;
            }
            return false;
        }

        @Override
        public void clear(Player viewer) {
            remove(viewer, block);
        }
    }

    /** Hassan's Joga Bonito: the soccer ball is kicked at them, spinning, trailing cloud, and smacks them in the face. */
    private static final class Ball implements Illusion {
        /** The ball's parts, as in HassanVisuals: material, centre x y z, size x y z, turn about y in degrees. */
        private static final Object[][] PARTS = {
            { Material.WHITE_CONCRETE, 0, 0, 0, 0.34, 0.34, 0.34, 0 },
            { Material.WHITE_CONCRETE, 0, 0, 0, 0.34, 0.34, 0.34, 45 },
            { Material.BLACK_CONCRETE, 0, 0.19, 0, 0.14, 0.04, 0.14, 0 },
            { Material.BLACK_CONCRETE, 0, 0, 0.19, 0.14, 0.14, 0.04, 0 },
            { Material.BLACK_CONCRETE, 0, 0, -0.19, 0.14, 0.14, 0.04, 0 },
            { Material.BLACK_CONCRETE, 0.19, 0, 0, 0.04, 0.14, 0.14, 0 },
            { Material.BLACK_CONCRETE, -0.19, 0, 0, 0.04, 0.14, 0.14, 0 } };
        private static final double SPEED = 1.6;

        private final List<BlockDisplay> parts = new ArrayList<>();
        private final Location at;
        private final Vector step;
        private final int flightTicks;

        Ball(Player viewer) {
            at = around(viewer, 16, 0.3);
            at.setYaw(0);
            at.setPitch(0);
            Vector direction = viewer.getEyeLocation().toVector().subtract(at.toVector());
            flightTicks = (int) Math.ceil(direction.length() / SPEED);
            step = direction.normalize().multiply(SPEED);
            for (Object[] part : PARTS) {
                parts.add(privateBlock(viewer, at, (Material) part[0]));
            }
            spin(0);
            viewer.playSound(at, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, SoundCategory.MASTER, 2.0f, 1.3f);
        }

        /** Turns the whole ball about its centre. */
        private void spin(int age) {
            Quaternionf roll = new Quaternionf().rotateXYZ(age * 0.6f, age * 0.3f, 0);
            for (int i = 0; i < PARTS.length; i++) {
                Object[] part = PARTS[i];
                Vector3f size = new Vector3f(((Number) part[4]).floatValue(), ((Number) part[5]).floatValue(),
                    ((Number) part[6]).floatValue());
                Vector3f centre = new Vector3f(((Number) part[1]).floatValue(), ((Number) part[2]).floatValue(),
                    ((Number) part[3]).floatValue());
                Quaternionf turn = new Quaternionf(roll).rotateY((float) Math.toRadians(((Number) part[7]).doubleValue()));
                Vector3f corner = new Quaternionf().rotateY((float) Math.toRadians(((Number) part[7]).doubleValue()))
                    .transform(new Vector3f(size).div(-2)).add(centre);
                BlockDisplay display = parts.get(i);
                display.setInterpolationDelay(0);
                display.setInterpolationDuration(1);
                display.setTransformation(new Transformation(roll.transform(corner), turn, size, new Quaternionf()));
            }
        }

        @Override
        public boolean tick(Player viewer, int age) {
            at.add(step);
            for (BlockDisplay part : parts) {
                part.teleport(at);
            }
            spin(age);
            viewer.spawnParticle(Particle.CLOUD, at, 1, 0.05, 0.05, 0.05, 0);
            if (age >= flightTicks) {
                viewer.spawnParticle(Particle.CLOUD, at, 12, 0.2, 0.2, 0.2, 0.05);
                viewer.spawnParticle(Particle.FLASH, viewer.getEyeLocation(), 2);
                viewer.playSound(at, Sound.BLOCK_WOOL_HIT, SoundCategory.MASTER, 1.5f, 1.0f);
                viewer.playSound(at, Sound.ENTITY_PLAYER_ATTACK_CRIT, SoundCategory.MASTER, 1.5f, 1.2f);
                return true;
            }
            return false;
        }

        @Override
        public void clear(Player viewer) {
            remove(viewer, parts);
        }
    }

    /** Damon's Homebrew: a bottle trailing green flies at them and smashes in a green ring. */
    private static final class Brew implements Illusion {
        private static final Particle.DustOptions GREEN = new Particle.DustOptions(Color.GREEN, 1.0f);
        private static final Particle.DustOptions SPLASH = new Particle.DustOptions(Color.GREEN, 1.2f);
        private static final int FLIGHT = 16;
        private final List<ItemDisplay> bottle = new ArrayList<>();
        private final Location at;
        private final Vector step;
        private Location landed;

        Brew(Player viewer) {
            at = around(viewer, 10, 2);
            Location target = viewer.getLocation().add(0, 0.5, 0);
            step = target.toVector().subtract(at.toVector()).multiply(1.0 / FLIGHT);
            ItemDisplay display = at.getWorld().spawn(at, ItemDisplay.class, d -> {
                d.setVisibleByDefault(false);
                d.setPersistent(false);
                d.setItemStack(new ItemStack(Material.SPLASH_POTION));
                d.setTeleportDuration(1);
                d.setBillboard(Display.Billboard.CENTER);
            });
            viewer.showEntity(BattlePlugin.getInstance(), display);
            bottle.add(display);
            viewer.playSound(at, Sound.ENTITY_WITCH_THROW, SoundCategory.MASTER, 1.5f, 0.8f);
        }

        @Override
        public boolean tick(Player viewer, int age) {
            if (landed == null) {
                at.add(step);
                bottle.get(0).teleport(at);
                viewer.spawnParticle(Particle.DUST, at, 12, 0.05, 0.05, 0.05, 0, GREEN);
                if (age >= FLIGHT) {
                    landed = at.clone();
                    remove(viewer, bottle);
                    viewer.playSound(landed, Sound.ENTITY_SPLASH_POTION_BREAK, SoundCategory.MASTER, 2.0f, 1.0f);
                }
                return false;
            }
            double radius = 0.1 + 4.9 * Math.min(1.0, (age - FLIGHT) / 10.0);
            for (int i = 0; i < 36; i++) {
                double angle = Math.PI * 2 * i / 36;
                viewer.spawnParticle(Particle.DUST, landed.clone().add(Math.cos(angle) * radius, 0.15, Math.sin(angle) * radius),
                    1, 0, 0, 0, 0, SPLASH);
            }
            return age >= FLIGHT + 10;
        }

        @Override
        public void clear(Player viewer) {
            remove(viewer, bottle);
        }
    }

    /** Ali's laser: the thin light blue beam fires at them from off to one side and rolls for a moment. */
    private static final class Laser implements Illusion {
        private static final int LIFE = 30;
        private static final float THICK = 0.12f;
        private final List<BlockDisplay> beam = new ArrayList<>();
        private final Location from;
        private final Vector direction;
        private final float length;

        Laser(Player viewer) {
            from = around(viewer, 12, 1.5);
            from.setYaw(0);
            from.setPitch(0);
            direction = viewer.getLocation().add(0, 1.2, 0).toVector().subtract(from.toVector());
            length = (float) direction.length() + 2;
            beam.add(privateBlock(viewer, from, Material.LIGHT_BLUE_CONCRETE));
            viewer.playSound(from, Sound.BLOCK_BEACON_ACTIVATE, SoundCategory.MASTER, 2.0f, 1.6f);
            viewer.playSound(viewer.getLocation(), Sound.ENTITY_GUARDIAN_ATTACK, SoundCategory.MASTER, 1.5f, 1.4f);
        }

        @Override
        public boolean tick(Player viewer, int age) {
            Quaternionf turn = facing(direction).rotateZ((float) Math.toRadians(40 * age));
            Vector3f corner = turn.transform(new Vector3f(-THICK / 2, -THICK / 2, 0));
            BlockDisplay display = beam.get(0);
            display.setInterpolationDelay(0);
            display.setInterpolationDuration(1);
            display.setTransformation(new Transformation(corner, turn, new Vector3f(THICK, THICK, length), new Quaternionf()));
            if (age % 3 == 0) {
                Vector unit = direction.clone().normalize();
                for (double d = 0; d < length; d += 1.0) {
                    viewer.spawnParticle(Particle.DUST, from.clone().add(unit.clone().multiply(d)), 1, 0.15, 0.15, 0.15, 0,
                        new Particle.DustOptions(Color.fromRGB(200, 120, 255), 0.8f));
                }
            }
            return age >= LIFE;
        }

        @Override
        public void clear(Player viewer) {
            remove(viewer, beam);
        }
    }

    /**
     * The Funhouse's clown clones: two or three of them appear a little way off and run at the player, swing when they
     * reach them, and burst into smoke. They are real mobs only so the clown model can walk, but they are seen by this
     * player alone, cannot be hurt, push nobody, have no will of their own (they only run where they are told) and
     * hurt nobody.
     */
    private static final class Clowns implements Illusion {
        private static final String MODEL = "clown";
        private static final int LIFE = 100;            // gone after 5 seconds even if they never reach them
        private static final int SWING_TICKS = 8;       // from the swing to the puff of smoke
        private static final double REACH = 1.6;
        private static final double RUN_SPEED = 0.33;   // movement speed (a player walks at 0.1, sprints at 0.13)

        private final List<Clown> clowns = new ArrayList<>();

        private static final class Clown {
            final Zombie mob;
            final Body body;
            int swungAt = -1;

            Clown(Zombie mob, Body body) {
                this.mob = mob;
                this.body = body;
            }
        }

        Clowns(Player viewer) {
            int count = ThreadLocalRandom.current().nextInt(2, 4);
            for (int i = 0; i < count; i++) {
                Location at = around(viewer, ThreadLocalRandom.current().nextDouble(7, 11), 0);
                Block ground = at.getBlock();
                for (int down = 0; down < 6 && !ground.getRelative(0, -1, 0).getType().isSolid(); down++) {
                    ground = ground.getRelative(0, -1, 0);
                }
                for (int up = 0; up < 6 && ground.getType().isSolid(); up++) {
                    ground = ground.getRelative(0, 1, 0);
                }
                at = ground.getLocation().add(0.5, 0, 0.5);
                at.setDirection(viewer.getLocation().toVector().subtract(at.toVector()));
                Zombie mob = at.getWorld().spawn(at, Zombie.class, z -> {
                    z.setVisibleByDefault(false);
                    z.setPersistent(false);
                    z.setSilent(true);
                    z.setInvulnerable(true);
                    z.setCollidable(false);
                    z.setBaby(false);
                    z.setShouldBurnInDay(false);
                    z.setCanPickupItems(false);
                    z.setRemoveWhenFarAway(true);
                    AttributeInstance speed = z.getAttribute(Attribute.GENERIC_MOVEMENT_SPEED);
                    if (speed != null) {
                        speed.setBaseValue(RUN_SPEED);
                    }
                });
                Bukkit.getMobGoals().removeAllGoals(mob);           // no will of its own: it only runs where it is told
                viewer.showEntity(BattlePlugin.getInstance(), mob);
                Body body = ShikigamiBodies.create(mob, MODEL, Map.of("attack", List.of("attack")));
                clowns.add(new Clown(mob, body));
                viewer.spawnParticle(Particle.FIREWORK, at.clone().add(0, 1, 0), 20, 0.3, 0.6, 0.3, 0.05);
            }
            hideFromOthers(viewer);
            viewer.playSound(viewer.getLocation(), Sound.ENTITY_EVOKER_PREPARE_SUMMON, SoundCategory.MASTER, 1.2f, 1.4f);
            viewer.playSound(viewer.getLocation(), Sound.ENTITY_WITCH_CELEBRATE, SoundCategory.MASTER, 1.2f, 1.3f);
        }

        /** The model is drawn for each player on its own: keep it (and the mob) off everyone else's screen. */
        private void hideFromOthers(Player viewer) {
            for (Player other : viewer.getWorld().getPlayers()) {
                if (other.equals(viewer)) {
                    continue;
                }
                for (Clown clown : clowns) {
                    clown.body.setVisibleTo(other, false);
                }
            }
        }

        @Override
        public boolean tick(Player viewer, int age) {
            if (age % 10 == 0) {
                hideFromOthers(viewer);                           // anyone who came near since
            }
            Location target = viewer.getLocation();
            boolean left = false;
            for (Clown clown : clowns) {
                if (!clown.mob.isValid()) {
                    continue;
                }
                if (clown.swungAt < 0) {
                    if (clown.mob.getLocation().distanceSquared(target) <= REACH * REACH
                        || !clown.mob.getWorld().equals(viewer.getWorld())) {
                        clown.swungAt = age;
                        clown.mob.getPathfinder().stopPathfinding();
                        clown.mob.lookAt(viewer);
                        clown.body.play("attack");
                        viewer.playSound(clown.mob.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, SoundCategory.MASTER, 1.2f, 1.2f);
                    } else {
                        clown.mob.getPathfinder().moveTo(target, 1.0);
                        if (age % 6 == 0) {
                            viewer.playSound(clown.mob.getLocation(), Sound.ENTITY_PLAYER_SMALL_FALL, SoundCategory.MASTER, 0.6f, 1.6f);
                        }
                    }
                    left = true;
                } else if (age - clown.swungAt >= SWING_TICKS) {
                    poof(viewer, clown);
                } else {
                    left = true;
                }
            }
            if (age >= LIFE) {
                for (Clown clown : clowns) {
                    if (clown.mob.isValid()) {
                        poof(viewer, clown);
                    }
                }
                return true;
            }
            return !left;
        }

        private static void poof(Player viewer, Clown clown) {
            Location at = clown.mob.getLocation().add(0, 1, 0);
            viewer.spawnParticle(Particle.LARGE_SMOKE, at, 15, 0.3, 0.6, 0.3, 0.02);
            viewer.spawnParticle(Particle.FIREWORK, at, 10, 0.3, 0.6, 0.3, 0.05);
            viewer.playSound(at, Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, SoundCategory.MASTER, 1.0f, 1.2f);
            clown.mob.remove();
            clown.body.remove();
        }

        @Override
        public void clear(Player viewer) {
            for (Clown clown : clowns) {
                if (clown.mob.isValid()) {
                    clown.mob.remove();
                }
                clown.body.remove();
            }
            clowns.clear();
        }
    }
}
