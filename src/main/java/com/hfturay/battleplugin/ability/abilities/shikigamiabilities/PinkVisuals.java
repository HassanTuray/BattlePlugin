package com.hfturay.battleplugin.ability.abilities.shikigamiabilities;

import org.bukkit.Material;

import com.hfturay.battleplugin.visualservice.BlockModel;
import com.hfturay.battleplugin.visualservice.VisualSpec;

/** Pink!'s block-based effects, one constant per effect. Its particle effects are in PinkParticles. */
public final class PinkVisuals {
    private PinkVisuals() {}

    /** How far above the bomb's middle the tip of the fuse is, before scaling; PinkParticles puts the flame there. */
    public static final double FUSE_TIP = 0.38;
    /** The thrown bomb: about 1.1 blocks across, big enough for its face to read. */
    static final double BOMB_SCALE = 2.2;
    /** MichaelBomb's bomb: the same bomb, about 3 blocks across, that Pink! hangs from like a balloon. */
    static final double GIANT_BOMB_SCALE = 6.0;
    /** The ball's radius before scaling (half its widest slab). */
    static final double BALL_RADIUS = 0.25;

    /**
     * Pink!'s bomb: a round white ball with a derpy face on its front (two small black eyes, a wide U of a smile, and
     * two little fangs hanging from it, drawn as black outlines on the white), and a short dark fuse on top. It stays
     * upright (level) and faces the way it is going, so whoever it flies at sees the face. The anchor is the middle of
     * the ball.
     */
    static final VisualSpec BOMB = bomb(BOMB_SCALE);

    /** The gigantic bomb Pink! hangs from for MichaelBomb: the same bomb at GIANT_BOMB_SCALE. */
    static final VisualSpec GIANT_BOMB = bomb(GIANT_BOMB_SCALE);

    /** Where the face sits: just in front of the ball's flat front (the wide slab ends at z = 0.25). */
    private static final double FACE_Z = 0.256;
    private static final double FACE_DEPTH = 0.012;
    /** How thick the smile and the fang outlines are. */
    private static final double LINE = 0.014;

    /** The bomb at this scale. */
    private static VisualSpec bomb(double scale) {
        BlockModel.Builder bomb = bombShape(scale);
        face(bomb);
        return bomb.build();
    }

    /**
     * The ball and its fuse, with no face and not yet built, for a move that puts its own things on the bomb (Sticky
     * Bomb's slime).
     */
    public static BlockModel.Builder bombShape(double scale) {
        BlockModel.Builder bomb = BlockModel.builder().scale(scale).level();

        // the ball: a cube, the same cube tipped 45 degrees each way, and a wide and a tall slab, which read as round
        bomb.part(Material.WHITE_CONCRETE, 0, 0, 0, 0.44, 0.44, 0.44);
        bomb.part(Material.WHITE_CONCRETE, 0, 0, 0, 0.44, 0.44, 0.44, 45);
        bomb.part(Material.WHITE_CONCRETE, 0, 0, 0, 0.44, 0.44, 0.44, 0, 45);
        bomb.part(Material.WHITE_CONCRETE, 0, 0, 0, 0.50, 0.32, 0.50);
        bomb.part(Material.WHITE_CONCRETE, 0, 0, 0, 0.32, 0.50, 0.32);

        // the fuse, leaning a little to one side
        bomb.part(Material.GRAY_CONCRETE, 0.015, 0.335, 0, 0.03, 0.09, 0.03, 0, -20);
        return bomb;
    }

    /** Pink!'s derpy face, on the front of the ball. */
    private static void face(BlockModel.Builder bomb) {
        // the eyes: two small black ovals, set wide
        bomb.part(Material.BLACK_CONCRETE, -0.065, 0.06, FACE_Z, 0.035, 0.06, FACE_DEPTH);
        bomb.part(Material.BLACK_CONCRETE, 0.065, 0.06, FACE_Z, 0.035, 0.06, FACE_DEPTH);

        // the smile: a wide U, lowest in the middle, drawn as short black strokes along the curve
        int strokes = 8;
        double halfWidth = 0.12;
        for (int i = 0; i < strokes; i++) {
            double x0 = -halfWidth + 2 * halfWidth * i / strokes;
            double x1 = -halfWidth + 2 * halfWidth * (i + 1) / strokes;
            line(bomb, x0, smile(x0, halfWidth), x1, smile(x1, halfWidth));
        }

        // the fangs: two small downward points under the smile, either side of the middle, outlined in black
        for (double x : new double[] { -0.045, 0.045 }) {
            double top = smile(x, halfWidth);
            line(bomb, x - 0.016, top, x, top - 0.042);
            line(bomb, x + 0.016, top, x, top - 0.042);
        }
    }

    /** The smile's height at x: a U whose corners are higher than its middle. */
    private static double smile(double x, double halfWidth) {
        double t = x / halfWidth;
        return -0.035 - 0.045 * (1 - t * t);
    }

    /** A thin black stroke on the face from (x0, y0) to (x1, y1), leaned (rolled) to run between them. */
    private static void line(BlockModel.Builder bomb, double x0, double y0, double x1, double y1) {
        double dx = x1 - x0, dy = y1 - y0;
        double length = Math.hypot(dx, dy) + LINE * 0.5;            // a little overlap so the strokes join up
        double roll = Math.toDegrees(Math.atan2(dy, dx));
        bomb.part(Material.BLACK_CONCRETE, (x0 + x1) / 2, (y0 + y1) / 2, FACE_Z + 0.002, length, LINE, FACE_DEPTH, 0, roll);
    }
}
