package mov.movblock.resources;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Retains optional sail integrations without making absent mods invalidate Create's sail tag. */
final class AddonResources {
    private static final Map<String, String> OPTIONAL_TAGS =
            Map.of(
                    "data/sd/tags/block/sails.json", "simulated:",
                    "data/sd/tags/block/envelopes.json", "aeronautics:");
    private final boolean sailDestroying;

    AddonResources(Map<String, Object> metadata) {
        sailDestroying = "mr_create_saildestroying".equals(metadata.get("id"));
    }

    boolean handles(String path) {
        return sailDestroying && (path.equals("pack.mcmeta") || OPTIONAL_TAGS.containsKey(path));
    }

    byte[] rewrite(String path, byte[] bytes) {
        if (!handles(path)) return bytes;
        if (path.equals("pack.mcmeta")) {
            Map<String, Object> metadata =
                    ResourceMigration.object(
                            MetadataJson.read(new String(bytes, StandardCharsets.UTF_8)));
            Map<String, Object> pack = ResourceMigration.object(metadata.get("pack"));
            int current = ((Number) pack.get("pack_format")).intValue();
            int minimum = ((Number) pack.get("min_format")).intValue();
            int maximum = ((Number) pack.get("max_format")).intValue();
            if (current >= minimum && current <= maximum) return bytes;
            pack.put("pack_format", minimum);
            return MetadataJson.write(metadata).getBytes(StandardCharsets.UTF_8);
        }
        Map<String, Object> tag =
                ResourceMigration.object(
                        MetadataJson.read(new String(bytes, StandardCharsets.UTF_8)));
        List<Object> values = new ArrayList<>();
        boolean changed = false;
        for (Object value : (List<?>) tag.get("values")) {
            String id =
                    value instanceof String text
                            ? text
                            : (String) ResourceMigration.object(value).get("id");
            String identifier = id.startsWith("#") ? id.substring(1) : id;
            if (!identifier.startsWith(OPTIONAL_TAGS.get(path))) {
                values.add(value);
                continue;
            }
            Map<String, Object> optional =
                    value instanceof String
                            ? new LinkedHashMap<>(Map.of("id", id))
                            : new LinkedHashMap<>(ResourceMigration.object(value));
            changed |= !Boolean.FALSE.equals(optional.put("required", false));
            values.add(optional);
        }
        if (!changed) return bytes;
        tag.put("values", values);
        return MetadataJson.write(tag).getBytes(StandardCharsets.UTF_8);
    }
}
