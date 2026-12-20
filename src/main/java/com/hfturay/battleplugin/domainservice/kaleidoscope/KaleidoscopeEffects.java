package com.hfturay.battleplugin.domainservice.kaleidoscope;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.abilities.marcusabilities.Hits;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.combatservice.PotionGrant;
import com.hfturay.battleplugin.domainservice.DomainService.Behavior;
import com.hfturay.battleplugin.domainservice.DomainService.BlockPattern;
import com.hfturay.battleplugin.domainservice.DomainService.Domain;
import com.hfturay.battleplugin.domainservice.DomainService.Phase;
import com.hfturay.battleplugin.stunservice.Stun;
import com.hfturay.battleplugin.targetingservice.Targets;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;

/**
 * Domain: Kaleidoscope. The dome turns through the seven colours of the rainbow, "phase-ticks" each, and every colour
 * does its own thing (see the Stage classes). The dome's blocks are repainted in the colour, and a light mist of that
 * colour drifts round everyone inside. The domain lasts "rotations" full turns.
 *
 * This class keeps the turn going and holds what every colour needs: who the enemies are, hurting, stunning and
 * silencing them, potion effects that must be taken back, and the two things that outlast their colour (meteor flames,
 * and someone a tornado threw who has not landed yet).
 *
 * One of these is made for every cast, with the numbers read from abilities.yml at that moment.
 */
public final class KaleidoscopeEffects implements Behavior {

    /** How often the mist gets more motes. */
    private static final int MIST_TICKS = 4;

    private final BattlePlayer owner;
    private final Map<String, Double> numbers;

    private Domain domain;
    private Stage stage;
    private Hue hue = Hue.RED;
    private int stageTick = 0;
    private List<LivingEntity> enemies = List.of();
    private int enemiesAge = -1;
    /** Effects taken back when the colour changes. */
    private final List<PotionGrant> grants = new ArrayList<>();
    /** Effects taken back when the domain ends. */
    private final List<PotionGrant> lasting = new ArrayList<>();
    private final List<Stun> stuns = new ArrayList<>();
    private final Flames flames = new Flames(this);
    private final Updrafts updrafts = new Updrafts(this);

    public KaleidoscopeEffects(BattlePlayer owner, Map<String, Double> numbers) {
        this.owner = owner;
        this.numbers = new HashMap<>(numbers);
    }

    /** Only some colours silence; the rest of the time those caught can fight back. */
    @Override
    public boolean silencesCaught() {
        return false;
    }

    @Override
    public void onActive(Domain d) {
        this.domain = d;
        begin(Hue.RED);
    }

    @Override
    public void onTick(Domain d) {
        if (d.phase() != Phase.ACTIVE || stage == null) {
            return;
        }
        int phaseTicks = Math.max(20, ticks("phase-ticks"));
        Hue due = Hue.values()[(d.phaseTicks() / phaseTicks) % Hue.values().length];
        if (due != hue) {
            finishStage();
            domain.repaint(pattern(due), ticks("paint-ticks"));
            begin(due);
        }
        stage.tick(stageTick++);
        flames.tick();
        updrafts.tick();
        if (d.age() % MIST_TICKS == 0) {
            mist();
        }
    }

    @Override
    public void onEnd(Domain d) {
        finishStage();
        flames.clear();
        updrafts.clear();
        for (Stun stun : stuns) {
            BattlePlugin.getInstance().getStunService().remove(stun);
        }
        stuns.clear();
        lasting.forEach(PotionGrant::take);
        lasting.clear();
    }

    private void begin(Hue next) {
        hue = next;
        stageTick = 0;
        stage = switch (next) {
            case RED -> new RedApples(this);
            case ORANGE -> new OrangeMeteors(this, flames);
            case YELLOW -> new YellowSun(this);
            case GREEN -> new GreenTornadoes(this, updrafts);
            case BLUE -> new BlueSnowstorm(this);
            case INDIGO -> new IndigoTide(this);
            case PURPLE -> new PurpleMoon(this);
        };
        for (Player player : domain.world().getPlayers()) {
            if (domain.contains(player.getLocation())) {
                player.sendActionBar(Component.text(next.title, next.text(), TextDecoration.BOLD));
                player.playSound(player.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.MASTER, 2.0f,
                    0.6f + next.ordinal() * 0.2f);
            }
        }
        stage.start();
    }

    private void finishStage() {
        if (stage != null) {
            stage.end();
            stage = null;
        }
        grants.forEach(PotionGrant::take);
        grants.clear();
    }

    /** Purple is a night sky: black above, purple round the bottom and underfoot. The rest are one colour. */
    private BlockPattern pattern(Hue colour) {
        BlockData block = colour.block.createBlockData();
        if (colour != Hue.PURPLE) {
            return (dx, dy, dz) -> block;
        }
        BlockData sky = Material.BLACK_CONCRETE.createBlockData();
        double horizon = domain.spec().radius() * 0.25;
        return (dx, dy, dz) -> dy > horizon ? sky : block;
    }

