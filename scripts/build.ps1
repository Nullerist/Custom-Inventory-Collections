param(
    [Parameter(Mandatory = $true)][string]$LibrariesDir,
    [Parameter(Mandatory = $true)][string]$EcjJar,
    [Parameter(Mandatory = $true)][string]$Java,
    [Parameter(Mandatory = $false)][string]$OutDir = '',
    [Parameter(Mandatory = $false)][string]$BuildDir = '',
    [switch]$AllowUnverifiedEcj
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$RepoRoot = [IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot)).TrimEnd('\')
Set-Location $RepoRoot

$ExpectedEcjSha256 = 'AC0BA5876EAF7EBB47749A0D1BE179C51F194B9DD0B875D1C09E1B530F5A2DB5'
$ArtifactName = 'InventoryCollections-1.0.1.jar'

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

function Assert-NotProtectedPath([string]$FullPath, [string]$Label) {
    $norm = $FullPath.TrimEnd('\')
    $pathRoot = [IO.Path]::GetPathRoot($norm).TrimEnd('\')
    if ([string]::IsNullOrWhiteSpace($norm) -or $norm.Equals($pathRoot, [StringComparison]::OrdinalIgnoreCase)) {
        throw "Refusing filesystem/UNC root as $Label : $FullPath"
    }
    if ($norm -match '(?i)(\\\.minecraft(\\|$)|\\mods(\\|$)|\\saves(\\|$)|\\config(\\|$)|\\options\.txt$)') {
        throw "Refusing game instance/protected directory as $Label : $FullPath"
    }
    if ($norm.Equals($RepoRoot, [StringComparison]::OrdinalIgnoreCase)) {
        throw "Refusing repository root as $Label : $FullPath"
    }
    if ($RepoRoot.StartsWith($norm + '\', [StringComparison]::OrdinalIgnoreCase)) {
        throw "Refusing ancestor of repository root as $Label : $FullPath"
    }
    foreach ($protectedName in @('src', 'res', 'test', 'scripts', '.git')) {
        $pp = Join-Path $RepoRoot $protectedName
        if ($norm.Equals($pp, [StringComparison]::OrdinalIgnoreCase) -or $norm.StartsWith($pp + '\', [StringComparison]::OrdinalIgnoreCase)) {
            throw "Refusing protected source/metadata directory as $Label : $FullPath"
        }
    }
    if ($norm -match '(?i)\\archive-[^\\]+(\\|$)') {
        throw "Refusing archive directory as $Label : $FullPath"
    }
}

function Assert-SafeWorkDir([string]$RawPath, [string]$DefaultPrefix) {
    if ([string]::IsNullOrWhiteSpace($RawPath)) {
        $stamp = (Get-Date).ToString('yyyyMMdd-HHmmss') + '-' + ([guid]::NewGuid().ToString('N').Substring(0, 8))
        $full = [IO.Path]::GetFullPath((Join-Path (Join-Path $RepoRoot 'build') "$DefaultPrefix-$stamp"))
    } else {
        $full = [IO.Path]::GetFullPath($RawPath)
    }
    Assert-NotProtectedPath $full 'BuildDir'
    $distPath = Join-Path $RepoRoot 'dist'
    if ($full.TrimEnd('\').Equals($distPath, [StringComparison]::OrdinalIgnoreCase) -or $full.StartsWith($distPath + '\', [StringComparison]::OrdinalIgnoreCase)) {
        throw "Refusing dist directory as BuildDir: $full"
    }
    Test-NoReparsePointInChain $full
    if (Test-Path -LiteralPath $full -PathType Leaf) {
        throw "BuildDir points to an existing file: $full"
    }
    if (Test-Path -LiteralPath $full -PathType Container) {
        $existing = @(Get-ChildItem -LiteralPath $full -Force -ErrorAction Stop)
        if ($existing.Count -gt 0) {
            throw "Refusing non-empty BuildDir (will never recursively delete existing user paths): $full"
        }
    }
    [void](New-Item -ItemType Directory -Path $full -Force)
    return $full
}

function Assert-SafeOutDir([string]$RawPath) {
    if ([string]::IsNullOrWhiteSpace($RawPath)) {
        $full = [IO.Path]::GetFullPath((Join-Path $RepoRoot 'dist'))
    } else {
        $full = [IO.Path]::GetFullPath($RawPath)
    }
    Assert-NotProtectedPath $full 'OutDir'
    Test-NoReparsePointInChain $full
    if (Test-Path -LiteralPath $full -PathType Leaf) {
        throw "OutDir points to an existing file: $full"
    }
    [void](New-Item -ItemType Directory -Path $full -Force)
    return $full
}

$workDir = Assert-SafeWorkDir $BuildDir 'work'
$safeOutDir = Assert-SafeOutDir $OutDir

if (-not (Test-Path -LiteralPath $Java -PathType Leaf)) { throw "Java executable not found: $Java" }
if (-not (Test-Path -LiteralPath $EcjJar -PathType Leaf)) { throw "ECJ JAR not found: $EcjJar" }
if (-not (Test-Path -LiteralPath $LibrariesDir -PathType Container)) { throw "LibrariesDir not found: $LibrariesDir" }

$ecjHash = (Get-FileHash -LiteralPath $EcjJar -Algorithm SHA256).Hash.ToUpperInvariant()
if ($ecjHash -ne $ExpectedEcjSha256) {
    if (-not $AllowUnverifiedEcj) {
        throw "ECJ SHA-256 mismatch: expected $ExpectedEcjSha256, got $ecjHash. Pass -AllowUnverifiedEcj only if you explicitly trust this compiler JAR."
    }
    Write-Warning "AllowUnverifiedEcj enabled: proceeding with unverified ECJ SHA-256=$ecjHash"
}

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
    'eventbus-6.0.5.jar',
    'forgespi-7.0.1.jar',
    'maven-artifact-3.8.5.jar',
    'guava-31.1-jre.jar',
    'brigadier-1.1.8.jar',
    'datafixerupper-6.0.8.jar',
    'slf4j-api-2.0.1.jar',
    'gson-2.10.jar',
    'netty-buffer-4.1.82.Final.jar',
    'lwjgl-glfw-3.3.1.jar',
    'core-3.6.4.jar',
    'toml-3.6.4.jar'
)

$allLibs = @(Get-ChildItem -LiteralPath $LibrariesDir -Recurse -File -Filter '*.jar')
$cp = @()
foreach ($name in $requiredLibs) {
    $lib = $allLibs | Where-Object { $_.Name -eq $name } | Select-Object -First 1
    if (-not $lib) {
        throw "Missing required library: $name under $LibrariesDir"
    }
    $cp += $lib.FullName
}
$cpStr = ($cp -join ';')

$javaFiles = @(Get-ChildItem -LiteralPath (Join-Path $RepoRoot 'src') -Recurse -File -Filter '*.java' | ForEach-Object { $_.FullName })
$classesDir = Join-Path $workDir 'classes'
New-Item -ItemType Directory -Path $classesDir -Force | Out-Null
Write-Output "WorkDir: $workDir"
Write-Output "Compiling $($javaFiles.Count) Java source files (ZERO Mixins, ZERO optional hard deps)..."

$ecjArgs = @('-jar', $EcjJar, '-proc:none', '-encoding', 'UTF-8', '-8', '-warn:none', '-classpath', $cpStr, '-d', $classesDir, (Join-Path $RepoRoot 'src'))
& $Java @ecjArgs
if ($LASTEXITCODE -ne 0) {
    throw "ECJ compilation failed with exit code $LASTEXITCODE"
}

$stagedJar = Join-Path $workDir $ArtifactName
$z = [IO.Compression.ZipFile]::Open($stagedJar, [IO.Compression.ZipArchiveMode]::Create)
try {
    $resRoot = [IO.Path]::GetFullPath((Join-Path $RepoRoot 'res')).TrimEnd('\') + '\'
    foreach ($f in (Get-ChildItem -LiteralPath (Join-Path $RepoRoot 'res') -Recurse -File)) {
        $rel = $f.FullName.Substring($resRoot.Length).Replace('\', '/')
        [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($z, $f.FullName, $rel, [IO.Compression.CompressionLevel]::Optimal)
    }
    $clsRoot = [IO.Path]::GetFullPath($classesDir).TrimEnd('\') + '\'
    foreach ($f in (Get-ChildItem -LiteralPath $classesDir -Recurse -File)) {
        $rel = $f.FullName.Substring($clsRoot.Length).Replace('\', '/')
        [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($z, $f.FullName, $rel, [IO.Compression.CompressionLevel]::Optimal)
    }
} finally {
    $z.Dispose()
}

$zr = [IO.Compression.ZipFile]::OpenRead($stagedJar)
try {
    if ($zr.Entries.Count -lt 10) { throw "Staged JAR appears incomplete ($($zr.Entries.Count) entries)" }
} finally {
    $zr.Dispose()
}

$jarPath = Join-Path $safeOutDir $ArtifactName
Test-NoReparsePointInChain $jarPath
Copy-Item -LiteralPath $stagedJar -Destination $jarPath -Force

$fi = Get-Item -LiteralPath $jarPath
$sha = (Get-FileHash -LiteralPath $jarPath -Algorithm SHA256).Hash.ToUpperInvariant()
Write-Output "BUILT : $jarPath"
Write-Output "SIZE  : $($fi.Length) bytes"
Write-Output "SHA256: $sha"
