package com.hfturay.battleplugin.ability.abilities.hassanabilities;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.abilityschedulerservice.ScheduledAbilityTask;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;

/**
 * Hysteria's mist: a black haze over the ground that spreads out to its full radius, then hangs there. Each player who
 * is in it (once each) gets the Homebrew effects and starts hallucinating (HysteriaIllusionTask).
 */
final class HysteriaMistTask extends ScheduledAbilityTask {

    record Settings(double radius, int spreadTicks, int mistTicks, int homebrewTicks, int homebrewAmplifier,
                    int blindnessTicks, int confusionTicks, int minGapTicks, int maxGapTicks) { }

    private static final PotionEffectType[] HOMEBREW = {
        PotionEffectType.POISON, PotionEffectType.WITHER, PotionEffectType.WEAKNESS, PotionEffectType.SLOWNESS,
        PotionEffectType.NAUSEA, PotionEffectType.LEVITATION, PotionEffectType.BLINDNESS };
    private static final Particle.DustOptions BLACK = new Particle.DustOptions(Color.fromRGB(10, 6, 14), 4.0f);
    private static final Particle.DustOptions GREY = new Particle.DustOptions(Color.fromRGB(40, 36, 48), 3.0f);
    /** How high above the ground the mist reaches, and how far above or below it a player still counts as in it. */
    private static final double MIST_HEIGHT = 1.6;
    private static final double CATCH_HEIGHT = 4.0;

    private final BattlePlayer owner;
    private final Location center;
    private final Settings settings;
    private final Set<UUID> caught = new HashSet<>();
    private int age = 0;

    HysteriaMistTask(Ability ability, BattlePlayer owner, Location center, Settings settings) {
        super(settings.mistTicks(), ability);
        this.owner = owner;
        this.center = center;
        this.settings = settings;
    }

    /** The mist stays after its caster dies. */
    @Override
    public boolean cancelOnOwnerDeath() {
        return false;
    }

    @Override
    protected void onTick() {
        age++;
        double radius = settings.radius() * Math.min(1.0, age / (double) Math.max(1, settings.spreadTicks()));
        draw(radius);
        if (age % 40 == 1) {
            center.getWorld().playSound(center, Sound.AMBIENT_BASALT_DELTAS_MOOD, SoundCategory.MASTER, 2.5f, 0.6f);
        }
        if (age % 5 == 0) {
            catchPlayers(radius);
        }
    }

    /** Black dust and smoke over the ground, thicker towards the middle. */
    private void draw(double radius) {
        World world = center.getWorld();
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int count = (int) Math.min(140, 12 + radius * radius * 0.25);
        for (int i = 0; i < count; i++) {
            double distance = radius * Math.sqrt(random.nextDouble());
            double angle = random.nextDouble(Math.PI * 2);
            double x = center.getX() + Math.cos(angle) * distance;
            double z = center.getZ() + Math.sin(angle) * distance;
            double y = center.getY() + random.nextDouble(0.1, MIST_HEIGHT);
            world.spawnParticle(Particle.DUST, x, y, z, 1, 0.2, 0.1, 0.2, 0, i % 3 == 0 ? GREY : BLACK);
            if (i % 6 == 0) {
                world.spawnParticle(Particle.LARGE_SMOKE, x, y, z, 1, 0.3, 0.05, 0.3, 0.005);
            }
        }
        // the leading edge while it spreads
        if (radius < settings.radius()) {
            for (int i = 0; i < 48; i++) {
                double angle = Math.PI * 2 * i / 48;
                world.spawnParticle(Particle.SQUID_INK, center.getX() + Math.cos(angle) * radius, center.getY() + 0.3,
                    center.getZ() + Math.sin(angle) * radius, 1, 0.1, 0.1, 0.1, 0.01);
            }
        }
    }

    private void catchPlayers(double radius) {
        UUID ownerId = owner.getPlayer().getUniqueId();
        for (Player player : center.getWorld().getPlayers()) {
            if (caught.contains(player.getUniqueId()) || player.isDead()) {
                continue;
            }
            if (player.getUniqueId().equals(ownerId)) {
                continue;
            }
            Location at = player.getLocation();
            double dx = at.getX() - center.getX();
            double dz = at.getZ() - center.getZ();
            if (dx * dx + dz * dz > radius * radius || Math.abs(at.getY() - center.getY()) > CATCH_HEIGHT) {
                continue;
            }
            caught.add(player.getUniqueId());
            for (PotionEffectType type : HOMEBREW) {
                // blindness (the black and white, inverted look) lasts as long as the hallucinations
                int ticks = type == PotionEffectType.BLINDNESS ? settings.blindnessTicks() : settings.homebrewTicks();
                player.addPotionEffect(new PotionEffect(type, ticks, settings.homebrewAmplifier()));
            }
            player.playSound(player.getLocation(), Sound.ENTITY_ELDER_GUARDIAN_CURSE, SoundCategory.MASTER, 1.0f, 0.6f);
            BattlePlugin.getInstance().getAbilityScheduler().schedule(new HysteriaIllusionTask(ability, player,
                settings.confusionTicks(), settings.minGapTicks(), settings.maxGapTicks()));
        }
    }
}
