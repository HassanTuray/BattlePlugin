package com.hfturay.battleplugin.domainservice.seattlemist;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import com.hfturay.battleplugin.cutsceneservice.CameraPath;
import com.hfturay.battleplugin.cutsceneservice.Scene;
import com.hfturay.battleplugin.cutsceneservice.Scenes;
import com.hfturay.battleplugin.domainservice.DomainService.Behavior;
import com.hfturay.battleplugin.domainservice.DomainService.Domain;
import com.hfturay.battleplugin.domainservice.DomainService.Phase;
import com.hfturay.battleplugin.shikigamiservice.BrainShikigami;
import com.hfturay.battleplugin.targetingservice.Targets;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.title.Title;

/**
 * Domain: Seattle Mist. Once the dome closes, a cutscene holds the camera still, high up near the dome's back wall and
 * looking at the middle, while a mist rises until the camera can barely see; then "The Mist is Here" appears in black.
 * The mist stays over everyone in the dome for the rest of the domain, and the Mist Stalker is let loose in it.
 *
 * The mist is drawn by the MistFog resource pack (resourcepack/mistfog: a shader that replaces the game's fog). The
 * server switches it on for one player by telling only that player's game that they (or, in the cutscene, the camera
 * they look through) have Blindness. The shader recognises blindness's fog and draws white mist instead, as thick as
 * the ticks of blindness left say: n ticks (up to 20) is n / 20 of full thickness. A fresh count is sent every tick,
 * always even (the shader reads 2k and 2k - 1 the same, so the mist does not flicker). The server never applies the
 * blindness itself, and takes it off each player's game when they leave the dome or the domain ends.
 *
 * The chosen one: when the domain begins, one living thing in the dome (a player or a mob) is picked at random, and the
 * Mist Stalker hunts only it. If it is a player, only they can see the stalker (everyone else has it hidden: the mob,
 * its model and its sounds); if it is a mob, no player can see it at all. When the chosen one dies, leaves the dome or
 * logs off, another is picked from whatever is left, so there is never more than one at a time. With nothing left to
 * choose, the stalker is hidden from everyone.
 *
 * One of these is made for every cast, with the numbers read from abilities.yml at that moment.
 */
public final class SeattleMistEffects implements Behavior {

    /**
     * The numbers. thickness: how thick the mist is during the domain (0 = none, 1 = the thickest the pack draws, where
     * anything 10 blocks away is gone). casterMist: how much of that mist the caster sees (0 = none, they see clearly, as
     * in the cutscene too; 1 = the same as everyone; in between = that fraction of it). huntsCaster: true puts the
     * caster in the draw for the chosen one too (for testing).
     */
    public record Settings(double thickness, double casterMist, boolean huntsCaster) { }

    /**
     * Lets the Mist Stalker loose at a spot, hunting whoever the given supplier says is the chosen one right now
     * (SeattleMist knows how to make one).
     */
    @FunctionalInterface
    public interface StalkerMaker {
        BrainShikigami release(Location where, Supplier<LivingEntity> chosen);
    }

    /** How often everyone's view of the stalker is checked again (players arriving, the chosen one changing). */
    private static final int VISIBILITY_TICKS = 10;

    /** The cutscene: the mist rises over MIST_TICKS, then the words appear; the scene ends at SCENE_TICKS. */
    private static final int MIST_TICKS = 160;
    private static final int WORDS_TICK = 165;
    private static final int SCENE_TICKS = 230;
    /** Blindness ticks for full thickness (the game treats 20 or more as fully blind). */
    private static final int FULL = 20;

    /**
     * "THE MIST IS HERE": black, bold, in capitals, with a space between letters (three between words) so they do not
     * run together, and no text shadow (a title always gets one, and a dark shadow under black letters smudges them).
     * The shadow is switched off by giving it a see-through colour, shadow_color 0, which Minecraft 1.21.4 and later
     * understand. The plugin is built against an older API with no way to say that, so the words are written in
     * Minecraft's own text format and read by the server, whose newer Adventure library knows shadow_color.
     */
    private static final Component WORDS = words(spaced("THE MIST IS HERE"));

    /** The words without a shadow, or (if the server cannot read that) plain black bold words with one. */
    private static Component words(String text) {
        try {
            return GsonComponentSerializer.gson().deserialize(
                "{\"text\":\"" + text + "\",\"color\":\"black\",\"bold\":true,\"shadow_color\":0}");
        } catch (RuntimeException e) {
            return Component.text(text, NamedTextColor.BLACK, TextDecoration.BOLD);
        }
    }

