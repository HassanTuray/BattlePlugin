package com.hfturay.battleplugin.domainservice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;

import com.hfturay.battleplugin.BattlePlugin;
import com.hfturay.battleplugin.cutsceneservice.Scene;
import com.hfturay.battleplugin.tempblockservice.BlockPos;
import com.hfturay.battleplugin.tempblockservice.TempBlocks;

/**
 * Domain expansions: the dome, who is caught in it, and the order things happen in.
 *
 * 1. FORMING   the floor grows out from the caster as a fast circle (bouncing anyone at floor height onto it), and the
 *              half sphere appears block by block in random order. Everyone inside gets
 *              night vision, and everyone except the caster is silenced until the domain ends.
 * 2. SCENE     once the dome is closed, a cutscene plays for everyone caught (they are locked and protected for it).
 * 3. ACTIVE    the domain lasts for its duration.
 * 4. ENDING    the dome comes down in random order. Ends early if the caster dies or leaves.
 *
 * A Spec says what one kind of domain is like; a Behavior adds what makes it special (a tower, creatures, effects)
 * through hooks at each step. All the blocks go through TempBlockService, so they are put back even after a crash.
 */
public final class DomainService implements Listener {

    /** How far below the caster's feet the wall reaches to close gaps on uneven ground (only over open air). */
    private static final int RIM_DEPTH = 3;
    private static final int TEAR_DOWN_TICKS = 20;
    /** The floor grows out from the caster as a circle over this many ticks (much faster than the rest of the dome). */
    private static final int FLOOR_TICKS = 6;
    /** How hard someone standing at floor height is bounced up as the floor reaches them, so they end up on top of it. */
    private static final double FLOOR_BOUNCE = 0.45;
    private static final int SCENE_MARGIN_TICKS = 60;

    public enum Phase { FORMING, SCENE, ACTIVE, ENDING }

    /**
     * What one kind of domain is like. scene, behavior and pattern may be null. pattern paints the dome (floor, wall
     * and roof) block by block; without it every block is the dome's block.
     */
    public record Spec(String name, double radius, double thickness, int formTicks, int durationTicks,
                       Material block, int nightVisionAmplifier, Supplier<Scene> scene, Behavior behavior,
                       BlockPattern pattern) {

        /** A domain whose floor is the same block as its dome. */
        public Spec(String name, double radius, double thickness, int formTicks, int durationTicks,
                    Material block, int nightVisionAmplifier, Supplier<Scene> scene, Behavior behavior) {
            this(name, radius, thickness, formTicks, durationTicks, block, nightVisionAmplifier, scene, behavior, null);
        }
    }

    /**
     * The block for one spot of the dome, by its offset from the block the caster stood in: dy = -1 is the floor,
     * 0 and up is the wall and roof, below -1 is the rim that closes gaps on uneven ground. Null means the dome's block.
     */
    @FunctionalInterface
    public interface BlockPattern {
        BlockData at(int dx, int dy, int dz);
    }

    /**
     * What makes a domain special. Every hook has an empty default; override the ones you need. Hooks run on the
     * main thread. A hook that throws is logged and skipped; it never breaks the domain.
     */
    public interface Behavior {
        /** Whether everyone caught but the caster is silenced for the whole domain. Most domains do; a few don't. */
        default boolean silencesCaught() {
            return true;
        }

        /** The moment of casting, before the dome starts to form. */
        default void onCast(Domain domain) { }

        /** The dome has just closed, before the cutscene starts. */
        default void onClosed(Domain domain) { }

        /** The cutscene is over and the domain proper begins. */
        default void onActive(Domain domain) { }

        /** Every tick, in every phase (check domain.phase()). */
        default void onTick(Domain domain) { }

        /** The domain is ending (timer, caster died, caster left): take back everything it gave. */
        default void onEnd(Domain domain) { }

        /** The very last step, once the dome is fully gone (also on plugin stop). Clean up anything left. */
        default void onFinished(Domain domain) { }
    }

    /** One running domain. Behaviors get this in every hook. */
    public static final class Domain {
        private final Player caster;
        private final Spec spec;
        private final Location center;
        private final Location anchor;
        private final Set<UUID> caught = new LinkedHashSet<>();
        /** Caught players who died: the domain no longer keeps them inside (they respawn wherever they respawn). */
        private final Set<UUID> released = new java.util.HashSet<>();
        private final List<BlockPos> remaining = new ArrayList<>();
        /** The floor still to be placed, nearest the caster first (it grows outward as a circle). */
        private final List<BlockPos> floor = new ArrayList<>();
        private int floorTick = 0;
        /** Players already bounced up onto the floor (once each). */
        private final Set<UUID> bounced = new java.util.HashSet<>();
        private final List<BlockPos> clearing = new ArrayList<>();      // blocks inside the dome still to be turned to air
        private final List<TempBlocks> placed = new ArrayList<>();
        // the floor, wall and roof on their own, so they can be repainted while the domain stands
        private final List<BlockPos> shellSpots = new ArrayList<>();
        private List<TempBlocks> skin = new ArrayList<>();      // the sets (also in placed) that show the shell now
        private final List<TempBlocks> oldSkin = new ArrayList<>();
        private final List<BlockPos> unpainted = new ArrayList<>();
        private BlockPattern paint;
        private int paintPerTick;
        private final BlockData data;
        private final BlockData air = Material.AIR.createBlockData();
        private int clearPerTick;
        private Phase phase = Phase.FORMING;
        private BukkitTask task;
        private int tick = 0;          // ticks inside the current phase
        private int age = 0;           // ticks since casting
        private int perTick;
        private boolean endHookRun = false;
        /** The night vision this domain gave each player, so it takes back only its own. */
        private final Map<UUID, com.hfturay.battleplugin.combatservice.PotionGrant> nightVision = new HashMap<>();

