param (
    [Parameter(Mandatory)]
    [string]$CreateJar,
    [Parameter(Mandatory)]
    [string]$FabricApiJar,
    [Parameter(Mandatory)]
    [string]$AssetDirectory,
    [string]$AssetIndex = '26.2-32',
    [string]$MinecraftVersion = '26.2',
    [string]$GameTestApiVersion = '6.0.2+0f4f1dca9e',
    [string]$LwjglVersion = '3.4.1',
    [string]$LoaderVersion = '0.19.5',
    [string]$LauncherDirectory = (Join-Path $env:APPDATA 'PrismLauncher'),
    [string]$JavaHome = $env:JAVA_HOME,
    [ValidateSet('opengl', 'vulkan')]
    [string]$GraphicsBackend = 'opengl',
    [ValidateSet('', 'flywheel:off', 'flywheel:indirect', 'flywheel:vk_indirect', 'flywheel:gl_mesh_shader', 'flywheel:vk_mesh_shader')]
    [string]$CrankshaftBackend = '',
    [ValidateSet('', 'off', 'translucent', 'opaque', 'full')]
    [string]$TerrainMode = '',
    [string]$SodiumJar,
    [string]$NtmJar,
    [string]$NtmNativesJar,
    [string]$CrankshaftJar,
    [string]$BridgeJar,
    [string]$OfflineDirectory,
    [ValidatePattern('^[a-zA-Z0-9-]+$')]
    [string]$RunLabel,
    [string[]]$AddonJars,
    [string[]]$ExtraModJars = @(),
    [switch]$WaterWheelScene,
    [switch]$HeadlampScene,
    [switch]$VisualInitializationScene,
    [switch]$DumpRuntimeBytecode,
    [switch]$OmitNtmBodies,
    [switch]$VulkanValidation,
    [int]$TimeoutSeconds = 300
)

$ErrorActionPreference = 'Stop'
if (@($WaterWheelScene, $HeadlampScene, $VisualInitializationScene).Where({ $_ }).Count -gt 1) {
    throw 'Select only one focused client scene'
}
$projectDirectory = Split-Path $PSScriptRoot
$corpusDirectory = Join-Path $projectDirectory 'build/compatibility/issue-8'
$corpus = Get-Content (Join-Path $projectDirectory 'compatibility/issue-8.json') -Raw | ConvertFrom-Json
if (!$CrankshaftBackend) {
    $CrankshaftBackend = if ($GraphicsBackend -eq 'vulkan') { 'flywheel:vk_indirect' } else { 'flywheel:indirect' }
}
if (!$TerrainMode) {
    $TerrainMode = if ($CrankshaftBackend.EndsWith('mesh_shader')) { 'full' } else { 'translucent' }
}
$testSubdirectory = if ($GraphicsBackend -eq 'vulkan') { 'build/client-test-vulkan' } else { 'build/client-test' }
if ($CrankshaftBackend.EndsWith('mesh_shader')) {
    if (!$SodiumJar) {
        throw 'Mesh shader backends require -SodiumJar=<Sodium 0.9.2 jar>'
    }
    $testSubdirectory = if ($GraphicsBackend -eq 'vulkan') { 'build/client-test-vk-mesh' } else { 'build/client-test-gl-mesh' }
}
if ($MinecraftVersion -ne '26.2') {
    $testSubdirectory += '-' + $MinecraftVersion
}
if ($NtmJar) {
    $testSubdirectory += '-ntm'
}
if ($OmitNtmBodies) {
    if (!$NtmJar) {
        throw '-OmitNtmBodies requires -NtmJar'
    }
    $testSubdirectory += '-without-ntm-bodies'
}
if ($RunLabel) {
    $testSubdirectory += '-' + $RunLabel
}
$testDirectory = Join-Path $projectDirectory $testSubdirectory
$gameDirectory = Join-Path $testDirectory 'game'
$modsDirectory = Join-Path $gameDirectory 'mods'
New-Item -ItemType Directory -Path $modsDirectory -Force | Out-Null
$configDirectory = Join-Path $gameDirectory 'config'
New-Item -ItemType Directory -Path $configDirectory -Force | Out-Null
# Iris selects renderer Mixins from this preference rather than --graphicsBackend.
$optionsFile = Join-Path $gameDirectory 'options.txt'
$options = if (Test-Path -LiteralPath $optionsFile) { @(Get-Content -LiteralPath $optionsFile) } else { @() }
$options = @($options | Where-Object { !$_.StartsWith('preferredGraphicsBackend:') -and !$_.StartsWith('fullscreen:') -and !$_.StartsWith('pauseOnLostFocus:') })
$options += 'preferredGraphicsBackend:"' + $GraphicsBackend + '"'
$options += @('fullscreen:false', 'pauseOnLostFocus:false')
$options | Set-Content -LiteralPath $optionsFile -Encoding utf8NoBOM
@{ backend = $CrankshaftBackend; flw_backends = @{ terrain = $TerrainMode } } | ConvertTo-Json -Depth 3 |
    Set-Content -LiteralPath (Join-Path $configDirectory 'crankshaft.json') -Encoding utf8NoBOM
