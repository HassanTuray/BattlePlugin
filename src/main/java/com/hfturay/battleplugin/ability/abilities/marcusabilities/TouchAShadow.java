package com.hfturay.battleplugin.ability.abilities.marcusabilities;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.ability.ProjectileAbility;
import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.abilityschedulerservice.ScheduledAbilityTask;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.projectileservice.ProjectileHitResult;
import com.hfturay.battleplugin.projectileservice.VirtualProjectile;

/**
 * A red eyeball in a dark mist. The foe it hits is hurt, blinded for blindness-ticks and, if a player, silenced for
 * silence-ticks. A block stops it. One thrown while Refining lasts goes on hurting after the hit and blinds for longer. Every number comes from abilities.yml (TouchAShadow section), read when it is thrown.
 */
@RequiresSettings({ "cooldown", "speed", "gravity", "hitbox", "max-ticks", "damage", "blindness-ticks", "silence-ticks" })
public class TouchAShadow extends ProjectileAbility {
    public TouchAShadow(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Touch a Shadow");
        this.particles = TouchAShadowVisuals.MIST;
    }

    @Override
    protected Activation onActivate() {
        double gravity = setting("gravity");
        double damage = setting("damage") + getDamageBonus();
        int blindness = Math.max(0, settingInt("blindness-ticks"));
        int silence = Math.max(0, settingInt("silence-ticks"));
        Refining.Upgrades refined = Refining.upgrades(owner);

        VirtualProjectile eye = new VirtualProjectile(
            setting("speed"),
            settingInt("max-ticks"),
            owner,
            setting("hitbox"),
            (result, thrower) -> onHit(result, damage, Math.max(blindness, refined.shadowBlindnessTicks()), silence, refined),
            particles);
        eye.setVisual(TouchAShadowVisuals.EYE);
        eye.setMotionFunction((v, t) -> v.setY(v.getY() - gravity));

        this.virtualProjectile = eye;
        launch();
        Location from = owner.eyeLocation();
        from.getWorld().playSound(from, Sound.ENTITY_VEX_CHARGE, SoundCategory.PLAYERS, 1.0f, 0.6f);
        return Activation.USED;
    }

    private void onHit(ProjectileHitResult result, double damage, int blindness, int silence,
                       Refining.Upgrades refined) {
        Location at = result.getHitLocation();
        at.getWorld().spawnParticle(Particle.DUST, at, 30, 0.3, 0.4, 0.3, 0,
            new Particle.DustOptions(Color.fromRGB(25, 10, 35), 1.6f));
        at.getWorld().spawnParticle(Particle.SMOKE, at, 15, 0.3, 0.4, 0.3, 0.02);

        if (!(result.getHitEntity() instanceof LivingEntity victim)) {
            return;
        }
        // nothing gets through to someone who cannot be hurt right now
        if (BattlePlugin.getInstance().getImmunityService().isImmune(victim.getUniqueId())) {
            return;
        }
        BattlePlugin.getInstance().getDamageService().damage(owner, victim, damage);
        at.getWorld().playSound(at, Sound.ENTITY_WARDEN_HEARTBEAT, SoundCategory.PLAYERS, 2.0f, 0.8f);
        if (victim.isDead()) {
            return;         // nothing left over for when they respawn
        }
        if (blindness > 0) {
            victim.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, blindness, 0, false, false, true));
        }
        if (silence > 0 && victim instanceof Player player) {
            BattlePlugin.getInstance().getSilenceService().silence(player.getUniqueId(), silence, this);
        }
        if (refined.shadowDamage() > 0) {
            BattlePlugin.getInstance().getAbilityScheduler().schedule(new Lingering(
                victim, refined.shadowDamageTicks(), refined.shadowIntervalTicks(), refined.shadowDamage()));
        }
    }

    /** Refined: the shadow stays on them and goes on hurting, in a pulse every interval, even if the thrower dies. */
    private final class Lingering extends ScheduledAbilityTask {
        private final LivingEntity victim;
        private final int interval;
        private final double pulse;
        private int age = 0;

        Lingering(LivingEntity victim, int ticks, int interval, double damage) {
            super(ticks, TouchAShadow.this);
            this.victim = victim;
            this.interval = interval;
            this.pulse = damage / (ticks / interval);
        }

        @Override
        public boolean cancelOnOwnerDeath() {
            return false;
        }

        @Override
        protected void onTick() {
            if (!victim.isValid() || victim.isDead() || (victim instanceof Player player && !player.isOnline())) {
                cancel();
                return;
            }
            if (++age % interval == 0) {
                Location middle = victim.getLocation().add(0, victim.getHeight() * 0.6, 0);
                middle.getWorld().spawnParticle(Particle.SMOKE, middle, 12, 0.3, 0.4, 0.3, 0.01);
                middle.getWorld().spawnParticle(Particle.DUST, middle, 10, 0.3, 0.4, 0.3, 0,
                    new Particle.DustOptions(Color.fromRGB(45, 20, 60), 1.3f));
                Hits.through(owner, victim, pulse);
            }
        }
    }
}
