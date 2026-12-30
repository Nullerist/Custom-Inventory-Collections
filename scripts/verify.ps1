param(
    [Parameter(Mandatory = $true)][string]$LibrariesDir,
    [Parameter(Mandatory = $true)][string]$EcjJar,
    [Parameter(Mandatory = $true)][string]$Java,
    [Parameter(Mandatory = $true)][string]$JarPath,
    [Parameter(Mandatory = $false)][string]$TestBuildDir = '',
    [switch]$AllowUnverifiedEcj
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$RepoRoot = [IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot)).TrimEnd('\')
Set-Location $RepoRoot

$ExpectedEcjSha256 = 'AC0BA5876EAF7EBB47749A0D1BE179C51F194B9DD0B875D1C09E1B530F5A2DB5'
$JarPath = [IO.Path]::GetFullPath($JarPath)

function Test-NoReparsePointInChain([string]$FullPath) {
    $cur = $FullPath
    while (-not [string]::IsNullOrEmpty($cur)) {
        if (Test-Path -LiteralPath $cur) {
            $item = Get-Item -LiteralPath $cur -Force
            if (($item.Attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) {
                throw "Refusing symlink/junction reparse point in path: $cur"
            }
        }
        $parent = Split-Path -Parent $cur
        if ([string]::IsNullOrEmpty($parent) -or $parent -eq $cur) { break }
        $cur = $parent
    }
}

function Assert-SafeWorkDir([string]$RawPath, [string]$DefaultPrefix) {
    if ([string]::IsNullOrWhiteSpace($RawPath)) {
        $stamp = (Get-Date).ToString('yyyyMMdd-HHmmss') + '-' + ([guid]::NewGuid().ToString('N').Substring(0, 8))
        $full = [IO.Path]::GetFullPath((Join-Path (Join-Path $RepoRoot 'build') "$DefaultPrefix-$stamp"))
    } else {
        $full = [IO.Path]::GetFullPath($RawPath)
    }
    $norm = $full.TrimEnd('\')
    $pathRoot = [IO.Path]::GetPathRoot($norm).TrimEnd('\')
    if ([string]::IsNullOrWhiteSpace($norm) -or $norm.Equals($pathRoot, [StringComparison]::OrdinalIgnoreCase)) {
        throw "Refusing filesystem/UNC root as TestBuildDir: $full"
    }
    if ($norm -match '(?i)(\\\.minecraft(\\|$)|\\mods(\\|$)|\\saves(\\|$)|\\config(\\|$)|\\options\.txt$)') {
        throw "Refusing game instance/protected directory as TestBuildDir: $full"
    }
    if ($norm.Equals($RepoRoot, [StringComparison]::OrdinalIgnoreCase) -or $RepoRoot.StartsWith($norm + '\', [StringComparison]::OrdinalIgnoreCase)) {
        throw "Refusing repository root or ancestor as TestBuildDir: $full"
    }
    foreach ($protectedName in @('src', 'res', 'test', 'dist', 'scripts', '.git')) {
        $pp = Join-Path $RepoRoot $protectedName
        if ($norm.Equals($pp, [StringComparison]::OrdinalIgnoreCase) -or $norm.StartsWith($pp + '\', [StringComparison]::OrdinalIgnoreCase)) {
            throw "Refusing protected directory as TestBuildDir: $full"
        }
    }
    if ($norm -match '(?i)\\archive-[^\\]+(\\|$)') {
        throw "Refusing archive directory as TestBuildDir: $full"
    }
    Test-NoReparsePointInChain $full
    if (Test-Path -LiteralPath $full -PathType Leaf) {
        throw "TestBuildDir points to an existing file: $full"
    }
    if (Test-Path -LiteralPath $full -PathType Container) {
        $existing = @(Get-ChildItem -LiteralPath $full -Force -ErrorAction Stop)
        if ($existing.Count -gt 0) {
            throw "Refusing non-empty TestBuildDir (will never recursively delete existing user paths): $full"
        }
    }
    [void](New-Item -ItemType Directory -Path $full -Force)
    return $full
}

$safeTestDir = Assert-SafeWorkDir $TestBuildDir 'tests'

if (-not (Test-Path -LiteralPath $Java -PathType Leaf)) { throw "Java executable not found: $Java" }
if (-not (Test-Path -LiteralPath $EcjJar -PathType Leaf)) { throw "ECJ JAR not found: $EcjJar" }
if (-not (Test-Path -LiteralPath $LibrariesDir -PathType Container)) { throw "LibrariesDir not found: $LibrariesDir" }
if (-not (Test-Path -LiteralPath $JarPath -PathType Leaf)) { throw "Target JAR not found: $JarPath" }

$ecjHash = (Get-FileHash -LiteralPath $EcjJar -Algorithm SHA256).Hash.ToUpperInvariant()
if ($ecjHash -ne $ExpectedEcjSha256) {
    if (-not $AllowUnverifiedEcj) {
        throw "ECJ SHA-256 mismatch: expected $ExpectedEcjSha256, got $ecjHash. Pass -AllowUnverifiedEcj only if you explicitly trust this compiler JAR."
    }
    Write-Warning "AllowUnverifiedEcj enabled: proceeding with unverified ECJ SHA-256=$ecjHash"
}

Write-Host "TestBuildDir: $safeTestDir"
Write-Host '=== 1. Pure-Java CollectionCoreTests (1.0.1) ==='
$coreOut = Join-Path $safeTestDir 'core'
New-Item -ItemType Directory -Path $coreOut -Force | Out-Null
& $Java -jar $EcjJar -proc:none -encoding UTF-8 -8 -warn:none -classpath $JarPath -d $coreOut (Join-Path $RepoRoot 'test\CollectionCoreTests.java')
if ($LASTEXITCODE -ne 0) { throw "CollectionCoreTests compile failed: $LASTEXITCODE" }
& $Java -cp "$JarPath;$coreOut" CollectionCoreTests
if ($LASTEXITCODE -ne 0) { throw "CollectionCoreTests failed: $LASTEXITCODE" }

Write-Host ''
Write-Host '=== 2. Isolated Real-MC CompoundTag/NbtIo Roundtrip Test ==='
$requiredLibs = @(
    'forge-1.20.1-47.4.32-client.jar',
    'forge-1.20.1-47.4.32-universal.jar',
    'javafmllanguage-1.20.1-47.4.32.jar',
    'fmlcore-1.20.1-47.4.32.jar',
    'fmlloader-1.20.1-47.4.32.jar',
    'mergetool-1.1.5-api.jar',
    'client-1.20.1-20230612.114412-srg.jar',
    'joml-1.10.5.jar',
    'log4j-api-2.19.0.jar',
    'log4j-core-2.19.0.jar',
    'eventbus-6.0.5.jar',
    'forgespi-7.0.1.jar',
    'maven-artifact-3.8.5.jar',
    'guava-31.1-jre.jar',
    'failureaccess-1.0.1.jar',
    'brigadier-1.1.8.jar',
    'datafixerupper-6.0.8.jar',
    'slf4j-api-2.0.1.jar',
    'gson-2.10.jar',
    'netty-buffer-4.1.82.Final.jar',
    'fastutil-8.5.9.jar',
    'commons-lang3-3.12.0.jar',
    'commons-io-2.11.0.jar',
    'authlib-4.0.43.jar',
    'asm-9.7.jar',
    'core-3.6.4.jar',
    'toml-3.6.4.jar'
)
$allLibs = @(Get-ChildItem -LiteralPath $LibrariesDir -Recurse -File -Filter '*.jar')
$mcCp = @($JarPath)
foreach ($name in $requiredLibs) {
    $lib = $allLibs | Where-Object { $_.Name -eq $name } | Select-Object -First 1
    if ($lib) { $mcCp += $lib.FullName }
}
$mcCpStr = ($mcCp -join ';')
$mcOut = Join-Path $safeTestDir 'mc'
New-Item -ItemType Directory -Path $mcOut -Force | Out-Null
& $Java -jar $EcjJar -proc:none -encoding UTF-8 -8 -warn:none -classpath $mcCpStr -d $mcOut (Join-Path $RepoRoot 'test\RealMinecraftNbtRoundtripTest.java')
if ($LASTEXITCODE -ne 0) { throw "RealMinecraftNbtRoundtripTest compile failed: $LASTEXITCODE" }
& $Java -cp "$mcCpStr;$mcOut" RealMinecraftNbtRoundtripTest
if ($LASTEXITCODE -ne 0) { throw "RealMinecraftNbtRoundtripTest failed: $LASTEXITCODE" }

Write-Host ''
Write-Host '=== 3. JAR Structure, Zero-Mixin, Strict MC [1.20.1] & Independence Audit ==='
$z = [IO.Compression.ZipFile]::OpenRead($JarPath)
try {
    $entries = @($z.Entries | Select-Object -ExpandProperty FullName)
    $backslashes = @($entries | Where-Object { $_.Contains('\') }).Count
    if ($backslashes -ne 0) { throw "JAR contains backslash paths!" }
    foreach ($req in @(
        'META-INF/mods.toml',
        'META-INF/THIRD_PARTY_NOTICES.txt',
        'pack.mcmeta',
        'logo.png',
        'assets/inventorycollections/textures/gui/collection_entry.png',
        'assets/inventorycollections/pinyin/han_pinyin.txt',
        'assets/inventorycollections/lang/zh_cn.json',
        'assets/inventorycollections/lang/en_us.json'
    )) {
        if ($entries -notcontains $req) { throw "Missing required JAR entry: $req" }
    }
    foreach ($e in ($z.Entries | Where-Object { $_.FullName.EndsWith('.class') })) {
        $ms = New-Object IO.MemoryStream
        $st = $e.Open(); $st.CopyTo($ms); $st.Dispose()
        $ascii = [Text.Encoding]::GetEncoding('ISO-8859-1').GetString($ms.ToArray())
        $ms.Dispose()
        if ($ascii -match 'mods/flammpfeil/slashblade|top/theillusivec4/curios|mezz/jei|yalter/mousetweaks|org/anti_ad/mc/ipn|com/ibm/icu') {
            throw "Unexpected hard dependency reference in $($e.FullName)"
        }
        if ($ascii -match 'f_13158_|f_13161_') {
            throw "Hardcoded ItemTags SRG reference in $($e.FullName)"
        }
    }
    $srToml = New-Object IO.StreamReader(($z.GetEntry('META-INF/mods.toml')).Open(), [Text.Encoding]::UTF8)
    $tomlTxt = $srToml.ReadToEnd(); $srToml.Dispose()
    if ($tomlTxt -notmatch 'version="1\.0\.1"') { throw "mods.toml version is not 1.0.0!" }
    if ($tomlTxt -notmatch 'versionRange="\[1\.20\.1\]"') { throw "mods.toml minecraft versionRange is not strict [1.20.1]!" }
    $srEn = New-Object IO.StreamReader(($z.GetEntry('assets/inventorycollections/lang/en_us.json')).Open(), [Text.Encoding]::UTF8)
    $enObj = $srEn.ReadToEnd() | ConvertFrom-Json; $srEn.Dispose()
    $srZh = New-Object IO.StreamReader(($z.GetEntry('assets/inventorycollections/lang/zh_cn.json')).Open(), [Text.Encoding]::UTF8)
    $zhObj = $srZh.ReadToEnd() | ConvertFrom-Json; $srZh.Dispose()
    $enNames = $enObj.PSObject.Properties.Name
    $zhNames = $zhObj.PSObject.Properties.Name
    if (($enNames | Where-Object { $zhNames -notcontains $_ }).Count -ne 0 -or ($zhNames | Where-Object { $enNames -notcontains $_ }).Count -ne 0) {
        throw "Language key mismatch between en_us.json and zh_cn.json!"
    }
    $srMeta = New-Object IO.StreamReader(($z.GetEntry('pack.mcmeta')).Open(), [Text.Encoding]::UTF8)
    $null = $srMeta.ReadToEnd() | ConvertFrom-Json; $srMeta.Dispose()
    Write-Output "  JAR entries: $($entries.Count) | backslashes: $backslashes | lang parity: $($enNames.Count) | MC [1.20.1] OK"
} finally {
    $z.Dispose()
}
Write-Host 'ALL PORTABLE 1.0.1 VERIFICATIONS PASSED!' -ForegroundColor Green
