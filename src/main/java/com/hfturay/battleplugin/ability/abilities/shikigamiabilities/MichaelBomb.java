package com.hfturay.battleplugin.ability.abilities.shikigamiabilities;

import java.time.Duration;
import java.util.List;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.ability.MaximumTechnique;
import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.shikigamiservice.BrainShikigami;
import com.hfturay.battleplugin.shikigamiservice.EndReason;
import com.hfturay.battleplugin.stunservice.Stun;
import com.hfturay.battleplugin.targetingservice.HitScan;
import com.hfturay.battleplugin.visualservice.VisualAnchor;
import com.hfturay.battleplugin.visualservice.PlusFlash;
import com.hfturay.battleplugin.visualservice.VisualHandle;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;

/**
 * Maximum: MichaelBomb (amethyst shard, costs chaos-cost chaos). Only while the user's Pink! is out. A hitscan as far
 * as a normal hit reaches (range) finds an enemy; that enemy and the user are both pinned where they stand. Pink! stops
 * fighting and floats over to hover above them, hanging by both hands from the bottom of a gigantic white face bomb as
 * if from a balloon (PinkVisuals.GIANT_BOMB, and Pink!'s "hang" animation). Once it is there the fuse burns for
 * duration-ticks. If the user is still alive when it runs out, Pink! sets it off: an explosion of explosion-power with a
 * huge white plus-shaped flash, which kills the user, the enemy and Pink! itself (and hurts anything else caught in it).
 * If the user dies first, or Pink! is killed, the bomb fizzles and everyone is let go.
 * Logging off does not get anyone out of it: a pinned player who disconnects before it goes off dies on the spot.
 * Every number comes from abilities.yml (MichaelBomb section), read when it is used.
 */
@RequiresSettings({ "cooldown", "chaos-cost", "range", "speed", "duration-ticks", "explosion-power", "break-blocks" })
public class MichaelBomb extends MaximumTechnique {
    /** How high Pink!'s hands are above its feet with both arms raised (the "hang" animation). */
    private static final double HANDS = 2.1;
    /** How high above Pink!'s feet the middle of the bomb is: its bottom rests in Pink!'s raised hands. */
    private static final double BOMB_LIFT = HANDS + PinkVisuals.BALL_RADIUS * PinkVisuals.GIANT_BOMB_SCALE;
    /** The white plus that flashes when it goes off, this big compared with the explosion's power. */
    private static final double FLASH_PER_POWER = 0.6;
    /** Where Pink! hovers: its feet this many blocks above the middle point between the two pinned (the higher one). */
    private static final double HOVER_HEIGHT = 5.0;
    /** Pink! is there once this close to its spot; it gives up flying after MAX_FLY_TICKS and simply appears there. */
    private static final double ARRIVED = 0.4;
    private static final int MAX_FLY_TICKS = 100;
    /** The pinning outlasts the bomb by this much, in case the explosion comes a tick late. */
    private static final int PIN_SLACK = 20;

    /** Every bomb that has not gone off or fizzled yet. */
    private static final java.util.Set<Bomb> ACTIVE = new java.util.HashSet<>();

    /**
     * A pinned player (the user or the enemy) who disconnects before the bomb goes off dies there and then. Runs
     * before everything else that reacts to leaving, so they are let go of the pin (their speed and jump back) before
     * their player data is saved.
     */
    public static final class QuitListener implements org.bukkit.event.Listener {
        @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.LOWEST)
        public void onQuit(org.bukkit.event.player.PlayerQuitEvent event) {
            for (Bomb bomb : new java.util.ArrayList<>(ACTIVE)) {
                bomb.leaving(event.getPlayer());
            }
        }

