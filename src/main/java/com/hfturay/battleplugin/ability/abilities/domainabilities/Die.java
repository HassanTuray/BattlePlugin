package com.hfturay.battleplugin.ability.abilities.domainabilities;

import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.ability.abilities.marcusabilities.Hits;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.domainservice.DomainService;
import com.hfturay.battleplugin.dummyservice.DummyService;
import com.hfturay.battleplugin.targetingservice.Targets;

/**
 * Domain: Die (on the amethyst shard). The plain dome closes, and the moment it has, every player inside it but the
 * caster (and every training dummy) takes "damage". Nothing else happens; the dome stands for "duration-ticks". Like
 * most domains it silences those caught and gives everyone inside night vision. Numbers are in abilities.yml.
 */
@RequiresSettings({ "cooldown", "chaos-cost", "radius", "thickness", "form-ticks", "duration-ticks", "damage" })
public class Die extends DomainAbility {

    public Die(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Domain: Die");
    }

    @Override
    protected DomainService.Spec buildSpec() {
        double damage = setting("damage");
        DomainService.Behavior strike = new DomainService.Behavior() {
            @Override
            public void onClosed(DomainService.Domain domain) {
                strike(domain, damage);
            }
        };
        return new DomainService.Spec("Die", setting("radius"), setting("thickness"), settingInt("form-ticks"),
            settingInt("duration-ticks"), Material.COAL_BLOCK,
            (int) tuning().number(getId(), "night-vision-amplifier", 0), null, strike);
    }

    /** Hurts everyone in the dome who counts: whoever is inside as it closes, whether or not they were when it was cast. */
    private void strike(DomainService.Domain domain, double damage) {
        for (LivingEntity living : domain.world().getNearbyLivingEntities(domain.anchor(), domain.spec().radius())) {
            boolean counts = living instanceof Player player && player.getGameMode() != GameMode.SPECTATOR
                || DummyService.isDummy(living);
            if (counts && !living.isDead() && domain.contains(living.getLocation()) && Targets.isTargetable(owner, living)) {
                Hits.through(owner, living, damage);
            }
        }
        domain.world().playSound(domain.anchor(), Sound.ENTITY_WITHER_DEATH, SoundCategory.MASTER, 3.0f, 0.6f);
    }
}