        /** The chaos the caster had when they expanded it: what it clashes with. */
        private final double chaos;

        Domain(Player caster, Spec spec, Location at, double chaos) {
            this.caster = caster;
            this.spec = spec;
            this.center = at.getBlock().getLocation();
            this.anchor = center.clone().add(0.5, 0, 0.5);
            this.anchor.setYaw(at.getYaw());
            this.data = spec.block().createBlockData();
            this.chaos = chaos;
        }

        /** True if the spot is inside the dome's wall. */
        public boolean contains(Location at) {
            if (at == null || at.getWorld() == null || !at.getWorld().equals(center.getWorld())) {
                return false;
            }
            double inner = spec.radius() - spec.thickness();
            return at.distanceSquared(anchor) <= inner * inner && at.getY() >= center.getY() - 2;
        }

        /** The nearest spot inside the wall to this one (for someone who has got outside). */
        Location pullInside(Location at) {
            double inner = Math.max(1, spec.radius() - spec.thickness() - 1.5);
            org.bukkit.util.Vector out = at.toVector().subtract(anchor.toVector());
            if (out.lengthSquared() < 1.0e-6) {
                return anchor.clone();
            }
            Location inside = anchor.clone().add(out.normalize().multiply(inner));
            inside.setY(Math.max(center.getY(), Math.min(inside.getY(), center.getY() + inner - 1)));
            inside.setYaw(at.getYaw());
            inside.setPitch(at.getPitch());
            return inside;
        }

        public Player caster() {
            return caster;
        }

        public Spec spec() {
            return spec;
        }

        public World world() {
            return center.getWorld();
        }

        /**
         * Changes what the dome's floor, wall and roof are made of, sweeping from the floor up over sweepTicks. The
         * pattern gets each block's offset from the block the caster stood in (null = the dome's own block). Only
         * while the domain is ACTIVE.
         */
        public void repaint(BlockPattern pattern, int sweepTicks) {
            if (phase != Phase.ACTIVE || pattern == null) {
                return;
            }
            oldSkin.addAll(skin);
            skin = new ArrayList<>();
            unpainted.clear();
            unpainted.addAll(shellSpots);
            unpainted.sort(java.util.Comparator.comparingInt(BlockPos::y));
            paint = pattern;
            paintPerTick = Math.max(1, (int) Math.ceil(unpainted.size() / (double) Math.max(1, sweepTicks)));
        }

        /** The block the caster stood in when casting (its corner). The floor is one block below. */
        public Location center() {
            return center.clone();
        }

        /** The middle of that block, facing the way the caster faced. Cutscenes are placed relative to this. */
        public Location anchor() {
            return anchor.clone();
        }

        public Phase phase() {
            return phase;
        }

        /** Ticks since the domain was cast. */
        public int age() {
            return age;
        }

        /** Ticks since the current phase began. */
        public int phaseTicks() {
            return tick;
        }

        public Set<UUID> caughtIds() {
            return caught;
        }

        /** Everyone caught who is still online and has not died since (the caster included). */
        public List<Player> caughtPlayers() {
            List<Player> players = new ArrayList<>();
            for (UUID id : caught) {
                Player player = Bukkit.getPlayer(id);
                if (player != null && player.isOnline() && !released.contains(id)) {
                    players.add(player);
                }
            }
            return players;
        }

        /** Takes back the night vision this domain gave the player (another source's stays). */
        public void takeNightVision(Player player) {
            com.hfturay.battleplugin.combatservice.PotionGrant grant = nightVision.remove(player.getUniqueId());
            if (grant != null) {
                grant.take();
            }
        }

        /** Everyone caught except the caster who is online, alive and playing. */
        public List<Player> enemies() {
            List<Player> enemies = new ArrayList<>();
            for (Player player : caughtPlayers()) {
                if (!player.getUniqueId().equals(caster.getUniqueId()) && !player.isDead()
                    && player.getGameMode() != GameMode.SPECTATOR) {
                    enemies.add(player);
                }
            }
            return enemies;
        }
    }

    private final Plugin plugin;
    private final Logger logger;
    private final Map<UUID, Domain> active = new HashMap<>();

    public DomainService(Plugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
    }


    // ============================================================================================ casting and clashes

    /** Ticks a cast domain is announced before it forms; a clash resets it so others can still answer. 50 = 2.5 s. */
    private static final int WINDOW_TICKS = 50;
    /** How long the winner of a clash is shown before the world comes back. */
    private static final int RESULT_TICKS = 50;
    /** The most a losing domain may take to crumble before the winner forms anyway. */
    private static final int TRANSITION_MAX_TICKS = 200;
    /** The clash's blackout reaches this far past the biggest domain in it (capped, to keep it cheap). */
    private static final double BLACKOUT_MARGIN = 6;
    private static final double BLACKOUT_MAX = 40;

