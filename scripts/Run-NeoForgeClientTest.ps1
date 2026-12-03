param (
    [Parameter(Mandatory)][string]$CreateJar,
    [Parameter(Mandatory)][string]$CrankshaftJar,
    [Parameter(Mandatory)][string]$OriginalCreateJar,
    [Parameter(Mandatory)][AllowEmptyCollection()][string[]]$AddonJars,
    [Parameter(Mandatory)][string]$VersionJson,
    [Parameter(Mandatory)][string]$LibraryDirectory,
    [Parameter(Mandatory)][string]$AssetDirectory,
    [string]$AssetIndex,
    [string]$MinecraftVersion = '26.2',
    [string]$JavaHome = $env:JAVA_HOME,
    [ValidateSet('opengl', 'vulkan')][string]$GraphicsBackend = 'opengl',
    [switch]$BaseOnly,
    [int]$TimeoutSeconds = 300
)

$ErrorActionPreference = 'Stop'
$projectDirectory = Split-Path $PSScriptRoot
$label = Get-Date -Format 'yyyyMMdd-HHmmss-fff'
$testDirectory = Join-Path $projectDirectory "build/neoforge-client-$GraphicsBackend-$label"
$gameDirectory = Join-Path $testDirectory 'game'
$modsDirectory = Join-Path $gameDirectory 'mods'
New-Item -ItemType Directory -Path $modsDirectory, (Join-Path $gameDirectory 'create_original'), (Join-Path $gameDirectory 'config') -Force | Out-Null
$metadata = Get-Content -LiteralPath $VersionJson -Raw | ConvertFrom-Json
if (!$AssetIndex) { $AssetIndex = $metadata.assetIndex.id }
if (!(Test-Path -LiteralPath (Join-Path $AssetDirectory "indexes/$AssetIndex.json") -PathType Leaf)) { throw "Missing asset index: $AssetDirectory/indexes/$AssetIndex.json" }

function Test-Rules($Rules) {
    $allowed = !$Rules
    foreach ($rule in $Rules) {
        if ($rule.os.name -and $rule.os.name -notin @('windows', 'universal')) { continue }
        if ($rule.os.arch -and $rule.os.arch -notin @('amd64', 'x86_64')) { continue }
        if ($rule.features) { continue }
        $allowed = $rule.action -eq 'allow'
    }
    return $allowed
}

$libraries = [Collections.Generic.List[string]]::new()
foreach ($library in $metadata.libraries) {
    if (!(Test-Rules $library.rules)) { continue }
    $path = Join-Path $LibraryDirectory $library.downloads.artifact.path
    if (!(Test-Path -LiteralPath $path -PathType Leaf)) { throw "Install the launcher's missing library: $path" }
    $libraries.Add($path)
}
$versionDirectory = Split-Path $VersionJson
$gameJar = Join-Path $versionDirectory ($metadata.jar + '.jar')
if (!(Test-Path -LiteralPath $gameJar -PathType Leaf)) { throw "Missing launcher game jar: $gameJar" }
$libraries.Add($gameJar)
$nativeDirectory = Join-Path $versionDirectory 'natives-windows-x86_64'
if (!(Test-Path -LiteralPath $nativeDirectory -PathType Container)) { throw "Missing launcher natives: $nativeDirectory" }
$values = @{
    natives_directory = $nativeDirectory
    launcher_name = 'create-bridge-test'
    launcher_version = '1'
    classpath = $libraries -join ';'
    library_directory = $LibraryDirectory
    auth_player_name = 'BridgeTest'
    version_name = $metadata.id
    game_directory = $gameDirectory
    assets_root = $AssetDirectory
    assets_index_name = $AssetIndex
    auth_uuid = '00000000-0000-0000-0000-000000000001'
    auth_access_token = '0'
    clientid = ''
    auth_xuid = ''
    version_type = 'release'
}

