package com.hfturay.battleplugin.ability.abilities.muhammadabilities;

import java.util.function.Consumer;

import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

import com.hfturay.battleplugin.ability.Ability;
import com.hfturay.battleplugin.ability.Activation;
import com.hfturay.battleplugin.ability.RequiresSettings;
import com.hfturay.battleplugin.ability.abilities.marcusabilities.Hits;
import com.hfturay.battleplugin.battleplayer.BattlePlayer;
import com.hfturay.battleplugin.targetingservice.Targets;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

/**
 * Sonata For The Fallen (replaces Meltdown of Waves): one move that plays three movements in turn.
 *
 *   1. Elegy of Frost: a cone of ice in front of you.
 *   2. Pyroclastic Dirge: a trail of magma shooting out along the ground.
 *   3. Requiem of the Fallen Star: a meteor on the block you aim at.
 *
 * A movement that hits someone moves the Sonata on to the next one, which can be played "cooldown" seconds later. A
 * movement that hits nobody sends it back to the first and puts it on "fail-cooldown" seconds. The third movement
 * always sends it back to the first (after "cooldown" seconds if it hit). The numbers are in abilities.yml.
 *
 * The movements are in ElegyOfFrost, PyroclasticDirge and RequiemOfTheFallenStar; each says whether it landed once it
 * is known (the dirge and the meteor take a moment).
 */
@RequiresSettings({ "cooldown", "fail-cooldown",
    "frost-range", "frost-angle", "frost-damage", "frost-slow-ticks", "frost-slow-amplifier",
    "dirge-length", "dirge-width", "dirge-extend-ticks", "dirge-linger-ticks", "dirge-damage", "dirge-fire-ticks",
    "requiem-range", "requiem-delay-ticks", "requiem-inner-radius", "requiem-inner-damage", "requiem-outer-radius",
    "requiem-outer-damage", "requiem-buff-ticks", "requiem-buff-amplifier" })
public class SonataForTheFallen extends Ability {

    private static final String[] MOVEMENTS = { "Elegy of Frost", "Pyroclastic Dirge", "Requiem of the Fallen Star" };

    /** Which movement is next, counting from 0. */
    private int movement = 0;
    /** A movement has been played and its result is not known yet. */
    private boolean playing = false;

    public SonataForTheFallen(BattlePlayer owner) {
        super(owner);

        name();
    }

    /** A clone's copy would have a Sonata of its own going, so clones leave this move alone. */
    @Override
    public boolean copiedByClones() {
        return false;
    }

    @Override
    protected String blockedReason() {
        return playing ? "The movement is still playing" : null;
    }

    @Override
    protected Activation onActivate() {
        playing = true;
        boolean started = switch (movement) {
            case 0 -> ElegyOfFrost.begin(this, this::resolve);
            case 1 -> PyroclasticDirge.begin(this, this::resolve);
            default -> RequiemOfTheFallenStar.begin(this, this::resolve);
        };
        if (!started) {
            playing = false;
            return Activation.FAILED;       // nothing happened: the movement is still to be played
        }
        return Activation.USED_NO_COOLDOWN;
    }

    /** The movement that was playing has landed (or missed): on to the next, or back to the start. */
    private void resolve(boolean landed) {
        if (!playing) {
            return;
        }
        playing = false;
        String played = MOVEMENTS[movement];
        double seconds;
        if (landed) {
            movement = (movement + 1) % MOVEMENTS.length;
            seconds = setting("cooldown");
            tell(played + " landed" + (movement == 0 ? ". The Sonata starts again." : ". Next: " + MOVEMENTS[movement]),
                NamedTextColor.GREEN);
        } else {
            movement = 0;
            seconds = setting("fail-cooldown");
            tell(played + " missed. The Sonata starts again.", NamedTextColor.RED);
        }
        name();
        com.hfturay.battleplugin.BattlePlugin.getInstance().getCooldownService()
            .start(owner.getPlayer().getUniqueId(), getClass(), (int) Math.round(seconds * 20));
    }

    /** The caster was lost mid-movement (they died): back to the start, with no cooldown. */
    void abandon() {
        playing = false;
        movement = 0;
        name();
    }

    private void name() {
        setDisplayName("Sonata For The Fallen: " + MOVEMENTS[movement] + " (" + (movement + 1) + "/" + MOVEMENTS.length + ")");
    }

    private void tell(String message, NamedTextColor colour) {
        Player player = owner.getPlayer();
        if (player != null && player.isOnline()) {
            player.sendActionBar(Component.text(message, colour, TextDecoration.BOLD));
        }
    }

    // ---- for the movements (they are in this package; setting() is not open to them) ----

    BattlePlayer caster() {
        return owner;
    }

    double number(String key) {
        return setting(key);
    }

    int ticks(String key) {
        return settingInt(key);
    }

    /** Hurts one of the caster's enemies through the pause the game puts after a hit. True if it took the damage. */
    boolean hurt(LivingEntity victim, double amount) {
        return Targets.isTargetable(owner, victim) && Hits.through(owner, victim, amount);
    }
}