    /** A domain that has been cast and announced but has not formed yet. */
    private static final class Pending {
        final Player caster;
        final Spec spec;
        final Location at;
        final double chaos;

        Pending(Player caster, Spec spec, double chaos) {
            this.caster = caster;
            this.spec = spec;
            this.at = caster.getLocation().clone();
            this.chaos = chaos;
        }
    }

    private enum Stage { WINDOW, RESULT, TRANSITION }

    /**
     * Domains cast close together (or inside another domain) in one window. Alone, the domain simply forms when the
     * window closes. Two or more (or one cast inside a running domain, the host) clash: whoever had the most chaos
     * wins. The host counts with the chaos its caster had when they expanded it.
     */
    private final class Clash {
        final List<Pending> pending = new ArrayList<>();
        Domain host;
        Stage stage = Stage.WINDOW;
        int left = WINDOW_TICKS;
        ClashBlackout blackout;
        Pending winner;                 // null while the host is winning
        final Map<UUID, com.hfturay.battleplugin.stunservice.Stun> holds = new HashMap<>();

        boolean isClash() {
            return pending.size() + (host != null ? 1 : 0) >= 2;
        }

        Location center() {
            return host != null ? host.anchor() : pending.get(0).at;
        }

        double reach() {
            double biggest = host != null ? host.spec.radius() : 0;
            for (Pending p : pending) {
                biggest = Math.max(biggest, p.spec.radius() + p.at.distance(center()));
            }
            return Math.min(BLACKOUT_MAX, biggest + BLACKOUT_MARGIN);
        }
    }

    private final List<Clash> clashes = new ArrayList<>();
    private BukkitTask clashTask;

    /** True if this player has a domain up or announced. */
    public boolean isActive(UUID caster) {
        if (active.containsKey(caster)) {
            return true;
        }
        for (Clash clash : clashes) {
            for (Pending p : clash.pending) {
                if (p.caster.getUniqueId().equals(caster)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Casts a domain. It is announced ("Domain Expansion: name") and forms WINDOW_TICKS later, unless it clashes:
     * with another domain announced close by in that window, or with the running domain it was cast inside. chaos is
     * how much chaos the caster had when they cast it (it decides clashes). Returns false if they already have one.
     */
    public boolean cast(Player caster, Spec spec, double chaos) {
        if (isActive(caster.getUniqueId())) {
            return false;
        }
        Pending pending = new Pending(caster, spec, chaos);

        Clash clash = null;
        for (Clash open : clashes) {
            if (open.stage == Stage.WINDOW && joins(open, pending)) {
                clash = open;
                break;
            }
        }
        if (clash == null) {
            clash = new Clash();
            clash.host = domainAround(pending.at, caster.getUniqueId());
            clashes.add(clash);
        }
        clash.pending.add(pending);
        clash.left = WINDOW_TICKS;                  // a sliding window: every new cast gives everyone else time to answer

        announce(pending, clash.isClash());
        if (clash.isClash()) {
            if (clash.blackout == null) {
                clash.blackout = new ClashBlackout(clash.center(), clash.reach());
            }
        }
        if (clashTask == null) {
            clashTask = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tickClashes, 1L, 1L);
        }
        return true;
    }

    /** True if this cast belongs to that open window: inside its host, or overlapping one of its domains. */
    private boolean joins(Clash clash, Pending pending) {
        if (clash.host != null && clash.host.contains(pending.at)) {
            return true;
        }
        for (Pending other : clash.pending) {
            if (other.at.getWorld().equals(pending.at.getWorld())
                && other.at.distance(pending.at) <= other.spec.radius() + pending.spec.radius()) {
                return true;
            }
        }
        return false;
    }

    /** The running domain (someone else's) this spot is inside, or null. */
    private Domain domainAround(Location at, UUID notCaster) {
        for (Domain domain : active.values()) {
            if (!domain.caster.getUniqueId().equals(notCaster) && domain.phase != Phase.ENDING && domain.contains(at)) {
                return domain;
            }
        }
        return null;
    }

    /** "Domain Expansion: name" in white on the screen of every player on the server; the sound only nearby. */
    private void announce(Pending pending, boolean clash) {
        Title title = Title.title(
            Component.text("Domain Expansion: " + pending.spec.name(), NamedTextColor.WHITE, TextDecoration.BOLD),
            clash ? Component.text(pending.caster.getName() + " answers. The domains clash!", NamedTextColor.GRAY)
                  : Component.text(pending.caster.getName(), NamedTextColor.GRAY),
            Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(WINDOW_TICKS * 50L), Duration.ofMillis(300)));
        double reach = pending.spec.radius() * 2 + 10;
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.showTitle(title);
            if (player.getWorld().equals(pending.at.getWorld())
                && player.getLocation().distanceSquared(pending.at) <= reach * reach) {
                player.playSound(pending.at, Sound.BLOCK_BEACON_POWER_SELECT, SoundCategory.MASTER, 2.0f, clash ? 0.5f : 0.8f);
            }
        }
        if (clash) {
            pending.at.getWorld().playSound(pending.at, Sound.ENTITY_WARDEN_SONIC_BOOM, SoundCategory.MASTER, 4.0f, 0.6f);
        }
    }

    private void tickClashes() {
        for (Clash clash : new ArrayList<>(clashes)) {
            try {
                tickClash(clash);
            } catch (RuntimeException e) {
                logger.log(Level.WARNING, "A domain clash failed; dropping it", e);
                closeClash(clash);
            }
        }
        if (clashes.isEmpty() && clashTask != null) {
            clashTask.cancel();
            clashTask = null;
        }
    }

    private void tickClash(Clash clash) {
        if (clash.blackout != null) {
            clash.blackout.tick();
        }
        switch (clash.stage) {
            case WINDOW -> {
                clash.pending.removeIf(p -> !p.caster.isOnline() || p.caster.isDead());
                if (clash.host != null && (clash.host.phase == Phase.ENDING || !active.containsValue(clash.host))) {
                    clash.host = null;
                }
                if (clash.pending.isEmpty()) {
                    closeClash(clash);
                    return;
                }
                if (--clash.left <= 0) {
                    resolve(clash);
                }
            }
            case RESULT -> {
                if (--clash.left <= 0) {
                    afterResult(clash);
                }
            }
            case TRANSITION -> {
                holdInPlace(clash);
                boolean hostGone = clash.host == null || !active.containsValue(clash.host);
                if (hostGone || --clash.left <= 0) {
                    if (!hostGone) {
                        finish(clash.host);
                    }
                    Pending winner = clash.winner;
                    closeClash(clash);
                    form(winner);
                }
            }
        }
    }

    /** The window has closed. Alone, the domain forms. In a clash, the most chaos wins. */
    private void resolve(Clash clash) {
        if (!clash.isClash()) {
            Pending only = clash.pending.get(0);
            closeClash(clash);
            form(only);
            return;
        }

        // the host (if any) goes first, so it wins a tie; then the casts in the order they came
        double best = clash.host != null ? clash.host.chaos : -1;
        Pending winner = null;
        for (Pending p : clash.pending) {
            if (p.chaos > best) {
                best = p.chaos;
                winner = p;
            }
        }
        clash.winner = winner;
        String name = winner != null ? winner.caster.getName() + "'s " + winner.spec.name()
                                     : clash.host.caster.getName() + "'s " + clash.host.spec.name();
        Title title = Title.title(Component.text(name, NamedTextColor.WHITE, TextDecoration.BOLD),
            Component.text("wins the clash", NamedTextColor.GRAY),
            Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(RESULT_TICKS * 50L), Duration.ofMillis(300)));
        for (Player viewer : clash.blackout.viewers()) {
            viewer.showTitle(title);
            viewer.playSound(viewer.getLocation(), Sound.ENTITY_WITHER_SPAWN, SoundCategory.MASTER, 1.5f, 0.8f);
        }
        for (Pending p : clash.pending) {
            if (p != winner && p.caster.isOnline()) {
                p.caster.sendActionBar(Component.text("Your domain was overpowered", NamedTextColor.RED));
            }
        }
        clash.stage = Stage.RESULT;
        clash.left = RESULT_TICKS;
    }