Get-ChildItem -LiteralPath $modsDirectory -Force -File -Filter '*.jar' | ForEach-Object {
    Remove-Item -LiteralPath $_.FullName
}

$libraries = [Collections.Generic.List[string]]::new()
$metadataJvmArguments = [Collections.Generic.List[string]]::new()
$metadataPaths = @(
    ('net.minecraft/' + $MinecraftVersion + '.json')
    ('org.lwjgl3/' + $LwjglVersion + '.json')
    ('net.fabricmc.fabric-loader/' + $LoaderVersion + '.json')
)
foreach ($metadataPath in $metadataPaths) {
    $metadata = Get-Content (Join-Path $LauncherDirectory ('meta/' + $metadataPath)) -Raw | ConvertFrom-Json
    foreach ($argument in $metadata.'+jvmArgs') {
        $metadataJvmArguments.Add($argument)
    }
    foreach ($library in $metadata.libraries) {
        $allowed = !$library.rules
        foreach ($rule in $library.rules) {
            if (!$rule.os -or ($rule.os.name -eq 'windows' -and (!$rule.os.arch -or 'amd64' -match $rule.os.arch))) {
                $allowed = $rule.action -eq 'allow'
            }
        }
        if (!$allowed) {
            continue
        }
        $coordinate = $library.name.Split(':')
        $relativeDirectory = $coordinate[0].Replace('.', '/') + '/' + $coordinate[1] + '/' + $coordinate[2]
        $artifact = $library.downloads.artifact
        if ($artifact) {
            $filename = [IO.Path]::GetFileName(([Uri]$artifact.url).AbsolutePath)
            $url = $artifact.url
        } else {
            $filename = $coordinate[1] + '-' + $coordinate[2] + '.jar'
            $url = $library.url.TrimEnd('/') + '/' + $relativeDirectory + '/' + $filename
        }
        $path = Join-Path $LauncherDirectory ('libraries/' + $relativeDirectory + '/' + $filename)
        if (!(Test-Path -LiteralPath $path)) {
            $path = Join-Path $testDirectory ('libraries/' + $relativeDirectory + '/' + $filename)
            New-Item -ItemType Directory -Path (Split-Path $path) -Force | Out-Null
            if (!(Test-Path -LiteralPath $path)) {
                Invoke-WebRequest -Uri $url -OutFile $path
            }
        }
        $libraries.Add($path)
    }
}
$gameJar = Join-Path $LauncherDirectory ('libraries/com/mojang/minecraft/' + $MinecraftVersion + '/minecraft-' + $MinecraftVersion + '-client.jar')
if (!(Test-Path -LiteralPath $gameJar)) {
    throw "Minecraft $MinecraftVersion is not installed: $gameJar"
}
$libraries.Add($gameJar)
$target = if ($CrankshaftJar) { $CrankshaftJar } else { Join-Path $corpusDirectory $corpus.target.filename }
$compileClasspathFile = Join-Path $testDirectory 'compile-classpath.txt'
($libraries + @($target)) | Set-Content -LiteralPath $compileClasspathFile -Encoding utf8NoBOM
$buildTasks = @('jar', 'clientTestJar', 'stageClientTestDependencies')
if ($DumpRuntimeBytecode) {
    $buildTasks += 'runtimeDumpAgentJar'
}
& (Join-Path $projectDirectory 'gradlew.bat') -p $projectDirectory @buildTasks ('-PclientTestClasspathFile=' + $compileClasspathFile) ('-PclientGameTestApiVersion=' + $GameTestApiVersion) ('-PclientMinecraftVersion=' + $MinecraftVersion)
if ($LASTEXITCODE -ne 0) {
    throw 'Client test mod build failed'
}

