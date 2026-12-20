package com.hfturay.battleplugin.ability.abilities.marcusabilities;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.ability.AbilityFactory;
import com.hfturay.battleplugin.ability.AbilitySlot;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.battleplayer.CloneCaster;
import com.hfturay.battleplugin.dummyservice.DummyService;
import com.hfturay.battleplugin.shikigamiservice.BrainShikigami;
import com.hfturay.battleplugin.shikigamiservice.DespawnRules;
import com.hfturay.battleplugin.shikigamiservice.FollowAndChase;
import com.hfturay.battleplugin.shikigamiservice.ShikigamiBodies;
import com.hfturay.battleplugin.shikigamiservice.ShikigamiSpec;
import com.hfturay.battleplugin.shikigamiservice.ShikigamiTrigger;
import com.hfturay.battleplugin.shikigamiservice.TargetingStrategy;
import com.hfturay.battleplugin.targetingservice.Targets;

/**
 * Summons a copy of the caster, wearing their skin, that runs at the nearest other player (or training dummy), punches
 * them, and now and then uses one of the caster's attack moves (the magma cream ones) on them. The moves it uses cost
 * the caster nothing and their hits are weakened like a clone's (damage-multiplier). It ends when its time runs out, it
 * is killed, or the caster dies or leaves, and the cooldown starts then. Every number comes from abilities.yml
 * (Projection section), read when it is summoned.
 */
@RequiresSettings({ "cooldown", "health", "damage", "attack-range", "attack-interval-ticks", "attack-hit-delay-ticks",
    "target-range", "speed", "lifetime-ticks", "cast-min-ticks", "cast-max-ticks", "cast-range", "damage-multiplier" })
public class Projection extends Ability {
    /** The player model: plugins/BetterModel/players/projection.bbmodel (kept in models/). */
    private static final String MODEL = "projection";
    /** With no one to go after it stays this close to its caster ... */
    private static final double FOLLOW = 3;
    /** ... and farther from them than this it is brought back to them. */
    private static final double LEASH = 48;
    private static final AbilityFactory FACTORY = new AbilityFactory();

    private BrainShikigami out;

    public Projection(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Projection");
    }

    @Override
    protected String blockedReason() {
        return BattlePlugin.getInstance().getShikigamiService().summonBlockedReason(owner, "Projection", 1);
    }

    /** A clone never summons one. */
    @Override
    public boolean copiedByClones() {
        return false;
    }

    @Override
    protected Activation onActivate() {
        Player player = owner.getPlayer();
        Location where = beside(player);
        Zombie mob = where.getWorld().spawn(where, Zombie.class, CreatureSpawnEvent.SpawnReason.CUSTOM, false, zombie -> { });
        Summon summon = new Summon(mob);
        BrainShikigami projection = new BrainShikigami(mob, owner, summon.spec(),
            body -> ShikigamiBodies.createPlayer(body, MODEL, player));
        BattlePlugin.getInstance().getShikigamiService().add(projection);
        out = projection;
        poof(where);
        // The cooldown starts when it is gone (its end reaction), not now.
        return Activation.USED_NO_COOLDOWN;
    }

    /** Taken off the player: the projection goes with it. */
    @Override
    public void cancel() {
        if (out != null) {
            out.kill();
        }
    }

    /** At the caster's side (right, else left), facing the way they face; on top of them if both sides are walled. */
    private static Location beside(Player player) {
        Location at = player.getLocation();
        Vector ahead = at.getDirection().setY(0);
        if (ahead.lengthSquared() < 1.0E-6) {
            ahead = new Vector(0, 0, 1);
        }
        ahead.normalize();
        Vector right = new Vector(-ahead.getZ(), 0, ahead.getX()).multiply(1.5);
        for (double side : new double[] { 1, -1 }) {
            Location spot = at.clone().add(right.clone().multiply(side));
            Block feet = spot.getBlock();
            if (feet.isPassable() && spot.clone().add(0, 1, 0).getBlock().isPassable()) {
                return spot;
            }
        }
        return at;
    }

    private static void poof(Location at) {
        Location middle = at.clone().add(0, 1, 0);
        middle.getWorld().spawnParticle(Particle.LARGE_SMOKE, middle, 20, 0.3, 0.6, 0.3, 0.02);
        middle.getWorld().playSound(middle, Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, SoundCategory.PLAYERS, 1.0f, 0.8f);
    }

