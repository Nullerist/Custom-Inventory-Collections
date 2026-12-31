# Build & Verification Guide — 1.21.1 NeoForge

## Requirements
- **Java 21** (set `JAVA_HOME` to a JDK 21 installation)
- Internet access for initial Gradle / NeoForge Maven resolution (TLS enabled)

## Versions
- Minecraft: `1.21.1`
- NeoForge: `21.1.269`
- ModDevGradle: `2.0.152` (`net.neoforged.moddev`)
- Gradle Wrapper: `9.2.1` (from official `NeoForgeMDKs/MDK-1.21.1-ModDevGradle`)
- JUnit Jupiter: `5.10.3`

## Commands (Windows PowerShell)
```powershell
$env:JAVA_HOME = '<path-to-jdk-21>'
.\gradlew.bat clean test build
```

> **Non-ASCII Workspace Path Note (Java 21 / JEP 400 on Windows):**  
> If the project lives under a path containing Chinese/non-ASCII characters, OpenJDK's Windows `@argfile` parser reads Gradle's worker classpath file in the OS ANSI codepage (`GBK`) while Java 21 defaults `Charset.defaultCharset()` to `UTF-8`. Pass `-Dfile.encoding=COMPAT` via `GRADLE_OPTS` when running Gradle (source compilation and test JVM execution remain strictly `UTF-8`):
> ```powershell
> $env:GRADLE_OPTS = '-Dfile.encoding=COMPAT'
> .\gradlew.bat --no-daemon clean test build
> ```

Output JAR: `build\libs\InventoryCollections-1.21.1-neoforge-1.0.1.jar`

Isolated dev runs (never touch user PCL instances):
```powershell
.\gradlew.bat runServer
.\gradlew.bat runClient
```
