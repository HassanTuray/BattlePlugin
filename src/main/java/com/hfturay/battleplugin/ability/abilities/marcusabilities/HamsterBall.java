package com.hfturay.battleplugin.ability.abilities.marcusabilities;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * The look of Toil and Trouble: a clear blue plastic ball round the player, with three white seams, that turns as they
 * move so that it rolls along the ground. It is made of display blocks riding on the player, so it never trails behind
 * them however fast they go.
 */
final class HamsterBall {

    private static final int BANDS = 6;
    private static final int AROUND = 12;
    private static final int SEAM_PIECES = 18;
    private static final int TURN_TICKS = 2;
    /** How high above a player's feet a rider sits, which the ball's parts are placed from. */
    private static final double SEAT = 1.8;

    /** One flat piece: where its middle is from the ball's middle, which way it faces, and its size. */
    private record Piece(Vector3f middle, Quaternionf turn, Vector3f size, BlockDisplay display) { }

    private final Player player;
    private final float radius;
    private final List<Piece> pieces = new ArrayList<>();
    private final Quaternionf rolled = new Quaternionf();
    private Location last;
    private int age = 0;

    HamsterBall(Player player, double radius) {
        this.player = player;
        this.radius = (float) radius;
        this.last = player.getLocation();

        // the clear wall: flat panes laid round the ball in bands
        for (int band = 0; band < BANDS; band++) {
            double tall = Math.PI / BANDS;
            double latitude = -Math.PI / 2 + tall * (band + 0.5);
            double wide = 2 * Math.PI / AROUND * Math.cos(latitude);
            for (int i = 0; i < AROUND; i++) {
                double longitude = 2 * Math.PI * i / AROUND;
                add(Material.LIGHT_BLUE_STAINED_GLASS, latitude, longitude,
                    (float) (radius * Math.max(wide, 0.25) * 1.05), (float) (radius * tall * 1.02), 0.02f);
            }
        }
        // three seams, each a ring round the ball, so that its rolling shows
        float length = (float) (2 * Math.PI * radius / SEAM_PIECES * 1.05);
        for (int ring = 0; ring < 3; ring++) {
            for (int i = 0; i < SEAM_PIECES; i++) {
                double angle = 2 * Math.PI * (i + 0.5) / SEAM_PIECES;
                seam(ring, angle, length);
            }
        }
        roll();         // puts every piece in place
    }

    /** The ball's middle is this far above the player's feet: its bottom just at the ground. */
    static double centreAbove(double radius) {
        return radius - 0.1;
    }

    private void add(Material material, double latitude, double longitude, float width, float height, float thick) {
        Vector3f out = new Vector3f((float) (Math.cos(latitude) * Math.sin(longitude)), (float) Math.sin(latitude),
            (float) (Math.cos(latitude) * Math.cos(longitude)));
        // the pane's own z faces out from the ball, its y runs up toward the pole
        Quaternionf turn = new Quaternionf().rotationY((float) longitude).rotateX((float) -latitude);
        pieces.add(new Piece(out.mul(radius), turn, new Vector3f(width, height, thick), spawn(material)));
    }

    private void seam(int ring, double angle, float length) {
        Vector3f out = new Vector3f((float) Math.cos(angle), (float) Math.sin(angle), 0);
        Vector3f along = new Vector3f((float) -Math.sin(angle), (float) Math.cos(angle), 0);
        // the three rings stand at right angles to one another
        Quaternionf stand = switch (ring) {
            case 0 -> new Quaternionf();
            case 1 -> new Quaternionf().rotationY((float) (Math.PI / 2));
            default -> new Quaternionf().rotationX((float) (Math.PI / 2));
        };
        stand.transform(out);
        stand.transform(along);
        // a bar whose x runs along the ring and whose z faces out of the ball
        Quaternionf turn = new Quaternionf().setFromNormalized(new org.joml.Matrix3f(along, new Vector3f(out).cross(along), out));
        pieces.add(new Piece(new Vector3f(out).mul(radius + 0.02f), turn, new Vector3f(length, 0.07f, 0.04f),
            spawn(Material.WHITE_CONCRETE)));
    }

    private BlockDisplay spawn(Material material) {
        Location at = player.getLocation();
        BlockDisplay display = at.getWorld().spawn(new Location(at.getWorld(), at.getX(), at.getY() + SEAT, at.getZ()),
            BlockDisplay.class, entity -> {
                entity.setBlock(material.createBlockData());
                entity.setBrightness(new Display.Brightness(15, 15));
                entity.setInterpolationDuration(TURN_TICKS);
                entity.setViewRange(2f);
                entity.setShadowRadius(0f);
                entity.setPersistent(false);
            });
        player.addPassenger(display);
        return display;
    }

    /** Turns the ball by how far the player has moved since last time, and puts every piece in its new place. */
    void roll() {
        if (age++ % TURN_TICKS != 0) {
            return;
        }
        for (Piece piece : pieces) {
            if (piece.display().isValid() && !player.getPassengers().contains(piece.display())) {
                player.addPassenger(piece.display());       // knocked off by a teleport
            }
        }
        Location now = player.getLocation();
        float dx = 0;
        float dz = 0;
        if (now.getWorld().equals(last.getWorld())) {
            dx = (float) (now.getX() - last.getX());
            dz = (float) (now.getZ() - last.getZ());
        }
        last = now;
        float moved = (float) Math.sqrt(dx * dx + dz * dz);
        if (moved > 0.01f && moved < 8) {
            // about the level axis across the way they move, so the top of the ball goes forward
            rolled.premul(new Quaternionf().rotationAxis(moved / radius, dz / moved, 0, -dx / moved));
        } else if (age > 1) {
            return;         // standing still: nothing turns (the first time round, everything is placed)
        }
        float lift = (float) (centreAbove(radius) - SEAT);
        for (Piece piece : pieces) {
            Quaternionf turn = new Quaternionf(rolled).mul(piece.turn());
            Vector3f middle = rolled.transform(new Vector3f(piece.middle())).add(0, lift, 0);
            Vector3f corner = turn.transform(new Vector3f(piece.size()).mul(0.5f));
            piece.display().setInterpolationDelay(0);
            piece.display().setTransformation(new Transformation(middle.sub(corner), turn, new Vector3f(piece.size()),
                new Quaternionf()));
        }
    }

    void pop() {
        pieces.forEach(piece -> piece.display().remove());
        pieces.clear();
    }
}
