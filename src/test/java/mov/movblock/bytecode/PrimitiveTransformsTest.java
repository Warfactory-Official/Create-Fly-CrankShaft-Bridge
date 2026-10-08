package mov.movblock.bytecode;

import static org.junit.jupiter.api.Assertions.assertEquals;

import mov.movblock.runtime.PrimitiveTransforms;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

class PrimitiveTransformsTest {
    @Test
    void matchesJomlComponentsAndPropertyFlagsAcrossMatrixProfilesAndDirections() {
        Random random = new Random(41);
        List<Matrix4f> matrices =
                List.of(
                        new Matrix4f(),
                        new Matrix4f().translation(2, 3, 4),
                        new Matrix4f().rotationX(.3f).scale(2, 3, 4).translate(5, 6, 7),
                        new Matrix4f().perspective(1.1f, 1.3f, .1f, 500).translate(3, 4, 5));
        for (Matrix4f matrix : matrices) {
            for (int i = 0; i < 160; i++) {
                float fx = random.nextFloat() * 2 - 1,
                        fy = random.nextFloat() * 2 - 1,
                        fz = random.nextFloat() * 2 - 1;
                float tx = random.nextFloat() * 2 - 1,
                        ty = random.nextFloat() * 2 - 1,
                        tz = random.nextFloat() * 2 - 1;
                if (i % 4 == 0) {
                    tx = -fx;
                    ty = -fy;
                    tz = -fz;
                }
                if (i % 4 == 1) {
                    tx = fx;
                    ty = fy;
                    tz = fz;
                }
                Matrix4f expected =
                        new Matrix4f(matrix)
                                .rotate(new Quaternionf().rotationTo(fx, fy, fz, tx, ty, tz));
                Matrix4f actual =
                        PrimitiveTransforms.rotateTo(new Matrix4f(matrix), fx, fy, fz, tx, ty, tz);
                assertEquals(expected.properties(), actual.properties());
                float[] a = expected.get(new float[16]), b = actual.get(new float[16]);
                for (int component = 0; component < 16; component++)
                    assertEquals(
                            Float.floatToIntBits(a[component]),
                            Float.floatToIntBits(b[component]),
                            "component=" + component + " case=" + i);
            }
        }
    }
}
