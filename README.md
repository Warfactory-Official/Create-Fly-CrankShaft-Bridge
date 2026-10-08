# Create Fly CrankShaft Bridge

Fabric 26.2 addon that migrates original Create Fly and its addons to CrankShaft at startup. It rewrites bytecode to native instance storage without per-frame instance writers or instance wrapper objects.

**Experimental; an isolated client smoke test passes with seven released addons.** The addon discovers packaged consumers before class tweakers and Mixin bootstrap, compiles replacement jars, validates the emitted class graph, and installs the replacements into Knot and mod-container resource roots. Unsupported inputs fail before either renderer initializes. Broader gameplay and addon functionality remain unverified.

Runtime dependencies accept Fabric Loader 0.19.5 or newer and CrankShaft 1.5.9+mc26.2 or newer. Bootstrap checks the actual Loader structure and installation phase; migration checks the installed CrankShaft class and member contracts. Build dependencies and regression fixtures pin Loader 0.19.5, original Create Fly 6.0.9-1, and published CrankShaft 1.5.9+mc26.2. Newer dependency versions have not been runtime-tested.

## Implemented

- Class indexing and automatic discovery of code that consumes embedded Flywheel types, including consumers in declared metadata resources and jars that inherit migrated classes or interfaces indirectly, plus bundled Recipe Viewer inputs that need GUI registration adaptation.
- ASM type remapping for descriptors, signatures, inheritance, casts, class literals, lambda handles, and annotation values. Known dotted class names and descriptor selectors are handled explicitly.
- Analysis of stateless instance writers to infer scalar, packed light/overlay, matrix, quaternion, and vector storage, including inherited fields. Unsupported writers produce actionable diagnostics instead of being guessed.
- Scalar field conversion: remove Java fields and replace all supplied classes' field reads/writes with native memory operations. Consecutive accesses through a proven shared native instance reuse its slab address in a local variable. Calls, control-flow edges, exception regions, class initialization, and other possible relocation boundaries require a fresh query; pointers are never stored on the instance.
- Pointer reuse tracks receiver identities through local aliases and casts, keeps different instance arguments separate, and leaves unproven receiver identities and custom pointer getters unoptimized. Primitive LWJGL memory accesses preserve the snapshot; other calls end it. Methods with only one query receive no additional pointer local.
- Conversion of supported writer lambdas into native seeds. Native instancers allocate storage after Java construction, so inherited scalar defaults, packed overlay defaults, and JOML identities are initialized by the seed. Instance constructors retain their owned JOML calculation objects and never query an unallocated address. Existing instance writers are removed from these converted methods. Argument-dependent defaults, native reads during construction, and unsupported constructor shapes fail conversion.
- A scalar migration compiler that refuses incomplete writers, escaping writer handles, and conflicting offsets for shared Java fields. Generic writer signatures are erased correctly when converted to `LongConsumer`.
- Layout registration analysis and AST reordering. Layout declarations and writer field offsets are normalized together, preserving shader element names, representations, and dimensions. Inherited state stays at fixed offsets without a runtime offset lookup.
- Conversion of packed 16-bit halves using native short operations, preserving signed bit patterns without assuming host endianness.
- Matrix/quaternion mutation conversion. Existing JOML objects remain calculation state; primitive mutation chains publish their final value once. Calls that can observe intermediate native state, borrowed interfaces, control-flow edges, and potentially throwing instructions preserve publication. Local aliases are tracked within a basic block. Read-only argument proofs reject writes through borrowed receivers and unresolved virtual dispatch. Private final receiver fields are checked at constructor assignment, allowing update calls to retain their original instructions. Constructor-only operation Mixins preserve that invariant; other Mixin targets retain call checks. Dynamic receivers use a direct class identity fast path, followed by class-name and defining-loader checks when needed, without object copies, arrays, or loading unused optional subclasses. Unused owner captures are omitted from read-only accesses and coalesced publications. Unknown operations, escaping aliases, borrowed mutable parameters, and control-flow-spanning aliases are rejected.
- Specialization of known helper instances and exact vanilla coordinate/sprite types. Coordinate overloads require equivalent field-store bodies on native instances; sprite reuse requires proven getters on the supplied entry. Unrelated methods and custom bodies retain their behavior. Centered rotations use one pose publication; fluid transform chains fuse their coordinate, center, rotation, and final translation while preserving the earlier identity publication before a callback. Known `rotateTo` paths use quaternion components in locals and JOML's original arithmetic without a temporary object. Custom instance overrides and getter implementations retain their original virtual behavior and publication ordering.
- Scalar setters reload simple local/constant operands directly, eliminating their intermediate spills. Pointer reuse also removes discarded receiver loads when their evaluation has no side effects.
- A structural patch for `InstanceTree` publishes its borrowed pose at the existing animation commit point, without adding matrix objects or instance wrappers.
- A migration policy that routes API and instance infrastructure to CrankShaft and relocates retained model/math/instance helpers into the bridge namespace. Native and JDK class definitions are never emitted as replacement classes.
- Mixin shadow/accessor checks prevent generated field access from bypassing the conversion.
- A language-adapter bootstrap that validates and migrates installed consumers before either renderer initializes.
- Selective embedded-engine takeover: remove Flywheel/Vanillin initialization and renderer-only mixins while preserving Create entity tracking, camera behavior, resource reload listeners, and model-cache invalidation.
- Relocated library platform links, Iris detection, and the frame-context camera-position API adaptation.
- Replacement jar generation with remapped class-tweaker/refmap/service metadata and retired mixin removal. Mixin, refmap, and class-tweaker paths come from their declarations, including unconventional filenames; missing or conflicting declarations fail conversion. Native member validation indexes the target and its declared bundled modules, and checks direct accesses, method handles, lambda bootstraps, nested dynamic constants, access flags, and invocation kinds. Removed field and writer handles are rejected recursively. Shared Flywheel resources come from CrankShaft; unique shader and texture resources retain their identifier namespace. Shader identifiers use CrankShaft's `ResourceUtil`. Original inputs are untouched.
- Validated migration caching. The input graph, target jar, compiler/tooling bytes, and Java version select the cache entry. Warm launches verify replacement SHA-256 hashes and reuse completed replacements without class analysis or recompression. Changed inputs select a new entry; missing or damaged artifacts in a completed entry fail with a regeneration diagnostic.
- Publication coalescing correlates repeated owned-field loads with their receiver identity, so separate primitive statements can publish once. Address reuse extends through verified operations on owned JOML values; pose and normal identity/zero updates keep both publications and share one pointer. The primitive rotation helper writes already-known property flags without a redundant matrix-property scan.
- Early Knot resource/classpath replacement and mod-root installation, with rejection of already-loaded mod classes or late transformer installation.
- Vulkan compatibility for Create's glowing shader vertex inputs and duplicate GUI renderer allocations when bundled Recipe Viewer registers the same factories.

