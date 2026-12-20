package com.hfturay.battleplugin.ability.abilities.marcusabilities;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.ability.MaximumTechnique;
import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.abilityschedulerservice.ScheduledAbilityTask;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.combatservice.Knockback;
import com.hfturay.battleplugin.combatservice.PotionGrant;
import com.hfturay.battleplugin.targetingservice.Targets;

/**
 * Maximum: Toil and Trouble (amethyst shard, costs chaos). For "duration-ticks" the caster is inside a giant hamster
 * ball, "radius" from its middle to its wall. They run faster (Speed level "amplifier" + 1), and an enemy the ball
 * touches takes "damage" (and is bumped away), no more than once every "contact-ticks". Their jumps go "jump-height"
 * blocks up, and each landing is an impact "impact-radius" round them that does "impact-damage". They take no fall
 * damage.
 */
@RequiresSettings({ "cooldown", "chaos-cost", "duration-ticks", "radius", "amplifier", "damage", "contact-ticks",
    "knockback", "jump-height", "impact-radius", "impact-damage" })
public class ToilAndTrouble extends MaximumTechnique {

    /** Who is in a ball right now. */
    private static final Set<UUID> ROLLING = new HashSet<>();

    public ToilAndTrouble(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Maximum: Toil and Trouble");
    }

    @Override
    protected String blockedReason() {
        if (ROLLING.contains(owner.getPlayer().getUniqueId())) {
            return "Your ball is already rolling";
        }
        return super.blockedReason();
    }

    @Override
    protected Activation cast() {
        Player player = owner.getPlayer();
        clearLeftover(player);
        Roll roll = new Roll(player, Math.max(1, settingInt("duration-ticks")));
        roll.begin();
        BattlePlugin.getInstance().getAbilityScheduler().schedule(roll);
        return Activation.USED;
    }

    private static NamespacedKey jumpKey() {
        return new NamespacedKey(BattlePlugin.getInstance(), "toil_and_trouble_jump");
    }

    /** Takes off a jump boost left on them by a ball that never ended properly (the server stopping dead). */
    public static void clearLeftover(Player player) {
        AttributeInstance jump = player.getAttribute(Attribute.GENERIC_JUMP_STRENGTH);
        if (jump != null) {
            jump.removeModifier(jumpKey());
        }
    }

    /** One ball, from the moment it closes to the moment it pops. */
    private final class Roll extends ScheduledAbilityTask {
        /** A jump or fall of this many blocks ends in an impact; less is just a step. */
        private static final double IMPACT_FROM = 3;
        private static final int RING_TICKS = 5;

        private final Player player;
        private final double radius;
        private HamsterBall ball;
        private PotionGrant speed;
        private final Map<UUID, Integer> touched = new HashMap<>();
        private int age = 0;
        // the jump being followed: where it left the ground, and the highest it has been since
        private boolean airborne = false;
        private double leftFrom;
        private double highest;
        // the impact ring spreading out
        private Location ring;
        private int ringAge = 0;

        Roll(Player player, int ticks) {
            super(ticks, ToilAndTrouble.this);
            this.player = player;
            this.radius = Math.max(1, setting("radius"));
        }

        void begin() {
            ROLLING.add(player.getUniqueId());
            speed = PotionGrant.give(player, new PotionEffect(PotionEffectType.SPEED, getTicksRemaining(),
                settingInt("amplifier"), false, false, true));
            AttributeInstance jump = player.getAttribute(Attribute.GENERIC_JUMP_STRENGTH);
            if (jump != null) {
                // the jump speed that carries a body this high by the game's falling rule, on top of their own
                double extra = Knockback.upwardSpeedFor(setting("jump-height")) - jump.getBaseValue();
                jump.addModifier(new AttributeModifier(jumpKey(), Math.max(0, extra), AttributeModifier.Operation.ADD_NUMBER));
            }
            ball = new HamsterBall(player, radius);
            sound(Sound.BLOCK_BEACON_ACTIVATE, 1.5f, 1.4f);
            sound(Sound.BLOCK_GLASS_PLACE, 2.0f, 0.6f);
        }

        @Override
        protected void onTick() {
            age++;
            player.setFallDistance(0);
            ball.roll();
            bump();
            followJump();
            spreadRing();
        }

