package com.hfturay.battleplugin.domainservice.funhouse;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.ToDoubleFunction;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Zombie;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.AbilitySlot;
import com.hfturay.battleplugin.ability.abilities.aliabilities.PharahRocket;
import com.hfturay.battleplugin.ability.abilities.damonabilities.LandMineRepeater;
import com.hfturay.battleplugin.ability.abilities.domainabilities.LetItRoll;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.domainservice.DomainService;
import com.hfturay.battleplugin.domainservice.DomainService.Domain;
import com.hfturay.battleplugin.loggerservice.PlayerLogger;
import com.hfturay.battleplugin.projectileservice.VirtualProjectile;
import com.hfturay.battleplugin.shikigamiservice.BrainShikigami;
import com.hfturay.battleplugin.shikigamiservice.DespawnRules;
import com.hfturay.battleplugin.shikigamiservice.FollowAndChase;
import com.hfturay.battleplugin.shikigamiservice.ShikigamiSpec;
import com.hfturay.battleplugin.stunservice.Stun;

import io.papermc.paper.entity.LookAnchor;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;

/**
 * The Funhouse dice game, played in rounds once the caster's platform is up.
 *
 * A round: everyone else is frozen, silenced and made to stare at five dice floating over the platform while the
 * caster (who cannot cast anything else either) uses Let it roll. The dice spin, the result goes up on everyone's
 * screen in clown colours, then the outcome plays out. When it is over the caster is put back on the platform and the
 * next round begins. If the caster does not roll within roll-timeout-ticks, the domain ends.
 *
 * Which outcome a roll gives: the best result wins, in this order: Yahtzee, large straight, small straight, full house,
 * four of a kind, three of a kind. Only a roll with none of those goes by its total (under 8, 8 to 15, over 15).
 */
public final class FunhouseGame {

    /** What a roll can turn out to be, with the name shown on screen. */
    public enum Outcome {
        YAHTZEE("YAHTZEE!"),
        LARGE_STRAIGHT("Large Straight!"),
        SMALL_STRAIGHT("Small Straight!"),
        FULL_HOUSE("Full House!"),
        FOUR_OF_A_KIND("4 of a Kind!"),
        THREE_OF_A_KIND("3 of a Kind!"),
        LOW_TOTAL("Snake Eyes... The Show's Over!"),
        MIDDLE_TOTAL("Boom Boom Bonanza!"),
        HIGH_TOTAL("Monster Mash!");

        public final String title;

        Outcome(String title) {
            this.title = title;
        }
    }

    private enum State { WAITING, ROLLING, REVEAL, OUTCOME, DONE }

    /** Whose game is running, by caster, so Let it roll can find it. */
    private static final Map<UUID, FunhouseGame> GAMES = new ConcurrentHashMap<>();

    private static final String[] FACES = { "⚀", "⚁", "⚂", "⚃", "⚄", "⚅" };
    private static final TextColor[] CLOWN = {
        TextColor.color(0xFF3B3B), TextColor.color(0xFFB800), TextColor.color(0xFFF23B), TextColor.color(0x3BFF5C),
        TextColor.color(0x3BD5FF), TextColor.color(0xC33BFF), TextColor.color(0xFF5CC8) };
    private static final EntityType[] MONSTERS = {
        EntityType.ZOMBIE, EntityType.SKELETON, EntityType.SPIDER, EntityType.CREEPER, EntityType.HUSK,
        EntityType.STRAY, EntityType.WITCH, EntityType.VINDICATOR, EntityType.PILLAGER, EntityType.CAVE_SPIDER };
    private static final PotionEffectType[] HOMEBREW = {
        PotionEffectType.POISON, PotionEffectType.WITHER, PotionEffectType.WEAKNESS, PotionEffectType.SLOWNESS,
        PotionEffectType.NAUSEA, PotionEffectType.LEVITATION, PotionEffectType.BLINDNESS };
    private static final String KICK_REASON =
        "The clown rolled a Yahtzee and you were the punchline. Fun's over! Thanks for visiting the Funhouse, come back never.";
    private static final double DICE_RING = 1.8;
    private static final float DIE_SIZE = 0.8f;

    private final ToDoubleFunction<String> cfg;
    private final FunhouseEffects.Settings look;
    private final UUID casterId;
    private final BattlePlayer owner;
    private final LetItRoll letItRoll;

    private Domain domain;
    private State state = State.WAITING;
    private int stateTicks = 0;
    private int outcomeTicks = 0;
    private Outcome outcome;
    private final int[] dice = { 1, 1, 1, 1, 1 };

