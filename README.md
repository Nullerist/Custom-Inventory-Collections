# Custom Inventory Collections / 自定义收纳栏

**Version:** `1.0.1` (Final Candidate — pending Nullerist final smoke test before public upload)  
**Target Platform:** Minecraft **`1.20.1`** (strict `[1.20.1]`) · Tested on **Forge `47.4.32`** · **Java `17`**  
**Author:** `Nullerist` | **License:** All Rights Reserved (see [`LICENSE`](LICENSE))  
**Mod ID:** `inventorycollections` | **Network Protocol:** `8` (**both client and server must install the same version**)

> Other Minecraft versions and loaders (Fabric, Quilt, NeoForge) are **not** supported. Other Forge `47.x` patch versions have not been individually tested beyond `47.4.32`.

---

## English

### Overview
Custom Inventory Collections adds a compact, collapsible, server-authoritative virtual collection panel beside the survival inventory and compatible container screens. It is designed as a lightweight inventory organization helper rather than an infinite backpack.

- **Zero Mixins**, **zero required dependencies**, zero hard dependencies on SlashBlade, Curios, JEI, MouseTweaks, Inventory Profiles Next, or ICU4J runtime.
- **Save format:** `Version: 3` (lossless compatibility with `V1`/`V2`/`V3` saves).

### Key Features (`1.0.1`)
- **Unified Rail, Dynamic Header Toggle & Live-Following Anchor**:
  - 18×18 draggable, lockable, resettable drawer entry icon with `LEFT`/`RIGHT`/`AUTO` dynamic edge flipping.
  - Expanded panel follows the rail **live** while dragging (preserving selected category, search query, and scroll position) with zero jump.
  - Unified **12px header toolbar** (`Edit`, dynamically fitted `All`/`Owned` — `全部`/`已有` in Chinese, `Close`) aligned horizontally and vertically, with graceful fallback on ultra-narrow 1-column panels so labels never clip or overlap.
- **Concise Bilingual UI Copy**:
  - Streamlined buttons, tooltips, feedback, and editor labels in both English and Simplified Chinese while keeping every action hint, safety warning, diagnostic message, and uninstall instruction clear.
- **Compatible Container Screen Support** (config toggle: `showInContainerScreens = true`):
  - Appears on vanilla **Survival Inventory**, **Chest / Ender Chest**, **Crafting Table**, **Furnace / Blast Furnace / Smoker**, and compatible `AbstractContainerScreen` GUIs containing at least **27 unique, active player main-backpack slots**.
  - Strictly excludes **Creative** and **Curios** screens; unknown/modded screens with fewer than 27 unique active player slots degrade safely.
  - **Only** interacts with verified player storage slots (`slot.container == player.getInventory()`, indices `0..35`) — never touches chest contents, crafting outputs, armor, or offhand.
- **Global One-Click Deposit** (18×18 rail button):
  - Deposits all matching items according to active built-in & custom categories (even if the item is not yet stored in the vault).
  - **Default Click:** scans **27-slot main backpack (`9..35`) only** — **hotbar (`0..8`), armor (`36..39`), offhand (`40`), cursor item, and external containers are strictly protected**.
  - **Shift+Click:** explicitly includes the **9-slot hotbar (`0..8`)** (still never touches armor, offhand, cursor, or container inventories).
  - **Authoritative Menu-Slot Validation:** resolves strictly unique, active (`isActive()`), pickable (`mayPickup(player)`), stack-consistent `Slot` entries from `activeMenu` — safely skipping locked, inactive, duplicate-mapped, missing, or inconsistent modded slots without risk of double-deduction or bypass.
  - Respects overlapping deterministic routing, strictest capacity limits, nested container blocking (**Shulker Boxes, Bundles, `IItemHandler` bags, embedded inventory NBT are blocked by default**), and a `500 ms` anti-spam cooldown.
