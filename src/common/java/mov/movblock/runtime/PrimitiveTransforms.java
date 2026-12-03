/*
 * The MIT License
 * Copyright (c) 2015-2024 Richard Greenlees
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package mov.movblock.runtime;

import static org.joml.Matrix4fc.PROPERTY_AFFINE;
import static org.joml.Matrix4fc.PROPERTY_IDENTITY;
import static org.joml.Matrix4fc.PROPERTY_ORTHONORMAL;
import static org.joml.Matrix4fc.PROPERTY_PERSPECTIVE;
import static org.joml.Matrix4fc.PROPERTY_TRANSLATION;

import org.joml.Math;
import org.joml.Matrix4f;

/** JOML 1.10.8 rotationTo/rotate arithmetic with quaternion components kept in locals. */
public final class PrimitiveTransforms {
    private PrimitiveTransforms() {}

    public static Matrix4f rotateTo(
            Matrix4f matrix,
            float fromX,
            float fromY,
            float fromZ,
            float toX,
            float toY,
            float toZ) {
        float fn = Math.invsqrt(Math.fma(fromX, fromX, Math.fma(fromY, fromY, fromZ * fromZ)));
        float tn = Math.invsqrt(Math.fma(toX, toX, Math.fma(toY, toY, toZ * toZ)));
        float fx = fromX * fn, fy = fromY * fn, fz = fromZ * fn;
        float tx = toX * tn, ty = toY * tn, tz = toZ * tn;
        float dot = fx * tx + fy * ty + fz * tz;
        float x, y, z, w;
        if (dot < -1.0f + 1E-6f) {
            x = fy;
            y = -fx;
            z = 0;
            w = 0;
            if (x * x + y * y == 0) {
                x = 0;
                y = fz;
                z = -fy;
            }
        } else {
            float sd2 = Math.sqrt((1.0f + dot) * 2.0f), isd2 = 1.0f / sd2;
            x = (fy * tz - fz * ty) * isd2;
            y = (fz * tx - fx * tz) * isd2;
            z = (fx * ty - fy * tx) * isd2;
            w = sd2 * 0.5f;
            float n = Math.invsqrt(Math.fma(x, x, Math.fma(y, y, Math.fma(z, z, w * w))));
            x *= n;
            y *= n;
            z *= n;
            w *= n;
        }
        return rotate(matrix, x, y, z, w);
    }

    private static Matrix4f rotate(Matrix4f m, float x, float y, float z, float w) {
        int properties = m.properties();
        float w2 = w * w, x2 = x * x, y2 = y * y, z2 = z * z;
        float zw = z * w, dzw = zw + zw, xy = x * y, dxy = xy + xy;
        float xz = x * z, dxz = xz + xz, yw = y * w, dyw = yw + yw;
        float yz = y * z, dyz = yz + yz, xw = x * w, dxw = xw + xw;
        float r00 = w2 + x2 - z2 - y2, r01 = dxy + dzw, r02 = dxz - dyw;
        float r10 = -dzw + dxy, r11 = y2 - z2 + w2 - x2, r12 = dyz + dxw;
        float r20 = dyw + dxz, r21 = dyz - dxw, r22 = z2 - y2 - x2 + w2;
        if ((properties & (PROPERTY_IDENTITY | PROPERTY_TRANSLATION)) != 0) {
            float tx = m.m30(), ty = m.m31(), tz = m.m32(), tw = m.m33();
            int flags =
                    (properties & PROPERTY_IDENTITY) != 0
                            ? PROPERTY_AFFINE | PROPERTY_ORTHONORMAL
                            : properties
                                    & ~(PROPERTY_PERSPECTIVE
                                            | PROPERTY_IDENTITY
                                            | PROPERTY_TRANSLATION);
            return write(
                    m, r00, r01, r02, 0, r10, r11, r12, 0, r20, r21, r22, 0, tx, ty, tz, tw, flags);
        }
        float n00, n01, n02, n03, n10, n11, n12, n13, n20, n21, n22, n23;
        if ((properties & PROPERTY_AFFINE) != 0) {
            n00 = m.m00() * r00 + m.m10() * r01 + m.m20() * r02;
            n01 = m.m01() * r00 + m.m11() * r01 + m.m21() * r02;
            n02 = m.m02() * r00 + m.m12() * r01 + m.m22() * r02;
            n10 = m.m00() * r10 + m.m10() * r11 + m.m20() * r12;
            n11 = m.m01() * r10 + m.m11() * r11 + m.m21() * r12;
            n12 = m.m02() * r10 + m.m12() * r11 + m.m22() * r12;
            n20 = m.m00() * r20 + m.m10() * r21 + m.m20() * r22;
            n21 = m.m01() * r20 + m.m11() * r21 + m.m21() * r22;
            n22 = m.m02() * r20 + m.m12() * r21 + m.m22() * r22;
            n03 = 0;
            n13 = 0;
            n23 = 0;
        } else {
            n00 = Math.fma(m.m00(), r00, Math.fma(m.m10(), r01, m.m20() * r02));
            n01 = Math.fma(m.m01(), r00, Math.fma(m.m11(), r01, m.m21() * r02));
            n02 = Math.fma(m.m02(), r00, Math.fma(m.m12(), r01, m.m22() * r02));
            n03 = Math.fma(m.m03(), r00, Math.fma(m.m13(), r01, m.m23() * r02));
            n10 = Math.fma(m.m00(), r10, Math.fma(m.m10(), r11, m.m20() * r12));
            n11 = Math.fma(m.m01(), r10, Math.fma(m.m11(), r11, m.m21() * r12));
            n12 = Math.fma(m.m02(), r10, Math.fma(m.m12(), r11, m.m22() * r12));
            n13 = Math.fma(m.m03(), r10, Math.fma(m.m13(), r11, m.m23() * r12));
            n20 = Math.fma(m.m00(), r20, Math.fma(m.m10(), r21, m.m20() * r22));
            n21 = Math.fma(m.m01(), r20, Math.fma(m.m11(), r21, m.m21() * r22));
            n22 = Math.fma(m.m02(), r20, Math.fma(m.m12(), r21, m.m22() * r22));
            n23 = Math.fma(m.m03(), r20, Math.fma(m.m13(), r21, m.m23() * r22));
        }
        float tx = m.m30(), ty = m.m31(), tz = m.m32(), tw = m.m33();
        return write(
                m,
                n00,
                n01,
                n02,
                n03,
                n10,
                n11,
                n12,
                n13,
                n20,
                n21,
                n22,
                n23,
                tx,
                ty,
                tz,
                tw,
                properties & ~(PROPERTY_PERSPECTIVE | PROPERTY_IDENTITY | PROPERTY_TRANSLATION));
    }

    private static Matrix4f write(
            Matrix4f m,
            float m00,
            float m01,
            float m02,
            float m03,
            float m10,
            float m11,
            float m12,
            float m13,
            float m20,
            float m21,
            float m22,
            float m23,
            float m30,
            float m31,
            float m32,
            float m33,
            int flags) {
        // Flags are already known; Matrix4f.set would scan the components only to discard its
        // result.
        return m.m00(m00)
                .m01(m01)
                .m02(m02)
                .m03(m03)
                .m10(m10)
                .m11(m11)
                .m12(m12)
                .m13(m13)
                .m20(m20)
                .m21(m21)
                .m22(m22)
                .m23(m23)
                .m30(m30)
                .m31(m31)
                .m32(m32)
                .m33(m33)
                .assume(flags);
    }
}
