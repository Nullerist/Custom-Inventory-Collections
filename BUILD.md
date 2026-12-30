# Build & Verification Guide / 构建与验证指南

## Toolchain Status (Honest Disclosure)
This repository builds with a **verified, safe, parameterized PowerShell SRG + ECJ 3.26.0 workflow** (`scripts/build.ps1` and `scripts/verify.ps1`).

- **Verified:** Windows PowerShell 5.1+ with Java `17`, Eclipse Compiler for Java (`ecj.jar` 3.26.0, SHA-256 `AC0BA5876EAF7EBB47749A0D1BE179C51F194B9DD0B875D1C09E1B530F5A2DB5`), and an existing Minecraft `1.20.1` / Forge `47.4.32` `libraries/` directory.
- **Not yet migrated / NOT claimed as verified:** A Gradle / ForgeGradle wrapper (`./gradlew build`) is **not included** in `1.0.0`. Migrating to ForgeGradle remains an optional future task.

No third-party JARs, Minecraft assets, compilers, or personal machine paths are bundled in this repository.

## Script Safety Guarantees (`1.0.0`)
- **No arbitrary recursive deletion:** Both scripts refuse any non-empty existing `-BuildDir` or `-TestBuildDir` and never run `Remove-Item -Recurse` on user-supplied paths.
- **Protected path blocking:** Filesystem/UNC roots, repository root/ancestors, `src`/`res`/`test`/`scripts`/`.git`/`dist`/`archive-*`, `.minecraft`/`mods`/`saves`/`config`/`options.txt`, and symlink/junction reparse points are strictly rejected.
- **Dedicated unique work directories:** Omitting `-BuildDir` or `-TestBuildDir` creates a fresh timestamped folder under `build/`.
- **Strict ECJ verification:** Compiler JAR SHA-256 must match `AC0BA5876EAF7EBB47749A0D1BE179C51F194B9DD0B875D1C09E1B530F5A2DB5` or the scripts abort before launching Java. Override only explicitly with `-AllowUnverifiedEcj`.
- **Staged JAR output:** `build.ps1` builds and validates the ZIP inside the dedicated work directory before copying only `InventoryCollections-1.0.0.jar` into `-OutDir`.

## Prerequisites
1. **Java `17`** (`java.exe` / `java`).
2. **ECJ `3.26.0`** (`org.eclipse.jdt:ecj:3.26.0`, SHA-256 `AC0BA5876EAF7EBB47749A0D1BE179C51F194B9DD0B875D1C09E1B530F5A2DB5`).
3. **Minecraft `1.20.1` + Forge `47.4.32` `libraries/` directory** from an official installation.

## Build
```powershell
# Omit -BuildDir to auto-create a fresh isolated folder under .\build\
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1 `
    -LibrariesDir "<path-to-minecraft-libraries>" `
    -EcjJar "<path-to-ecj-3.26.0.jar>" `
    -Java "<path-to-java17-bin>\java.exe" `
    -OutDir ".\dist"
```

## Verify
```powershell
# Omit -TestBuildDir to auto-create a fresh isolated folder under .\build\
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify.ps1 `
    -LibrariesDir "<path-to-minecraft-libraries>" `
    -EcjJar "<path-to-ecj-3.26.0.jar>" `
    -Java "<path-to-java17-bin>\java.exe" `
    -JarPath ".\dist\InventoryCollections-1.0.0.jar"
```

Verification layers executed:
1. **`CollectionCoreTests`** (233 pure-Java unit & regression tests).
2. **`RealMinecraftNbtRoundtripTest`** (15 isolated JVM tests using real MC `1.20.1` `CompoundTag`/`ListTag`/`NbtIo`).
3. **JAR Structural & Metadata Audit** (zero backslashes, required entries & notices, zero Mixins / hard deps / ICU4J runtime refs / hardcoded `ItemTags.f_13158_/f_13161_`, `version="1.0.0"`, strict `versionRange="[1.20.1]"`, exact `en_us`/`zh_cn` key parity of 178 keys).

> Offline/isolated JVM tests do not replace live Forge/ModLauncher runtime verification (`CapabilityToken` transformation, third-party `AttachCapabilitiesEvent`, real GUI input handling).