    private final List<BlockDisplay> cubes = new ArrayList<>();
    private final List<TextDisplay> labels = new ArrayList<>();
    private final float[][] spin = new float[5][3];

    private final Map<UUID, Stun> stunned = new HashMap<>();
    /** Effects the outcomes gave, taken back (only these) when the round ends. */
    private final List<com.hfturay.battleplugin.combatservice.PotionGrant> given = new ArrayList<>();
    private final List<UUID> spawned = new ArrayList<>();          // TNT and monsters of this round
    private final List<BrainShikigami> clones = new ArrayList<>();
    private final Map<UUID, VirtualProjectile> rockets = new HashMap<>();
    private final Map<UUID, Location> fakeCeilings = new HashMap<>();
    private final Set<UUID> crawlers = new HashSet<>();
    private int tntLeft = 0;

    private FunhouseGame(ToDoubleFunction<String> cfg, FunhouseEffects.Settings look, BattlePlayer owner) {
        this.cfg = cfg;
        this.look = look;
        this.owner = owner;
        this.casterId = owner.getPlayer().getUniqueId();
        this.letItRoll = new LetItRoll(owner);
    }

    /** The game the caster is running, or null. */
    public static FunhouseGame of(UUID caster) {
        return GAMES.get(caster);
    }

    /**
     * True while this player is in a Funhouse whose dice are rolling (spinning, or showing the result): nobody there,
     * the caster included, can be hurt then. Damage is only possible while waiting to roll and while a round plays out.
     */
    public static boolean noDamage(Player player) {
        for (FunhouseGame game : GAMES.values()) {
            if ((game.state == State.ROLLING || game.state == State.REVEAL)
                && (player.getUniqueId().equals(game.casterId)
                    || (game.domain != null && game.domain.caughtPlayers().contains(player)))) {
                return true;
            }
        }
        return false;
    }

    /** Starts the game in this domain. Null if the caster is not a battle player. */
    static FunhouseGame start(Domain d, ToDoubleFunction<String> cfg, FunhouseEffects.Settings look) {
        BattlePlayer owner = PlayerLogger.getBattlePlayer(d.caster().getUniqueId());
        if (owner == null) {
            return null;
        }
        FunhouseGame game = new FunhouseGame(cfg, look, owner);
        GAMES.put(game.casterId, game);
        game.begin(d);
        return game;
    }

    private double num(String key) {
        return cfg.applyAsDouble(key);
    }

    private int ticks(String key) {
        return (int) Math.round(cfg.applyAsDouble(key));
    }

    // ------------------------------------------------------------------------------------------------ the round loop

    private void begin(Domain d) {
        this.domain = d;
        // The domain silenced everyone for its whole length. The game handles silence itself from here on: only while
        // waiting and rolling (and in a large straight), so the victims can fight back during the outcomes.
        for (Player enemy : d.enemies()) {
            BattlePlugin.getInstance().getSilenceService().release(enemy.getUniqueId(), d);   // only the domain's own
        }
        spawnDice(d);
        lendLetItRoll();
        enterWaiting(d);
    }

    void tick(Domain d) {
        if (state == State.DONE) {
            return;
        }
        stateTicks++;
        switch (state) {
            case WAITING -> {
                lockdown(d);
                idleDice(d);
                int left = ticks("roll-timeout-ticks") - stateTicks;
                Player caster = d.caster();
                if (stateTicks % 10 == 0) {
                    caster.sendActionBar(rainbow("Let it roll! " + Math.max(0, (left + 19) / 20) + "s", stateTicks / 10));
                }
                if (left <= 0) {
                    broadcast(d, rainbow("The clown got bored. Show's over!", 0), Component.empty(), 60);
                    state = State.DONE;
                    BattlePlugin.getInstance().getDomainService().end(casterId);
                }
            }
            case ROLLING -> {
                lockdown(d);
                spinDice(d);
                if (stateTicks >= ticks("roll-spin-ticks")) {
                    reveal(d);
                }
            }
            case REVEAL -> {
                lockdown(d);
                if (stateTicks >= ticks("reveal-ticks")) {
                    startOutcome(d);
                }
            }
            case OUTCOME -> {
                tickOutcome(d);
                if (state == State.OUTCOME && stateTicks >= outcomeTicks) {
                    endOutcome(d);
                    if (outcome == Outcome.LOW_TOTAL) {
                        return;
                    }
                    returnCaster(d);
                    enterWaiting(d);
                }
            }
            default -> { }
        }
    }

    /** Why Let it roll cannot be used right now, or null. */
    public String rollBlockedReason() {
        return switch (state) {
            case WAITING -> null;
            case ROLLING, REVEAL -> "The dice are already rolling!";
            case OUTCOME -> "Wait for this round to play out";
            default -> "The show is over";
        };
    }

