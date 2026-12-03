package mov.movblock.clienttest;

import dev.engine_room.flywheel.api.instance.InstanceHandle;
import dev.engine_room.flywheel.api.instance.InstanceType;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.system.MemoryUtil;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Exercises addon paths that ordinary startup and baseline block samples do not reach. */
final class AddonCompatibilityChecks {
    private static final BlockPos REACTOR = new BlockPos(-4, 4, -1);
    private static final BlockPos COASTER = new BlockPos(4, 4, -1);
    private static final String UI = "com.zurrtum.create.client.ponder.foundation.ui.";

    private AddonCompatibilityChecks() {}

    static void place(TestServerContext server) {
        if (loaded("createnuclear"))
            server.runCommand("setblock -4 4 -1 createnuclear:reactor_controller");
        if (loaded("sampcoasters"))
            server.runCommand("setblock 4 4 -1 sampcoasters:coaster_anchorpoint");
        if (loaded("createpondergogglesmenu"))
            server.runCommand("item replace entity @a armor.head with create:goggles");
    }

    static void check(ClientGameTestContext context, TestServerContext server, String stage) {
        if (loaded("createnuclear")) {
            context.waitFor(client -> tooltip(client.level.getBlockEntity(REACTOR)) != null);
            context.runOnClient(
                    client -> {
                        Object behaviour = tooltip(client.level.getBlockEntity(REACTOR));
                        invoke(
                                behaviour,
                                "addToGoggleTooltip",
                                new Class<?>[] {List.class, boolean.class},
                                new ArrayList<>(),
                                false);
                        System.out.println(
                                "BRIDGE_NUCLEAR_TOOLTIP " + stage + " captured_factory_executed");
                    });
        }
        if (loaded("sampcoasters")) {
            context.waitFor(client -> client.level.getBlockEntity(COASTER) != null);
            context.runOnClient(client -> bakeCoaster(client.level.getBlockEntity(COASTER), stage));
        }
        if (loaded("mr_create_saildestroying")) {
            if (!loaded("cdb"))
                throw new AssertionError(
                        "Sail Destroying requires Cannon Destroying Block for this check");
            server.runCommand("setblock 0 4 -1 create:white_sail");
            server.runOnServer(
                    running -> {
                        var level = running.overworld();
                        BlockPos sail = new BlockPos(0, 4, -1);
                        if (!level.getBlockState(sail)
                                .is(TagKey.create(Registries.BLOCK, Identifier.parse("sd:sails"))))
                            throw new AssertionError(
                                    "Create sail is missing from sd:sails at " + stage);
                        try {
                            Class<?> projectile =
                                    Class.forName(
                                            "com.zurrtum.create.content.equipment.potatoCannon.PotatoProjectileEntity");
                            Constructor<?> create =
                                    projectile.getConstructor(EntityType.class, Level.class);
                            Method hit =
                                    projectile.getDeclaredMethod(
                                            "onHitBlock", BlockHitResult.class);
                            hit.setAccessible(true);
                            for (int step = 0; step < 3; step++) {
                                Object entity =
                                        create.newInstance(
                                                BuiltInRegistries.ENTITY_TYPE.getValue(
                                                        Identifier.parse(
                                                                "create:potato_projectile")),
                                                level);
                                invoke(
                                        entity,
                                        "setItem",
                                        new Class<?>[] {ItemStack.class},
                                        new ItemStack(Items.AMETHYST_SHARD));
                                hit.invoke(
                                        entity,
                                        new BlockHitResult(
                                                Vec3.atCenterOf(sail),
                                                Direction.NORTH,
                                                sail,
                                                false));
                            }
                        } catch (ReflectiveOperationException error) {
                            throw failure(error);
                        }
                        if (!level.getBlockState(sail).isAir())
                            throw new AssertionError(
                                    "Three amethyst projectile hits did not break the sail at "
                                            + stage);
                        System.out.println(
                                "BRIDGE_SAIL_PROJECTILE " + stage + " sail_broken_in_three_hits");
                    });
        }
        if (loaded("createpondergogglesmenu")) ponder(context, stage);
    }

    private static Object tooltip(Object entity) {
        if (entity == null) return null;
        try {
            Field behaviours =
                    Class.forName("com.zurrtum.create.foundation.blockEntity.SmartBlockEntity")
                            .getDeclaredField("behaviours");
            behaviours.setAccessible(true);
            return ((Map<?, ?>) behaviours.get(entity))
                    .values().stream()
                            .filter(
                                    value ->
                                            value.getClass()
                                                    .getName()
                                                    .equals(
                                                            "net.nuclearteam.createnuclear.client.CNBlockEntityBehaviours$GoggleTooltipBehaviour"))
                            .findFirst()
                            .orElse(null);
        } catch (ReflectiveOperationException error) {
            throw failure(error);
        }
    }

