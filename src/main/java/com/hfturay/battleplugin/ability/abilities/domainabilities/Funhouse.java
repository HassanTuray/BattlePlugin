package com.hfturay.battleplugin.ability.abilities.domainabilities;

import org.bukkit.Material;

import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.domainservice.DomainService;
import com.hfturay.battleplugin.domainservice.funhouse.FunhouseEffects;

/**
 * Domain: Funhouse. A circus big top (red and white striped canvas over a wooden wall) whose
 * floor is a roulette wheel of red and black wedges, with a platform rising in the middle for the caster to stand on. From there the caster plays a dice game with everyone caught (FunhouseGame), rolling with Let it roll. No cutscene yet. Numbers are in abilities.yml (Funhouse).
 */
@RequiresSettings({ "cooldown", "radius", "thickness", "form-ticks", "duration-ticks", "chaos-cost",
    "wedges", "rim-width", "platform-height", "platform-radius", "tent-stripes", "wall-height",
    "roll-timeout-ticks", "roll-spin-ticks", "reveal-ticks", "dice-height", "tnt-count",
    "tnt-rain-ticks", "tnt-speed", "tnt-fuse-ticks", "tnt-power", "four-kind-ticks",
    "clone-count", "clone-health-multiplier", "clone-speed-multiplier", "clone-damage-multiplier", "full-house-ticks",
    "homebrew-amplifier", "mine-count", "mine-radius", "mine-damage", "mine-knockback",
    "small-straight-ticks", "rocket-speed", "rocket-max-ticks", "rocket-hitbox", "rocket-radius",
    "rocket-damage", "rocket-horizontal-force", "rocket-lift", "large-straight-ticks", "yahtzee-float-ticks",
    "low-round-ticks", "low-tnt-count", "low-blind-ticks", "high-round-ticks", "mobs-per-player" })
public class Funhouse extends DomainAbility {

    public Funhouse(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Domain: Funhouse");
    }

    @Override
    protected DomainService.Spec buildSpec() {
        FunhouseEffects effects = new FunhouseEffects(new FunhouseEffects.Settings(
            setting("radius"), settingInt("wedges"), settingInt("rim-width"), settingInt("platform-height"),
            setting("platform-radius"), settingInt("tent-stripes"), settingInt("wall-height")), this::setting);

        return new DomainService.Spec("Funhouse", setting("radius"), setting("thickness"),
            settingInt("form-ticks"), settingInt("duration-ticks"), Material.BLACK_CONCRETE,
            (int) tuning().number(getId(), "night-vision-amplifier", 0), null, effects, effects::block);
    }
}
