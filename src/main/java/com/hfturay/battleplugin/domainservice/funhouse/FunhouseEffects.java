package com.hfturay.battleplugin.domainservice.funhouse;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToDoubleFunction;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.domainservice.DomainService;
import com.hfturay.battleplugin.domainservice.DomainService.Domain;
import com.hfturay.battleplugin.tempblockservice.BlockPos;
import com.hfturay.battleplugin.tempblockservice.TempBlocks;

/**
 * Domain: Funhouse. For now only its look. The floor is a roulette wheel (red and black wedges inside a wooden rim with
 * a gold ring). The dome is a circus big top: a wooden wall round the bottom with a gold rail on it, then red and white
 * stripes running up to a gold peak, with two rings of warm lights strung round the canvas. Once the dome has closed a
 * platform rises from the middle of the wheel, lifting the caster up on it. Then the dice game starts (FunhouseGame).
 */
public final class FunhouseEffects implements DomainService.Behavior {

    /** The numbers from abilities.yml (Funhouse section). */
    public record Settings(double radius, int wedges, int rimWidth, int platformHeight, double platformRadius,
                           int stripes, int wallHeight) { }

    private static final BlockData RED = Material.RED_CONCRETE.createBlockData();
    private static final BlockData BLACK = Material.BLACK_CONCRETE.createBlockData();
    private static final BlockData GOLD = Material.GOLD_BLOCK.createBlockData();
    private static final BlockData WOOD = Material.DARK_OAK_PLANKS.createBlockData();
    private static final BlockData PLATFORM = Material.DARK_OAK_PLANKS.createBlockData();
    private static final BlockData PLATFORM_TOP = Material.GOLD_BLOCK.createBlockData();
    private static final BlockData CANVAS_RED = Material.RED_WOOL.createBlockData();
    private static final BlockData CANVAS_WHITE = Material.WHITE_WOOL.createBlockData();
    private static final BlockData LIGHT = Material.OCHRE_FROGLIGHT.createBlockData();

    /** Heights of the two rings of lights, as fractions of the radius. */
    private static final double[] LIGHT_ROWS = { 0.45, 0.72 };
    /** How wide the gold peak at the top is, in blocks. */
    private static final double PEAK_RADIUS = 2.5;

    /** Ticks between platform layers as it rises. */
    private static final int TICKS_PER_LAYER = 4;

    private final Settings settings;
    private final ToDoubleFunction<String> numbers;
    private FunhouseGame game;
    private final List<TempBlocks> platform = new ArrayList<>();
    private int raised = 0;             // platform layers placed so far
    private int closedAt = -1;          // domain age when the dome closed

    /** numbers reads the dice game's numbers from abilities.yml (Funhouse section). */
    public FunhouseEffects(Settings settings, ToDoubleFunction<String> numbers) {
        this.settings = settings;
        this.numbers = numbers;
    }

    /** The whole dome: the floor is the roulette wheel, the rest is the big top. */
    public BlockData block(int dx, int dy, int dz) {
        if (dy == -1) {
            return floor(dx, dz);
        }
        if (dy < -1) {
            return WOOD;                                    // the rim under the edge, on uneven ground
        }
        return tent(dx, dy, dz);
    }

    /**
     * The big top. A wooden wall round the bottom with a gold rail along its top, then canvas in red and white stripes
     * that meet at a gold peak. Two rings of warm lights are strung round the canvas.
     */
    private BlockData tent(int dx, int dy, int dz) {
        double across = Math.sqrt(dx * dx + dz * dz);
        if (dy < settings.wallHeight() - 1) {
            return WOOD;
        }
        if (dy == settings.wallHeight() - 1) {
            return GOLD;
        }
        if (across <= PEAK_RADIUS) {
            return GOLD;
        }
        for (double row : LIGHT_ROWS) {
            if (dy == (int) Math.round(settings.radius() * row) && Math.floorMod(dx + dz, 3) == 0) {
                return LIGHT;
            }
        }
        double angle = Math.atan2(dz, dx);
        if (angle < 0) {
            angle += Math.PI * 2;
        }
        int stripes = Math.max(2, settings.stripes() - settings.stripes() % 2);
        int stripe = (int) (angle / (Math.PI * 2 / stripes)) % stripes;
        return stripe % 2 == 0 ? CANVAS_RED : CANVAS_WHITE;
    }