    /** Let it roll: throws the dice. */
    public boolean roll() {
        if (state != State.WAITING) {
            return false;
        }
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < dice.length; i++) {
            dice[i] = random.nextInt(1, 7);
            for (int a = 0; a < 3; a++) {
                spin[i][a] = (float) random.nextDouble(0.25, 0.6) * (random.nextBoolean() ? 1 : -1);
            }
        }
        setState(State.ROLLING);
        Player caster = owner.getPlayer();
        caster.getWorld().playSound(caster.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, SoundCategory.MASTER, 3.0f, 1.4f);
        caster.getWorld().playSound(caster.getLocation(), Sound.ENTITY_EVOKER_PREPARE_WOLOLO, SoundCategory.MASTER, 3.0f, 1.6f);
        return true;
    }

    private void setState(State next) {
        state = next;
        stateTicks = 0;
    }

    private void enterWaiting(Domain d) {
        setState(State.WAITING);
        outcome = null;
        for (TextDisplay label : labels) {
            label.text(rainbow("?", labels.indexOf(label)));
        }
        selectLetItRoll();
    }

    /** The dice stop: shows the result to everyone and picks the outcome. */
    private void reveal(Domain d) {
        setState(State.REVEAL);
        outcome = classify(dice);
        for (int i = 0; i < dice.length; i++) {
            labels.get(i).text(Component.text(FACES[dice[i] - 1] + " " + dice[i], CLOWN[i % CLOWN.length], TextDecoration.BOLD));
            setDieRotation(i, new Quaternionf(), 4);
        }
        Component faces = Component.empty();
        int total = 0;
        for (int i = 0; i < dice.length; i++) {
            total += dice[i];
            faces = faces.append(Component.text(FACES[dice[i] - 1] + " ", CLOWN[(i * 2) % CLOWN.length], TextDecoration.BOLD));
        }
        faces = faces.append(Component.text("= " + total, NamedTextColor.WHITE, TextDecoration.BOLD));
        broadcast(d, faces, rainbow(outcome.title, total), ticks("reveal-ticks") + 20);

        World world = d.world();
        Location at = diceCenter(d);
        world.playSound(at, Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, SoundCategory.MASTER, 4.0f, 1.0f);
        world.playSound(at, Sound.ENTITY_PLAYER_LEVELUP, SoundCategory.MASTER, 4.0f, 0.8f);
        world.spawnParticle(Particle.FIREWORK, at, 80, 1.5, 0.8, 1.5, 0.15);
    }

    // ------------------------------------------------------------------------------------------------ waiting and rolling

    /** Everyone but the caster: frozen, silenced, staring at the dice. The caster cannot cast either (Let it roll can). */
    private void lockdown(Domain d) {
        Location dice = diceCenter(d);
        for (Player enemy : d.enemies()) {
            UUID id = enemy.getUniqueId();
            if (!stunned.containsKey(id)) {
                Stun stun = new Stun(enemy, 20 * 60 * 10);
                stun.lockX = true;
                stun.lockY = true;
                stun.lockZ = true;
                stun.showSparks = false;
                BattlePlugin.getInstance().getStunService().add(enemy, stun);
                stunned.put(id, stun);
            }
            BattlePlugin.getInstance().getSilenceService().silence(id, 3, d);
            enemy.lookAt(dice.getX(), dice.getY(), dice.getZ(), LookAnchor.EYES);
        }
        BattlePlugin.getInstance().getSilenceService().silence(casterId, 3, d);
    }

    private void releaseLockdown() {
        for (Stun stun : stunned.values()) {
            BattlePlugin.getInstance().getStunService().remove(stun);      // only the lockdown's own stuns
        }
        stunned.clear();
    }

    private Location diceCenter(Domain d) {
        return d.anchor().add(0, look.platformHeight() + num("dice-height"), 0);
    }

    private void spawnDice(Domain d) {
        World world = d.world();
        Location center = diceCenter(d);
        BlockData white = Material.WHITE_CONCRETE.createBlockData();
        for (int i = 0; i < dice.length; i++) {
            double angle = Math.PI * 2 * i / dice.length;
            Location at = center.clone().add(Math.cos(angle) * DICE_RING, 0, Math.sin(angle) * DICE_RING);
            at.setYaw(0);
            at.setPitch(0);
            BlockDisplay cube = world.spawn(at, BlockDisplay.class, display -> {
                display.setBlock(white);
                display.setPersistent(false);
                display.setGlowing(true);
                display.setGlowColorOverride(Color.fromRGB(0xFF3B3B));
                display.setBrightness(new Display.Brightness(15, 15));
            });
            cubes.add(cube);
            TextDisplay label = world.spawn(at.clone().add(0, 0.8, 0), TextDisplay.class, display -> {
                display.setPersistent(false);
                display.setBillboard(Display.Billboard.CENTER);
                display.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
                display.setShadowed(true);
                display.setSeeThrough(true);
                display.setTransformation(new Transformation(new Vector3f(), new Quaternionf(),
                    new Vector3f(2.5f, 2.5f, 2.5f), new Quaternionf()));
                display.text(rainbow("?", 0));
            });
            labels.add(label);
            setDieRotation(i, new Quaternionf(), 0);
        }
        world.playSound(center, Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, SoundCategory.MASTER, 3.0f, 1.2f);
    }

    /** Turns die i about its own centre. */
    private void setDieRotation(int i, Quaternionf rotation, int interpolation) {
        BlockDisplay cube = cubes.get(i);
        if (!cube.isValid()) {
            return;
        }
        Vector3f offset = rotation.transform(new Vector3f(-DIE_SIZE / 2, -DIE_SIZE / 2, -DIE_SIZE / 2));
        cube.setInterpolationDelay(0);
        cube.setInterpolationDuration(interpolation);
        cube.setTransformation(new Transformation(offset, new Quaternionf(rotation),
            new Vector3f(DIE_SIZE, DIE_SIZE, DIE_SIZE), new Quaternionf()));
    }

    /** While waiting the dice bob gently. */
    private void idleDice(Domain d) {
        if (stateTicks % 10 != 0) {
            return;
        }
        for (int i = 0; i < cubes.size(); i++) {
            float wobble = (float) Math.sin((stateTicks / 10.0) + i) * 0.4f;
            setDieRotation(i, new Quaternionf().rotateY(wobble).rotateX(wobble / 2), 10);
        }
    }

    /** While rolling the dice tumble and their numbers flicker, slowing down near the end. */
    private void spinDice(Domain d) {
        int total = Math.max(1, ticks("roll-spin-ticks"));
        double slow = 1.0 - (double) stateTicks / total;
        if (stateTicks % 2 == 0) {
            for (int i = 0; i < cubes.size(); i++) {
                float t = stateTicks * (float) (0.3 + slow);
                setDieRotation(i, new Quaternionf().rotateXYZ(spin[i][0] * t * 4, spin[i][1] * t * 4, spin[i][2] * t * 4), 2);
            }
        }
        int flicker = slow > 0.4 ? 2 : (slow > 0.15 ? 4 : 7);
        if (stateTicks % flicker == 0) {
            ThreadLocalRandom random = ThreadLocalRandom.current();
            for (int i = 0; i < labels.size(); i++) {
                int face = random.nextInt(6);
                labels.get(i).text(Component.text(FACES[face], CLOWN[random.nextInt(CLOWN.length)], TextDecoration.BOLD));
            }
            d.world().playSound(diceCenter(d), Sound.BLOCK_NOTE_BLOCK_HAT, SoundCategory.MASTER, 2.0f,
                (float) (0.8 + random.nextDouble() * 0.8));
        }
    }

    // ------------------------------------------------------------------------------------------------ classifying

    /**
     * Which outcome these five dice give. The best result wins: Yahtzee, large straight, small straight, full house,
     * 4 of a kind, 3 of a kind. Totals only count when the roll is none of those.
     */
    public static Outcome classify(int[] dice) {
        int[] counts = new int[7];
        int total = 0;
        for (int die : dice) {
            counts[die]++;
            total += die;
        }
        int most = 0;
        boolean pair = false;
        for (int face = 1; face <= 6; face++) {
            most = Math.max(most, counts[face]);
            if (counts[face] == 2) {
                pair = true;
            }
        }
        if (most == 5) {
            return Outcome.YAHTZEE;
        }
        if (run(counts) >= 5) {
            return Outcome.LARGE_STRAIGHT;
        }
        if (run(counts) >= 4) {
            return Outcome.SMALL_STRAIGHT;
        }
        if (most == 3 && pair) {
            return Outcome.FULL_HOUSE;
        }
        if (most == 4) {
            return Outcome.FOUR_OF_A_KIND;
        }
        if (most >= 3) {
            return Outcome.THREE_OF_A_KIND;
        }
        if (total < 8) {
            return Outcome.LOW_TOTAL;
        }
        return total <= 15 ? Outcome.MIDDLE_TOTAL : Outcome.HIGH_TOTAL;
    }

    /** The longest run of consecutive faces present. */
    private static int run(int[] counts) {
        int best = 0;
        int current = 0;
        for (int face = 1; face <= 6; face++) {
            current = counts[face] > 0 ? current + 1 : 0;
            best = Math.max(best, current);
        }
        return best;
    }

    // ------------------------------------------------------------------------------------------------ outcomes

    private void startOutcome(Domain d) {
        setState(State.OUTCOME);
        releaseLockdown();
        World world = d.world();
        switch (outcome) {
            case THREE_OF_A_KIND -> {
                outcomeTicks = ticks("tnt-rain-ticks");
                tntLeft = ticks("tnt-count");
            }
            case FOUR_OF_A_KIND -> {
                outcomeTicks = ticks("four-kind-ticks");
                for (Player enemy : d.enemies()) {
                    given.add(com.hfturay.battleplugin.combatservice.PotionGrant.give(enemy,
                        new PotionEffect(PotionEffectType.BLINDNESS, outcomeTicks, 255, false, false, true)));
                }
                spawnClones(d);
            }
            case FULL_HOUSE -> {
                outcomeTicks = ticks("full-house-ticks");
                int amplifier = ticks("homebrew-amplifier");
                for (Player enemy : d.enemies()) {
                    for (PotionEffectType type : HOMEBREW) {
                        enemy.addPotionEffect(new PotionEffect(type, outcomeTicks, amplifier));
                    }
                }
                plantMines(d);
            }
            case SMALL_STRAIGHT -> outcomeTicks = ticks("small-straight-ticks");
            case LARGE_STRAIGHT -> {
                outcomeTicks = ticks("large-straight-ticks");
                for (Player enemy : d.enemies()) {
                    enemy.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, outcomeTicks + 40, 0, false, false, true));
                    BattlePlugin.getInstance().getSilenceService().silence(enemy.getUniqueId(), outcomeTicks, d);
                    enemy.setPose(Pose.SWIMMING, true);
                    crawlers.add(enemy.getUniqueId());
                }
                world.playSound(d.center(), Sound.ENTITY_WARDEN_EMERGE, SoundCategory.MASTER, 4.0f, 1.0f);
            }
            case YAHTZEE -> {
                outcomeTicks = ticks("yahtzee-float-ticks") + 10;
                for (Player enemy : d.enemies()) {
                    enemy.showTitle(Title.title(rainbow("FUN'S OVER", 3), Component.empty(),
                        Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(30), Duration.ofMillis(500))));
                    given.add(com.hfturay.battleplugin.combatservice.PotionGrant.give(enemy,
                        new PotionEffect(PotionEffectType.LEVITATION, outcomeTicks + 20, 0, false, false, false)));
                }
                world.playSound(d.center(), Sound.ENTITY_WITCH_CELEBRATE, SoundCategory.MASTER, 4.0f, 0.7f);
            }
            case LOW_TOTAL -> {
                outcomeTicks = 1;
                world.playSound(d.center(), Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER, 4.0f, 0.6f);
            }
            case MIDDLE_TOTAL -> {
                outcomeTicks = ticks("low-round-ticks");
                int blind = ticks("low-blind-ticks");
                for (Player enemy : d.enemies()) {
                    enemy.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, blind, 0, false, false, true));
                }
                int count = ticks("low-tnt-count");
                for (int i = 0; i < count; i++) {
                    Location at = randomFloorSpot(d);
                    spawnTnt(d, at.add(0, 0.1, 0), new Vector(), ThreadLocalRandom.current().nextInt(20, 61));
                }
            }
            case HIGH_TOTAL -> {
                outcomeTicks = ticks("high-round-ticks");
                spawnMonsters(d);
                for (Player enemy : d.enemies()) {
                    enemy.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, outcomeTicks, 0, false, false, true));
                }
            }
        }
    }

    private void tickOutcome(Domain d) {
        switch (outcome) {
            case THREE_OF_A_KIND -> rainTnt(d);
            case SMALL_STRAIGHT -> fireRockets(d);
            case LARGE_STRAIGHT -> keepCrawling(d);
            case YAHTZEE -> {
                Player caster = d.caster();
                Location eyes = caster.getEyeLocation();
                for (Player enemy : d.enemies()) {
                    enemy.lookAt(eyes.getX(), eyes.getY(), eyes.getZ(), LookAnchor.EYES);
                    if (stateTicks % 10 == 0) {
                        enemy.getWorld().spawnParticle(Particle.NOTE, enemy.getLocation().add(0, 2.2, 0), 2, 0.3, 0.2, 0.3, 1);
                    }
                }
                if (stateTicks == ticks("yahtzee-float-ticks")) {
                    for (Player enemy : d.enemies()) {
                        for (com.hfturay.battleplugin.combatservice.PotionGrant grant : given) {
                            if (grant.entity() == enemy) {
                                grant.take();       // no floating after they rejoin
                            }
                        }
                        enemy.kick(rainbow(KICK_REASON, 0));
                    }
                }
            }
            case LOW_TOTAL -> {
                broadcast(d, rainbow("Snake eyes!", 0), Component.text("The Funhouse is closing", NamedTextColor.GRAY), 60);
                state = State.DONE;
                BattlePlugin.getInstance().getDomainService().end(casterId);
            }
            default -> { }
        }
    }

    /** Takes back everything the round's outcome left behind. */
    private void endOutcome(Domain d) {
        for (UUID id : spawned) {
            Entity entity = Bukkit.getEntity(id);
            if (entity != null && !(entity instanceof TNTPrimed)) {
                entity.getWorld().spawnParticle(Particle.POOF, entity.getLocation().add(0, 1, 0), 10, 0.3, 0.5, 0.3, 0.02);
                entity.remove();
            }
            if (!(entity instanceof TNTPrimed)) {
                FunhouseListener.forget(id);     // TNT still burning stays tracked until it has blown
            }
        }
        spawned.clear();
        for (BrainShikigami clone : clones) {
            if (!clone.isDead()) {
                clone.kill();
            }
        }
        clones.clear();
        for (VirtualProjectile rocket : rockets.values()) {
            rocket.cancel();
        }
        rockets.clear();
        stopCrawling();
        BattlePlugin.getInstance().getAbilityScheduler().cancel(letItRoll);   // the mines
        tntLeft = 0;
        for (com.hfturay.battleplugin.combatservice.PotionGrant grant : given) {
            grant.take();           // only what this round gave
        }
        given.clear();
    }

    // ---- 3 of a kind: TNT rains towards the floor from anywhere in the tent

    private void rainTnt(Domain d) {
        int rainTicks = Math.max(1, outcomeTicks);
        int total = ticks("tnt-count");
        int due = (int) ((long) total * stateTicks / rainTicks) - (int) ((long) total * (stateTicks - 1) / rainTicks);
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < due && tntLeft > 0; i++, tntLeft--) {
            double reach = Math.max(3, look.radius() - 4);
            Location at;
            do {
                at = d.anchor().add(random.nextDouble(-reach, reach), random.nextDouble(3, reach), random.nextDouble(-reach, reach));
            } while (at.distanceSquared(d.anchor()) > reach * reach);
            // any direction, as long as it heads down towards the floor
            Vector direction = new Vector(random.nextDouble(-1, 1), -random.nextDouble(0.3, 1.0), random.nextDouble(-1, 1)).normalize();
            spawnTnt(d, at, direction.multiply(num("tnt-speed")), ticks("tnt-fuse-ticks") + random.nextInt(0, 20));
        }
    }

    private void spawnTnt(Domain d, Location at, Vector velocity, int fuse) {
        float power = (float) num("tnt-power");
        TNTPrimed tnt = d.world().spawn(at, TNTPrimed.class, primed -> {
            primed.setFuseTicks(fuse);
            primed.setYield(power);
            primed.setSource(d.caster());
            primed.setVelocity(velocity);
            primed.setPersistent(false);
        });
        spawned.add(tnt.getUniqueId());
        FunhouseListener.track(tnt.getUniqueId(), casterId);
    }

    // ---- 4 of a kind: clown clones of the caster hunt the blinded players

    private void spawnClones(Domain d) {
        Player caster = d.caster();
        int count = ticks("clone-count");
        for (int i = 0; i < count; i++) {
            double angle = Math.PI * 2 * i / Math.max(1, count);
            Location at = d.anchor().add(Math.cos(angle) * (look.platformRadius() + 2), 0, Math.sin(angle) * (look.platformRadius() + 2));
            Zombie zombie = at.getWorld().spawn(at, Zombie.class);
            BrainShikigami clone = new BrainShikigami(zombie, owner, cloneSpec(d, caster));
            BattlePlugin.getInstance().getShikigamiService().add(clone);
            clones.add(clone);
            at.getWorld().spawnParticle(Particle.FIREWORK, at.clone().add(0, 1, 0), 30, 0.4, 0.8, 0.4, 0.1);
        }
        d.world().playSound(d.center(), Sound.ENTITY_EVOKER_PREPARE_SUMMON, SoundCategory.MASTER, 4.0f, 1.2f);
    }

    private ShikigamiSpec cloneSpec(Domain d, Player caster) {
        double health = attribute(caster, Attribute.GENERIC_MAX_HEALTH, 20) * num("clone-health-multiplier");
        double damage = attribute(caster, Attribute.GENERIC_ATTACK_DAMAGE, 1) * num("clone-damage-multiplier");
        double speed = attribute(caster, Attribute.GENERIC_MOVEMENT_SPEED, 0.1) * num("clone-speed-multiplier");
        return new ShikigamiSpec(
            "Clown " + caster.getName(),
            health,
            damage,
            1.5,
            10,
            look.radius() * 2,
            self -> nearestEnemy(d, self.mob().getLocation()),
            new FollowAndChase(3, look.radius() * 3, 1.0),
            List.of(DespawnRules.timeout(outcomeTicks + 20), DespawnRules.ownerDied(), DespawnRules.ownerOffline()),
            (self, reason) -> { },
            List.of(),
            mob -> {
                if (mob instanceof Zombie zombie) {
                    zombie.setBaby(false);
                    zombie.setShouldBurnInDay(false);
                    zombie.setSilent(true);
                }
                AttributeInstance move = mob.getAttribute(Attribute.GENERIC_MOVEMENT_SPEED);
                if (move != null) {
                    move.setBaseValue(speed);
                }
            },
            "clown",
            Map.of("attack", List.of("attack")),
            6);
    }

    private static double attribute(LivingEntity entity, Attribute attribute, double fallback) {
        AttributeInstance instance = entity.getAttribute(attribute);
        return instance == null ? fallback : instance.getValue();
    }

    private static LivingEntity nearestEnemy(Domain d, Location from) {
        Player best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Player enemy : d.enemies()) {
            if (!enemy.getWorld().equals(from.getWorld())) {
                continue;
            }
            double distance = enemy.getLocation().distanceSquared(from);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = enemy;
            }
        }
        return best;
    }

    // ---- full house: land mines all over the wheel

    private void plantMines(Domain d) {
        int count = ticks("mine-count");
        for (int i = 0; i < count; i++) {
            Location at = randomFloorSpot(d);
            LandMineRepeater mine = new LandMineRepeater(owner, at, outcomeTicks, num("mine-radius"), num("mine-damage"),
                num("mine-knockback"), letItRoll);
            BattlePlugin.getInstance().getAbilityScheduler().schedule(mine);
        }
    }

    /** A random spot on top of the wheel, away from the platform and the rim. */
    private Location randomFloorSpot(Domain d) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        double outer = Math.max(look.platformRadius() + 3, look.radius() - look.rimWidth() - 1.5);
        double inner = look.platformRadius() + 2;
        double distance = Math.sqrt(random.nextDouble(inner * inner, outer * outer));
        double angle = random.nextDouble(Math.PI * 2);
        Location at = d.center().clone().add(0.5 + Math.cos(angle) * distance, 0, 0.5 + Math.sin(angle) * distance);
        at.setX(Math.floor(at.getX()) + 0.5);
        at.setZ(Math.floor(at.getZ()) + 0.5);
        return at;
    }

    // ---- small straight: a rocket from the platform at every player, a new one as soon as the last is gone

    private void fireRockets(Domain d) {
        Location from = d.anchor().add(0, look.platformHeight() + 1.5, 0);
        for (Player enemy : d.enemies()) {
            VirtualProjectile last = rockets.get(enemy.getUniqueId());
            if (last != null && !last.isFinished()) {
                continue;
            }
            Vector direction = enemy.getBoundingBox().getCenter().subtract(from.toVector());
            if (direction.lengthSquared() < 1.0e-6) {
                continue;
            }
            VirtualProjectile rocket = PharahRocket.rocket(from, direction, num("rocket-speed"), ticks("rocket-max-ticks"),
                owner, num("rocket-hitbox"), num("rocket-radius"), num("rocket-damage"),
                num("rocket-horizontal-force"), num("rocket-lift"));
            BattlePlugin.getInstance().getProjectileService().add(rocket);
            rockets.put(enemy.getUniqueId(), rocket);
            d.world().playSound(from, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, SoundCategory.MASTER, 2.0f, 0.8f);
        }
    }

    // ---- large straight: everyone crawls (an invisible ceiling only they can see, right over their head)

    private void keepCrawling(Domain d) {
        BlockData barrier = Material.BARRIER.createBlockData();
        for (Player enemy : d.enemies()) {
            Location head = enemy.getLocation().getBlock().getLocation().add(0, 1, 0);
            Location old = fakeCeilings.get(enemy.getUniqueId());
            if (old != null && !old.equals(head)) {
                enemy.sendBlockChange(old, old.getBlock().getBlockData());
            }
            if (head.getBlock().getType().isAir()) {
                enemy.sendBlockChange(head, barrier);
                fakeCeilings.put(enemy.getUniqueId(), head);
            } else {
                fakeCeilings.remove(enemy.getUniqueId());
            }
            if (enemy.getPose() != Pose.SWIMMING) {
                enemy.setPose(Pose.SWIMMING, true);
            }
        }
    }

    private void stopCrawling() {
        for (Map.Entry<UUID, Location> entry : fakeCeilings.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player != null) {
                player.sendBlockChange(entry.getValue(), entry.getValue().getBlock().getBlockData());
            }
        }
        fakeCeilings.clear();
        for (UUID id : crawlers) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                player.setPose(Pose.STANDING, false);
            }
        }
        crawlers.clear();
    }

    // ---- over 15: monsters on everyone

    private void spawnMonsters(Domain d) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int each = ticks("mobs-per-player");
        for (Player enemy : d.enemies()) {
            for (int i = 0; i < each; i++) {
                EntityType type = MONSTERS[random.nextInt(MONSTERS.length)];
                Location at = enemy.getLocation().add(random.nextDouble(-1.5, 1.5), 0.2, random.nextDouble(-1.5, 1.5));
                Entity entity = enemy.getWorld().spawnEntity(at, type);
                entity.setPersistent(false);
                if (entity instanceof Mob mob) {
                    mob.setTarget(enemy);
                    mob.setRemoveWhenFarAway(true);
                }
                spawned.add(entity.getUniqueId());
                FunhouseListener.track(entity.getUniqueId(), casterId);
                enemy.getWorld().spawnParticle(Particle.LARGE_SMOKE, at.clone().add(0, 1, 0), 10, 0.3, 0.5, 0.3, 0.02);
            }
        }
        d.world().playSound(d.center(), Sound.ENTITY_ZOMBIE_VILLAGER_CURE, SoundCategory.MASTER, 3.0f, 1.4f);
    }

    // ------------------------------------------------------------------------------------------------ the caster

    private void lendLetItRoll() {
        owner.getLoadout().add(AbilitySlot.DOMAIN, letItRoll);
        selectLetItRoll();
    }

    private void selectLetItRoll() {
        if (!owner.getLoadout().has(LetItRoll.class)) {
            return;
        }
        for (int i = 0; i < owner.getLoadout().size(AbilitySlot.DOMAIN)
            && owner.getLoadout().current(AbilitySlot.DOMAIN) != letItRoll; i++) {
            owner.getLoadout().next(AbilitySlot.DOMAIN);
        }
    }

    /** After a round the caster goes back on top of the platform. */
    private void returnCaster(Domain d) {
        Player caster = d.caster();
        if (!caster.isOnline() || caster.isDead()) {
            return;
        }
        Location top = d.anchor().add(0, look.platformHeight(), 0);
        top.setYaw(caster.getLocation().getYaw());
        top.setPitch(caster.getLocation().getPitch());
        caster.teleport(top);
        caster.setFallDistance(0);
        caster.getWorld().playSound(top, Sound.ENTITY_ENDERMAN_TELEPORT, SoundCategory.MASTER, 2.0f, 1.2f);
    }

    // ------------------------------------------------------------------------------------------------ ending

    /** The domain is over: everything the game made goes, and Let it roll is taken back. */
    void stop(Domain d) {
        if (state != State.DONE) {
            state = State.DONE;
        }
        GAMES.remove(casterId, this);
        releaseLockdown();
        if (outcome != null) {
            endOutcome(d);
        }
        for (BlockDisplay cube : cubes) {
            cube.remove();
        }
        for (TextDisplay label : labels) {
            label.remove();
        }
        cubes.clear();
        labels.clear();
        BattlePlugin.getInstance().getAbilityScheduler().cancel(letItRoll);
        owner.getLoadout().remove(LetItRoll.class);
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private static void broadcast(Domain d, Component title, Component subtitle, int stayTicks) {
        Title shown = Title.title(title, subtitle,
            Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(stayTicks * 50L), Duration.ofMillis(400)));
        for (Player player : d.caughtPlayers()) {
            player.showTitle(shown);
        }
    }

    /** Text in clown colours, a different colour every letter. */
    static Component rainbow(String text, int offset) {
        Component out = Component.empty();
        int colour = Math.floorMod(offset, CLOWN.length);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            out = out.append(Component.text(c, CLOWN[colour], TextDecoration.BOLD));
            if (c != ' ') {
                colour = (colour + 1) % CLOWN.length;
            }
        }
        return out;
    }
}
