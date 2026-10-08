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
