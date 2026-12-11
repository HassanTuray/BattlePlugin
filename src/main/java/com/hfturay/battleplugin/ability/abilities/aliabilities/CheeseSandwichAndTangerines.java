package com.hfturay.battleplugin.ability.abilities.aliabilities;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.abilityschedulerservice.ScheduledAbilityTask;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.particleservice.ParticleService;

/**
 * Cheese Sandwich and Tangerines: for duration-ticks the caster gets invisibility, regeneration, absorption and speed,
 * and, like a genjutsu, vanishes from every other player's screen. Not just the invisibility effect (which still shows
 * armour, held items and the name): the caster is hidden outright, body, armour, items and name, from everyone on the
 * server, players who join while it lasts included. Only the caster still sees themselves.
 * They come back into view when it ends, or as soon as they die or leave.
 * Every number comes from abilities.yml (CheeseSandwichAndTangerines section).
 */
@RequiresSettings({ "cooldown", "duration-ticks", "amplifier" })
public class CheeseSandwichAndTangerines extends Ability {

    public CheeseSandwichAndTangerines(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Cheese Sandwhich and Tangerines");
    }

    @Override
    protected Activation onActivate() {
        int duration = settingInt("duration-ticks");
        int amp = settingInt("amplifier");

        PotionEffect invis = new PotionEffect(PotionEffectType.INVISIBILITY, duration, amp);
        PotionEffect regen = new PotionEffect(PotionEffectType.REGENERATION, duration, amp);
        PotionEffect absorb = new PotionEffect(PotionEffectType.ABSORPTION, duration, amp);
        PotionEffect speed = new PotionEffect(PotionEffectType.SPEED, duration, amp);

        Player player = owner.getPlayer();
        player.addPotionEffects(Arrays.asList(invis, regen, absorb, speed));

        BattlePlugin.getInstance().getParticleService().follow(owner, AliParticles.SHIELD, player, ParticleService.UNTIL_DONE);
        BattlePlugin.getInstance().getAbilityScheduler().schedule(new Vanish(this, player, duration));

        return Activation.USED;
    }

    /** Keeps the caster hidden from every other player for as long as it lasts, then shows them again. */
    private static final class Vanish extends ScheduledAbilityTask {
        private final Player caster;
        private final Set<UUID> hiddenFrom = new HashSet<>();

        Vanish(Ability ability, Player caster, int duration) {
            super(duration, ability);
            this.caster = caster;
        }

        @Override
        protected void onTick() {
            if (!caster.isOnline()) {
                cancel();
                return;
            }
            // every tick, so someone who joins (or rejoins: they come back able to see) never catches a glimpse
            for (Player viewer : Bukkit.getOnlinePlayers()) {
                if (viewer.equals(caster) || !viewer.canSee(caster)) {
                    continue;
                }
                viewer.hidePlayer(BattlePlugin.getInstance(), caster);
                hiddenFrom.add(viewer.getUniqueId());
            }
        }

        @Override
        protected void onFinish() {
            reveal();
        }

        @Override
        protected void onCancel() {
            reveal();
        }

        private void reveal() {
            for (UUID id : hiddenFrom) {
                Player viewer = Bukkit.getPlayer(id);
                if (viewer != null && viewer.isOnline()) {
                    viewer.showPlayer(BattlePlugin.getInstance(), caster);
                }
            }
            hiddenFrom.clear();
        }
    }
}
