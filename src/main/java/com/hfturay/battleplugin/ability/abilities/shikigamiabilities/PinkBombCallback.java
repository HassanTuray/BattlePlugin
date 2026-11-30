package com.hfturay.battleplugin.ability.abilities.shikigamiabilities;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Damageable;
import org.bukkit.entity.Entity;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.combatservice.Knockback;
import com.hfturay.battleplugin.projectileservice.ProjectileHitCallback;
import com.hfturay.battleplugin.projectileservice.ProjectileHitResult;
import com.hfturay.battleplugin.targetingservice.AOE;
import com.hfturay.battleplugin.visualservice.PlusFlash;

/**
 * Pink!'s bomb going off: everyone in the blast takes damage and is pushed away from it, with an explosion and a white
 * plus-shaped flash as wide as the blast. No numbers here: SummonPink reads them from abilities.yml for every throw.
 */
public class PinkBombCallback implements ProjectileHitCallback {
    private final double radius;
    private final double damage;
    private final double knockback;

    public PinkBombCallback(double radius, double damage, double knockback) {
        this.radius = radius;
        this.damage = damage;
        this.knockback = knockback;
    }

    @Override
    public void onHit(ProjectileHitResult result, BattlePlayer owner) {
        Location at = result.getHitLocation();
        for (Entity entity : AOE.getTargets(owner, at, radius)) {
            if (entity instanceof Damageable) {
                BattlePlugin.getInstance().getDamageService().damage(owner, entity, damage);
                Knockback.away(at, entity, knockback);
            }
        }

        Location middle = at.clone().add(0, 0.5, 0);
        at.getWorld().spawnParticle(Particle.EXPLOSION, middle, 2, 0.3, 0.3, 0.3, 0);
        at.getWorld().playSound(at, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.PLAYERS, 1.5f, 1.2f);
        PlusFlash.at(middle, radius * 0.75);
    }
}
