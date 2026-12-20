package com.hfturay.battleplugin.ability.abilities.marcusabilities;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.abilityschedulerservice.ScheduledAbilityTask;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

/**
 * Resistance for a few seconds, and for duration-ticks Marcus's other moves are upgraded: Sticky Bomb explodes several
 * times over, whoever Nauseous Gas poisons bursts when the poison ends, and Touch a Shadow keeps hurting and blinds for
 * longer. A move is upgraded if it is used while Refining lasts, however late it lands. Dying ends it. Every number,
 * the upgrades' too, comes from abilities.yml (Refining section), read when Refining is used.
 */
@RequiresSettings({ "cooldown", "duration-ticks", "effect-ticks", "resistance-amplifier", "sticky-blasts",
    "sticky-gap-ticks", "gas-burst-damage", "shadow-damage", "shadow-damage-ticks", "shadow-interval-ticks",
    "shadow-blindness-ticks" })
public class Refining extends Ability {

    /** What the other moves get on top. */
    record Upgrades(int stickyBlasts, int stickyGapTicks, double gasBurstDamage, double shadowDamage,
                    int shadowDamageTicks, int shadowIntervalTicks, int shadowBlindnessTicks) {
        /** Not refined: one blast, and nothing extra. */
        static final Upgrades NONE = new Upgrades(1, 1, 0, 0, 1, 1, 0);
    }

    /** Who is refined right now. */
    private static final Map<UUID, Window> ACTIVE = new HashMap<>();

    public Refining(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Refining");
    }

    /** What this player's moves get right now. */
    static Upgrades upgrades(BattlePlayer owner) {
        Window window = ACTIVE.get(owner.getPlayer().getUniqueId());
        return window == null ? Upgrades.NONE : window.upgrades;
    }

    @Override
    protected Activation onActivate() {
        UUID id = owner.getPlayer().getUniqueId();
        int shadowTicks = Math.max(1, settingInt("shadow-damage-ticks"));
        Upgrades upgrades = new Upgrades(
            Math.max(1, settingInt("sticky-blasts")),
            Math.max(1, settingInt("sticky-gap-ticks")),
            setting("gas-burst-damage"),
            setting("shadow-damage"),
            shadowTicks,
            Math.max(1, Math.min(settingInt("shadow-interval-ticks"), shadowTicks)),
            Math.max(0, settingInt("shadow-blindness-ticks")));

        Window window = new Window(Math.max(1, settingInt("duration-ticks")), id, upgrades);
        Window old = ACTIVE.put(id, window);
        if (old != null) {
            old.cancel();
        }
        BattlePlugin.getInstance().getAbilityScheduler().schedule(window);

        owner.getPlayer().addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE,
            Math.max(1, settingInt("effect-ticks")), settingInt("resistance-amplifier"), false, true, true));
        Location at = owner.location();
        at.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, at.clone().add(0, 1, 0), 30, 0.5, 0.8, 0.5, 0);
        at.getWorld().playSound(at, Sound.BLOCK_BREWING_STAND_BREW, SoundCategory.PLAYERS, 1.5f, 1.2f);
        tell("Refining: your moves are upgraded");
        return Activation.USED;
    }

    private void tell(String message) {
        owner.getPlayer().sendActionBar(Component.text(message, NamedTextColor.GREEN).decorate(TextDecoration.BOLD));
    }

    /** The time the upgrades last. */
    private final class Window extends ScheduledAbilityTask {
        private final UUID id;
        private final Upgrades upgrades;

        Window(int ticks, UUID id, Upgrades upgrades) {
            super(ticks, Refining.this);
            this.id = id;
            this.upgrades = upgrades;
        }

        @Override
        protected void onFinish() {
            if (ACTIVE.remove(id, this)) {
                tell("Refining has worn off");
            }
        }

        @Override
        protected void onCancel() {
            ACTIVE.remove(id, this);
        }
    }
}
