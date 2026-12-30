# Build & Verification Guide / 构建与验证指南

## Toolchain Status (Honest Disclosure)
This repository builds with a **verified, safe, parameterized PowerShell SRG + ECJ 3.26.0 workflow** (`scripts/build.ps1` and `scripts/verify.ps1`).

- **Verified:** Windows PowerShell 5.1+ with Java `17`, Eclipse Compiler for Java (`ecj.jar` 3.26.0, SHA-256 `AC0BA5876EAF7EBB47749A0D1BE179C51F194B9DD0B875D1C09E1B530F5A2DB5`), and an existing Minecraft `1.20.1` / Forge `47.4.32` `libraries/` directory.
- **Not yet migrated / NOT claimed as verified:** A Gradle / ForgeGradle wrapper (`./gradlew build`) is **not included** in `1.0.1`.

## Script Safety Guarantees
- Refuses any non-empty existing `-BuildDir` or `-TestBuildDir` (never recursively deletes user paths).
- Blocks filesystem/UNC roots, repo root/ancestors, `src`/`res`/`test`/`scripts`/`.git`/`dist`/`archive-*`, `.minecraft`/`mods`/`saves`/`config`/`options.txt`, and symlink/junction reparse points.
- Auto-creates unique timestamped work directories when `-BuildDir` / `-TestBuildDir` are omitted.
- Enforces strict ECJ SHA-256 check before launching Java (explicit opt-in `-AllowUnverifiedEcj` only).
- Validates staged ZIP before copying only `InventoryCollections-1.0.1.jar` to `-OutDir`.

## Build
```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1 `
    -LibrariesDir "<path-to-minecraft-libraries>" `
    -EcjJar "<path-to-ecj-3.26.0.jar>" `
    -Java "<path-to-java17-bin>\java.exe" `
    -OutDir ".\dist"
```

## Verify
```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify.ps1 `
    -LibrariesDir "<path-to-minecraft-libraries>" `
    -EcjJar "<path-to-ecj-3.26.0.jar>" `
    -Java "<path-to-java17-bin>\java.exe" `
    -JarPath ".\dist\InventoryCollections-1.0.1.jar"
```

Verification layers:
1. **`CollectionCoreTests`** (329 pure-Java unit & regression tests).
2. **`RealMinecraftNbtRoundtripTest`** (15 isolated JVM tests using real MC `1.20.1` `CompoundTag`/`ListTag`/`NbtIo`).
3. **JAR Structural & Metadata Audit** (zero backslashes, notices intact, zero Mixins/hard deps/ICU4J runtime/hardcoded `ItemTags`, `version="1.0.1"`, strict `versionRange="[1.20.1]"`, exact `en_us`/`zh_cn` parity of 197 keys).