    private static void ponder(ClientGameTestContext context, String stage) {
        for (String menu : new String[] {"PonderIndexScreen", "PonderTagIndexScreen"}) {
            context.runOnClient(client -> client.gui.setScreen(null));
            int texturesBefore = context.computeOnClient(client -> itemTextures());
            context.runOnClient(
                    client -> {
                        try {
                            Class<?> entrypoint =
                                    Class.forName(
                                            "com.example.createpondergoggles.CreatePonderGogglesMod");
                            entrypoint
                                    .getMethod(
                                            menu.equals("PonderIndexScreen")
                                                    ? "openPonderIndex"
                                                    : "openPonderTagIndex")
                                    .invoke(null);
                        } catch (ReflectiveOperationException error) {
                            throw failure(error);
                        }
                    });
            String expected = UI + menu + "$Bridge$createpondergogglesmenu";
            context.waitFor(
                    client ->
                            client.gui.screen() != null
                                    && client.gui.screen().getClass().getName().equals(expected));
            context.runOnClient(
                    client -> {
                        try {
                            if (Class.forName(UI + menu).isInstance(client.gui.screen()))
                                throw new AssertionError(
                                        "Addon screen replaced the host definition");
                        } catch (ClassNotFoundException error) {
                            throw failure(error);
                        }
                    });
            context.waitTicks(20);
            context.runOnClient(
                    client -> {
                        if (itemTextures() <= texturesBefore)
                            throw new AssertionError("Ponder menu did not allocate item previews");
                        client.gui
                                .screen()
                                .resize(
                                        client.getWindow().getGuiScaledWidth(),
                                        client.getWindow().getGuiScaledHeight());
                        if (itemTextures() > texturesBefore)
                            throw new AssertionError("Ponder menu leaked item previews on rebuild");
                    });
            context.waitTicks(20);
            context.runOnClient(
                    client -> {
                        client.gui.setScreen(null);
                        if (itemTextures() > texturesBefore)
                            throw new AssertionError("Ponder menu leaked item previews on close");
                    });
        }
        for (String item : new String[] {"create:mechanical_press", "create:mechanical_mixer"}) {
            context.runOnClient(
                    client -> {
                        try {
                            Object screen =
                                    Class.forName(UI + "PonderUI")
                                            .getMethod("of", ItemStack.class)
                                            .invoke(
                                                    null,
                                                    new ItemStack(
                                                            BuiltInRegistries.ITEM.getValue(
                                                                    Identifier.parse(item))));
                            client.gui.setScreen((Screen) screen);
                        } catch (ReflectiveOperationException error) {
                            throw failure(error);
                        }
                    });
            context.waitTicks(260);
            context.runOnClient(
                    client -> {
                        Object scene =
                                invoke(client.gui.screen(), "getActiveScene", new Class<?>[0]);
                        int time =
                                ((Number) invoke(scene, "getCurrentTime", new Class<?>[0]))
                                        .intValue();
                        if (time < 60)
                            throw new AssertionError(
                                    "Ponder scene did not advance: " + item + " time=" + time);
                    });
        }
        context.runOnClient(client -> client.gui.setScreen(null));
        System.out.println(
                "BRIDGE_PONDER_MENUS " + stage + " isolated_menus_and_two_scenes_played");
    }

    private static int itemTextures() {
        try {
            Field textures =
                    Class.forName(
                                    "com.zurrtum.create.client.catnip.gui.render.ItemTransformElementRenderer")
                            .getDeclaredField("TEXTURES");
            textures.setAccessible(true);
            return ((Map<?, ?>) textures.get(null)).size();
        } catch (ReflectiveOperationException error) {
            throw failure(error);
        }
    }

    @SuppressWarnings("unchecked")
    static void checkShutdownOwnership(ClientGameTestContext context) {
        if (!loaded("createpondergogglesmenu")) return;
        context.runOnClient(
                client -> {
                    try {
                        String render = "com.zurrtum.create.client.catnip.gui.render.";
                        Method create =
                                Class.forName(render + "GpuTexture").getMethod("create", int.class);
                        Field gui = client.gameRenderer.getClass().getDeclaredField("guiRenderer");
                        gui.setAccessible(true);
                        Object renderer = gui.get(client.gameRenderer);
                        Field pictures =
                                renderer.getClass().getDeclaredField("pictureInPictureRenderers");
                        pictures.setAccessible(true);
                        int seeded = 0;
                        for (Object owner : ((Map<?, ?>) pictures.get(renderer)).values()) {
                            if (!owner.getClass()
                                    .getName()
                                    .startsWith("com.zurrtum.create.client.")) continue;
                            Field field;
                            try {
                                field = owner.getClass().getDeclaredField("TEXTURES");
                            } catch (NoSuchFieldException absent) {
                                continue;
                            }
                            if (!field.getGenericType()
                                    .getTypeName()
                                    .contains(render + "GpuTexture")) continue;
                            field.setAccessible(true);
                            Object cache = field.get(null);
                            Object texture = create.invoke(null, 8);
                            if (cache instanceof Map<?, ?> map) {
                                ((Map<Object, Object>) map)
                                        .put(
                                                field.getType()
                                                                .getName()
                                                                .equals(
                                                                        "it.unimi.dsi.fastutil.ints.Int2ObjectMap")
                                                        ? Integer.MIN_VALUE
                                                        : new Object(),
                                                texture);
                            } else {
                                ((Collection<Object>) cache).add(texture);
                            }
                            seeded++;
                        }
                        if (seeded == 0)
                            throw new AssertionError("No GUI texture caches were exercised");
                        System.out.println(
                                "BRIDGE_GUI_TEXTURE_OWNERSHIP shutdown_caches_seeded=" + seeded);
                    } catch (ReflectiveOperationException error) {
                        throw failure(error);
                    }
                });
    }

