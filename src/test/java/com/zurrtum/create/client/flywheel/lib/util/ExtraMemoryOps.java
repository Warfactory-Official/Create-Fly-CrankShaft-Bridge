package com.zurrtum.create.client.flywheel.lib.util;

import org.joml.Matrix4fc;
import org.joml.Quaternionfc;
import org.lwjgl.system.MemoryUtil;

public final class ExtraMemoryOps {
    public static void put2x16(long pointer, int value) {
        MemoryUtil.memPutShort(pointer, (short) value);
        MemoryUtil.memPutShort(pointer + 2, (short) (value >>> 16));
    }

    public static void putMatrix4f(long pointer, Matrix4fc value) {
        dev.engine_room.flywheel.lib.util.ExtraMemoryOps.putMatrix4f(pointer, value);
    }

    public static void putQuaternionf(long pointer, Quaternionfc value) {
        dev.engine_room.flywheel.lib.util.ExtraMemoryOps.putQuaternionf(pointer, value);
    }
}