    /** Motes of the colour drifting round everyone inside, none right in their face. */
    private void mist() {
        int motes = (int) number("mist-density");
        if (motes <= 0) {
            return;
        }
        ThreadLocalRandom random = ThreadLocalRandom.current();
        Particle.DustOptions dust = new Particle.DustOptions(hue.color, 2.2f);
        for (Player player : domain.world().getPlayers()) {
            if (!domain.contains(player.getLocation())) {
                continue;
            }
            int count = player.getUniqueId().equals(domain.caster().getUniqueId()) ? motes / 2 : motes;
            Location eyes = player.getEyeLocation();
            for (int i = 0; i < count; i++) {
                Location at = eyes.clone().add(random.nextDouble(-12, 12), random.nextDouble(-2, 6), random.nextDouble(-12, 12));
                if (at.distanceSquared(eyes) > 16 && domain.contains(at)) {
                    player.spawnParticle(Particle.DUST, at, 1, 0, 0, 0, 0, dust);
                }
            }
        }
    }

    // ---- what the stages ask for ----

    Domain domain() {
        return domain;
    }

    World world() {
        return domain.world();
    }

    Player caster() {
        return domain.caster();
    }

    double number(String name) {
        Double value = numbers.get(name);
        return value == null ? 0 : value;
    }

    int ticks(String name) {
        return (int) Math.round(number(name));
    }

    /** Ticks left of the colour that is up. */
    int ticksLeft() {
        return Math.max(1, ticks("phase-ticks") - stageTick);
    }

    /** The top of the floor: the height people stand at. */
    double floorY() {
        return domain.center().getY();
    }

    /** The middle of the dome, at floor height. */
    Location middle() {
        return domain.center().add(0.5, 0, 0.5);
    }

    double insideRadius() {
        return domain.spec().radius() - domain.spec().thickness();
    }

    /** How far above the floor the roof is at this spot. */
    double roof(double x, double z) {
        Location middle = middle();
        double flat = (x - middle.getX()) * (x - middle.getX()) + (z - middle.getZ()) * (z - middle.getZ());
        double radius = insideRadius();
        return Math.sqrt(Math.max(0, radius * radius - flat));
    }

    /** A random spot on the floor, at least `margin` blocks inside the wall. */
    Location floorSpot(double margin) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        double radius = Math.max(1, insideRadius() - margin) * Math.sqrt(random.nextDouble());
        double angle = random.nextDouble(Math.PI * 2);
        return middle().add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
    }

    /** Every player and mob in the dome the caster may attack. Worked out once a tick. */
    List<LivingEntity> enemies() {
        if (enemiesAge != domain.age()) {
            enemiesAge = domain.age();
            enemies = new ArrayList<>();
            for (LivingEntity living : world().getNearbyLivingEntities(middle(), domain.spec().radius())) {
                if (!living.isDead() && domain.contains(living.getLocation())
                    && Targets.isTargetable(caster().getUniqueId(), living)) {
                    enemies.add(living);
                }
            }
        }
        return enemies;
    }

    /** Hurts them, not held back by (or holding back) the pause after another hit. False if they took nothing. */
    boolean hurt(LivingEntity victim, double amount) {
        return victim.isValid() && !victim.isDead() && Hits.through(owner, victim, amount);
    }

    /** Holds them where they are; taken off again if the domain ends first. */
    void stun(LivingEntity victim, int ticks) {
        Stun stun = new Stun(victim, ticks);
        stun.lockX = true;
        stun.lockY = true;
        stun.lockZ = true;
        BattlePlugin.getInstance().getStunService().add(victim, stun);
        stuns.removeIf(old -> !old.isActive());
        stuns.add(stun);
    }

    /** No abilities for this long (players only). The domain lets go of it if it ends first. */
    void silence(LivingEntity victim, int ticks) {
        if (victim instanceof Player player) {
            BattlePlugin.getInstance().getSilenceService().silence(player.getUniqueId(), ticks, domain);
        }
    }

    /** A potion effect that lasts no longer than the colour: taken back when it changes. */
    void during(LivingEntity target, PotionEffectType type, int ticks, int amplifier) {
        grants.add(PotionGrant.give(target, new PotionEffect(type, ticks, amplifier, false, false, true)));
    }

    /** A potion effect that may outlast its colour, taken back only if the domain ends. */
    void untilDomainEnds(LivingEntity target, PotionEffectType type, int ticks, int amplifier) {
        lasting.add(PotionGrant.give(target, new PotionEffect(type, ticks, amplifier, false, false, true)));
    }

    /** A potion effect that runs its own course, whatever happens to the domain. */
    static void afflict(LivingEntity target, PotionEffectType type, int ticks, int amplifier) {
        target.addPotionEffect(new PotionEffect(type, ticks, amplifier, false, false, true));
    }

    void sound(Location at, Sound sound, float volume, float pitch) {
        world().playSound(at, sound, SoundCategory.MASTER, volume, pitch);
    }

    /** The point at someone's middle. */
    static Vector middleOf(LivingEntity living) {
        return living.getLocation().toVector().add(new Vector(0, living.getHeight() / 2, 0));
    }
}
