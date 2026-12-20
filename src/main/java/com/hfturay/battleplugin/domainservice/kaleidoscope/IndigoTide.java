package com.hfturay.battleplugin.domainservice.kaleidoscope;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.potion.PotionEffectType;

import io.papermc.paper.math.BlockPosition;
import io.papermc.paper.math.Position;

/**
 * Indigo: the dome floods with tainted water that only the enemies are in. The water is shown to each enemy's own game
 * and nobody else's, so they have to swim while the caster walks about as usual; the server's world stays air (which
 * also means nobody drowns). Enemies are Poisoned and Slowed.
 */
final class IndigoTide implements Stage {

    /** How often the water right round a swimmer is sent again, in case their game was told about the air there. */
    private static final int RESEND_TICKS = 10;
    private static final Particle.DustOptions TAINT = new Particle.DustOptions(Color.fromRGB(80, 30, 140), 1.3f);

    private final KaleidoscopeEffects effects;
    private final BlockData water = Material.WATER.createBlockData();
    /** Every spot of the flood: the air inside the dome up to "water-height". */
    private final Map<Position, BlockData> flood = new HashMap<>();
    private final Set<Player> swimming = new HashSet<>();

    IndigoTide(KaleidoscopeEffects effects) {
        this.effects = effects;
    }

    @Override
    public void start() {
        Location middle = effects.domain().center();
        int reach = (int) Math.ceil(effects.insideRadius());
        double inside = effects.insideRadius() * effects.insideRadius();
        int height = Math.min(reach, effects.ticks("water-height"));
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                for (int dy = 0; dy < height; dy++) {
                    int x = middle.getBlockX() + dx;
                    int y = middle.getBlockY() + dy;
                    int z = middle.getBlockZ() + dz;
                    if (dx * dx + dy * dy + dz * dz <= inside && effects.world().getBlockAt(x, y, z).getType().isAir()) {
                        flood.put(Position.block(x, y, z), water);
                    }
                }
            }
        }
    }

    @Override
    public void tick(int tick) {
        Set<Player> inside = new HashSet<>();
        for (LivingEntity enemy : effects.enemies()) {
            if (tick % 20 == 0) {       // again each second, for anyone who was not here when the colour came up
                if (!enemy.hasPotionEffect(PotionEffectType.POISON)) {
                    effects.during(enemy, PotionEffectType.POISON, effects.ticksLeft(), effects.ticks("poison-amplifier"));
                }
                if (!enemy.hasPotionEffect(PotionEffectType.SLOWNESS)) {
                    effects.during(enemy, PotionEffectType.SLOWNESS, effects.ticksLeft(),
                        effects.ticks("water-slowness-amplifier"));
                }
            }
            if (enemy instanceof Player player) {
                inside.add(player);
            }
        }

        for (Player player : inside) {
            if (swimming.add(player)) {
                player.sendMultiBlockChange(flood);
                player.playSound(player.getLocation(), Sound.AMBIENT_UNDERWATER_ENTER, SoundCategory.MASTER, 1.0f, 0.6f);
            } else if (tick % RESEND_TICKS == 0) {
                resend(player);
            }
            player.setPose(Pose.SWIMMING, true);
            player.setFallDistance(0);      // the server sees them falling through air
            if (tick % 4 == 0) {
                Location eyes = player.getEyeLocation();
                player.spawnParticle(Particle.BUBBLE, eyes, 8, 3, 2, 3, 0.02);
                player.spawnParticle(Particle.DUST, eyes, 4, 4, 2, 4, 0, TAINT);
            }
        }
        swimming.removeIf(player -> {
            if (inside.contains(player)) {
                return false;
            }
            drain(player);
            return true;
        });
    }

    private void resend(Player player) {
        Location at = player.getLocation();
        Map<Position, BlockData> near = new HashMap<>();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -1; dy <= 3; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    BlockPosition spot = Position.block(at.getBlockX() + dx, at.getBlockY() + dy, at.getBlockZ() + dz);
                    if (flood.containsKey(spot)) {
                        near.put(spot, water);
                    }
                }
            }
        }
        if (!near.isEmpty()) {
            player.sendMultiBlockChange(near);
        }
    }

    /** Gives this player's game the real blocks back and lets them stand up. */
    private void drain(Player player) {
        player.setPose(Pose.STANDING, false);
        if (!player.isOnline() || !player.getWorld().equals(effects.world())) {
            return;
        }
        Map<Position, BlockData> real = new HashMap<>();
        for (Position spot : flood.keySet()) {
            real.put(spot, effects.world().getBlockData(spot.blockX(), spot.blockY(), spot.blockZ()));
        }
        player.sendMultiBlockChange(real);
        player.setFallDistance(0);
    }

    @Override
    public void end() {
        swimming.forEach(this::drain);
        swimming.clear();
    }
}