$version = (Get-Content (Join-Path $projectDirectory 'gradle.properties') | Where-Object { $_ -match '^bridge_version=' }).Split('=')[1]
$productionJar = if ($BridgeJar) { $BridgeJar } else { Join-Path $projectDirectory ('build/libs/create-fly-crankshaft-bridge-' + $version + '.jar') }
$testJar = Join-Path $projectDirectory ('build/libs/create-fly-crankshaft-bridge-' + $version + '-client-test.jar')
$sceneAddons = if ($PSBoundParameters.ContainsKey('AddonJars')) {
    $AddonJars
} else {
    @($corpus.addons | ForEach-Object { Join-Path $corpusDirectory $_.filename })
}
$modJars = if ($OfflineDirectory) {
    @($FabricApiJar, $target, $testJar) + @(Get-ChildItem -LiteralPath $OfflineDirectory -File -Filter '*.jar' | ForEach-Object { $_.FullName })
} else {
    @($CreateJar, $FabricApiJar, $target, $productionJar, $testJar) + $sceneAddons
}
$modJars += @($SodiumJar, $NtmJar, $NtmNativesJar) | Where-Object { $_ }
$modJars += $ExtraModJars
foreach ($path in $modJars) {
    Copy-Item -LiteralPath $path -Destination $modsDirectory -Force
}
Get-ChildItem (Join-Path $projectDirectory 'build/client-test/test-mod-dependencies') -File -Filter '*.jar' | ForEach-Object {
    Copy-Item -LiteralPath $_.FullName -Destination $modsDirectory -Force
}

