# Custom Inventory Collections / 自定义收纳栏

**Version:** `1.0.0` (Release)  
**Target Platform:** Minecraft **`1.20.1`** (strict `[1.20.1]`) · Tested on **Forge `47.4.32`** · **Java `17`**  
**Author:** `Nullerist` | **License:** All Rights Reserved (see [`LICENSE`](LICENSE))  
**Mod ID:** `inventorycollections` | **Network Protocol:** `7` (**both client and server must install the same version**)

> Other Minecraft versions and loaders (Fabric, Quilt, NeoForge) are **not** supported in `1.0.0`. Other Forge `47.x` patch versions have not been individually tested beyond `47.4.32`.

---

## English

### Overview
Custom Inventory Collections adds a compact, collapsible, server-authoritative virtual collection panel to the left side of the vanilla survival inventory screen. It is designed as a lightweight inventory organization helper rather than an infinite backpack.

- **Zero Mixins**, **zero required dependencies**, zero hard dependencies on SlashBlade, Curios, JEI, MouseTweaks, Inventory Profiles Next, or ICU4J runtime.
- **Save format:** `Version: 3` (lossless compatibility with `V1`/`V2`/`V3` saves).
- **Quiver scope:** Transactional auto-feed supports **vanilla `BowItem` and `CrossbowItem`** (plus compatible subclasses delegating to `Player#getProjectile`). Arbitrary custom-ammo modded weapons are not guaranteed.
- **Release status basis:** Promoted to `1.0.0` following multi-round alpha/beta live playtesting (`0.1.0-alpha` through `0.5.0-beta`) with no known core blocking issues observed during testing. As with any Minecraft mod in large modpacks, backing up saves before installing or upgrading is always recommended.

### Features
- **Collapsible Side Rail**: Single 18×18 drawer icon next to the survival inventory (draggable, lockable, resettable, `LEFT`/`RIGHT`/`AUTO` expansion, JEI-aware, Curios-safe).
- **6 Built-in Presets + Custom Categories (up to 64)**: Music Discs, Enchanted Books, Potions, SlashBlade Proud Souls (auto-hidden when SlashBlade is absent), Quiver, Wallet, plus a withdraw-only Recovery / Uncategorized view.
- **In-Game Category Editor with Type & Mod Filtering**:
  - Dynamically browses all registered items (no 512-item cap) with real icons, tags, and per-item capacity overrides.
  - Independent **Type** filter (11 types + `All` + `Uncategorized`) sourced from real Creative Mode tabs, item class hierarchy, and standard tags — zero hardcoded SRG fields.
  - Independent **Mod** filter using localized mod display names (fallback to namespace ID), **Sort** (`ID Order` / `Name` / `Mod`), and **One-Click Reset (`↺`)**.
  - Stacks with **Chinese, English (`en_us` loaded under `zh_cn`), Pinyin full/initials/polyphone, registry ID, and `#tag` search**.
  - Cache invalidates automatically on language switch, resource pack reload (`F3+T`), and tag reload.
- **Interactions & Quiver Auto-Feed**:
  - Left-click store/take, right-click single-deposit/half-withdraw (round up), **Shift+Left-Drag quick deposit** and **Shift+Left-Drag quick withdraw** (deduplicated by stable `variantId`).
  - Vanilla bows/crossbows auto-feed prioritized arrows from the Quiver (`QUIVER_FIRST` default, `INVENTORY_FIRST`, or `DISABLED`). Explicit mainhand/offhand ammo (e.g. Firework Rockets) always takes priority.
- **Safety, Migration & Diagnostics**:
  - Unified serialized-tag canonical `VariantKey` (strips empty `tag:{}` / `ForgeCaps:{}`, forces `Count: 1b`).
  - Atomic staged full-snapshot sync & atomic delta commits with bounded auto-resync retry (`1100 ms`, max 5 retries).
  - Deterministic legacy empty-compound `variantId` migration for `QuiverPriority` and `PlayerVariantCaps` (unmapped hashes preserved verbatim).
  - Nested containers (Shulker Boxes, Bundles, `IItemHandler` bags, embedded inventory NBT) blocked by default.
  - Commands: `/invcoll status`, `/invcoll diag` (read-only), `/invcoll resync`, `/invcoll withdraw_all`, `/invcoll eject_all confirm`.