`InstanceMigrationCompiler` joins layout, seed, object-state, field, and namespace changes. `JarMigration` generates replacement jars and the bootstrap installs them before Mixin consumes class files.

The instance compiler shares constructor initialization, contract checks, and class emission through `MigrationCompiler`, keeping its pass ordering explicit. Scalar-only fixtures reuse these passes through a compiler entrypoint in the test source set. `MethodFlow` provides shared structural boundaries for pointer reuse, publication coalescing, and transform matching, while each pass owns its callback and storage rules. These abstractions run during migration and introduce no runtime instance wrappers or dispatch.

The original-jar audit analyzes all 10 instance writers, normalizes all 10 registered layouts, and derives 62 native field mappings. The static audit and generated bytecode checks are complemented by the client test described below; neither establishes compatibility with untested addon code paths.

## Build and audit

JDK 25 is required. Fabric already supplies the ASM runtime; the addon does not bundle a second copy.

Java sources use four-space indentation, explicit imports, and Spotless with the Google Java formatter's AOSP style. `build` includes formatting checks; run `spotlessApply` to apply the format. `.editorconfig` defines whitespace conventions for the remaining project files.

CLI entrypoints, audit reports, and the runtime bytecode capture agent live in `src/gametest/`. The `audit`, `migrate`, and `verifyIssue8` tasks use that development classpath. `gametestJar` packages the tools, and `runtimeDumpAgentJar` packages only the capture agent. Client scene tests remain in `src/clientTest/`. Production jars and sources contain only `main`; `build` checks that development packages, references, and entrypoints are absent. Production startup retains fail-fast conversion and linkage validation without audit reports or diagnostic timing output.