function Expand-Arguments($Items) {
    foreach ($item in $Items) {
        if ($item -is [string]) { $arguments = @($item) }
        elseif (Test-Rules $item.rules) { $arguments = @($item.value) }
        else { continue }
        foreach ($argument in $arguments) {
            [regex]::Replace($argument, '\$\{([^}]+)\}', {
                param($match)
                $key = $match.Groups[1].Value
                if (!$values.ContainsKey($key)) { throw "Unknown launcher variable: $key" }
                $values[$key]
            }).Replace('\', '/')
        }
    }
}

$gameArguments = @(Expand-Arguments $metadata.arguments.game)
$neoIndex = [Array]::IndexOf($gameArguments, '--fml.neoForgeVersion')
if ($neoIndex -lt 0) { throw 'The supplied profile is not a NeoForge production profile' }
$neoVersion = $gameArguments[$neoIndex + 1]
$compileClasspath = @($libraries) + @(
    (Join-Path $LibraryDirectory "net/neoforged/minecraft-client-patched/$neoVersion/minecraft-client-patched-$neoVersion.jar"),
    (Join-Path $LibraryDirectory "net/neoforged/neoforge/$neoVersion/neoforge-$neoVersion-universal.jar")
)
foreach ($path in $compileClasspath) {
    if (!(Test-Path -LiteralPath $path -PathType Leaf)) { throw "Missing NeoForge compile input: $path" }
}
$classpathFile = Join-Path $testDirectory 'compile-classpath.txt'
$compileClasspath | Set-Content -LiteralPath $classpathFile -Encoding utf8NoBOM

$engineJar = Join-Path $testDirectory 'adapted-flywheel.jar'
$createArchive = [IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $CreateJar).Path)
try {
    $reader = [IO.StreamReader]::new($createArchive.GetEntry('META-INF/jarjar/metadata.json').Open())
    try { $embedded = $reader.ReadToEnd() | ConvertFrom-Json } finally { $reader.Dispose() }
    $engines = @($embedded.jars | Where-Object { $_.identifier.group -eq 'dev.engine-room.create_flywheel' })
    if ($engines.Count -ne 1) { throw 'This client test requires an isolated Create: Adapted release such as 1.31' }
    [IO.Compression.ZipFileExtensions]::ExtractToFile($createArchive.GetEntry($engines[0].path), $engineJar)
} finally { $createArchive.Dispose() }

Push-Location $projectDirectory
try {
    & ./gradlew.bat jar neoforgeClientTestJar neoforgeClientTestBootstrapJar "-PneoClientClasspathFile=$classpathFile" "-PneoCrankshaftJar=$CrankshaftJar" "-PadaptedEngineJar=$engineJar" "-PclientMinecraftVersion=$MinecraftVersion" --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'Bridge/client-test build failed' }
} finally { Pop-Location }
$bridgeVersion = ((Get-Content (Join-Path $projectDirectory 'gradle.properties') | Where-Object { $_ -match '^bridge_version=' }) -split '=', 2)[1]
$bridgeJar = Join-Path $projectDirectory "build/libs/create-fly-crankshaft-bridge-$bridgeVersion.jar"
$smokeJar = Join-Path $projectDirectory "build/libs/create-fly-crankshaft-bridge-$bridgeVersion-neoforge-client-test.jar"
$bootstrapJar = Join-Path $projectDirectory "build/libs/create-fly-crankshaft-bridge-$bridgeVersion-neoforge-client-test-bootstrap.jar"
Copy-Item -LiteralPath @($CreateJar, $CrankshaftJar, $bridgeJar, $smokeJar) -Destination $modsDirectory
if ($AddonJars.Count) { Copy-Item -LiteralPath $AddonJars -Destination $modsDirectory }
Copy-Item -LiteralPath $OriginalCreateJar -Destination (Join-Path $gameDirectory 'create_original')
$backend = if ($GraphicsBackend -eq 'vulkan') { 'flywheel:vk_indirect' } else { 'flywheel:indirect' }
@(('backend = "' + $backend + '"'), '[flw_backends]', 'terrain = "OFF"') |
    Set-Content -LiteralPath (Join-Path $gameDirectory 'config/crankshaft-client.toml') -Encoding utf8NoBOM