    /** One space between letters and three between words: "T h e   M i s t". */
    private static String spaced(String words) {
        StringBuilder out = new StringBuilder();
        for (String word : words.split(" ")) {
            if (out.length() > 0) {
                out.append("   ");
            }
            out.append(String.join(" ", word.split("")));
        }
        return out.toString();
    }

    private final Settings settings;
    private final StalkerMaker stalker;

    /** Those caught can still use their abilities in the mist (the mist and the Stalker are the threat). */
    @Override
    public boolean silencesCaught() {
        return false;
    }

    private Domain domain;
    /** Everyone whose game currently has the mist switched on. */
    private final Set<UUID> misted = new HashSet<>();
    private BrainShikigami released;
    /** The one thing (player or mob) the stalker hunts, or null; if it is a player, the only one who can see it. */
    private UUID chosen;

    public SeattleMistEffects(Settings settings, StalkerMaker stalker) {
        this.settings = settings;
        this.stalker = stalker;
    }

    /** The chosen one, if it is still around; the stalker asks this every time it picks its target. */
    public LivingEntity chosen() {
        return chosen != null && Bukkit.getEntity(chosen) instanceof LivingEntity living ? living : null;
    }

    // ---- the cutscene ----

    /**
     * About 11 seconds. The camera does not move: it stays near the back wall of the dome, high up, looking down at the
     * middle so most of the dome can be seen. It is a living camera, so it can carry the mist: every tick the mist is
     * set a little thicker, from none to full over MIST_TICKS, then the words appear.
     */
    public Scene scene(double radius) {
        double back = radius * 0.7;
        double up = radius * 0.45;
        double pitch = Scenes.lookAt(up, 1.2, back);
        // the same spot at the start and the end: the camera holds still
        CameraPath still = new CameraPath(List.of(
            new CameraPath.Keyframe(0, up, -back, 0, pitch, SCENE_TICKS, CameraPath.Easing.LINEAR),
            new CameraPath.Keyframe(0, up, -back, 0, pitch, 1, CameraPath.Easing.LINEAR)));

        Scene.Builder scene = Scene.builder("seattle-mist", still)
            .livingCamera()
            .at(0, ctx -> Scenes.sound(ctx.viewers(), Sound.AMBIENT_CAVE, 0.6f));
        for (int tick = 0; tick <= SCENE_TICKS; tick++) {
            double thickness = Math.min(1.0, tick / (double) MIST_TICKS);
            scene.at(tick, ctx -> {
                for (Player viewer : ctx.viewers()) {
                    boolean caster = domain != null && viewer.getUniqueId().equals(domain.caster().getUniqueId());
                    // the caster sees the whole scene, with as much of the mist as casterMist says
                    double seen = caster ? thickness * settings.casterMist() : thickness;
                    if (seen > 0) {
                        mist(viewer, ctx.cameraEntity(), seen);
                    }
                }
            });
        }
        scene.at(WORDS_TICK, ctx -> {
            Title words = Title.title(WORDS, Component.empty(),
                Title.Times.times(Duration.ofMillis(600), Duration.ofSeconds(3), Duration.ofMillis(1200)));
            for (Player viewer : ctx.viewers()) {
                viewer.showTitle(words);
            }
            Scenes.sound(ctx.viewers(), Sound.BLOCK_BELL_RESONATE, 0.5f);
        });
        return scene.build();
    }

    // ---- the mist ----

    /** Shows this viewer the mist, this thick (0 to 1), when looking through `through` (themselves, or a camera). */
    private static void mist(Player viewer, Entity through, double thickness) {
        if (!(through instanceof LivingEntity living) || !viewer.isOnline()) {
            return;
        }
        // an even number of ticks, at least 2 (see the class comment)
        int ticks = Math.max(2, 2 * (int) Math.round(thickness * FULL / 2));
        viewer.sendPotionEffectChange(living, new PotionEffect(PotionEffectType.BLINDNESS, ticks, 0, false, false, false));
    }

    /** Switches the mist off for this player (their own game's idea of their blindness goes back to the truth). */
    private static void clear(Player player) {
        player.sendPotionEffectChangeRemove(player, PotionEffectType.BLINDNESS);
        PotionEffect real = player.getPotionEffect(PotionEffectType.BLINDNESS);
        if (real != null) {
            player.sendPotionEffectChange(player, real);
        }
    }

    private boolean isInDome(Entity entity) {
        if (!entity.getWorld().equals(domain.world())) {
            return false;
        }
        Location center = domain.center().add(0.5, 0, 0.5);
        double radius = domain.spec().radius();
        double dy = entity.getLocation().getY() - center.getY();
        return dy >= -1 && entity.getLocation().distanceSquared(center) <= radius * radius;
    }