        /** Whatever the ball's wall or inside touches is hurt and pushed off. */
        private void bump() {
            Vector middle = player.getLocation().toVector().add(new Vector(0, HamsterBall.centreAbove(radius), 0));
            for (LivingEntity near : player.getWorld().getNearbyLivingEntities(player.getLocation(), radius + 2)) {
                if (!Targets.isTargetable(owner, near)) {
                    continue;
                }
                Integer last = touched.get(near.getUniqueId());
                if (last != null && age - last < settingInt("contact-ticks")) {
                    continue;
                }
                BoundingBox body = near.getBoundingBox();
                Vector closest = new Vector(
                    Math.max(body.getMinX(), Math.min(middle.getX(), body.getMaxX())),
                    Math.max(body.getMinY(), Math.min(middle.getY(), body.getMaxY())),
                    Math.max(body.getMinZ(), Math.min(middle.getZ(), body.getMaxZ())));
                if (closest.distanceSquared(middle) > radius * radius) {
                    continue;
                }
                touched.put(near.getUniqueId(), age);
                if (Hits.through(owner, near, setting("damage"))) {
                    if (setting("knockback") > 0) {
                        Knockback.awayWithLift(player.getLocation(), near, setting("knockback"), 0.35);
                    }
                    near.getWorld().playSound(near.getLocation(), Sound.ENTITY_SLIME_ATTACK, SoundCategory.PLAYERS, 1.2f, 0.6f);
                }
            }
        }

        @SuppressWarnings("deprecation")        // the player's own game says whether they are on the ground
        private void followJump() {
            double y = player.getLocation().getY();
            if (!player.isOnGround()) {
                if (!airborne) {
                    airborne = true;
                    leftFrom = y;
                    highest = y;
                }
                highest = Math.max(highest, y);
                return;
            }
            if (airborne) {
                airborne = false;
                if (highest - leftFrom >= IMPACT_FROM || highest - y >= IMPACT_FROM) {
                    impact();
                }
            }
        }

        private void impact() {
            Location at = player.getLocation();
            double reach = setting("impact-radius");
            for (LivingEntity near : at.getWorld().getNearbyLivingEntities(at, reach, 3, reach)) {
                double dx = near.getLocation().getX() - at.getX();
                double dz = near.getLocation().getZ() - at.getZ();
                if (Targets.isTargetable(owner, near) && dx * dx + dz * dz <= reach * reach) {
                    Hits.through(owner, near, setting("impact-damage"));
                }
            }
            ring = at.clone();
            ringAge = 0;
            at.getWorld().spawnParticle(Particle.EXPLOSION, at.clone().add(0, 0.5, 0), 6, reach / 3, 0.2, reach / 3, 0);
            sound(Sound.ENTITY_GENERIC_EXPLODE, 1.0f, 1.3f);
            sound(Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.5f, 0.8f);
        }

        /** Bits of the ground thrown up in a ring that spreads to the edge of the impact. */
        private void spreadRing() {
            if (ring == null) {
                return;
            }
            ringAge++;
            World world = ring.getWorld();
            double out = setting("impact-radius") * ringAge / RING_TICKS;
            Block under = ring.getBlock().getRelative(BlockFace.DOWN);
            int points = (int) Math.max(8, out * 10);
            for (int i = 0; i < points; i++) {
                double angle = Math.PI * 2 * i / points;
                Location at = ring.clone().add(Math.cos(angle) * out, 0.15, Math.sin(angle) * out);
                if (!under.isPassable()) {
                    world.spawnParticle(Particle.BLOCK, at, 4, 0.15, 0.05, 0.15, 0, under.getBlockData());
                }
                world.spawnParticle(Particle.CLOUD, at, 1, 0, 0, 0, 0.02);
            }
            if (ringAge >= RING_TICKS) {
                ring = null;
            }
        }

        private void sound(Sound sound, float volume, float pitch) {
            player.getWorld().playSound(player.getLocation(), sound, SoundCategory.PLAYERS, volume, pitch);
        }

        private void end() {
            ROLLING.remove(player.getUniqueId());
            clearLeftover(player);
            if (speed != null) {
                speed.take();
            }
            if (ball != null) {
                ball.pop();
            }
            player.setFallDistance(0);
            if (airborne) {     // it popped mid-jump: the landing still does not hurt
                BattlePlugin.getInstance().getFallImmunityService().grantFallImmunity(player);
            }
        }

        @Override
        protected void onFinish() {
            end();
            sound(Sound.BLOCK_GLASS_BREAK, 2.0f, 0.7f);
        }

        @Override
        protected void onCancel() {
            end();
        }
    }
}