    private static void bakeCoaster(Object anchor, String stage) {
        long address = MemoryUtil.nmemCallocChecked(1, 256);
        try {
            Class<?> instanceClass =
                    Class.forName("mov.movblock.compat.flywheel.lib.instance.TransformedInstance");
            InstanceType<?> type =
                    (InstanceType<?>)
                            Class.forName("mov.movblock.compat.flywheel.lib.instance.InstanceTypes")
                                    .getField("TRANSFORMED")
                                    .get(null);
            InstanceHandle handle =
                    new InstanceHandle() {
                        @Override
                        public long slabPtr() {
                            return address;
                        }

                        @Override
                        public void setChanged() {}

                        @Override
                        public void setDeleted() {}

                        @Override
                        public boolean isVisible() {
                            return true;
                        }

                        @Override
                        public void setVisible(boolean visible) {}
                    };
            Object instance =
                    instanceClass
                            .getConstructor(InstanceType.class, InstanceHandle.class)
                            .newInstance(type, handle);
            type.seed().accept(address);
            invoke(
                    instance,
                    "translate",
                    new Class<?>[] {float.class, float.class, float.class},
                    2f,
                    3f,
                    4f);
            String prefix = "dev.samp.sampcoasters.client.render.CoasterTrackCpuRender";
            Class<?> meshClass = Class.forName(prefix + "$MeshData");
            Constructor<?> meshConstructor = meshClass.getDeclaredConstructor(int.class);
            meshConstructor.setAccessible(true);
            Object mesh = meshConstructor.newInstance(3);
            for (String component : new String[] {"x", "y", "z", "ny"}) {
                float[] values = (float[]) field(mesh, component).get(mesh);
                for (int i = 0; i < 3; i++)
                    values[i] =
                            component.equals("x")
                                    ? i + 1
                                    : component.equals("y") ? 2 : component.equals("z") ? 3 : 1;
            }
            Arrays.fill((int[]) field(mesh, "color").get(mesh), -1);
            field(mesh, "idx").set(mesh, new int[] {0, 1, 2});
            field(mesh, "triangles").set(mesh, new int[] {0});
            Class<?> bakedClass = Class.forName(prefix + "$Baked");
            Constructor<?> bakedConstructor = bakedClass.getDeclaredConstructor(anchor.getClass());
            bakedConstructor.setAccessible(true);
            Object baked = bakedConstructor.newInstance(anchor);
            Method bake =
                    Class.forName(prefix)
                            .getDeclaredMethod(
                                    "bakeTransformed", instanceClass, meshClass, bakedClass);
            bake.setAccessible(true);
            bake.invoke(null, instance, mesh, baked);
            float[] vertices = (float[]) field(baked, "f").get(baked);
            if (field(baked, "verts").getInt(baked) != 4
                    || vertices[0] != 3
                    || vertices[1] != 5
                    || vertices[2] != 7)
                throw new AssertionError("Coaster CPU pose bake differs at " + stage);
            System.out.println(
                    "BRIDGE_COASTER_CPU_BAKE " + stage + " translated_triangle_verified");
        } catch (ReflectiveOperationException error) {
            throw failure(error);
        } finally {
            MemoryUtil.nmemFree(address);
        }
    }

    private static Field field(Object object, String name) throws ReflectiveOperationException {
        Field field = object.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Object invoke(
            Object object, String name, Class<?>[] types, Object... arguments) {
        try {
            Method method = object.getClass().getMethod(name, types);
            method.setAccessible(true);
            return method.invoke(object, arguments);
        } catch (ReflectiveOperationException error) {
            throw failure(error);
        }
    }

    private static AssertionError failure(ReflectiveOperationException error) {
        return new AssertionError(error.getCause() == null ? error : error.getCause());
    }

    private static boolean loaded(String id) {
        return FabricLoader.getInstance().isModLoaded(id);
    }
}
