package mov.movblock.runtime.resource;

import mov.movblock.resources.DemandMigration;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.server.packs.resources.ResourceMetadata;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Adapts one mod's resource pack without changing its position in the resource stack. */
public final class BridgePackResources implements PackResources {
    private static final String FLYWHEEL_ASSETS = "assets/flywheel/";
    private final PackResources original;
    private final DemandMigration.Source source;
    private final PackResources nativePack;
    private final Set<String> nativeResources;

    private BridgePackResources(
            PackResources original,
            DemandMigration.Source source,
            PackResources nativePack,
            Set<String> nativeResources) {
        this.original = original;
        this.source = source;
        this.nativePack = nativePack;
        this.nativeResources = nativeResources;
    }

    public static List<PackResources> wrap(List<PackResources> packs) throws IOException {
        var nativePack =
                packs.stream()
                        .filter(
                                pack ->
                                        pack.packId().equals("crankshaft")
                                                || pack.packId().equals("mod/crankshaft"))
                        .findFirst()
                        .orElse(null);
        List<PackResources> result = new ArrayList<>(packs.size());
        for (var pack : packs) {
            var source = BridgeResources.source(pack.packId());
            result.add(
                    source == null
                            ? pack
                            : new BridgePackResources(
                                    pack, source, nativePack, BridgeResources.nativeResources()));
        }
        return result;
    }

    public static ResourceMetadata patchedMetadata(MetadataView pack) throws IOException {
        var source = BridgeResources.source(pack.location().id());
        if (source == null || !"mr_create_saildestroying".equals(source.metadata().get("id")))
            return null;
        try (var selected = pack.getRootResource(PACK_META).get()) {
            return ResourceMetadata.fromJsonStream(
                    new ByteArrayInputStream(
                            source.rewriteResource(PACK_META, selected.readAllBytes())));
        }
    }

    @Override
    public IoSupplier<InputStream> getRootResource(String... path) {
        return resource(String.join("/", path), original.getRootResource(path));
    }

    @Override
    public <T> T getMetadataSection(MetadataSectionType<T> type) throws IOException {
        return original.getMetadataSection(type);
    }

    @Override
    public PackLocationInfo location() {
        return original.location();
    }

    @Override
    public IoSupplier<InputStream> getResource(PackType type, Identifier location) {
        String path =
                type.getDirectory() + '/' + location.getNamespace() + '/' + location.getPath();
        return resource(path, original.getResource(type, location));
    }

    private IoSupplier<InputStream> resource(String path, IoSupplier<InputStream> selected) {
        if (source.entries().contains(path) && nativeResource(path))
            return () ->
                    nativePack
                            .getResource(
                                    PackType.CLIENT_RESOURCES,
                                    Identifier.fromNamespaceAndPath(
                                            "flywheel", path.substring(FLYWHEEL_ASSETS.length())))
                            .get();
        if (!source.visible(path)) return null;
        if (selected != null) {
            if (!source.entries().contains(path) || !rewrites(path)) return selected;
            return () -> {
                try (var stream = selected.get()) {
                    return new ByteArrayInputStream(
                            source.rewriteResource(path, stream.readAllBytes()));
                }
            };
        }
        return source.exists(path) ? () -> source.open(path) : null;
    }

    private static boolean rewrites(String path) {
        return path.equals(PACK_META)
                || path.endsWith(".json")
                || path.endsWith(".cfg")
                || path.endsWith(".glsl")
                || path.endsWith(".vert")
                || path.endsWith(".frag")
                || path.equals("assets/create/shaders/core/glowing_shader.vsh");
    }

    private boolean nativeResource(String path) {
        return path.startsWith(FLYWHEEL_ASSETS) && nativeResources.contains(path);
    }

    @Override
    public void listResources(
            PackType type, String namespace, String directory, ResourceOutput output) {
        Set<String> seen = new HashSet<>();
        String namespaceRoot = type.getDirectory() + '/' + namespace + '/';
        original.listResources(
                type,
                namespace,
                directory,
                (id, selected) -> {
                    String path = namespaceRoot + id.getPath();
                    seen.add(path);
                    var supplier = resource(path, selected);
                    if (supplier != null) output.accept(id, supplier);
                });
        String prefix = namespaceRoot + directory + (directory.isEmpty() ? "" : "/");
        for (String path : source.entries()) {
            if (!path.startsWith(prefix) || path.endsWith("/") || seen.contains(path)) continue;
            var supplier = resource(path, null);
            if (supplier != null)
                output.accept(
                        Identifier.fromNamespaceAndPath(
                                namespace, path.substring(namespaceRoot.length())),
                        supplier);
        }
    }

    @Override
    public Set<String> getNamespaces(PackType type) {
        Set<String> namespaces = new LinkedHashSet<>(original.getNamespaces(type));
        String prefix = type.getDirectory() + '/';
        namespaces.removeIf(namespace -> !source.visible(prefix + namespace + '/'));
        for (String path : source.entries()) {
            if (!path.startsWith(prefix) || !(source.visible(path) || nativeResource(path)))
                continue;
            int namespaceEnd = path.indexOf('/', prefix.length());
            if (namespaceEnd >= 0) namespaces.add(path.substring(prefix.length(), namespaceEnd));
        }
        return Set.copyOf(namespaces);
    }

    @Override
    public void close() {
        original.close();
    }

    /** Metadata methods shared by the resource-pack contracts in Minecraft 26.2 and 26.3. */
    public interface MetadataView {
        PackLocationInfo location();

        IoSupplier<InputStream> getRootResource(String... path);
    }
}