    /** The result has been shown. The world comes back; then the winner forms, over a host that lost if need be. */
    private void afterResult(Clash clash) {
        if (clash.blackout != null) {
            clash.blackout.end();
            clash.blackout = null;
        }
        if (clash.winner == null) {
            closeClash(clash);                  // the host held: it simply carries on
            return;
        }
        if (clash.host == null || !active.containsValue(clash.host)) {
            Pending winner = clash.winner;
            closeClash(clash);
            form(winner);
            return;
        }
        // Overtaken: everyone in the losing domain is held still, silenced and unhurt while it crumbles.
        clash.stage = Stage.TRANSITION;
        clash.left = TRANSITION_MAX_TICKS;
        holdInPlace(clash);
        beginEnding(clash.host);
    }

    /** During a takeover: everyone in the losing domain (and the winner) is stunned, silenced and invulnerable. */
    private void holdInPlace(Clash clash) {
        List<Player> held = new ArrayList<>(clash.host != null ? clash.host.caughtPlayers() : List.of());
        if (clash.winner != null && clash.winner.caster.isOnline() && !held.contains(clash.winner.caster)) {
            held.add(clash.winner.caster);
        }
        for (Player player : held) {
            UUID id = player.getUniqueId();
            BattlePlugin.getInstance().getSilenceService().silence(id, 3, clash);
            BattlePlugin.getInstance().getImmunityService().grant(id, 3, clash);
            if (!clash.holds.containsKey(id)) {
                com.hfturay.battleplugin.stunservice.Stun stun = new com.hfturay.battleplugin.stunservice.Stun(player, TRANSITION_MAX_TICKS + 20);
                stun.lockX = true;
                stun.lockY = true;
                stun.lockZ = true;
                stun.showSparks = false;
                BattlePlugin.getInstance().getStunService().add(player, stun);
                clash.holds.put(id, stun);
            }
        }
    }