```powershell
.\gradlew.bat build
.\gradlew.bat audit '-PcreateJar=C:/mods/original-create-fly.jar' '-PcrankshaftJar=C:/mods/crankshaft.jar'
.\gradlew.bat test '-PcreateJar=C:/mods/original-create-fly.jar'
.\gradlew.bat migrate '-PcreateJar=C:/mods/original-create-fly.jar' '-PcrankshaftJar=C:/mods/crankshaft.jar'
```

Optional addon inputs use `-PaddonJars=path1;path2`. Audit writes `build/reports/migration-audit.txt`. It reports blockers without modifying input jars. A successful audit task means discovery completed, not that the inputs can launch.

`migrate` writes replacements and a validation report under `build/migrated-mods/`. Installed clients generate equivalent replacements under `.create-crankshaft-bridge/` in the game directory. Development directory inputs, multi-release jars, and signed jars are currently rejected.

Tests execute generated bytecode against native memory and the published CrankShaft API, exercise the actual Knot loader/resource graph, and check actual Fabric mod-container roots. Pointer tests count real handle queries and relocate storage between writes, across callbacks, branches, loops, exception handlers, and lazy class initialization. Construction tests use unallocated handles and apply the seed after construction. Supplying `createJar` also enables original-jar layout, InstanceTree, and selective engine-takeover tests.

Robustness regressions cover completed publications surviving division, array access, casts, and caught exceptions; borrowed component mutation and virtual overrides; exact receiver checks, optional classes, and class-loader identity; unrelated coordinate methods and mismatched overloads; native lambda/handle linkage and nested dynamic constants; declared resource filenames; and transitive consumer discovery. Proven coordinate, sprite, and publication optimizations retain their runtime checks.

## Issue 8 addon corpus

