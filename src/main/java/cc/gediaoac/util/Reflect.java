package cc.gediaoac.util;

import net.minecraft.server.v1_8_R3.BlockPosition;
import net.minecraft.server.v1_8_R3.PacketPlayInBlockPlace;
import net.minecraft.server.v1_8_R3.PacketPlayInUseEntity;
import net.minecraft.server.v1_8_R3.PacketPlayOutEntityVelocity;
import net.minecraft.server.v1_8_R3.PacketPlayOutPosition;

import java.lang.reflect.Field;
import java.util.Set;

/**
 * 1.8.8 packet internals that have no public getters. Fields are resolved once.
 */
public final class Reflect {

    private static final Field USE_ENTITY_ID;
    private static final Field PLACE_POSITION;
    private static final Field PLACE_FACE;
    private static final Field VELOCITY_ID;
    private static final Field VELOCITY_X;
    private static final Field VELOCITY_Y;
    private static final Field VELOCITY_Z;
    private static final Field POS_X;
    private static final Field POS_Y;
    private static final Field POS_Z;
    private static final Field POS_FLAGS;

    static {
        USE_ENTITY_ID = field(PacketPlayInUseEntity.class, "a");
        PLACE_POSITION = field(PacketPlayInBlockPlace.class, "b");
        PLACE_FACE = field(PacketPlayInBlockPlace.class, "c");
        VELOCITY_ID = field(PacketPlayOutEntityVelocity.class, "a");
        VELOCITY_X = field(PacketPlayOutEntityVelocity.class, "b");
        VELOCITY_Y = field(PacketPlayOutEntityVelocity.class, "c");
        VELOCITY_Z = field(PacketPlayOutEntityVelocity.class, "d");
        POS_X = field(PacketPlayOutPosition.class, "a");
        POS_Y = field(PacketPlayOutPosition.class, "b");
        POS_Z = field(PacketPlayOutPosition.class, "c");
        POS_FLAGS = field(PacketPlayOutPosition.class, "f");
    }

    private Reflect() {
    }

    private static Field field(Class<?> owner, String name) {
        try {
            Field f = owner.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (Throwable t) {
            throw new ExceptionInInitializerError(t);
        }
    }

    public static int useEntityId(PacketPlayInUseEntity packet) {
        try {
            return USE_ENTITY_ID.getInt(packet);
        } catch (Throwable t) {
            return Integer.MIN_VALUE;
        }
    }

    public static BlockPosition blockPlacePosition(PacketPlayInBlockPlace packet) {
        try {
            return (BlockPosition) PLACE_POSITION.get(packet);
        } catch (Throwable t) {
            return null;
        }
    }

    public static int blockPlaceFace(PacketPlayInBlockPlace packet) {
        try {
            return PLACE_FACE.getInt(packet);
        } catch (Throwable t) {
            return -1;
        }
    }

    public static int velocityEntityId(PacketPlayOutEntityVelocity packet) {
        try {
            return VELOCITY_ID.getInt(packet);
        } catch (Throwable t) {
            return Integer.MIN_VALUE;
        }
    }

    /** @return {vx, vy, vz} in blocks/tick, or null. */
    public static double[] velocity(PacketPlayOutEntityVelocity packet) {
        try {
            return new double[]{
                    VELOCITY_X.getInt(packet) / 8000.0D,
                    VELOCITY_Y.getInt(packet) / 8000.0D,
                    VELOCITY_Z.getInt(packet) / 8000.0D
            };
        } catch (Throwable t) {
            return null;
        }
    }

    /** @return {x, y, z} of a position packet, or null. */
    public static double[] position(PacketPlayOutPosition packet) {
        try {
            return new double[]{
                    POS_X.getDouble(packet),
                    POS_Y.getDouble(packet),
                    POS_Z.getDouble(packet)
            };
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean hasRelativePosition(PacketPlayOutPosition packet) {
        try {
            Object flagsObj = POS_FLAGS.get(packet);
            if (!(flagsObj instanceof Set)) return false;
            Set<?> flags = (Set<?>) flagsObj;
            for (Object o : flags) {
                String n = String.valueOf(o);
                if ("X".equals(n) || "Y".equals(n) || "Z".equals(n)) return true;
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }
}