$arguments = $metadataJvmArguments.ToArray() + @(
    '-Xmx8G', '--enable-native-access=ALL-UNNAMED',
    '-Dfabric.noGui=true', '-Djava.awt.headless=true',
    '-Dfabric.client.gametest', '-Dfabric.client.gametest.modid=create_bridge_client_test',
    ('-Dbridge.clientTest.graphicsBackend=' + $GraphicsBackend),
    ('-Dbridge.clientTest.crankshaftBackend=' + $CrankshaftBackend),
    ('-Dbridge.clientTest.terrainMode=' + $TerrainMode),
    ('-Dfabric.gameJarPath=' + $gameJar),
    '-cp', ($libraries -join [IO.Path]::PathSeparator),
    'net.fabricmc.loader.impl.launch.knot.KnotClient',
    '--username', 'BridgeTest', '--uuid', '00000000000000000000000000000001', '--accessToken', '0',
    '--version', $MinecraftVersion, '--versionType', 'release', '--gameDir', $gameDirectory,
    '--graphicsBackend', $GraphicsBackend.ToUpperInvariant(),
    '--assetsDir', $AssetDirectory, '--assetIndex', $AssetIndex,
    '--width', '960', '--height', '540'
)
if ($VulkanValidation) {
    $arguments += '--vulkanValidation'
}
if ($WaterWheelScene) {
    $arguments = @('-Dbridge.clientTest.waterWheels=true') + $arguments
}
if ($HeadlampScene) {
    $arguments = @('-Dbridge.clientTest.headlamps=true') + $arguments
}
if ($VisualInitializationScene) {
    $arguments = @('-Dbridge.clientTest.visualInitialization=true') + $arguments
}
if ($OmitNtmBodies) {
    $arguments = @('-Dbridge.clientTest.omitNtmBodies=true') + $arguments
}
if ($DumpRuntimeBytecode) {
    $dumpDirectory = Join-Path $testDirectory ('bytecode/' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
    $agentJar = Join-Path $projectDirectory ('build/libs/create-fly-crankshaft-bridge-' + $version + '-runtime-dump-agent.jar')
    $arguments = @(('-javaagent:' + $agentJar + '=' + $dumpDirectory), '-Dbridge.clientTest.dumpRuntimeBytecode=true') + $arguments
    Write-Output "Runtime bytecode capture: $dumpDirectory"
}
$argumentFile = Join-Path $testDirectory 'client.args'
# An argument file avoids Windows command-line limits without combining or reinterpreting paths.
$arguments | ForEach-Object { '"' + $_.Replace('\', '/').Replace('"', '\"') + '"' } | Set-Content -LiteralPath $argumentFile -Encoding utf8NoBOM
$stdout = Join-Path $testDirectory 'stdout.log'
$stderr = Join-Path $testDirectory 'stderr.log'
$launch = @{
    FilePath = Join-Path $JavaHome 'bin/java.exe'
    ArgumentList = '@"' + $argumentFile + '"'
    WorkingDirectory = $gameDirectory
    WindowStyle = 'Hidden'
    RedirectStandardOutput = $stdout
    RedirectStandardError = $stderr
    PassThru = $true
}
$process = Start-Process @launch
Write-Output "Client PID $($process.Id); logs: $testDirectory"
try {
    if (!$process.WaitForExit($TimeoutSeconds * 1000)) {
        $threadDump = Join-Path $testDirectory 'timeout-threads.log'
        $jcmd = Join-Path $JavaHome 'bin/jcmd.exe'
        if (Test-Path -LiteralPath $jcmd) {
            & $jcmd $process.Id Thread.print > $threadDump 2>&1
        }
        throw "Client test exceeded $TimeoutSeconds seconds"
    }
    $process.Refresh()
    if ($process.ExitCode -ne 0) {
        throw "Client exited with code $($process.ExitCode); inspect $stdout and $stderr"
    }
    if (!(Select-String -LiteralPath $stdout -Pattern 'BRIDGE_CLIENT_TEST_PASSED' -Quiet)) {
        throw "Client exited without completing the test; inspect $stdout"
    }
    if ($VulkanValidation -and (Select-String -LiteralPath $stdout, $stderr -Pattern 'VUID-' -Quiet)) {
        throw "Vulkan validation reported a spec violation; inspect $stdout and $stderr"
    }
    if ($DumpRuntimeBytecode) {
        if ((Select-String -LiteralPath $stdout, $stderr -Pattern 'BRIDGE_RUNTIME_BYTECODE_ERROR' -Quiet) -or
                !(Test-Path -LiteralPath (Join-Path $dumpDirectory 'manifest.tsv')) -or
                !(Test-Path -LiteralPath (Join-Path $dumpDirectory 'summary.properties'))) {
            throw "Runtime bytecode capture failed; inspect $stdout and $stderr"
        }
        $summary = Get-Content -LiteralPath (Join-Path $dumpDirectory 'summary.properties') -Raw | ConvertFrom-StringData
        $dumpRows = @(Import-Csv -LiteralPath (Join-Path $dumpDirectory 'manifest.tsv') -Delimiter "`t")
        if ([int]$summary.errors -ne 0 -or [int]$summary.classes -le 0 -or $dumpRows.Count -ne [int]$summary.classes) {
            throw "Incomplete runtime bytecode capture: $dumpDirectory"
        }
        Write-Output "Captured $($dumpRows.Count) runtime classes: $dumpDirectory"
    }
    Write-Output "Client startup, $GraphicsBackend / $CrankshaftBackend / terrain=$TerrainMode rendering, and resource reload passed."
} finally {
    if (!$process.HasExited) {
        Stop-Process -Id $process.Id -Force
    }
}
