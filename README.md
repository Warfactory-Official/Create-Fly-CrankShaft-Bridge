# Create Fly CrankShaft Bridge

Runs Create Fly on Fabric, or [Create: Adapted](https://www.curseforge.com/minecraft/mc-mods/create-adapted) on NeoForge, together with their addons, on [CrankShaft](https://github.com/Warfactory-Official/CrankShaft) instead of the Flywheel engine they embed. The bridge rewrites bytecode as classes load: instance fields become native CrankShaft storage, and references to the embedded engine move to CrankShaft. Installed mod jars are never modified.

## Installation

Put `create-fly-crankshaft-bridge-<version>.jar` in `mods/` next to Create and CrankShaft. The same jar serves both loaders and both Minecraft versions. It is client-only.

| | Fabric | NeoForge |
| --- | --- | --- |
| Minecraft | 26.2, 26.3 | 26.2, 26.3 |
| Create | Create Fly 6.0.9-1 or newer | Create: Adapted 0.987 or newer |
| CrankShaft | 1.5.9 or newer | 1.5.9 or newer |
| Loader | Fabric Loader 0.19.5 or newer | NeoForge 26.2 or 26.3 |
| Java | 25 | 25 |

Tested combinations:

| Minecraft | Loader | Create | CrankShaft |
| --- | --- | --- | --- |
| 26.2 | Fabric 0.19.5 | Create Fly 6.0.9 build 2 | 1.6.1+mc26.2 |
| 26.2 | NeoForge 26.2.0.93 | Create: Adapted 1.31 | 1.6.1+mc26.2 |
| 26.3 | Fabric 0.20.1 | [Create Fly unofficial.3](https://www.curseforge.com/minecraft/mc-mods/create-fly-unofficial-port/files/9321329) | 1.6.1+mc26.3 |
| 26.3 | NeoForge 26.3.0.40-beta | [Create: Adapted 1.31](https://www.curseforge.com/minecraft/mc-mods/create-adapted/files/9075351) | 1.6.1+mc26.3 |

Known issues:

- **NeoForge 26.3:** use 26.3.0.40-beta. CrankShaft 1.6.1's `LevelExtractorMixin` fails on 26.3.0.86 and 26.3.0.101.
- **NeoForge with Vulkan on FML 11:** set `earlyWindowControl = false` in `config/fml.toml`. The early OpenGL window otherwise breaks Vulkan surface creation (`GLFW error 65540`), with or without the bridge.
- **Create: Adapted:** keep the official Create asset jar in `create_original/`, as Adapted's instructions require.
- **Create Fly build 2** needs bridge 1.2.0 or newer.
- **Fabric Loader:** the integration uses Loader and Mixin internals, so a Loader release that restructures startup can break it.

Code that cannot be migrated safely fails at class load with an error naming the class and its jar; it never runs unconverted.

## Addon compatibility

Fabric 26.2 addons are pinned, with download URLs and SHA-256 hashes, in two corpora:

- `compatibility/issue-8.json`: the eleven addons from [CrankShaft issue 8](https://github.com/Warfactory-Official/CrankShaft/issues/8). `./gradlew verifyIssue8` downloads and migrates them.
- `compatibility/addon-survey.json`: 40 further artifacts, with migration and in-game results for each.

All of them migrate. Three are incompatible with Create Fly build 2 itself and need updates from their authors:

| Addon | Breaks on Create Fly build 2 because |
| --- | --- |
| Steam 'n Rails | its Mixin handler expects the old `AllHandle.onAddTrain` signature |
| Bits 'n Bobs | it mixes into `EncasedCogVisual`, which build 2 removed |
| Connected | it registers renderers through the removed `EncasedCogVisual::small` |

Blocks & Bogies 1.0.8 also appears to fail resource loading: its `bogie/small/t4/frame.obj` has UVs outside its 32×32 texture.

## How it works

Both loaders route class requests and resource packs through one `DemandMigration` per launch:

```mermaid
flowchart LR
    subgraph fabric ["Fabric"]
        direction TB
        FB["BridgeBootstrap<br/>language adapter, constructed at Loader freeze"]
        FT["FabricClassTransformer<br/>wraps the game provider's GameTransformer"]
        FB -->|"ModInputs: mod jars, Create, CrankShaft"| FT
    end
    subgraph neoforge ["NeoForge"]
        direction TB
        NB["NeoForgeBridge<br/>IModFileReader"]
        NI["InertFlywheelLanguageLoader<br/>bundled create_flywheel stays inert"]
        NP["ReceiverVerifierProcessor<br/>ClassProcessor before AT and Mixin"]
        NA["MigratedAccessTransformerProcessor<br/>registers renamed AT entries"]
        NB --> NI
    end
    FT -->|class bytes| DM["DemandMigration"]
    NB -->|mod jars| DM
    NP -->|class bytes| DM
    NA -->|access transformers| DM
    RP["BridgePackResources<br/>wraps each mod's resource pack"] -->|resources| DM
```

On Fabric, migration runs after the game's entrypoint patches and before class tweakers and Mixin. On NeoForge, it runs before access transformers and Mixin.

A requested class is migrated only when it uses the embedded engine:

```mermaid
flowchart TD
    Q["Loader requests a class"] --> O{"From a mod jar?"}
    O -- no --> K["Unchanged"]
    O -- yes --> A{"Uses the embedded engine,<br/>directly or through an<br/>affected supertype?"}
    A -- no --> K
    A -- yes --> P["Plan the jar, once"]
    P --> C["Compile the class"]
    C --> V["GeneratedClassValidator"]
    V --> L["Migrated bytes return to the loader"]
```

Planning indexes Create, Recipe Viewer when installed, the requesting jar and the affected jars it depends on. A later jar can extend the plan, but it cannot change native offsets or class names that were already emitted.

```mermaid
flowchart TB
    subgraph plan ["Plan: DemandMigration.plan, once per jar"]
        direction LR
        P1["MigrationPreparation<br/>ClientBehaviourRelocation, EngineTakeover,<br/>GUI fixes, PlatformAdapters"]
        P2["NamespaceRemapper<br/>embedded engine to CrankShaft"]
        P3["WriterAnalyzer, LayoutAnalyzer<br/>NormalizedLayouts: native storage"]
        P1 --> P2 --> P3
    end
    subgraph compile ["Compile: InstanceMigrationCompiler.Session, once per class"]
        direction LR
        C1["LayoutRewriter"] --> C2["SeedCompiler<br/>ConstructorSeeds"] --> C3["InstanceTreeMutationPatch"] --> C4["TransformSpecializer"] --> C5["ObjectMutationRewriter"] --> C6["NativeFieldRewriter<br/>and type remapping"]
    end
    plan --> compile
```

In short: Java instance fields become native memory accesses, per-frame writer lambdas become one-time seeds, and chains of JOML mutations write their final value once.

Resources go through the same `DemandMigration`:

```mermaid
flowchart LR
    M["MultiPackResourceManager"] -->|ResourceManagerPacksMixin| W["BridgePackResources"]
    W --> R{"Resource path"}
    R -->|"shared assets/flywheel/"| CS["CrankShaft's pack"]
    R -->|"JSON, configs, shaders, pack.mcmeta"| RW["Rewritten copy"]
    R -->|other| O["Original pack"]
```

The offline CLI (`src/offline`, Fabric only) plans and compiles every class at once in `JarMigration`. It writes replacement jars that run with CrankShaft and no bridge.

## Building

```bash
./gradlew build
./gradlew spotlessApply
./gradlew test -PcreateJar=$HOME/mods/create-fly.jar
./gradlew build -PcreateJar=$HOME/mods/create-fly.jar -PadaptedJar=$HOME/mods/create-adapted.jar -PadaptedAddonDirectory=$HOME/mods/adapted-addons -PneoCrankshaftJar=$HOME/mods/crankshaft-neoforge.jar
./gradlew audit -PcreateJar=$HOME/mods/create-fly.jar -PcrankshaftJar=$HOME/mods/crankshaft.jar "-PaddonJars=$HOME/mods/addon-a.jar;$HOME/mods/addon-b.jar"
./gradlew migrate -PcreateJar=$HOME/mods/create-fly.jar -PcrankshaftJar=$HOME/mods/crankshaft.jar "-PaddonJars=$HOME/mods/addon-a.jar;$HOME/mods/addon-b.jar"
./gradlew verifyIssue8 -PcreateJar=$HOME/mods/create-fly.jar
java -jar build/libs/create-fly-crankshaft-bridge-1.2.0-offline.jar --help
java -jar build/libs/create-fly-crankshaft-bridge-1.2.0-offline.jar migrate --target $HOME/mods/crankshaft.jar --input $HOME/mods/create-fly.jar --input $HOME/mods/addon-a.jar --output build/offline-mods
```

## Client tests

`scripts/Run-ClientTest.ps1` (Fabric) and `scripts/Run-NeoForgeClientTest.ps1` (NeoForge) build the test mods, stage an isolated profile and launch a hidden client. A run passes only if the client exits cleanly after printing `BRIDGE_CLIENT_TEST_PASSED`. Parameters are declared at the top of each script; the scenes are in `src/clientTest` and `src/neoforgeClientTest`.

The Fabric script needs an installed PrismLauncher runtime, and its default scene uses the issue 8 corpus, so run `verifyIssue8` first:

```bash
pwsh scripts/Run-ClientTest.ps1 -CreateJar $HOME/mods/create-fly.jar -FabricApiJar $HOME/mods/fabric-api.jar -AssetDirectory $HOME/minecraft-assets -GraphicsBackend vulkan -VulkanValidation
```

## Limitations

- Mixin shadows and accessors of migrated fields are rejected rather than converted.
- Reflection on migrated fields and writers with custom control flow are not handled.
- Signed and multi-release mod jars are rejected.
- Client-behaviour relocation covers constant, fixed-type registrations only.
- Not yet verified in game: contraptions, most Ponder scenes, Iris shader packs, multiplayer on dedicated servers, and macOS. Startup and frame-time gains have not been measured.

## License

Copyright (C) 2026 movblock <admin@movblock.mov>

Licensed under the GNU General Public License, version 3 or (at your option) any later version. See [LICENSE](LICENSE).
