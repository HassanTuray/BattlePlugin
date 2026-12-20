package com.hfturay.battleplugin.ability.abilities.marcusabilities;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.abilityschedulerservice.ScheduledAbilityTask;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.particleservice.ParticleHandle;
import com.hfturay.battleplugin.targetingservice.AOE;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * A cloud of poisonous gas, radius blocks round the caster, that goes where they go for duration-ticks. A foe caught in it
 * is poisoned (the move's own poison, not the game's effect): damage, spread evenly over effect-ticks in a pulse every
 * interval-ticks, whether or not they stay in the gas. Nobody is poisoned twice by one cloud, or while already poisoned.
 * From a cloud let out while Refining lasts, the poison ends with a burst that does more damage to whoever had it.
 * Every number comes from abilities.yml (NauseousGas section), read when it is used.
 */
@RequiresSettings({ "cooldown", "radius", "duration-ticks", "effect-ticks", "interval-ticks", "damage" })
public class NauseousGas extends Ability {
    /** Everyone poisoned right now, by anyone's gas. */
    private static final Set<UUID> POISONED = new HashSet<>();

    public NauseousGas(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Nauseous Gas");
    }

    @Override
    protected Activation onActivate() {
        int duration = Math.max(1, settingInt("duration-ticks"));
        int poisonTicks = Math.max(1, settingInt("effect-ticks"));
        int interval = Math.max(1, Math.min(settingInt("interval-ticks"), poisonTicks));
        double damage = setting("damage") + getDamageBonus();

        double burst = Refining.upgrades(owner).gasBurstDamage();

        BattlePlugin.getInstance().getAbilityScheduler()
            .schedule(new Cloud(duration, setting("radius"), poisonTicks, interval, damage, burst));
        Location at = owner.location();
        at.getWorld().playSound(at, Sound.ENTITY_PUFFER_FISH_BLOW_UP, SoundCategory.PLAYERS, 1.5f, 0.6f);
        return Activation.USED;
    }

    /** The gas round the caster. It is gone when they die; anyone it already poisoned stays poisoned. */
    private final class Cloud extends ScheduledAbilityTask {
        private final double radius;
        private final int poisonTicks;
        private final int interval;
        private final double damage;
        private final double burst;
        private final ParticleHandle swirl;
        private final Set<UUID> caught = new HashSet<>();

        Cloud(int duration, double radius, int poisonTicks, int interval, double damage, double burst) {
            super(duration, NauseousGas.this);
            this.radius = radius;
            this.poisonTicks = poisonTicks;
            this.interval = interval;
            this.damage = damage;
            this.burst = burst;
            this.swirl = BattlePlugin.getInstance().getParticleService()
                .follow(owner, new NauseousGasSpec(radius), owner.body(), duration);
        }

        @Override
        protected void onTick() {
            Player player = owner.getPlayer();
            if (!player.isOnline() || player.isDead() || !owner.body().isValid()) {
                cancel();
                return;
            }
            for (Entity entity : AOE.getTargets(owner, owner.location(), radius)) {
                if (entity instanceof LivingEntity victim && !caught.contains(victim.getUniqueId())
                        && !POISONED.contains(victim.getUniqueId())) {
                    poison(victim);
                }
            }
        }

        private void poison(LivingEntity victim) {
            caught.add(victim.getUniqueId());
            POISONED.add(victim.getUniqueId());
            BattlePlugin.getInstance().getAbilityScheduler().schedule(new Poison(victim, poisonTicks, interval, damage, burst));
            if (victim instanceof Player player) {
                player.sendActionBar(Component.text("You breathed in the gas: poisoned", NamedTextColor.DARK_GREEN));
            }
        }

        @Override
        protected void onFinish() {
            swirl.cancel();
        }

        @Override
        protected void onCancel() {
            swirl.cancel();
        }
    }

    /** One foe's poison, running its course. */
    private final class Poison extends ScheduledAbilityTask {
        private final LivingEntity victim;
        private final int interval;
        private final double pulse;
        private final double burst;
        private int age = 0;

        Poison(LivingEntity victim, int ticks, int interval, double damage, double burst) {
            super(ticks, NauseousGas.this);
            this.victim = victim;
            this.interval = interval;
            this.pulse = damage / (ticks / interval);
            this.burst = burst;
        }

        /** It is in the victim: the caster dying does not cure it. */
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
                hurt();
            }
        }

        private void hurt() {
            Hits.through(owner, victim, pulse);
            victim.getWorld().spawnParticle(Particle.DUST, victim.getLocation().add(0, victim.getHeight() * 0.6, 0),
                12, 0.3, 0.4, 0.3, 0, new Particle.DustOptions(Color.fromRGB(120, 175, 40), 1.2f));
        }

        @Override
        protected void onFinish() {
            POISONED.remove(victim.getUniqueId());
            if (burst > 0 && victim.isValid() && !victim.isDead()) {
                burst();
            }
        }

        /** Refined gas: the poison goes off inside them. */
        private void burst() {
            Location middle = victim.getLocation().add(0, victim.getHeight() * 0.6, 0);
            middle.getWorld().spawnParticle(Particle.EXPLOSION, middle, 1);
            middle.getWorld().spawnParticle(Particle.DUST, middle, 40, 0.5, 0.6, 0.5, 0,
                new Particle.DustOptions(Color.fromRGB(150, 210, 45), 2.0f));
            middle.getWorld().playSound(middle, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.PLAYERS, 1.0f, 1.5f);
            Hits.through(owner, victim, burst);
        }

        @Override
        protected void onCancel() {
            POISONED.remove(victim.getUniqueId());
        }
    }
}