    /** One projection: what it was summoned with, and its own copies of the moves it has used. */
    private final class Summon {
        private final CloneCaster caster;
        private final Map<Class<? extends Ability>, Ability> moves = new HashMap<>();
        private final int castMin = Math.max(1, settingInt("cast-min-ticks"));
        private final int castMax = Math.max(castMin, settingInt("cast-max-ticks"));
        private final double castRange = setting("cast-range");
        private int castAt = nextWait();

        Summon(Mob mob) {
            this.caster = new CloneCaster(owner.getPlayer(), mob, setting("damage-multiplier"));
        }

        private int nextWait() {
            return ThreadLocalRandom.current().nextInt(castMin, castMax + 1);
        }

        ShikigamiSpec spec() {
            return new ShikigamiSpec(
                owner.getPlayer().getName() + "'s Projection",
                setting("health"),
                setting("damage"),
                setting("attack-range"),
                Math.max(1, settingInt("attack-interval-ticks")),
                setting("target-range"),
                nearestPlayer(),
                new FollowAndChase(FOLLOW, LEASH, setting("speed")),
                List.of(
                    DespawnRules.timeout(settingInt("lifetime-ticks")),
                    DespawnRules.ownerDied(),
                    DespawnRules.ownerOffline()),
                (self, reason) -> ended(self),
                List.of(
                    // Now and then, with its target in sight and close enough, one of the caster's attack moves.
                    new ShikigamiTrigger(this::ready, 1, this::cast)),
                mob -> {
                    if (mob instanceof Zombie zombie) {
                        zombie.setAdult();
                        zombie.setShouldBurnInDay(false);
                        zombie.setSilent(true);
                        zombie.getEquipment().clear();
                    }
                },
                null,
                Map.of(),
                settingInt("attack-hit-delay-ticks"));
        }

        private boolean ready(BrainShikigami self) {
            LivingEntity target = self.target();
            return target != null && self.ageTicks() >= castAt
                && self.mob().getLocation().distanceSquared(target.getLocation()) <= castRange * castRange
                && self.mob().hasLineOfSight(target);
        }

        private void cast(BrainShikigami self) {
            castAt = self.ageTicks() + nextWait();
            Mob mob = self.mob();
            LivingEntity target = self.target();
            double distance = mob.getLocation().distance(target.getLocation());

            List<Ability> choices = new ArrayList<>();
            for (Ability move : owner.getLoadout().list(AbilitySlot.ATTACK)) {
                // the gas is round whoever lets it out, so it is only worth using up close
                boolean outOfReach = move instanceof NauseousGas
                    && distance > tuning().number("NauseousGas", "radius", 5);
                if (move.copiedByClones() && !outOfReach) {
                    choices.add(move);
                }
            }
            if (choices.isEmpty()) {
                return;
            }
            Ability original = choices.get(ThreadLocalRandom.current().nextInt(choices.size()));

            Location eyes = mob.getEyeLocation();
            Vector aim = target.getEyeLocation().toVector().subtract(eyes.toVector());
            if (aim.lengthSquared() > 1.0E-6) {
                eyes.setDirection(aim);
                mob.setRotation(eyes.getYaw(), eyes.getPitch());
            }
            try {
                Ability copy = moves.computeIfAbsent(original.getClass(), type -> FACTORY.create(type, caster));
                copy.copyStateFrom(original);
                copy.castAsClone();
                self.body().play("attack");
            } catch (RuntimeException e) {
                BattlePlugin.getInstance().getLogger().log(java.util.logging.Level.WARNING,
                    "A projection could not use " + original.getId(), e);
            }
        }

        private void ended(BrainShikigami self) {
            // what it was still doing (a gas cloud round it) stops with it
            BattlePlugin.getInstance().getAbilityScheduler()
                .cancelWhere(task -> task.cancelOnOwnerDeath() && moves.containsValue(task.getAbility()));
            if (out == self) {
                out = null;
            }
            poof(self.mob().getLocation());
            startCooldown();
        }

        /** The closest other player or training dummy the caster may hit. */
        private TargetingStrategy nearestPlayer() {
            return self -> {
                double range = self.spec().targetRange();
                LivingEntity nearest = null;
                double best = range * range;
                for (Entity entity : self.mob().getNearbyEntities(range, range, range)) {
                    boolean prey = DummyService.isDummy(entity)
                        || (entity instanceof Player player && player.getGameMode() != GameMode.CREATIVE);
                    if (!prey || !(entity instanceof LivingEntity living) || !Targets.isTargetable(owner, entity)) {
                        continue;
                    }
                    double distance = entity.getLocation().distanceSquared(self.mob().getLocation());
                    if (distance <= best) {
                        best = distance;
                        nearest = living;
                    }
                }
                return nearest;
            };
        }
    }
}