    /** Takes back everything the clash did, and forgets it. */
    private void closeClash(Clash clash) {
        clashes.remove(clash);
        if (clash.blackout != null) {
            clash.blackout.end();
            clash.blackout = null;
        }
        for (Map.Entry<UUID, com.hfturay.battleplugin.stunservice.Stun> hold : clash.holds.entrySet()) {
            BattlePlugin.getInstance().getStunService().remove(hold.getValue());
            BattlePlugin.getInstance().getSilenceService().release(hold.getKey(), clash);
            BattlePlugin.getInstance().getImmunityService().release(hold.getKey(), clash);
        }
        clash.holds.clear();
    }

    /** The domain forms where it was cast. */
    private void form(Pending pending) {
        if (pending == null || !pending.caster.isOnline() || pending.caster.isDead()) {
            return;
        }
        start(pending.caster, pending.spec, pending.at, pending.chaos);
    }

    // ============================================================================================ keeping people in

    /** A caught player may not teleport out of a domain (abilities, ender pearls ...): the teleport is cancelled. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.getCause() == PlayerTeleportEvent.TeleportCause.COMMAND
            || event.getCause() == PlayerTeleportEvent.TeleportCause.SPECTATE) {
            return;                                     // admins, and the cutscene camera
        }
        Player player = event.getPlayer();
        Domain domain = holding(player);
        if (domain == null || event.getTo() == null) {
            return;
        }
        if (domain.contains(event.getFrom()) && !domain.contains(event.getTo())) {
            event.setCancelled(true);
            player.sendActionBar(Component.text("The domain will not let you leave", NamedTextColor.DARK_PURPLE));
        }
    }

    /** ... nor walk, fly or be thrown out of it: they are kept inside the wall. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location to = event.getTo();
        if (to == null || (to.getBlockX() == event.getFrom().getBlockX() && to.getBlockY() == event.getFrom().getBlockY()
            && to.getBlockZ() == event.getFrom().getBlockZ())) {
            return;
        }
        Player player = event.getPlayer();
        Domain domain = holding(player);
        if (domain == null || domain.contains(to)) {
            return;
        }
        if (domain.contains(event.getFrom())) {
            event.setTo(event.getFrom());
        } else {
            event.setTo(domain.pullInside(to));
        }
    }

    /**
     * A caught player who dies is out of the domain for good: it no longer pulls them back in after they respawn, and
     * its silence on them is lifted. (The caster dying ends the domain anyway.)
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(org.bukkit.event.entity.PlayerDeathEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        for (Domain domain : active.values()) {
            if (domain.caught.contains(id) && !domain.caster.getUniqueId().equals(id)) {
                domain.released.add(id);
                BattlePlugin.getInstance().getSilenceService().release(id, domain);
            }
        }
    }

    /** The domain this player is caught in and kept inside right now, or null. */
    private Domain holding(Player player) {
        if (player.getGameMode() == GameMode.SPECTATOR || player.isDead()) {
            return null;
        }
        for (Domain domain : active.values()) {
            if (domain.phase != Phase.ENDING && domain.caught.contains(player.getUniqueId())
                && !domain.released.contains(player.getUniqueId())
                && domain.world().equals(player.getWorld())) {
                return domain;
            }
        }
        return null;
    }