# FML 11.0.16's early OpenGL window cannot be reused as a Vulkan surface.
'earlyWindowControl = false' | Set-Content -LiteralPath (Join-Path $gameDirectory 'config/fml.toml') -Encoding utf8NoBOM
'showLoadWarnings = false' | Set-Content -LiteralPath (Join-Path $gameDirectory 'config/neoforge-client.toml') -Encoding utf8NoBOM
@(('preferredGraphicsBackend:"' + $GraphicsBackend + '"'), 'fullscreen:false', 'pauseOnLostFocus:false', 'renderDistance:6', 'simulationDistance:5', 'maxFps:120') |
    Set-Content -LiteralPath (Join-Path $gameDirectory 'options.txt') -Encoding utf8NoBOM

$argumentsFile = Join-Path $testDirectory 'launch.args'
$values.classpath += ';' + $bootstrapJar
$arguments = @('-Xmx6g', '-Xms1g', '-Djava.awt.headless=true', "-Dbridge.clientTest.backend=$backend") + @(Expand-Arguments $metadata.arguments.jvm) + @('mov.movblock.clienttest.boot.HeadlessClient') + $gameArguments + @('--width', '854', '--height', '480', '--graphicsBackend', $GraphicsBackend)
if ($BaseOnly) { $arguments = @('-Dbridge.clientTest.baseOnly=true') + $arguments }
$arguments | ForEach-Object { $_.Replace('\', '/') | ConvertTo-Json -Compress } |
    Set-Content -LiteralPath $argumentsFile -Encoding utf8NoBOM
$manifest = @{
    graphicsBackend = $GraphicsBackend
    baseOnly = [bool]$BaseOnly
    minecraft = $MinecraftVersion
    neoforge = $neoVersion
    versionJson = (Resolve-Path -LiteralPath $VersionJson).Path
    inputs = @(@($CreateJar, $CrankshaftJar, $OriginalCreateJar, $bridgeJar, $smokeJar, $bootstrapJar) + $AddonJars | ForEach-Object {
        @{ file = [IO.Path]::GetFileName($_); sha256 = (Get-FileHash -LiteralPath $_ -Algorithm SHA256).Hash }
    })
}
$manifest | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $testDirectory 'inputs.json') -Encoding utf8NoBOM
$process = Start-Process -FilePath (Join-Path $JavaHome 'bin/java.exe') -ArgumentList ('@"' + $argumentsFile + '"') -WorkingDirectory $gameDirectory -WindowStyle Hidden -RedirectStandardOutput (Join-Path $testDirectory 'stdout.log') -RedirectStandardError (Join-Path $testDirectory 'stderr.log') -PassThru
Write-Output "NeoForge client test PID $($process.Id): $testDirectory"
try {
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while (!$process.HasExited -and (Get-Date) -lt $deadline) { Start-Sleep -Seconds 2; $process.Refresh() }
    if (!$process.HasExited) { throw "Client test timed out: $testDirectory" }
    $process.WaitForExit()
    @{ pid = $process.Id; exitCode = $process.ExitCode } | ConvertTo-Json |
        Set-Content -LiteralPath (Join-Path $testDirectory 'process-status.json') -Encoding utf8NoBOM
    if ($process.ExitCode -ne 0 -or !(Test-Path -LiteralPath (Join-Path $gameDirectory 'adapted-smoke-passed.txt')) -or (Test-Path -LiteralPath (Join-Path $gameDirectory 'adapted-smoke-failed.txt'))) {
        throw "Client test failed; inspect $testDirectory/stdout.log and stderr.log"
    }
    Write-Output "ADAPTED_CLIENT_TEST_PASSED: $testDirectory"
} finally {
    if (!$process.HasExited) { $process.Kill($true); $process.WaitForExit() }
}