[CrankShaft issue 8](https://github.com/Warfactory-Official/CrankShaft/issues/8) reports launch crashes with several Create Fly addons under 1.5.9-dev. `compatibility/issue-8.json` pins seven available 26.2 release jars and their SHA-256 hashes. The target is the published 1.5.9 artifact; the issue's development artifact and exact addon versions are not specified, so this is not a reproduction of that client installation.

```powershell
.\gradlew.bat verifyIssue8 '-PcreateJar=C:/mods/original-create-fly.jar'
```

This task downloads public release binaries into `build/compatibility/issue-8/`, checks their hashes, extracts the selected bundled Strut Your Stuff and Recipe Viewer inputs, and generates replacements under `build/compatibility/issue-8/migrated/`. It requires the original Create jar identified by the corpus hash. It does not install mods or launch Minecraft. Normal `build` and `test` tasks do not download this corpus.

The seven top-level addons have passed combined migration and bytecode validation:

| Addon | Pinned release |
| --- | --- |
| Steam 'n Rails | 1.7.2-fly.26.2-beta.16 |
| Bits 'n Bobs | 2.3.2.1+fly-mc26.2 |
| Blocks & Bogies | 1.0.8-fly.26.2-beta.5 |
| Connected | 1.3.2-fly.26.2-beta.12 |
| Crafts & Additions | 1.7.0-fly.26.2-beta.13 |
| Diesel Generators | 1.3.15.1+fly-mc26.2 |
| Power Grid | 0.6.2.1+fly-mc26.2 |

Including the selected bundled consumers, the static audit checks 833 consumer classes with zero reported blockers. Combined replacement generation validates 8,050 emitted classes and writes 60,180 resources across ten jars. These static checks establish conversion coverage for these binaries. Offline `audit` and `migrate` inspect explicitly supplied jars; they do not perform Fabric's nested-mod version resolution. The corpus explicitly selects Recipe Viewer 1.0.1, rather than indexing both bundled versions with duplicate classes. Runtime discovery operates on Fabric's resolved mod containers and was exercised in the client test.

Enchantment Industry and Dragons Plus have no release assets in the issue's linked repositories as of 2026-10-08 and are not covered by this corpus. Ponder Menu's reported crash in certain ponder scenes is also not covered by static namespace conversion.

## Client test

`scripts/Run-ClientTest.ps1` launches production Knot with packaged original mods and a separate Fabric client GameTest mod. Run `verifyIssue8` first to fetch the pinned corpus. The script uses an installed PrismLauncher Minecraft 26.2 / LWJGL 3.4.1 / Loader 0.19.5 runtime and an existing Minecraft asset directory. Missing runtime libraries are downloaded to the build directory. It uses an offline test identity and does not read launcher accounts or use existing worlds.

```powershell
.\scripts\Run-ClientTest.ps1 -CreateJar C:/mods/original-create-fly.jar -FabricApiJar C:/mods/fabric-api-0.161.0+26.2.jar -AssetDirectory C:/minecraft-assets -AssetIndex 26.2-32 -JavaHome C:/jdk-25
.\scripts\Run-ClientTest.ps1 -CreateJar C:/mods/original-create-fly.jar -FabricApiJar C:/mods/fabric-api-0.161.0+26.2.jar -AssetDirectory C:/minecraft-assets -AssetIndex 26.2-32 -JavaHome C:/jdk-25 -GraphicsBackend vulkan -VulkanValidation
```

`-LauncherDirectory` defaults to the PrismLauncher directory under `%APPDATA%`. `-GraphicsBackend` selects `opengl` (default) or `vulkan`. `-CrankshaftBackend` pins an exact backend: `flywheel:indirect`, `flywheel:vk_indirect`, `flywheel:gl_mesh_shader`, or `flywheel:vk_mesh_shader`. The default follows the graphics API's indirect backend. Mesh backends require `-SodiumJar`; optional `-NtmJar` and `-NtmNativesJar` add packaged NTM artifacts. `-TerrainMode` accepts `off`, `translucent`, `opaque`, or `full`; it defaults to `full` for mesh backends and `translucent` otherwise. `-CrankshaftJar` overrides the pinned target for testing another packaged build. The client uses an 8 GiB heap and staged jars in the build directory. Logs, screenshots, and temporary saves stay in separate `build/client-test*` directories for each API/backend/mod combination.

The script restages its mod jars, including hidden files, on each run. The client automatically closes after completion, and the script requires both a successful exit and `BRIDGE_CLIENT_TEST_PASSED` in the output. The test checks Minecraft's graphics API, the exact CrankShaft backend, and the configured terrain mode before and after reload. For mesh backends with opaque terrain enabled, test-only probes also require actual OpenGL or Vulkan mesh draw submissions. `-VulkanValidation` enables validation layers and fails on logged Vulkan spec violations, including during shutdown. The scene waits for rendered sections without requiring the server's circular chunk view to fill a square, avoiding Fabric's download-wait stall with Sodium.

The expanded scene checks ten exact addon block identifiers and requires the expected live native visual for a specific block entity from each of the seven addons before and after reload. It retains the cross connector, alarm bell, and big buffer samples, and adds a Connected parallel gearbox, Power Grid generator clutch, and Steam 'n Rails wide-gauge bogey to exercise those addons' native visuals. These identity checks do not establish complete geometry or pixel parity.

`-DumpRuntimeBytecode` adds an optional Java instrumentation agent that captures class definitions after Knot and Mixin transformations without modifying them. Each run writes a separate `bytecode/<timestamp>/` directory containing class files, a SHA-256/code-source manifest, and a completion summary. The capture includes migrated mod classes and other loaded classes that reference the relocated helpers, including generated consumers and injected vanilla classes. The launcher rejects capture errors or incomplete manifests. The test also logs the live visual class names before and after reload. Captured definitions establish emitted code, not method execution frequency or JIT machine-code cost.

On 2026-10-08, this test passed on Windows with JDK 25 and an RTX 5090 using both OpenGL and Vulkan. The Vulkan run used NVIDIA 616.92 (Vulkan 1.4.351), remained on `flywheel:vk_indirect` before and after reload, and completed with validation layers enabled and no Vulkan spec violations in the logs. It loaded original Create Fly, CrankShaft 1.5.9, Fabric API 0.161.0, the bridge, all seven top-level addons above, and Fabric-resolved bundled mods. The test creates a flat world, places a Create motor/shaft/cogwheel and one block from each addon, waits for rendered chunks and nonzero native block-entity visuals, checks that the backend stays enabled, reloads resources, repeats the checks, captures screenshots, and closes the world. This validates startup, selected sample rendering, reload survival, and shutdown. It does not exercise every addon visual, working trains/contraptions, Ponder scenes, visibility/instancer transitions, or Iris shaderpack paths.

The following runs used Sodium 0.9.2+mc26.2. The initial mesh smoke tests selected mesh instance backends but left opaque terrain with Sodium through the default `translucent` mode. The NTM mesh lanes now pin `full` terrain ownership and require actual opaque mesh draw submissions before and after reload:

| Backend | Mod set | Terrain mode | Result | Evidence directory |
| --- | --- | --- | --- | --- |
| `flywheel:gl_mesh_shader` | Create and the addon corpus | `translucent` | Passed instance smoke scene | `build/client-test-gl-mesh/` |
| `flywheel:vk_mesh_shader` | Create and the addon corpus | `translucent` | Passed instance smoke scene | `build/client-test-vk-mesh/` |
| `flywheel:gl_mesh_shader` | Create, addons, NTM and native addon | `full` | Passed mesh draws and baked-body checks | `build/client-test-gl-mesh-ntm/` |
| `flywheel:vk_mesh_shader` | Create, addons, NTM and native addon | `full` | Passed mesh draws and baked-body checks | `build/client-test-vk-mesh-ntm/` |
| `flywheel:vk_indirect` | Same Sodium / Create / NTM mod set, control | `translucent` | Full Stirling body renders | `build/client-test-vulkan-ntm/` |

Both full-terrain mesh lanes completed startup, resource reload, and shutdown successfully. The Vulkan lane ran with validation layers enabled and logged zero Vulkan spec violations, including during shutdown. These runs used the unmodified pinned CrankShaft 1.5.9 release jar.

The NTM lanes use packaged `hbm` and `hbm_natives` 1.0.2+162ceedf. Their manifest revision matches the tested local ntm-next checkout, and their SHA-256 hashes match that build's asset manifest. The scene builds a creative Stirling engine and a burner press through their placement callbacks, verifies their core block entities on the client, and checks for both `StirlingVisual` and `PressVisual` in CrankShaft's live storage before and after reload. Fixed-camera screenshot checks separately require the Stirling's bright frame and dark panels in both baked machine bases, excluding moving parts. The frame check distinguishes the body from its floor shadow. The check is specific to the 960x540 smoke scene and does not establish complete geometry or pixel parity.

The earlier claim that Vulkan mesh omitted the Stirling body was incorrect: reinspection of the retained images and reruns with the unmodified published 1.5.9 jar show the full body before and after reload. A shader color probe confirmed that full terrain mode executes the opaque mesh path and that the Stirling section keeps all seven facing groups. No CrankShaft shader or NTM source change was justified by that evidence. Iris shaderpack paths and full NTM machine behavior remain untested.

`-OmitNtmBodies` is a negative control available when NTM is supplied. A test-only Mixin suppresses its static section contributions while leaving native moving visuals active; the screenshot assertion must fail. The Vulkan control failed as expected with both live moving visuals still registered, zero Stirling frame pixels, and zero press base pixels. Its evidence is retained in a separate directory ending in `-without-ntm-bodies`, so it cannot overwrite the passing scene. The normal scene has 474 Stirling frame pixels before and after reload on both tested APIs.

To repeat a Vulkan mesh lane, add `-GraphicsBackend vulkan -CrankshaftBackend flywheel:vk_mesh_shader -SodiumJar C:/mods/sodium-fabric-0.9.2+mc26.2.jar -VulkanValidation` to the launcher command. For the NTM lane, also add `-NtmJar C:/mods/hbm-fabric-1.0.2.jar -NtmNativesJar C:/mods/hbm_natives-fabric-1.0.2.jar`. OpenGL mesh uses `-GraphicsBackend opengl -CrankshaftBackend flywheel:gl_mesh_shader` with the same Sodium and optional NTM inputs.

The client run exposed and drove fixes for three defects that static conversion initially missed: Mixin field-selector parsing consumed an `L` inside the `FLYWHEEL` member name; constructors accessed storage before allocation; and relocated shared fog shaders used the embedded engine's obsolete uniforms. Generated class validation now rejects leftover embedded class/selector strings, constructor defaults are emitted into native seeds, and shared shader identifiers route to CrankShaft's resources.

The Vulkan run exposed two additional defects. Create's glowing vertex shader omitted the ENTITY format's `UV1` declaration; Minecraft's Vulkan input rebinder compacted the remaining locations, assigning a floating-point normal to the integer light-coordinate attribute. Resource migration supplies the missing declaration. Recipe Viewer also registered two GUI renderer factories already allocated by Create's GUI Mixin; Fabric overwrote the entries without closing the discarded projection buffers. Migration verifies the matching factories and removes Create's two redundant allocations, preserving Recipe Viewer's renderer-refresh support.

The regression build passes all 57 tests with the original Create jar supplied. `verifyIssue8` validates 8,050 emitted classes and 60,180 resources with zero blockers. On 2026-10-09, the expanded client scene passed on Vulkan indirect with validation enabled, including startup, per-addon native visuals, resource reload, optimization checks, runtime bytecode capture, and shutdown. Both full-terrain mesh lanes also passed with Sodium and NTM, including actual opaque mesh draws and both machine body assertions. Both Vulkan runs reported zero spec violations, including during shutdown.

The hot-path pass moves the folding door's four repeated receiver checks to its final receiver field assignment. Across the pinned addon corpus, all five remaining validation calls are in constructors, with none in update methods. OpenGL and Vulkan client runs open and close the folding door before and after reload; captured definitions after Mixin confirm one constructor check and no update check. Regression fixtures verify that repeated checked-field reads retain their original instructions and locals, unknown implementations are rejected at assignment, and nullable fields keep their original call-time failure. Mutable fields and unproven Mixin targets retain call checks. These instruction checks do not establish frame-time gains.

## Remaining migration work

- Extend object mutation conversion for additional JOML operations, aliases spanning control flow, and third-party stored aliases. Reflection and custom writer control flow need explicit handling.
- Extend linkage validation to non-native dependencies and further JVM access cases, and broaden shader behavior checks. Normalizing a declaration alone is not proof that a shader using manually encoded offsets remains compatible.
- Convert Mixin shadows/accessors for native fields; they are currently rejected. Handle dynamically registered metadata resources and constructed reflection names explicitly.
- Extend in-game validation of relocated model baking helpers, generated class-tweaker targets, and private shaders beyond the smoke scene.
- Validate language-adapter ordering and discovery with real addons, nested mods, and early-initializing mods.
- Handle relocated entrypoint/language-adapter definitions in Fabric's already-parsed metadata, if an addon declares them. They are currently rejected; ordinary addon-owned entrypoint class names are unchanged.
- Extend the passing original Create Fly / addon smoke test to contraptions, Ponder scenes, visibility transitions, and instancer migration.

Runtime verification after optimization confirms one pose publication/query for primitive centered rotations, a reduction from five to two publications in the fluid transform chain, and one query for exact vanilla coordinate and stable sprite updates. RGBA setters keep one query while removing four scalar spills and three discarded receiver loads. The quaternion-free rotation helper matches JOML component bits and property flags across matrix profiles and direction edge cases. Runtime observer checks verify that custom getters still observe preceding writes and can relocate storage safely. Frame-time gains have not been measured.

The later cache/ownership pass verifies one address query for both pose/normal identity and zero updates, with both matrices still written. Native-memory tests cover repeated field loads, distinct owners, and observers that relocate storage. In one retained 2026-10-08 corpus measurement, cold migration took 15,196 ms and validated reuse took 117 ms; a warm Vulkan client migration took 113 ms. These times cover the migration stage and do not establish total launch or frame-time performance.

The startup integration is version-pinned because [Loader's freeze sequence](https://github.com/FabricMC/fabric-loader/blob/0.19.5/src/main/java/net/fabricmc/loader/impl/FabricLoaderImpl.java) and [Knot initialization](https://github.com/FabricMC/fabric-loader/blob/0.19.5/src/main/java/net/fabricmc/loader/impl/launch/knot/Knot.java) determine whether Mixin and the JVM see the same class graph.

Classpath installation currently uses Loader internals and JDK 25's deprecated `Unsafe` field access to replace the URL class path while preserving parent-loader identity. It is isolated to startup and tested on JDK 25; portability to future JDK internals is unverified.
