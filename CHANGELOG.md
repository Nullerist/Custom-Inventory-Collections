# Changelog

## `1.0.1` (MC `[1.20.1]` / Forge `47.4.32` tested / Java `17` / Protocol `8`)
- **Authoritative Active-Menu Slot Validation (Security Hardening)**:
  - `VaultActionHandler.handleDepositAllMatching` now resolves strictly through authoritative `activeMenu.slots` (`ContainerSlotPolicy.resolveAuthoritativeDepositSlots`), checking `slot.container == player.getInventory()`, unique `invSlotIndex` mapping, `isActive()`, `mayPickup(player)`, and exact backing stack consistency — safely skipping locked, inactive, duplicate-mapped, missing, or inconsistent modded slots without risking double-deduction or bypass.
  - `VaultActionHandler.countPlayerMainSlots` now counts strictly unique, active player main-backpack indices (`9..35`).
  - `quickDepositFromSlot` and Shift+Drag slot lookup also reject inactive (`!isActive()`) slots consistently.
- **Dynamic Header Toggle Width & Concise Bilingual Copy (UI Polish)**:
  - Header filter toggle updated to `"已有"` / `"全部"` (Chinese) and `"Owned"` / `"All"` (English), sized dynamically from real rendered font pixel width and strictly centered with safe narrow-panel fallback (zero clipping or overlap across GUI Scales 2/3/4).
  - Streamlined bilingual UI copy across `zh_cn.json` and `en_us.json` (197 keys, 100% `%s` placeholder parity), preserving every action cue, safety warning, diagnostic message, and uninstall instruction. Moved detailed One-Click Deposit slot protection docs to `README.md`.
  - Removed stale `"0.4.x"` wording from `cmd.inventorycollections.quiver.header`.
- **Tests**: **329** pure-Java unit tests + **15** real-MC NBT roundtrip tests.

## `1.0.1-rc1` (Release Candidate — Protocol `8`)
- Unified `12px` header toolbar & live-following anchor with dynamic edge flipping (`LEFT`/`RIGHT`/`AUTO`).
- Compatible container screen support (`showInContainerScreens`, default `true`) for screens with >= 27 verified player main-backpack slots; excludes Creative & Curios screens.
- Global One-Click Deposit button (`DEPOSIT_ALL_MATCHING`): default 27-slot main backpack only (hotbar protected); Shift+Click includes hotbar; nested containers blocked.
- Quiver priority notices switched to real localized names and default-OFF (`showQuiverPriorityNotifications = false`).
- Tests: 278 pure-Java tests + 15 real-MC NBT roundtrip tests.

## `1.0.0` (MC `[1.20.1]` / Forge `47.4.32` tested / Java `17` / Protocol `7`)
- First release candidate promotion with strict `[1.20.1]` dependency, hardened safe build/verify scripts (no arbitrary recursive deletion, reparse-point blocking, strict ECJ SHA-256 verification).

## `0.5.0-beta` (Protocol `7`)
- Added independent Type & Mod filters, sorting, one-click reset, `ResourceManagerReloadListener` invalidation, staged atomic full-snapshot sync, and legacy empty-compound `variantId` migration.

## `0.4.1-alpha` (Protocol `6`)
- Fixed rapid withdraw/re-deposit stuck-item desync via `NbtVariantCanonicalizer`, atomic delta commits, `ResyncScheduler`, `/invcoll diag`, `/invcoll resync`, default-OFF `debugSyncLogging`, and Shift+Left-Drag quick withdraw.

## `0.4.0-alpha` (Protocol `5`)
- Added ZERO-Mixin transactional Bow/Crossbow quiver auto-feed and offline Unicode ICU4J-derived CJK Pinyin search.

## `0.3.0-alpha` (Protocol `4`)
- Fixed `ItemTags` SRG mapping, added Category Editor modal, bilingual item/tag picker, scrollable 64-category rail, and `Version: 3` save format.

## `0.2.0-alpha` (Protocol `3`)
- Data-driven unified ledger, configurable caps, `quiver` & `wallet` presets, Recovery view, nested container blocking, and O(1) delta sync.

## `0.1.0-alpha` – `0.1.2-alpha`
- Initial prototype, custom 16×16 drawer icon, Shift+Left-Drag deposit, right-click half-withdraw, draggable/lockable entry anchor, bounded chunked sync, and SHA-256 `variantId`.