- **6 Built-in Presets + Custom Categories (up to 64)** with **Category Editor Type & Mod Filtering**, bilingual Chinese/English/Pinyin/`#tag` search, and automatic cache reload on language switch / `F3+T`.
- **Shift+Left-Drag Quick Deposit & Quick Withdraw** (deduplicated by stable `variantId`).
- **Zero-Mixin Vanilla Quiver Auto-Feed & Clean Feedback**:
  - Vanilla `BowItem` and `CrossbowItem` pull prioritized arrows (`QUIVER_FIRST` default, `INVENTORY_FIRST`, or `DISABLED`). Explicit mainhand/offhand ammo always wins.
  - Quiver priority changes use **real localized item names** (distinguishing tipped arrows / levels & modded arrows instead of internal hashes).
  - Priority change notices are **OFF by default** (`showQuiverPriorityNotifications = false`); when enabled, shows a brief **actionbar** message only when priority actually changes.

### Installation & Upgrade
1. Install Minecraft **`1.20.1`**, **Forge `47.4.32`**, and **Java `17`**.
2. Back up your world save.
3. Replace older `InventoryCollections-*.jar` with `InventoryCollections-1.0.1.jar` on **both client and server** (Protocol `8`).
4. Before permanently uninstalling, run `/invcoll withdraw_all` (or `/invcoll eject_all confirm`).

### Building & Testing
See [`BUILD.md`](BUILD.md) for the verified, safe parameterized PowerShell SRG + ECJ `3.26.0` build and test workflow.

### License & Transparency
- **All Rights Reserved** — Copyright (c) 2026 `Nullerist` (see [`LICENSE`](LICENSE)). Public source visibility does **not** grant an open-source license.
- Bundled offline CJK Pinyin table (`res/assets/inventorycollections/pinyin/han_pinyin.txt`) is derived from Unicode, Inc. ICU4J 71.1 data (**no runtime ICU4J dependency**). Verbatim licenses are preserved in [`res/META-INF/THIRD_PARTY_NOTICES.txt`](res/META-INF/THIRD_PARTY_NOTICES.txt).
- **AI Transparency:** Directed and playtested by `Nullerist`, with implementation, audits, docs, and offline tests assisted by Antigravity and ChatGPT.

---

## 中文说明

### 主要特性（`1.0.1`）
- **统一标题栏与动态筛选按钮**：标题栏「编辑 / 全部&已有 / 关闭」统一为 `12px` 等高对齐居中；按实际字体宽度动态适配「已有 / 全部」（英文 `Owned / All`），极窄面板自动安全缩写，不裁切不重叠。
- **精简中英文文案**：精简按钮、悬停提示、反馈消息与分类编辑说明（例如一键收纳提示精简为「左键：收纳匹配物品 / Shift+左键：包含快捷栏」），同时完整保留操作要点、安全警告、诊断与卸载提示。
- **实时随动锚点与容器界面支持**：拖动折叠栏时展开面板实时随动并自动翻转边缘；支持生存物品栏、箱子、末影箱、工作台、熔炉等含 ≥27 格**唯一且启用**玩家主背包槽的界面（可在配置关闭 `showInContainerScreens`）；严格屏蔽创造模式与 Curios 界面。
- **全局一键收纳（权威槽位校验）**：默认仅收纳 **27 格主背包（`9..35`）**，保护快捷栏（`0..8`）、护甲（`36..39`）、副手（`40`）、鼠标持物与外部容器；**`Shift+左键`** 显式包含快捷栏。服务端仅从 `activeMenu` 真实 `Slot` 集合按唯一映射解析，严格跳过禁用、不可拾取（`mayPickup=false`）、重复索引或栈不一致槽位，杜绝误取与重复扣减。潜影盒与嵌套容器继续默认拦截。
- **箭袋优先级反馈优化**：使用真实本地化物品名并默认关闭动作栏变更提示（`showQuiverPriorityNotifications = false`）。
- **协议版本 `8`**（联机须双端同版）；存档格式 **`Version: 3`**；严格限定 **MC `1.20.1` Forge（实测 `47.4.32` / Java `17`）**。
