package com.hfturay.battleplugin.ability.abilities.earthabilities;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.abilityschedulerservice.ScheduledAbilityTask;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.combatservice.Knockback;
import com.hfturay.battleplugin.targetingservice.Targets;
import com.hfturay.battleplugin.tempblockservice.BlockPos;
import com.hfturay.battleplugin.tempblockservice.TempBlocks;

import io.papermc.paper.entity.TeleportFlag;

/**
 * One earthquake. A shock ring runs from the caster out to the radius over spread-ticks. Where it passes, spikes that
 * were planned there burst up (two layers a tick), and anyone it reaches is hurt once. Each part of a spike removes
 * itself duration-ticks after it appeared, so the field crumbles in the same outward order it rose.
 *
 * Spikes are temporary blocks: they only fill open space, never swallow a player or mob, and are always put back.
 */
final class EarthquakeTask extends ScheduledAbilityTask {

    record Settings(double damage, double radius, double height, int spreadTicks, int lingerTicks, int spikeHeight,
                    double spacing, double shake, double casterShake, double knockback, double lift) { }

    /** Ticks after the ring has reached the edge for the last spikes to finish rising. */
    private static final int SETTLE_TICKS = 10;
    private static final int LAYERS_PER_TICK = 2;
    /** The view jolts one way and then back this often (ticks); the hit tilt is restarted every TILT_EVERY. */
    private static final int JOLT_EVERY = 2, TILT_EVERY = 3;

    private static final Material[] ROOT = { Material.COARSE_DIRT, Material.DIRT, Material.PACKED_MUD, Material.STONE };
    private static final Material[] ROCK = { Material.STONE, Material.COBBLESTONE, Material.ANDESITE, Material.TUFF };
    private static final Material[] TIP = { Material.DRIPSTONE_BLOCK, Material.TUFF, Material.COBBLED_DEEPSLATE };

    /** One block of a spike, in the layer it rises with. */
    private record Piece(int layer, int x, int y, int z, Material material) { }

    private static final class Spike {
        final int startsAt;
        final int x, y, z;
        final List<Piece> pieces;
        int layer = 0;
        final int layers;

        Spike(int startsAt, int x, int y, int z, int layers, List<Piece> pieces) {
            this.startsAt = startsAt;
            this.x = x;
            this.y = y;
            this.z = z;
            this.layers = layers;
            this.pieces = pieces;
        }
    }

    private final BattlePlayer owner;
    private final Settings settings;
    private final World world;
    private final Location origin;
    private final int floorY;

    private final List<Spike> spikes = new ArrayList<>();
    private final List<TempBlocks> placed = new ArrayList<>();
    private final Set<UUID> hit = new HashSet<>();
    /** Whose screen is shaking: the caster, and every player the quake has had in its zone. */
    private final Set<UUID> shaking = new HashSet<>();
    private int age = 0;

    EarthquakeTask(BattlePlayer owner, Ability ability, Settings settings) {
        super(settings.spreadTicks() + SETTLE_TICKS, ability);
        this.owner = owner;
        this.settings = settings;

        Location at = owner.location();
        this.world = at.getWorld();
        this.floorY = groundBelow(at, 24);
        this.origin = new Location(world, at.getX(), floorY, at.getZ());
        plan();
    }

    // The ground does not stop shaking because the caster fell.
    @Override
    public boolean cancelOnOwnerDeath() {
        return false;
    }

    private static int groundBelow(Location at, int depth) {
        int y = at.getBlockY();
        for (int i = 0; i < depth; i++) {
            if (!at.getWorld().getBlockAt(at.getBlockX(), y - 1, at.getBlockZ()).isPassable()) {
                return y;
            }
            y--;
        }
        return at.getBlockY();
    }

    // ---- planning the spikes ----