### Installation (Singleplayer & Multiplayer)
1. Install Minecraft **`1.20.1`**, **Forge `47.4.32`**, and **Java `17`**.
2. Back up your world save.
3. Place `InventoryCollections-1.0.0.jar` into `mods/` (remove any older `InventoryCollections-*.jar`).
4. **Multiplayer:** Both **client and server** must install `InventoryCollections-1.0.0.jar` (Network Protocol `7`).

### Configuration & Rollback
- Client config: `config/inventorycollections-client.toml` (`entryOffsetX`, `entryOffsetY`, `locked`, `expandDirection`, `debugSyncLogging = false`).
- Common/server config: `config/inventorycollections-common.toml` (`defaultVariantCap = 1024`, `serverHardCap = 1000000000`, `maxTotalVariantsPerPlayer = 4096`, `maxEntryNbtBytes = 32768`, `blockNestedContainers = true`, `quiverAmmoMode = QUIVER_FIRST`, `debugSyncLogging = false`, etc.).
- Before permanently uninstalling, run `/invcoll withdraw_all` (or `/invcoll eject_all confirm`) to retrieve stored items.

### Building & Testing
See [`BUILD.md`](BUILD.md) for the verified, safe parameterized PowerShell SRG + ECJ `3.26.0` build and test workflow.

### License & Transparency
- **All Rights Reserved** — Copyright (c) 2026 `Nullerist` (see [`LICENSE`](LICENSE)). Public source visibility does **not** grant an open-source license.
- Bundled offline CJK Pinyin table (`res/assets/inventorycollections/pinyin/han_pinyin.txt`) is derived from Unicode, Inc. ICU4J 71.1 data (**no runtime ICU4J dependency**). Verbatim licenses are preserved in [`res/META-INF/THIRD_PARTY_NOTICES.txt`](res/META-INF/THIRD_PARTY_NOTICES.txt).
- **AI Transparency:** Directed and playtested by `Nullerist`, with implementation, audits, docs, and offline test harnesses assisted by Antigravity and ChatGPT.

---

## 中文说明

### 简介
**自定义收纳栏（Custom Inventory Collections）`1.0.0`** 为原版生存物品栏左侧增添紧凑、可折叠、服务端权威的虚拟分类收纳面板，定位为「物品栏分类堆叠辅助」，而非无限背包。

- **严格限定 Minecraft `1.20.1`（`[1.20.1]`）**，实测环境 **Forge `47.4.32` / Java `17`**；暂不支持 Fabric/Quilt/NeoForge 及其他 MC 版本（其他 Forge `47.x` 小版本未经逐一实测）。
- **零 Mixin**、**零必需前置依赖**，对拔刀剑、Curios、JEI、MouseTweaks、IPN、ICU4J 运行时均无硬依赖。
- **存档格式保持 `Version: 3`**（无损兼容 V1/V2/V3）；**联机须双端同时安装 `1.0.0`（协议 `7`）**。
- **箭袋自动供弹范围**：支持原版弓与弩（`BowItem` / `CrossbowItem` 及兼容子类），不承诺任意自定义弹药模组武器。
- **发布基础**：经 `0.1.0-alpha` 至 `0.5.0-beta` 多轮实机验收通过，当前未见已知核心阻塞缺陷；在大型整合包中升级/测试前仍建议先备份存档。

### 许可证声明
- 本项目源代码与原创素材采用 **All Rights Reserved（保留所有权利）**，公开源码供审阅不等于授予开源许可。
- 内置离线拼音词表源自 Unicode, Inc. ICU4J 71.1 数据（无运行时依赖），完整原文许可位于 `res/META-INF/THIRD_PARTY_NOTICES.txt`。
