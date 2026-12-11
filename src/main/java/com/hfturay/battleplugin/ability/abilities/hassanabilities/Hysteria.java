package com.hfturay.battleplugin.ability.abilities.hassanabilities;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.ability.MaximumTechnique;
import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.particleservice.DirectSpec;
import com.hfturay.battleplugin.particleservice.ParticleSpec;
import com.hfturay.battleplugin.projectileservice.VirtualProjectile;

/**
 * Hysteria, a maximum technique (on the amethyst shard, costs chaos-cost chaos). A formless haze of black mist flies
 * where you look. Where it lands it spreads into a black mist over the ground, radius blocks wide. Everyone who is in
 * the mist gets the Homebrew effects for homebrew-ticks, and for confusion-ticks sees and hears other moves going off
 * around them (rockets, land mines, a black hole, TNT, a soccer ball, a Homebrew bottle, a laser) that nobody else
 * sees and that do nothing. Every number comes from abilities.yml (Hysteria section).
 */
@RequiresSettings({ "cooldown", "chaos-cost", "speed", "max-ticks", "hitbox", "radius", "spread-ticks", "mist-ticks",
    "homebrew-ticks", "homebrew-amplifier", "blindness-ticks", "confusion-ticks", "illusion-min-gap-ticks", "illusion-max-gap-ticks" })
public class Hysteria extends MaximumTechnique {

    /** The projectile: no body, only a churning haze of black dust and smoke. */
    private static final ParticleSpec HAZE = ParticleSpec.all(
        DirectSpec.of(Particle.DUST)
            .dust(2.5f, Color.fromRGB(12, 8, 16))
            .shape(DirectSpec.Shape.POINT)
            .count(14)
            .spread(0.45, 0.45, 0.45)
            .build(),
        DirectSpec.of(Particle.LARGE_SMOKE)
            .shape(DirectSpec.Shape.POINT)
            .count(3)
            .spread(0.3, 0.3, 0.3)
            .build());

    public Hysteria(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Hysteria");
    }

    @Override
    protected Activation cast() {
        HysteriaMistTask.Settings settings = new HysteriaMistTask.Settings(
            setting("radius"), settingInt("spread-ticks"), settingInt("mist-ticks"),
            settingInt("homebrew-ticks"), settingInt("homebrew-amplifier"), settingInt("blindness-ticks"),
            settingInt("confusion-ticks"),
            settingInt("illusion-min-gap-ticks"), settingInt("illusion-max-gap-ticks"));

        boolean[] landed = { false };
        VirtualProjectile haze = new VirtualProjectile(setting("speed"), settingInt("max-ticks"), owner, setting("hitbox"),
            (result, shooter) -> {
                landed[0] = true;
                spread(result.getHitLocation(), settings);
            }, HAZE);
        BattlePlugin.getInstance().getProjectileService().add(haze);
        // flew its whole way without hitting anything: the mist still spreads, on the ground under where it faded
        Bukkit.getScheduler().runTaskLater(BattlePlugin.getInstance(), () -> {
            if (!landed[0]) {
                landed[0] = true;
                spread(haze.getLocation(), settings);
            }
        }, settingInt("max-ticks") + 2L);

        Location eyes = owner.getPlayer().getEyeLocation();
        eyes.getWorld().playSound(eyes, Sound.ENTITY_WARDEN_SONIC_CHARGE, SoundCategory.MASTER, 2.0f, 0.6f);
        eyes.getWorld().playSound(eyes, Sound.AMBIENT_SOUL_SAND_VALLEY_MOOD, SoundCategory.MASTER, 3.0f, 0.8f);
        return Activation.USED;
    }

    /** The haze hit something: the mist spreads out on the ground below that spot. */
    private void spread(Location hit, HysteriaMistTask.Settings settings) {
        World world = hit.getWorld();
        Location ground = hit.clone();
        Block block = ground.getBlock();
        for (int i = 0; i < 16 && !block.getType().isSolid(); i++) {
            block = block.getRelative(0, -1, 0);
        }
        ground.setY(block.getType().isSolid() ? block.getY() + 1 : hit.getY());

        world.playSound(ground, Sound.ENTITY_WARDEN_SONIC_BOOM, SoundCategory.MASTER, 3.0f, 0.5f);
        world.playSound(ground, Sound.ENTITY_PHANTOM_AMBIENT, SoundCategory.MASTER, 3.0f, 0.5f);
        BattlePlugin.getInstance().getAbilityScheduler().schedule(new HysteriaMistTask(this, owner, ground, settings));
    }
}
