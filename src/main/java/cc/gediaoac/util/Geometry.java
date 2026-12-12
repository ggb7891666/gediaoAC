package cc.gediaoac.util;

public final class Geometry {

    public static final double PLAYER_WIDTH = 0.6D;
    public static final double PLAYER_HEIGHT = 1.8D;
    /** 1.8 expands entity boxes by 0.1 for picking. */
    public static final double PICK_EXPAND = 0.1D;
    public static final double EYE_HEIGHT = 1.62D;
    public static final double EYE_HEIGHT_SNEAK = 1.54D;

    private Geometry() {
    }

    /** Distance from a point to an axis-aligned box; 0 when inside. */
    public static double pointToBox(double px, double py, double pz,
                                    double minX, double minY, double minZ,
                                    double maxX, double maxY, double maxZ) {
        double dx = Math.max(Math.max(minX - px, 0D), px - maxX);
        double dy = Math.max(Math.max(minY - py, 0D), py - maxY);
        double dz = Math.max(Math.max(minZ - pz, 0D), pz - maxZ);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** Distance from eye to the expanded player box at (x, y, z). */
    public static double eyeToPlayerBox(double eyeX, double eyeY, double eyeZ,
                                        double x, double y, double z) {
        double half = PLAYER_WIDTH / 2D + PICK_EXPAND;
        return pointToBox(eyeX, eyeY, eyeZ,
                x - half, y - PICK_EXPAND, z - half,
                x + half, y + PLAYER_HEIGHT + PICK_EXPAND, z + half);
    }

    public static double horizontal(double dx, double dz) {
        return Math.sqrt(dx * dx + dz * dz);
    }

    public static boolean finite(double... values) {
        for (double v : values) {
            if (Double.isNaN(v) || Double.isInfinite(v)) return false;
        }
        return true;
    }
}
