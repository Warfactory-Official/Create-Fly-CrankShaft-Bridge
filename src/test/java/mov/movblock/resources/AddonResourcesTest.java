package mov.movblock.resources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

class AddonResourcesTest {
    @Test
    void keepsTheMainPackFormatInsideItsDeclaredSupportedRange() {
        AddonResources resources = new AddonResources(Map.of("id", "mr_create_saildestroying"));
        byte[] source =
                "{\"pack\":{\"pack_format\":48,\"min_format\":101,\"max_format\":9999,\"description\":\"Sails\"}}"
                        .getBytes(StandardCharsets.UTF_8);
        byte[] rewritten = resources.rewrite("pack.mcmeta", source);
        Map<?, ?> pack =
                (Map<?, ?>)
                        ((Map<?, ?>)
                                        MetadataJson.read(
                                                new String(rewritten, StandardCharsets.UTF_8)))
                                .get("pack");
        assertEquals(101, ((Number) pack.get("pack_format")).intValue());
        assertEquals("Sails", pack.get("description"));
        assertSame(rewritten, resources.rewrite("pack.mcmeta", rewritten));
    }

    @Test
    void makesOnlyKnownOptionalIntegrationReferencesOptionalAndIsIdempotent() {
        AddonResources resources = new AddonResources(Map.of("id", "mr_create_saildestroying"));
        String path = "data/sd/tags/block/sails.json";
        byte[] source =
                "{\"replace\":false,\"values\":[\"create:white_sail\",\"simulated:white_symmetric_sail\",{\"id\":\"#simulated:sails\",\"required\":true}]}"
                        .getBytes(StandardCharsets.UTF_8);
        byte[] rewritten = resources.rewrite(path, source);
        Map<?, ?> tag =
                (Map<?, ?>) MetadataJson.read(new String(rewritten, StandardCharsets.UTF_8));
        assertEquals(false, tag.get("replace"));
        assertEquals(
                List.of(
                        "create:white_sail",
                        Map.of("id", "simulated:white_symmetric_sail", "required", false),
                        Map.of("id", "#simulated:sails", "required", false)),
                tag.get("values"));
        assertSame(rewritten, resources.rewrite(path, rewritten));
        assertSame(source, new AddonResources(Map.of("id", "another_mod")).rewrite(path, source));
    }
}
