package com.hfturay.battleplugin.ability.abilities.genericabilities;

import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.ability.HitScanAbility;
import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.targetingservice.HitScan;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

/**
 * A gun: every use fires one instant bullet, hit or miss, and the cooldown only starts once all six are gone.
 * Every number comes from abilities.yml (SixShooter section).
 */
@RequiresSettings({ "cooldown", "range", "damage", "ray-size" })
public class SixShooter extends HitScanAbility {
    private static final int BULLETS = 6;
    private static final Particle.DustOptions GUN_SMOKE = new Particle.DustOptions(Color.fromRGB(130, 130, 130), 0.6f);

    /** Bullets fired since the last reload. */
    private int fired = 0;

    public SixShooter(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Six Shooter");
    }

    @Override
    protected Activation onActivate() {
        shoot();

        // a clone fires whenever its owner does; only the player's own gun runs out
        if (owner.isClone()) {
            return Activation.USED;
        }
        fired++;
        if (fired < BULLETS) {
            tell("Six Shooter: " + (BULLETS - fired) + " left");
            return Activation.USED_NO_COOLDOWN;
        }
        fired = 0;      // the cooldown is the reload
        tell("Six Shooter: empty");
        return Activation.USED;
    }

    private void shoot() {
        smokeAndBang();
        Entity target = HitScan.HitScanEntitiesQuietly(owner, setting("range"), FluidCollisionMode.NEVER, setting("ray-size"));
        if (!(target instanceof LivingEntity living)) {
            return;
        }
        // The game ignores a second hit for half a second, which would swallow quick shots: every bullet counts.
        // (Clones' bullets only do when clone hits are set to stack.)
        BattlePlugin plugin = BattlePlugin.getInstance();
        if (!owner.isClone() || plugin.getCloneService().stacksDamage(owner.getPlayer().getUniqueId())) {
            living.setNoDamageTicks(0);
        }
        plugin.getDamageService().damage(owner, living, setting("damage") + getDamageBonus());
    }

    /** A little grey smoke just in front of the shooter, and the shot itself. */
    private void smokeAndBang() {
        Location eye = owner.eyeLocation();
        Vector forward = eye.getDirection();
        Location muzzle = eye.clone().add(forward.multiply(0.8)).subtract(0, 0.2, 0);
        muzzle.getWorld().spawnParticle(Particle.DUST, muzzle, 6, 0.06, 0.06, 0.06, 0, GUN_SMOKE);
        muzzle.getWorld().spawnParticle(Particle.SMOKE, muzzle, 3, 0.03, 0.03, 0.03, 0.01);
        muzzle.getWorld().playSound(muzzle, Sound.ENTITY_FIREWORK_ROCKET_BLAST, SoundCategory.PLAYERS, 0.8f, 1.6f);
    }

    private void tell(String message) {
        owner.getPlayer().sendActionBar(Component.text(message, NamedTextColor.AQUA).decorate(TextDecoration.BOLD));
    }
}