    /** Rings of spikes round the caster, each leaning outwards, each timed to when the shock ring gets there. */
    private void plan() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (double ring = 4; ring <= settings.radius(); ring += settings.spacing()) {
            int count = (int) Math.max(4, Math.round(2 * Math.PI * ring / settings.spacing()));
            double offset = random.nextDouble(Math.PI * 2);
            for (int i = 0; i < count; i++) {
                double angle = offset + 2 * Math.PI * i / count + random.nextDouble(-0.15, 0.15);
                double out = Math.min(settings.radius(), ring + random.nextDouble(-1.5, 1.5));
                int x = (int) Math.floor(origin.getX() + Math.cos(angle) * out);
                int z = (int) Math.floor(origin.getZ() + Math.sin(angle) * out);
                Integer ground = surface(x, z);
                if (ground == null) {
                    continue;
                }
                int startsAt = (int) (settings.spreadTicks() * out / settings.radius());
                spikes.add(spike(startsAt, x, ground, z, Math.cos(angle), Math.sin(angle)));
            }
        }
    }

    /** The first open block on top of ground near the caster's floor in this column, or null (a cliff, a ceiling). */
    private Integer surface(int x, int z) {
        for (int y = floorY + 6; y >= floorY - 10; y--) {
            Block below = world.getBlockAt(x, y - 1, z);
            if (!below.isPassable() && world.getBlockAt(x, y, z).isPassable()) {
                return y;
            }
        }
        return null;
    }

    /** A jagged pillar: wide at the root, narrowing to a point, leaning the way (dx, dz) points. */
    private Spike spike(int startsAt, int x, int y, int z, double dx, double dz) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int height = random.nextInt(Math.max(2, settings.spikeHeight() / 2), settings.spikeHeight() + 1);
        double lean = random.nextDouble(0.15, 0.5);
        List<Piece> pieces = new ArrayList<>();
        for (int layer = 0; layer < height; layer++) {
            int cx = x + (int) Math.round(dx * lean * layer);
            int cz = z + (int) Math.round(dz * lean * layer);
            double up = layer / (double) height;
            Material[] kind = up < 0.34 ? ROOT : up < 0.7 ? ROCK : TIP;
            pieces.add(new Piece(layer, cx, y + layer, cz, pick(kind)));
            int[][] sides = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };
            for (int[] side : sides) {
                // thick at the bottom, a stray nub higher up so the edge is ragged
                double chance = up < 0.34 ? 0.8 : up < 0.7 ? 0.35 : 0.05;
                if (random.nextDouble() < chance) {
                    pieces.add(new Piece(layer, cx + side[0], y + layer, cz + side[1], pick(kind)));
                }
            }
        }
        return new Spike(startsAt, x, y, z, height, pieces);
    }

    private static Material pick(Material[] materials) {
        return materials[ThreadLocalRandom.current().nextInt(materials.length)];
    }

    // ---- running ----

    @Override
    protected void onTick() {
        double reached = settings.radius() * Math.min(1.0, (age + 1.0) / settings.spreadTicks());
        findShaken();
        shake();
        rumble(reached);
        strike(reached);
        raise();
        age++;
    }

    /** Whether the quake can get at someone here: close enough, and on (or near) the ground or below the caster. */
    private boolean caught(Location at, double flat) {
        double up = at.getY() - floorY;
        return flat <= settings.radius() && up >= -settings.radius() && (up <= settings.height() || nearGround(at));
    }

    private double flatDistance(Location at) {
        return Math.hypot(at.getX() - origin.getX(), at.getZ() - origin.getZ());
    }

    /** Everyone the ring has reached for the first time: hurt, and thrown back and up. */
    private void strike(double reached) {
        double radius = settings.radius();
        for (Entity entity : world.getNearbyEntities(origin, radius, radius, radius,
            e -> e instanceof LivingEntity && Targets.isTargetable(owner, e))) {
            if (hit.contains(entity.getUniqueId())) {
                continue;
            }
            Location at = entity.getLocation();
            double flat = flatDistance(at);
            if (flat > reached || !caught(at, flat)) {
                continue;
            }
            hit.add(entity.getUniqueId());
            BattlePlugin.getInstance().getDamageService().damage(owner, entity, settings.damage());
            fling(entity, at, flat);
            world.spawnParticle(Particle.BLOCK, at, 40, 0.5, 0.5, 0.5, 0.1, Material.DIRT.createBlockData());
            world.playSound(at, Sound.BLOCK_POINTED_DRIPSTONE_LAND, SoundCategory.PLAYERS, 1.5f, 0.6f);
        }
    }

    /** Throws someone away from the middle of the quake, and up. */
    private void fling(Entity entity, Location at, double flat) {
        if (settings.knockback() <= 0 && settings.lift() <= 0) {
            return;
        }
        double angle = flat > 0.1 ? Math.atan2(at.getZ() - origin.getZ(), at.getX() - origin.getX())
            : ThreadLocalRandom.current().nextDouble(Math.PI * 2);
        Knockback.set(entity, new Vector(Math.cos(angle) * settings.knockback(), settings.lift(),
            Math.sin(angle) * settings.knockback()));
        BattlePlugin.getInstance().getFallImmunityService().grantFallImmunity(entity);
    }

    /** Whether there is ground no more than "height" blocks under this spot. */
    private boolean nearGround(Location at) {
        for (int down = 1; down <= (int) Math.ceil(settings.height()) + 1; down++) {
            if (!at.getBlock().getRelative(0, -down, 0).isPassable()) {
                return at.getY() - (at.getBlockY() - down + 1) <= settings.height();
            }
        }
        return false;
    }

    /** Grows every spike the ring has reached, a couple of layers at a time. */
    private void raise() {
        // Only open space is filled, and never where something is standing: nobody gets walled into a spike.
        List<BoundingBox> bodies = new ArrayList<>();
        double radius = settings.radius() + 4;
        for (Entity entity : world.getNearbyEntities(origin, radius, radius, radius, e -> e instanceof LivingEntity)) {
            bodies.add(entity.getBoundingBox());
        }

        Map<Material, List<BlockPos>> rising = new HashMap<>();
        for (Spike spike : spikes) {
            if (spike.startsAt > age || spike.layer >= spike.layers) {
                continue;
            }
            if (spike.layer == 0) {
                world.spawnParticle(Particle.BLOCK, spike.x + 0.5, spike.y + 0.2, spike.z + 0.5, 20, 0.8, 0.2, 0.8, 0.1,
                    Material.COARSE_DIRT.createBlockData());
            }
            int until = spike.layer + LAYERS_PER_TICK;
            for (Piece piece : spike.pieces) {
                if (piece.layer() < spike.layer || piece.layer() >= until) {
                    continue;
                }
                if (!world.getBlockAt(piece.x(), piece.y(), piece.z()).isReplaceable()) {
                    continue;
                }
                BoundingBox cell = new BoundingBox(piece.x(), piece.y(), piece.z(),
                    piece.x() + 1, piece.y() + 1, piece.z() + 1);
                if (bodies.stream().noneMatch(cell::overlaps)) {
                    rising.computeIfAbsent(piece.material(), k -> new ArrayList<>())
                        .add(new BlockPos(world.getUID(), piece.x(), piece.y(), piece.z()));
                }
            }
            spike.layer = until;
        }
        for (Map.Entry<Material, List<BlockPos>> batch : rising.entrySet()) {
            placed.add(BattlePlugin.getInstance().getTempBlockService()
                .place(batch.getValue(), batch.getKey().createBlockData(), settings.lingerTicks()));
        }
    }

    /** Adds anyone now in the zone to the ones being shaken; they stay shaken until the quake is over. */
    private void findShaken() {
        if (!owner.isClone()) {     // the caster's own quake already shakes them
            shaking.add(owner.getPlayer().getUniqueId());
        }
        for (Player player : world.getPlayers()) {
            if (!shaking.contains(player.getUniqueId()) && Targets.isTargetable(owner, player)) {
                Location at = player.getLocation();
                if (caught(at, flatDistance(at))) {
                    shaking.add(player.getUniqueId());
                }
            }
        }
    }

    /**
     * Shakes screens: the view jolts "shake" degrees ("caster-shake" for the caster) one way and then back, with the tilt the game does when you are
     * hit on top. The jolt is sent as a change relative to where they are, so it does not stop or move them. (Players
     * who turned Damage Tilt off in their accessibility settings get the jolt without the tilt.)
     */
    private void shake() {
        UUID casterId = owner.getPlayer().getUniqueId();
        boolean jolt = age % JOLT_EVERY == 0;
        float way = (age / JOLT_EVERY) % 2 == 0 ? 1f : -1f;
        for (UUID id : shaking) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || player.isDead() || !player.getWorld().equals(world)) {
                continue;
            }
            double strength = id.equals(casterId) ? settings.casterShake() : settings.shake();
            if (strength <= 0) {
                continue;
            }
            if (age % TILT_EVERY == 0) {
                player.sendHurtAnimation(ThreadLocalRandom.current().nextFloat() * 360f);
            }
            if (jolt && !player.isInsideVehicle()) {
                Location look = player.getLocation();
                look.setYaw(look.getYaw() + way * (float) strength);
                look.setPitch((float) Math.max(-90, Math.min(90, look.getPitch() + way * strength * 0.6)));
                player.teleport(look, PlayerTeleportEvent.TeleportCause.PLUGIN, TeleportFlag.Relative.X,
                    TeleportFlag.Relative.Y, TeleportFlag.Relative.Z, TeleportFlag.Relative.YAW,
                    TeleportFlag.Relative.PITCH);
            }
        }
    }

    /** The noise of it, and dust kicked up along the shock ring. */
    private void rumble(double reached) {
        if (age % 4 == 0) {
            world.playSound(origin, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.PLAYERS, 3.0f, 0.5f);
            world.playSound(origin, Sound.BLOCK_GRAVEL_BREAK, SoundCategory.PLAYERS, 3.0f, 0.5f);
        }
        if (age % 10 == 0) {
            world.playSound(origin, Sound.ENTITY_WARDEN_DIG, SoundCategory.PLAYERS, 3.0f, 0.6f);
        }
        if (age >= settings.spreadTicks()) {
            return;
        }
        int points = (int) Math.max(12, reached * 3);
        for (int i = 0; i < points; i++) {
            double angle = 2 * Math.PI * i / points;
            world.spawnParticle(Particle.BLOCK, origin.getX() + Math.cos(angle) * reached, floorY + 0.2,
                origin.getZ() + Math.sin(angle) * reached, 3, 0.3, 0.1, 0.3, 0.1, Material.DIRT.createBlockData());
        }
    }

    // ---- ending ----

    // Finishing normally leaves the spikes standing: each set removes itself. Only a cancel clears them at once.
    @Override
    protected void onCancel() {
        for (TempBlocks spike : placed) {
            spike.remove();
        }
        placed.clear();
    }
}