    // ---- hooks ----

    @Override
    public void onCast(Domain d) {
        this.domain = d;
        d.world().playSound(d.center(), Sound.WEATHER_RAIN_ABOVE, SoundCategory.MASTER, 2.0f, 0.5f);
    }

    // ---- the chosen one ----

    /**
     * What may be chosen: every living thing inside the dome that the caster's shikigami may attack (players and mobs,
     * including other players' shikigami; never the stalker or the caster's own), alive and not spectating. The caster
     * is added only if huntsCaster.
     */
    private List<LivingEntity> candidates(Domain d) {
        List<LivingEntity> candidates = new ArrayList<>();
        Player caster = d.caster();
        double radius = d.spec().radius();
        for (LivingEntity living : d.world().getNearbyLivingEntities(d.center().add(0.5, 0, 0.5), radius)) {
            if (living.isDead() || !isInDome(living)) {
                continue;
            }
            if (living.equals(caster)) {
                if (settings.huntsCaster() && caster.getGameMode() != GameMode.SPECTATOR) {
                    candidates.add(living);
                }
                continue;
            }
            if (Targets.isTargetable(caster.getUniqueId(), living)) {
                candidates.add(living);
            }
        }
        return candidates;
    }

    /**
     * Keeps the chosen one while it is still a candidate; otherwise picks another at random from what is left (or
     * nothing). When it changes, the stalker is shown to the new one (if a player) and hidden from everyone else.
     */
    private void choose(Domain d) {
        List<LivingEntity> candidates = candidates(d);
        LivingEntity current = chosen();
        if (current != null && candidates.contains(current)) {
            return;
        }
        UUID before = chosen;
        LivingEntity next = candidates.isEmpty() ? null : candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
        chosen = next == null ? null : next.getUniqueId();
        if (Objects.equals(before, chosen)) {
            return;
        }
        if (next instanceof Player player) {
            // only they hear that something has noticed them
            player.playSound(player.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, SoundCategory.HOSTILE, 1.0f, 0.6f);
            player.playSound(player.getLocation(), Sound.AMBIENT_CAVE, SoundCategory.HOSTILE, 1.0f, 0.5f);
        }
        showStalkerToChosen(d);
    }

    /**
     * Only the chosen player and the caster (its owner, always) see the stalker; it is hidden from every other player
     * in the world.
     */
    private void showStalkerToChosen(Domain d) {
        if (released == null || !released.mob().isValid()) {
            return;
        }
        UUID caster = d.caster().getUniqueId();
        for (Player player : d.world().getPlayers()) {
            UUID id = player.getUniqueId();
            released.body().setVisibleTo(player, id.equals(chosen) || id.equals(caster));
        }
    }

    @Override
    public void onActive(Domain d) {
        released = stalker.release(d.center().add(0.5, 0, 0.5), this::chosen);
        choose(d);
        showStalkerToChosen(d);         // hidden from everyone else from its first tick, even with nobody chosen
    }

    /**
     * During the domain: the chosen one (picked again if they are gone) and who can see the stalker; the mist over
     * everyone in the dome (the caster as much as casterMist says, none by default), and off for anyone who left.
     */
    @Override
    public void onTick(Domain d) {
        if (d.phase() != Phase.ACTIVE) {
            return;
        }
        choose(d);
        if (d.phaseTicks() % VISIBILITY_TICKS == 0) {
            showStalkerToChosen(d);     // catches players who arrived since
        }

        Set<UUID> inside = new HashSet<>();
        for (Player player : d.world().getPlayers()) {
            boolean caster = player.getUniqueId().equals(d.caster().getUniqueId());
            double seen = caster ? settings.thickness() * settings.casterMist() : settings.thickness();
            if (seen <= 0 || !isInDome(player)) {
                continue;
            }
            inside.add(player.getUniqueId());
            mist(player, player, seen);
        }
        for (UUID id : misted) {
            Player player = Bukkit.getPlayer(id);
            if (!inside.contains(id) && player != null) {
                clear(player);
            }
        }
        misted.clear();
        misted.addAll(inside);
    }

    @Override
    public void onEnd(Domain d) {
        if (released != null) {
            released.kill();                // it fades with the mist
            released = null;
        }
        chosen = null;
        clearAll();
    }

    @Override
    public void onFinished(Domain d) {
        clearAll();
    }

    private void clearAll() {
        for (UUID id : misted) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                clear(player);
            }
        }
        misted.clear();
    }
}
