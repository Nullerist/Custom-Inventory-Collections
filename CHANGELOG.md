# Changelog

## `1.0.0` (Official Release — MC `[1.20.1]` / Forge `47.4.32` tested / Java `17` / Protocol `7`)
- **Release Promotion**: Promoted after multi-round alpha/beta playtesting (`0.1.0-alpha` through `0.5.0-beta`) with no known core blocking issues observed during testing. Zero functional core changes relative to `0.5.0-beta`.
- **Metadata Tightened**: Strict Minecraft dependency set to `versionRange="[1.20.1]"` (removed `[1.20.1,1.21)`). Explicitly documents Forge `47.4.32` tested baseline, Java `17`, Protocol `7` client+server matching requirement, and vanilla Bow/Crossbow quiver scope.
- **Build/Verify Safety Hardening**: Eliminated arbitrary recursive directory deletion in `build.ps1`/`verify.ps1`, added strict path/reparse-point/junction/game-instance protection, auto-created unique work folders, staged JAR validation before copy, and enforced strict ECJ SHA-256 verification by default (explicit `-AllowUnverifiedEcj` opt-in).
- **Compatibility**: Mod ID `inventorycollections`, Network Protocol `7`, Save Format `Version: 3` (lossless V1/V2/V3). License remains `All Rights Reserved`.

## `0.5.0-beta` (Pre-release Candidate — MC `1.20.1` / Forge `47.4.32` / Protocol `7`)
- Added independent **Type** filter (11 semantic types + `All` + `Uncategorized`), **Mod** filter (localized mod display names with namespace fallback), **Sort** toggle (`ID Order` / `Name` / `Mod`), **One-Click Reset (`↺`)**, scrollable clamped dropdowns, and empty-result hint in the Category Editor item/icon picker.
- Added client `ResourceManagerReloadListener` invalidating `ItemSearchIndex` and `PinyinEngine` caches on language switch and resource pack reload (`F3+T`).
- Hardened full-snapshot S2C sync via isolated staged `PlayerVault` validation, abort-on-mismatch preserving the previous mirror/generation, and bounded retry.
- Added deterministic legacy empty-compound `variantId` migration (`VariantIdMigration`) for `QuiverPriority` and `PlayerVariantCaps` (preserving unmapped hashes verbatim).

## `0.4.1-alpha` (MC `1.20.1` / Forge `47.4.32` / Protocol `6`)
- Fixed rapid withdraw/re-deposit stuck-item desync via unified serialized-tag canonical keying (`NbtVariantCanonicalizer`, stripping empty `tag:{}` / `ForgeCaps:{}`), atomic delta generation commits, bounded `ResyncScheduler` retry (`1100 ms`), and server self-healing resync on unknown `variantId`.
- Added default-OFF rate-limited `debugSyncLogging`, read-only `/invcoll diag`, and rate-limited `/invcoll resync`.
- Added Shift+Left-Drag quick withdraw deduplicated by stable `variantId` with `ownedOnly` list-shift protection.

## `0.4.0-alpha` (MC `1.20.1` / Forge `47.4.32` / Protocol `5`)
- Added ZERO-Mixin transactional Bow/Crossbow quiver auto-feed with priority pinning and `QUIVER_FIRST` / `INVENTORY_FIRST` / `DISABLED` modes.
- Added offline Unicode ICU4J-derived CJK Pinyin full/initials/polyphone search (no runtime ICU4J dependency).

## `0.3.0-alpha` (Protocol `4`)
- Fixed `ItemTags` SRG mapping (`music_discs` vs `arrows`), added in-game Category Editor modal, bilingual item/tag picker, scrollable 64-category rail, and `Version: 3` structured save format.

## `0.2.0-alpha` (Protocol `3`)
- Refactored to data-driven unified ledger with configurable capacities (default 1024, hard cap 1B), `quiver` & `wallet` presets, Recovery view, nested container blocking, and O(1) delta sync.

## `0.1.0-alpha` – `0.1.2-alpha`
- Initial prototype, custom 16×16 drawer icon, Shift+Left-Drag deposit, right-click half-withdraw, draggable/lockable entry anchor, bounded chunked sync, and SHA-256 `variantId`.