    /**
     * The roulette wheel. From the outside in: a wooden rim, a gold ring, then wedges that alternate red and black all
     * the way to the middle (where the platform stands).
     */
    public BlockData floor(int dx, int dz) {
        double distance = Math.sqrt(dx * dx + dz * dz);
        double inner = settings.radius() - settings.rimWidth();
        if (distance > inner) {
            return WOOD;
        }
        if (distance > inner - 1) {
            return GOLD;
        }
        double angle = Math.atan2(dz, dx);
        if (angle < 0) {
            angle += Math.PI * 2;
        }
        int wedges = Math.max(2, settings.wedges() - settings.wedges() % 2);   // an even number, so the colours alternate all round
        int wedge = (int) (angle / (Math.PI * 2 / wedges)) % wedges;
        return wedge % 2 == 0 ? RED : BLACK;
    }

    @Override
    public void onClosed(Domain domain) {
        closedAt = domain.age();
    }

    /** After the dome closes, the platform rises one layer at a time, carrying the caster up. */
    @Override
    public void onTick(Domain domain) {
        if (game != null) {
            if (domain.phase() != DomainService.Phase.ENDING) {
                game.tick(domain);
            }
            return;
        }
        if (closedAt >= 0 && raised >= settings.platformHeight() && domain.phase() == DomainService.Phase.ACTIVE
            && domain.age() - closedAt >= settings.platformHeight() * TICKS_PER_LAYER + 10) {
            game = FunhouseGame.start(domain, numbers, settings);
            return;
        }
        if (closedAt < 0 || raised >= settings.platformHeight() || domain.phase() == DomainService.Phase.ENDING) {
            return;
        }
        if ((domain.age() - closedAt) % TICKS_PER_LAYER != 0) {
            return;
        }

        World world = domain.world();
        Location center = domain.center();
        int y = center.getBlockY() + raised;
        boolean top = raised == settings.platformHeight() - 1;
        int reach = (int) Math.ceil(settings.platformRadius());
        double radiusSq = settings.platformRadius() * settings.platformRadius();

        List<BlockPos> layer = new ArrayList<>();
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                if (dx * dx + dz * dz <= radiusSq) {
                    layer.add(new BlockPos(world.getUID(), center.getBlockX() + dx, y, center.getBlockZ() + dz));
                }
            }
        }
        platform.add(BattlePlugin.getInstance().getTempBlockService().place(layer, top ? PLATFORM_TOP : PLATFORM, 0));
        raised++;

        Location middle = domain.anchor().add(0, raised, 0);
        world.playSound(middle, Sound.BLOCK_PISTON_EXTEND, SoundCategory.MASTER, 2.0f, 0.8f);
        world.spawnParticle(Particle.CRIT, middle, 20, settings.platformRadius() / 2, 0.1, settings.platformRadius() / 2, 0.1);

        // the caster rides up on it; once it is done they are put on top, wherever they were standing
        Player caster = domain.caster();
        if (caster.isOnline() && !caster.isDead() && caster.getWorld().equals(world)) {
            Location at = caster.getLocation();
            double horizontalSq = Math.pow(at.getX() - middle.getX(), 2) + Math.pow(at.getZ() - middle.getZ(), 2);
            boolean onIt = horizontalSq <= radiusSq + 1;
            if (onIt || raised == settings.platformHeight()) {
                Location up = onIt ? at.clone() : middle.clone();
                up.setY(center.getBlockY() + raised);
                up.setYaw(at.getYaw());
                up.setPitch(at.getPitch());
                if (at.getY() < up.getY()) {
                    caster.teleport(up);
                    caster.setFallDistance(0);
                }
            }
        }
    }

    /** The platform goes as the domain ends, before the dome comes down. */
    @Override
    public void onEnd(Domain domain) {
        stopGame(domain);
        removePlatform();
    }

    @Override
    public void onFinished(Domain domain) {
        stopGame(domain);
        removePlatform();
    }

    private void stopGame(Domain domain) {
        if (game != null) {
            FunhouseGame running = game;
            game = null;
            running.stop(domain);
        }
    }

    private void removePlatform() {
        for (int i = platform.size() - 1; i >= 0; i--) {
            platform.get(i).remove();
        }
        platform.clear();
    }
}
