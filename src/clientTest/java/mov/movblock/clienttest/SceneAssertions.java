package mov.movblock.clienttest;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;

import javax.imageio.ImageIO;

public final class SceneAssertions {
    public static int glMeshDraws;
    public static int vkMeshDraws;

    private SceneAssertions() {}

    public static void resetMeshDraws() {
        glMeshDraws = 0;
        vkMeshDraws = 0;
    }

    public static void assertMeshDraws(String backend) {
        int draws = backend.equals("flywheel:vk_mesh_shader") ? vkMeshDraws : glMeshDraws;
        if (draws == 0) {
            throw new AssertionError("No opaque mesh terrain draws executed on " + backend);
        }
        System.out.println("BRIDGE_MESH_TERRAIN_DRAWS " + backend + " count=" + draws);
    }

    public static void assertNtmBodies(Path screenshot) {
        try {
            BufferedImage image = ImageIO.read(screenshot.toFile());
            if (image.getWidth() != 960 || image.getHeight() != 540) {
                throw new AssertionError("Machine scene requires a 960x540 capture: " + screenshot);
            }
            // Fixed-camera regions cover the baked bases, excluding the moving cog and piston.
            // Require the Stirling's bright frame too: its dark floor shadow survives body removal.
            int stirling = darkPixels(image, 534, 278, 610, 297);
            int stirlingFrame = brightPixels(image, 534, 274, 610, 285);
            int press = darkPixels(image, 676, 246, 706, 275);
            if (stirling < 250 || stirlingFrame < 200 || press < 250) {
                throw new AssertionError(
                        "NTM baked body missing: stirling="
                                + stirling
                                + ", stirlingFrame="
                                + stirlingFrame
                                + ", press="
                                + press
                                + " in "
                                + screenshot);
            }
            System.out.println(
                    "BRIDGE_NTM_BODIES stirling="
                            + stirling
                            + " stirlingFrame="
                            + stirlingFrame
                            + " press="
                            + press);
        } catch (IOException exception) {
            throw new AssertionError("Cannot read machine scene: " + screenshot, exception);
        }
    }

    public static void assertWaterWheels(Path screenshot) {
        try {
            BufferedImage image = ImageIO.read(screenshot.toFile());
            if (image.getWidth() != 960 || image.getHeight() != 540) {
                throw new AssertionError("Wheel scene requires a 960x540 capture: " + screenshot);
            }
            // Spruce-colored pixels separate the six wheels from the gray floor and blue sky.
            int[][] regions = {
                {365, 180, 400, 213}, {460, 180, 500, 213}, {550, 180, 595, 213},
                {310, 210, 395, 310}, {430, 220, 530, 310}, {560, 210, 665, 310}
            };
            for (int i = 0; i < regions.length; i++) {
                int[] region = regions[i];
                int count = 0;
                for (int y = region[1]; y < region[3]; y++) {
                    for (int x = region[0]; x < region[2]; x++) {
                        int rgb = image.getRGB(x, y);
                        int r = (rgb >>> 16) & 255, g = (rgb >>> 8) & 255, b = rgb & 255;
                        if (r > 40 && r > g * 1.15 && r > b * 1.3) count++;
                    }
                }
                if (count < (i < 3 ? 200 : 1000)) {
                    throw new AssertionError(
                            "Wheel geometry missing in region "
                                    + i
                                    + ": "
                                    + count
                                    + " pixels in "
                                    + screenshot);
                }
            }
            System.out.println("BRIDGE_WHEEL_GEOMETRY_PASSED " + screenshot);
        } catch (IOException exception) {
            throw new AssertionError("Cannot read wheel scene: " + screenshot, exception);
        }
    }

    public static void assertHeadlampWall(Path screenshot, boolean visible) {
        try {
            BufferedImage image = ImageIO.read(screenshot.toFile());
            if (image.getWidth() != 960 || image.getHeight() != 540) {
                throw new AssertionError(
                        "Headlamp scene requires a 960x540 capture: " + screenshot);
            }
            int unlitBody = 0, unlitBright = 0, litBright = 0;
            for (int y = 235; y < 315; y++) {
                for (int x = 365; x < 440; x++) {
                    int rgb = image.getRGB(x, y);
                    int r = (rgb >>> 16) & 255, g = (rgb >>> 8) & 255, b = rgb & 255;
                    if (Math.max(r, Math.max(g, b)) > 70) unlitBody++;
                    if (Math.min(r, Math.min(g, b)) > 220) unlitBright++;
                }
                for (int x = 570; x < 655; x++) {
                    int rgb = image.getRGB(x, y);
                    if (((rgb >>> 16) & 255) > 220
                            && ((rgb >>> 8) & 255) > 220
                            && (rgb & 255) > 220) litBright++;
                }
            }
            if (visible
                    ? unlitBody < 1000 || unlitBright > 20 || litBright < 1500
                    : unlitBody > 20 || litBright > 20) {
                throw new AssertionError(
                        "Headlamp visibility mismatch: visible="
                                + visible
                                + " unlitBody="
                                + unlitBody
                                + " unlitBright="
                                + unlitBright
                                + " litBright="
                                + litBright
                                + " in "
                                + screenshot);
            }
            System.out.println(
                    "BRIDGE_HEADLAMP_PIXELS visible="
                            + visible
                            + " unlitBody="
                            + unlitBody
                            + " litBright="
                            + litBright);
        } catch (IOException exception) {
            throw new AssertionError("Cannot read headlamp scene: " + screenshot, exception);
        }
    }

    private static int darkPixels(BufferedImage image, int x0, int y0, int x1, int y1) {
        int count = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int rgb = image.getRGB(x, y);
                if (((rgb >>> 16) & 255) < 64 && ((rgb >>> 8) & 255) < 64 && (rgb & 255) < 64) {
                    count++;
                }
            }
        }
        return count;
    }

    private static int brightPixels(BufferedImage image, int x0, int y0, int x1, int y1) {
        int count = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int rgb = image.getRGB(x, y);
                if (((rgb >>> 16) & 255) >= 120
                        && ((rgb >>> 8) & 255) >= 120
                        && (rgb & 255) >= 120) {
                    count++;
                }
            }
        }
        return count;
    }
}
