package com.hfturay.battleplugin.domainservice.kaleidoscope;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;

/**
 * Red: the caster regenerates, and giant apples rain down over the whole dome. One that lands on an enemy hurts and
 * stuns them.
 */
final class RedApples implements Stage {

    private static final double GRAVITY = 0.035;
    private static final double TOP_SPEED = 1.1;
    private static final double HIGHEST = 20;

    private static final class Apple {
        final ItemDisplay display;
        final Location at;
        double speed = 0.2;

        Apple(ItemDisplay display, Location at) {
            this.display = display;
            this.at = at;
        }
    }

    private final KaleidoscopeEffects effects;
    private final List<Apple> apples = new ArrayList<>();

    RedApples(KaleidoscopeEffects effects) {
        this.effects = effects;
    }

    @Override
    public void start() {
        KaleidoscopeEffects.afflict(effects.caster(), PotionEffectType.REGENERATION,
            effects.ticks("regen-ticks"), effects.ticks("regen-amplifier"));
    }

    @Override
    public void tick(int tick) {
        // no new apples in the last second and a half, so they have landed by the time the colour changes
        if (tick % Math.max(1, effects.ticks("apple-interval-ticks")) == 0 && effects.ticksLeft() > 30) {
            drop();
        }
        double reach = effects.number("apple-hit-radius");
        Iterator<Apple> falling = apples.iterator();
        while (falling.hasNext()) {
            Apple apple = falling.next();
            double before = apple.at.getY();
            apple.speed = Math.min(TOP_SPEED, apple.speed + GRAVITY);
            apple.at.subtract(0, apple.speed, 0);

            LivingEntity struck = under(apple.at, before, reach);
            boolean landed = apple.at.getY() <= effects.floorY() + 0.4;
            if (struck != null) {
                if (effects.hurt(struck, effects.number("apple-damage"))) {
                    effects.stun(struck, effects.ticks("apple-stun-ticks"));
                }
                effects.sound(apple.at, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.5f, 0.6f);
            }
            if (struck != null || landed || !apple.display.isValid()) {
                splat(apple.at);
                apple.display.remove();
                falling.remove();
            } else {
                apple.display.teleport(apple.at);
            }
        }
    }

    private void drop() {
        Location at = effects.floorSpot(1.5);
        double height = Math.min(HIGHEST, effects.roof(at.getX(), at.getZ()) - 1.5);
        if (height < 3) {
            return;
        }
        at.add(0, height, 0);
        ItemDisplay display = Props.item(at, new ItemStack(Material.APPLE), (float) effects.number("apple-size"),
            Display.Billboard.VERTICAL);
        apples.add(new Apple(display, at));
    }

    /** The enemy the apple passed through on the way from `before` down to where it is now. */
    private LivingEntity under(Location apple, double before, double reach) {
        for (LivingEntity enemy : effects.enemies()) {
            Location feet = enemy.getLocation();
            double dx = feet.getX() - apple.getX();
            double dz = feet.getZ() - apple.getZ();
            if (dx * dx + dz * dz <= reach * reach && apple.getY() <= feet.getY() + enemy.getHeight() + 0.5
                && before >= feet.getY()) {
                return enemy;
            }
        }
        return null;
    }

    private void splat(Location at) {
        effects.world().spawnParticle(Particle.ITEM, at, 14, 0.4, 0.2, 0.4, 0.12, new ItemStack(Material.APPLE));
        effects.sound(at, Sound.BLOCK_WART_BLOCK_BREAK, 0.6f, 0.7f);
    }

    @Override
    public void end() {
        apples.forEach(apple -> apple.display.remove());
        apples.clear();
    }
}