    /** Forms a domain where it was cast (the window is over and it won). Returns false if they already have one. */
    private boolean start(Player caster, Spec spec, Location at, double chaos) {
        if (active.containsKey(caster.getUniqueId())) {
            return false;
        }
        Domain domain = new Domain(caster, spec, at, chaos);
        active.put(caster.getUniqueId(), domain);

        // who is caught: everyone inside the radius right now
        World world = domain.world();
        for (Player player : world.getPlayers()) {
            if (player.getLocation().distanceSquared(domain.center) <= spec.radius() * spec.radius()) {
                domain.caught.add(player.getUniqueId());
            }
        }
        domain.caught.add(caster.getUniqueId());

        // the floor grows out from the caster as a circle; the wall and roof appear in random order
        int floorY = domain.center.getBlockY() - 1;
        for (BlockPos pos : shell(domain)) {
            (pos.y() == floorY ? domain.floor : domain.remaining).add(pos);
        }
        domain.floor.sort(java.util.Comparator.comparingInt(pos -> flatDistanceSq(domain, pos)));
        Collections.shuffle(domain.remaining, ThreadLocalRandom.current());
        domain.perTick = Math.max(1, (int) Math.ceil(domain.remaining.size() / (double) Math.max(1, spec.formTicks())));

        // everything inside the dome is turned to air as it forms, and put back when the domain ends
        domain.clearing.addAll(interior(domain));
        Collections.shuffle(domain.clearing, ThreadLocalRandom.current());
        domain.clearPerTick = Math.max(1, (int) Math.ceil(domain.clearing.size() / (double) Math.max(1, spec.formTicks())));

        // effects that last until the domain ends (plus a margin for the scene); ending clears them
        int total = spec.formTicks() + sceneTicks(spec) + spec.durationTicks() + SCENE_MARGIN_TICKS;
        for (UUID id : domain.caught) {
            Player player = Bukkit.getPlayer(id);
            if (player == null) {
                continue;
            }
            domain.nightVision.put(id, com.hfturay.battleplugin.combatservice.PotionGrant.give(player,
                new PotionEffect(PotionEffectType.NIGHT_VISION, total, spec.nightVisionAmplifier(), false, false, false)));
            if (!id.equals(caster.getUniqueId()) && (spec.behavior() == null || spec.behavior().silencesCaught())) {
                BattlePlugin.getInstance().getSilenceService().silence(id, total, domain);
            }
        }

        world.playSound(domain.center, Sound.ENTITY_WARDEN_EMERGE, SoundCategory.MASTER, 4.0f, 0.6f);
        hook(domain, b -> b.onCast(domain));
        domain.task = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> tick(domain), 1L, 1L);
        return true;
    }

    private static int sceneTicks(Spec spec) {
        Scene scene = spec.scene() == null ? null : spec.scene().get();
        return scene == null ? 0 : scene.totalTicks();
    }

    /**
     * Every solid or liquid block inside the dome (above the floor, inside the wall): terrain, trees, water, plants.
     * Blocks that hold things (chests, furnaces, signs ...) are left alone, because turning them to air and back would
     * lose what is stored in them.
     */
    private List<BlockPos> interior(Domain domain) {
        World world = domain.world();
        int cx = domain.center.getBlockX();
        int cy = domain.center.getBlockY();
        int cz = domain.center.getBlockZ();
        int reach = (int) Math.ceil(domain.spec.radius()) + 1;
        double inner = domain.spec.radius() - domain.spec.thickness();
        double innerSq = inner * inner;

        List<BlockPos> blocks = new ArrayList<>();
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                for (int dy = 0; dy <= reach; dy++) {
                    if (dx * dx + dy * dy + dz * dz > innerSq) {
                        continue;
                    }
                    Block block = world.getBlockAt(cx + dx, cy + dy, cz + dz);
                    if (block.getType().isAir() || block.getState(false) instanceof org.bukkit.block.TileState) {
                        continue;
                    }
                    blocks.add(BlockPos.of(block));
                }
            }
        }
        return blocks;
    }

    /** Every block position of the dome: a one-block floor, and the top half of a hollow sphere. */
    private List<BlockPos> shell(Domain domain) {
        Spec spec = domain.spec;
        World world = domain.world();
        int cx = domain.center.getBlockX();
        int cy = domain.center.getBlockY();
        int cz = domain.center.getBlockZ();
        int reach = (int) Math.ceil(spec.radius()) + 1;
        double inner = spec.radius() - spec.thickness();
        double outerSq = spec.radius() * spec.radius();
        double innerSq = inner * inner;

        // a set, because the floor and the rim of the wall can both want the same block
        Set<BlockPos> shell = new LinkedHashSet<>();

        // the floor: one layer of blocks under the caster's feet, across the whole circle (replacing the ground)
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                if (dx * dx + dz * dz <= outerSq) {
                    shell.add(new BlockPos(world.getUID(), cx + dx, cy - 1, cz + dz));
                }
            }
        }

        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                for (int dy = -RIM_DEPTH; dy <= reach; dy++) {
                    double distanceSq = dx * dx + dy * dy + dz * dz;
                    if (distanceSq > outerSq || distanceSq <= innerSq) {
                        continue;
                    }
                    if (dy >= 0) {
                        shell.add(new BlockPos(world.getUID(), cx + dx, cy + dy, cz + dz));
                    } else {
                        Block block = world.getBlockAt(cx + dx, cy + dy, cz + dz);
                        if (!block.getType().isSolid()) {       // below the feet it only fills open air, never digs into ground
                            shell.add(BlockPos.of(block));
                        }
                    }
                }
            }
        }
        return new ArrayList<>(shell);
    }

    private void tick(Domain domain) {
        try {
            domain.age++;
            if (!domain.caster.isOnline() || domain.caster.isDead()) {
                if (domain.phase != Phase.ENDING) {
                    beginEnding(domain);
                }
            }
            switch (domain.phase) {
                case FORMING -> form(domain);
                case SCENE -> watchScene(domain);
                case ACTIVE -> {
                    domain.tick++;
                    paintStep(domain);
                    if (domain.tick >= domain.spec.durationTicks()) {
                        beginEnding(domain);
                    }
                }
                case ENDING -> tearDown(domain);
            }
            if (active.get(domain.caster.getUniqueId()) == domain) {
                hook(domain, b -> b.onTick(domain));
            }
        } catch (RuntimeException e) {
            logger.log(Level.WARNING, "A domain failed; ending it", e);
            finish(domain);
        }
    }

    /** Horizontal distance (squared, in blocks) from the block the caster stood in. */
    private static int flatDistanceSq(Domain domain, BlockPos pos) {
        int dx = pos.x() - domain.center.getBlockX();
        int dz = pos.z() - domain.center.getBlockZ();
        return dx * dx + dz * dz;
    }

    /** Places the blocks, grouped by block so a patterned dome goes down in its own colours. */
    private void placeBatch(Domain domain, List<BlockPos> batch) {
        Map<BlockData, List<BlockPos>> byBlock = new java.util.LinkedHashMap<>();
        for (BlockPos pos : batch) {
            byBlock.computeIfAbsent(blockFor(domain, pos), k -> new ArrayList<>()).add(pos);
        }
        for (Map.Entry<BlockData, List<BlockPos>> group : byBlock.entrySet()) {
            TempBlocks placed = BattlePlugin.getInstance().getTempBlockService().place(group.getValue(), group.getKey(), 0);
            domain.placed.add(placed);
            domain.skin.add(placed);
        }
        domain.shellSpots.addAll(batch);
    }

    /** One slice of a repaint: the new colour goes on top, and once it covers everything the old one is taken away. */
    private void paintStep(Domain domain) {
        if (domain.paint == null) {
            return;
        }
        List<BlockPos> slice = domain.unpainted.subList(0, Math.min(domain.paintPerTick, domain.unpainted.size()));
        Map<BlockData, List<BlockPos>> byBlock = new java.util.LinkedHashMap<>();
        for (BlockPos pos : slice) {
            BlockData data = domain.paint.at(pos.x() - domain.center.getBlockX(), pos.y() - domain.center.getBlockY(),
                pos.z() - domain.center.getBlockZ());
            byBlock.computeIfAbsent(data == null ? domain.data : data, k -> new ArrayList<>()).add(pos);
        }
        slice.clear();
        for (Map.Entry<BlockData, List<BlockPos>> group : byBlock.entrySet()) {
            TempBlocks painted = BattlePlugin.getInstance().getTempBlockService().place(group.getValue(), group.getKey(), 0);
            domain.placed.add(painted);
            domain.skin.add(painted);
        }
        if (domain.unpainted.isEmpty()) {
            domain.paint = null;
            domain.placed.removeAll(new java.util.HashSet<>(domain.oldSkin));
            domain.oldSkin.forEach(TempBlocks::remove);     // covered by the new layer, so nothing changes to look at
            domain.oldSkin.clear();
        }
    }

    /**
     * The floor: a ring further out each tick, all of it within FLOOR_TICKS. Anyone standing at floor height (in the
     * floor layer, or up to a block above it) where it lands is put on top of it and bounced up a little, so nobody
     * ends up under it.
     */
    private void growFloor(Domain domain) {
        if (domain.floor.isEmpty()) {
            return;
        }
        domain.floorTick++;
        double farthest = Math.sqrt(flatDistanceSq(domain, domain.floor.get(domain.floor.size() - 1)));
        double reach = domain.floorTick >= FLOOR_TICKS ? Double.MAX_VALUE : farthest * domain.floorTick / FLOOR_TICKS;
        double reachSq = reach * reach;

        List<BlockPos> ring = new ArrayList<>();
        while (!domain.floor.isEmpty() && flatDistanceSq(domain, domain.floor.get(0)) <= reachSq) {
            ring.add(domain.floor.remove(0));
        }
        if (ring.isEmpty()) {
            return;
        }
        placeBatch(domain, ring);

        World world = domain.world();
        Set<Long> columns = new java.util.HashSet<>();
        for (BlockPos pos : ring) {
            columns.add(((long) pos.x() << 32) ^ (pos.z() & 0xffffffffL));
        }
        double top = domain.center.getBlockY();          // the floor's top surface
        for (Player player : world.getPlayers()) {
            if (player.getGameMode() == GameMode.SPECTATOR || player.isDead()
                || domain.bounced.contains(player.getUniqueId())) {
                continue;
            }
            Location at = player.getLocation();
            if (at.getY() < top - 1 || at.getY() > top + 1
                || !columns.contains(((long) at.getBlockX() << 32) ^ (at.getBlockZ() & 0xffffffffL))) {
                continue;
            }
            domain.bounced.add(player.getUniqueId());
            org.bukkit.util.Vector velocity = player.getVelocity();
            if (at.getY() < top) {                       // inside the floor layer: onto it first
                Location onTop = at.clone();
                onTop.setY(top);
                player.teleport(onTop);
            }
            player.setFallDistance(0);
            player.setVelocity(new org.bukkit.util.Vector(velocity.getX(), FLOOR_BOUNCE, velocity.getZ()));
        }
        if (domain.floorTick % 2 == 1) {
            BlockPos sample = ring.get(ring.size() - 1);
            world.playSound(new Location(world, sample.x() + 0.5, sample.y() + 0.5, sample.z() + 0.5),
                Sound.BLOCK_DEEPSLATE_PLACE, SoundCategory.MASTER, 3.0f, 0.5f);
        }
    }

    private void form(Domain domain) {
        World world = domain.world();
        growFloor(domain);
        int count = Math.min(domain.perTick, domain.remaining.size());
        if (count > 0) {
            List<BlockPos> batch = new ArrayList<>(domain.remaining.subList(0, count));
            domain.remaining.subList(0, count).clear();
            placeBatch(domain, batch);

            BlockPos sample = batch.get(ThreadLocalRandom.current().nextInt(batch.size()));
            Location at = new Location(world, sample.x() + 0.5, sample.y() + 0.5, sample.z() + 0.5);
            world.spawnParticle(Particle.ASH, at, 12, 0.6, 0.6, 0.6, 0.0);
            if (domain.tick % 2 == 0) {
                world.playSound(at, Sound.BLOCK_DEEPSLATE_PLACE, SoundCategory.MASTER, 3.0f, 0.7f);
            }
        }

        int clear = Math.min(domain.clearPerTick, domain.clearing.size());
        if (clear > 0) {
            List<BlockPos> batch = new ArrayList<>(domain.clearing.subList(0, clear));
            domain.clearing.subList(0, clear).clear();
            domain.placed.add(BattlePlugin.getInstance().getTempBlockService().place(batch, domain.air, 0));
        }
        domain.tick++;

        if (domain.floor.isEmpty() && domain.remaining.isEmpty() && domain.clearing.isEmpty()) {
            hook(domain, b -> b.onClosed(domain));
            startScene(domain);
        }
    }

    /** The block for one spot of the dome: the pattern's, or the dome's block. */
    private static BlockData blockFor(Domain domain, BlockPos pos) {
        BlockPattern pattern = domain.spec.pattern();
        if (pattern == null) {
            return domain.data;
        }
        BlockData data = pattern.at(pos.x() - domain.center.getBlockX(), pos.y() - domain.center.getBlockY(),
            pos.z() - domain.center.getBlockZ());
        return data == null ? domain.data : data;
    }

    /** The dome is closed: play the cutscene for everyone caught, then the domain proper begins. */
    private void startScene(Domain domain) {
        domain.phase = Phase.SCENE;
        domain.tick = 0;
        Scene scene = domain.spec.scene() == null ? null : domain.spec.scene().get();
        if (scene == null) {
            enterActive(domain);
            return;
        }
        boolean started = BattlePlugin.getInstance().getCutsceneService().play(scene, domain.anchor, domain.caughtPlayers(), () -> {
            if (domain.phase == Phase.SCENE) {
                enterActive(domain);
            }
        });
        if (!started) {
            enterActive(domain);
        }
    }

    /** While the cutscene plays. If it was cut short (everyone left it) the domain carries on without it. */
    private void watchScene(Domain domain) {
        domain.tick++;
        if (domain.tick < 10) {
            return;
        }
        for (UUID id : domain.caught) {
            if (BattlePlugin.getInstance().getCutsceneService().isWatching(id)) {
                return;
            }
        }
        enterActive(domain);
    }

    private void enterActive(Domain domain) {
        domain.phase = Phase.ACTIVE;
        domain.tick = 0;
        hook(domain, b -> b.onActive(domain));
    }

    private void beginEnding(Domain domain) {
        if (domain.phase == Phase.ENDING) {
            return;
        }
        domain.phase = Phase.ENDING;
        domain.tick = 0;
        BattlePlugin.getInstance().getCutsceneService().cancel(domain.caster.getUniqueId());   // no-op unless mid-scene
        runEndHook(domain);
        Collections.shuffle(domain.placed, ThreadLocalRandom.current());
        domain.perTick = Math.max(1, (int) Math.ceil(domain.placed.size() / (double) TEAR_DOWN_TICKS));
        domain.world().playSound(domain.center, Sound.BLOCK_BEACON_DEACTIVATE, SoundCategory.MASTER, 4.0f, 0.5f);
    }

    private void runEndHook(Domain domain) {
        if (!domain.endHookRun) {
            domain.endHookRun = true;
            hook(domain, b -> b.onEnd(domain));
        }
    }

    private void tearDown(Domain domain) {
        int released = 0;
        while (!domain.placed.isEmpty() && released < domain.perTick) {
            TempBlocks group = domain.placed.remove(domain.placed.size() - 1);
            group.remove();
            released++;
        }
        if (domain.placed.isEmpty()) {
            finish(domain);
        }
    }

    /** Takes away everything the domain gave or did and forgets it. Safe to call twice. */
    private void finish(Domain domain) {
        boolean first = active.remove(domain.caster.getUniqueId(), domain);
        if (domain.task != null) {
            domain.task.cancel();
        }
        runEndHook(domain);
        for (TempBlocks group : domain.placed) {
            group.remove();             // anyone the returning ground closes round is lifted out (SuffocationGuard)
        }
        domain.placed.clear();
        for (UUID id : domain.caught) {
            // only this domain's own silence and night vision: anything else's carries on
            BattlePlugin.getInstance().getSilenceService().release(id, domain);
        }
        for (com.hfturay.battleplugin.combatservice.PotionGrant grant : domain.nightVision.values()) {
            grant.take();
        }
        domain.nightVision.clear();
        if (first) {
            hook(domain, b -> b.onFinished(domain));
        }
    }

    /** Ends this caster's domain early (the dome comes down as usual). Does nothing if they have none. */
    public void end(UUID caster) {
        Domain domain = active.get(caster);
        if (domain != null) {
            beginEnding(domain);
        }
    }

    /** Plugin stop: ends every domain now. */
    public void shutdown() {
        for (Clash clash : new ArrayList<>(clashes)) {
            closeClash(clash);
        }
        if (clashTask != null) {
            clashTask.cancel();
            clashTask = null;
        }
        for (Domain domain : new ArrayList<>(active.values())) {
            finish(domain);
        }
    }

    private void hook(Domain domain, Consumer<Behavior> call) {
        Behavior behavior = domain.spec.behavior();
        if (behavior == null) {
            return;
        }
        try {
            call.accept(behavior);
        } catch (RuntimeException e) {
            logger.log(Level.WARNING, "A hook of the domain '" + domain.spec.name() + "' failed", e);
        }
    }
}