        /** No bomb can be holding someone who has just joined: any pin they carry is left over, so it comes off. */
        @org.bukkit.event.EventHandler
        public void onJoin(org.bukkit.event.player.PlayerJoinEvent event) {
            int removed = clearPins(event.getPlayer());
            if (removed > 0) {
                BattlePlugin.getInstance().getLogger().info("Took a leftover MichaelBomb pin off " + event.getPlayer().getName());
            }
        }
    }

    /**
     * Takes every MichaelBomb pin off this player: out of any running bomb's hold, and any pin left saved on them from
     * before (an older version did not take it off when they logged out, so they came back unable to move). The bomb
     * itself carries on. Returns how many pin modifiers were taken off.
     */
    public static int clearPins(Player player) {
        for (Bomb bomb : new java.util.ArrayList<>(ACTIVE)) {
            if (bomb.pins.containsKey(player.getUniqueId())) {
                bomb.unpin(player);
            }
        }
        String namespace = BattlePlugin.getInstance().getName().toLowerCase(java.util.Locale.ROOT);
        int removed = 0;
        for (Attribute attribute : List.of(Attribute.GENERIC_MOVEMENT_SPEED, Attribute.GENERIC_JUMP_STRENGTH)) {
            AttributeInstance instance = player.getAttribute(attribute);
            if (instance == null) {
                continue;
            }
            for (AttributeModifier modifier : new java.util.ArrayList<>(instance.getModifiers())) {
                NamespacedKey key = modifier.getKey();
                if (key.getNamespace().equals(namespace) && key.getKey().startsWith("michaelbomb_pin_")) {
                    instance.removeModifier(modifier);
                    removed++;
                }
            }
        }
        return removed;
    }

    /** Plugin stop: every bomb ends unexploded and lets go, so no one's zero speed is saved with them. */
    public static void endAll() {
        for (Bomb bomb : new java.util.ArrayList<>(ACTIVE)) {
            bomb.end();
        }
    }

    public MichaelBomb(BattlePlayer owner) {
        super(owner);

        this.setDisplayName("Maximum: MichaelBomb");
    }

    @Override
    protected String blockedReason() {
        if (SummonPink.activePink(owner.getPlayer().getUniqueId()) == null) {
            return "MichaelBomb needs Pink! out";
        }
        return super.blockedReason();
    }

    @Override
    protected Activation cast() {
        BrainShikigami pink = SummonPink.activePink(owner.getPlayer().getUniqueId());
        if (pink == null) {
            return Activation.FAILED;
        }
        // as far as a normal hit reaches: the enemy right in front of the user
        Entity hit = HitScan.HitScanEntities(owner, setting("range"), FluidCollisionMode.NEVER);
        if (!(hit instanceof LivingEntity enemy) || hit.equals(pink.mob())) {
            return Activation.FAILED;
        }

        pink.takeOver();
        pink.mob().setGravity(false);
        pink.body().playLooping("hang");            // both hands up on the bottom of the bomb, legs dangling
        int fuse = Math.max(1, settingInt("duration-ticks"));
        new Bomb(pink, owner.getPlayer(), enemy, fuse).runTaskTimer(BattlePlugin.getInstance(), 1L, 1L);
        return Activation.USED;
    }

    /** Pink! flying the bomb over, then the fuse, then the blast (or the fizzle). */
    private final class Bomb extends BukkitRunnable {
        private final BrainShikigami pink;
        private final Player user;
        private final LivingEntity enemy;
        private final int fuse;
        private final double speed = setting("speed");
        private final float power = (float) setting("explosion-power");
        private final boolean breakBlocks = setting("break-blocks") > 0;
        private final NamespacedKey pinKey = new NamespacedKey(BattlePlugin.getInstance(), "michaelbomb_pin_" + System.nanoTime());
        private final VisualHandle bomb;
        private int flying = 0;
        private int burning = -1;          // -1 while Pink! is still on its way
        private boolean over = false;

        Bomb(BrainShikigami pink, Player user, LivingEntity enemy, int fuse) {
            this.pink = pink;
            this.user = user;
            this.enemy = enemy;
            this.fuse = fuse;
            int pinTicks = MAX_FLY_TICKS + fuse + PIN_SLACK;
            pin(user, pinTicks);
            pin(enemy, pinTicks);
            ACTIVE.add(this);

            // the gigantic bomb floats over Pink!'s raised hands, Pink! hanging from it, until this is over
            bomb = BattlePlugin.getInstance().getVisualService().follow(owner, PinkVisuals.GIANT_BOMB, new VisualAnchor() {
                @Override public Location location() { return bombCenter(); }
                @Override public Vector direction() { return pink.mob().getLocation().getDirection(); }
                @Override public boolean isValid() { return !over && pink.mob().isValid(); }
            });

            World world = user.getWorld();
            world.playSound(user.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 1.0f, 0.5f);
            tell(Component.text("MichaelBomb!", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
        }

        @Override
        public void run() {
            Mob mob = pink.mob();
            if (!mob.isValid() || mob.isDead() || !user.isOnline() || user.isDead()) {
                fizzle();
                return;
            }
            Location spot = hoverSpot();

            if (burning < 0) {
                // on its way: float straight to the spot over the two of them
                flying++;
                Location here = mob.getLocation();
                Vector step = spot.toVector().subtract(here.toVector());
                double length = step.length();
                if (length <= ARRIVED || flying >= MAX_FLY_TICKS || !here.getWorld().equals(spot.getWorld())) {
                    place(mob, spot);
                    burning = 0;
                    World world = spot.getWorld();
                    world.playSound(spot, Sound.ENTITY_TNT_PRIMED, SoundCategory.MASTER, 3.0f, 0.5f);
                } else {
                    place(mob, here.clone().add(step.multiply(Math.min(1, speed / length))));
                }
                return;
            }

            // the fuse burns: Pink! holds the bomb over them, sparks fly from the fuse, a second ticks away each second
            place(mob, spot);
            burnFuse();
            int left = fuse - burning;
            if (burning % 20 == 0) {
                int seconds = (left + 19) / 20;
                tell(Component.text(String.valueOf(seconds), NamedTextColor.RED, TextDecoration.BOLD));
                spot.getWorld().playSound(spot, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, SoundCategory.MASTER, 3.0f, 0.6f);
                spot.getWorld().playSound(spot, Sound.BLOCK_NOTE_BLOCK_BIT, SoundCategory.MASTER, 2.0f, 0.5f + 0.25f * (fuse / 20f - seconds));
            }
            burning++;
            if (burning >= fuse) {
                detonate();
            }
        }

        /** Over the middle of the two of them, a little up. */
        private Location hoverSpot() {
            Location a = user.getLocation();
            Location b = enemy.isValid() && enemy.getWorld().equals(a.getWorld()) ? enemy.getLocation() : a;
            Location middle = a.clone().add(b).multiply(0.5);
            middle.setY(Math.max(a.getY(), b.getY()) + HOVER_HEIGHT);
            return middle;
        }

        private Location bombCenter() {
            return pink.mob().getLocation().add(0, BOMB_LIFT, 0);
        }

        /** Moves Pink! there, facing its owner. */
        private void place(Mob mob, Location at) {
            Location facing = at.clone();
            facing.setDirection(user.getLocation().toVector().subtract(at.toVector()).setY(0));
            facing.setPitch(0);
            mob.teleport(facing);
            mob.setVelocity(new Vector());
            mob.setFallDistance(0);
        }

        private void burnFuse() {
            Location tip = bombCenter().add(0, PinkVisuals.FUSE_TIP * PinkVisuals.GIANT_BOMB_SCALE, 0);
            World world = tip.getWorld();
            world.spawnParticle(Particle.FLAME, tip, 6, 0.12, 0.12, 0.12, 0.03);
            world.spawnParticle(Particle.SMOKE, tip, 3, 0.1, 0.2, 0.1, 0.02);
            if (burning % 4 == 0) {
                world.spawnParticle(Particle.LAVA, tip, 1, 0.1, 0.1, 0.1, 0);
            }
        }

        /** The user lived through the fuse: Pink! sets it off. It takes the user, the enemy and Pink! with it. */
        private void detonate() {
            Location center = bombCenter();
            Mob mob = pink.mob();
            end();
            center.getWorld().createExplosion(center, power, false, breakBlocks, mob);
            PlusFlash.at(center, power * FLASH_PER_POWER);
            com.hfturay.battleplugin.combatservice.ImmunityService immunity = BattlePlugin.getInstance().getImmunityService();
            for (LivingEntity caught : List.of(user, enemy)) {
                // immunity (a water prison, a cutscene, a dome ...) saves them: the blast only kills who can be hurt
                if (caught.isValid() && !caught.isDead() && !immunity.isImmune(caught) && !immunity.isUntargetable(caught)) {
                    caught.setHealth(0);
                }
            }
            pink.setEndReason(EndReason.KILLED);
            if (mob.isValid() && !mob.isDead()) {
                mob.setHealth(0);
            }
        }

        /** The user died, logged off or Pink! was killed before the end: no blast, everyone let go. */
        private void fizzle() {
            Location center = pink.mob().isValid() ? bombCenter() : user.getLocation().add(0, 2, 0);
            end();
            center.getWorld().spawnParticle(Particle.LARGE_SMOKE, center, 40, 0.8, 0.8, 0.8, 0.02);
            center.getWorld().playSound(center, Sound.BLOCK_FIRE_EXTINGUISH, SoundCategory.MASTER, 2.0f, 0.6f);
        }

        private void end() {
            if (over) {
                return;
            }
            over = true;
            ACTIVE.remove(this);
            cancel();
            bomb.cancel();
            unpin(user);
            unpin(enemy);
        }

        /** This player is disconnecting. If they are one of the two pinned, they die and are let go of the pin. */
        void leaving(Player player) {
            if (over || !(player.equals(user) || player.equals(enemy))) {
                return;
            }
            if (!player.isDead()) {
                player.setHealth(0);
            }
            unpin(player);          // before their data is saved: no zero speed carried over to their next login
            if (player.equals(user)) {
                fizzle();           // no one is left to set it off; the enemy is let go
            }
        }

        // ---- pinning ----

        /**
         * Holds it where it stands: a stun that cancels every push, plus no walking speed and no jump (a stun alone
         * cannot stop a player from walking, since players move themselves).
         */
        private final java.util.Map<java.util.UUID, Stun> pins = new java.util.HashMap<>();

        private void pin(LivingEntity entity, int ticks) {
            Stun stun = new Stun(entity, ticks);
            stun.lockX = true;
            stun.lockY = true;
            stun.lockZ = true;
            BattlePlugin.getInstance().getStunService().add(entity, stun);
            pins.put(entity.getUniqueId(), stun);
            for (Attribute attribute : List.of(Attribute.GENERIC_MOVEMENT_SPEED, Attribute.GENERIC_JUMP_STRENGTH)) {
                AttributeInstance instance = entity.getAttribute(attribute);
                if (instance != null && instance.getModifier(pinKey) == null) {
                    instance.addModifier(new AttributeModifier(pinKey, -1, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
                }
            }
        }

        private void unpin(LivingEntity entity) {
            BattlePlugin.getInstance().getStunService().remove(pins.remove(entity.getUniqueId()));
            for (Attribute attribute : List.of(Attribute.GENERIC_MOVEMENT_SPEED, Attribute.GENERIC_JUMP_STRENGTH)) {
                AttributeInstance instance = entity.getAttribute(attribute);
                if (instance != null) {
                    instance.removeModifier(pinKey);
                }
            }
        }

        /** A big line across the screens of the user and the enemy (if a player). */
        private void tell(Component text) {
            Title title = Title.title(text, Component.empty(),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(900), Duration.ofMillis(200)));
            user.showTitle(title);
            if (enemy instanceof Player player) {
                player.showTitle(title);
            }
        }
    }
}
