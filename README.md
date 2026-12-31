# Custom Inventory Collections — Minecraft 1.21.1 NeoForge (`1.0.1`)

- **Version:** `1.0.1` (Official NeoForge Release; filename `InventoryCollections-1.21.1-neoforge-1.0.1.jar`)
- **Target Platform:** Minecraft **`1.21.1`** (strict `[1.21.1]`) · NeoForge **`21.1.269`** · Java **`21`** · **Client + Server**
- **Mod ID:** `inventorycollections` | **Network Protocol:** `nf2` (both client & server must install matching version; incompatible with `nf1` and Forge `1.20.1` protocols `1..8`)
- **Save Format:** Isolated **`Version: 4`** (`inventorycollections:vault_v4` Data Attachment; **refuses silent upgrade/overwrite of legacy V1/V2/V3 Forge saves**)
- **Author:** `Nullerist` | **License:** All Rights Reserved ([`LICENSE`](LICENSE))

## Highlights
- Official **ModDevGradle `2.0.152`** build with Gradle Wrapper `9.2.1` (zero launcher-specific hardcoded paths).
- Full **1.21.1 `DataComponents`** serialization & strict lossless roundtrip verification (`ItemStack.save` / `parse` / `isSameItemSameComponents`).
- **Zero Mixins**, **zero required dependencies**, strict dedicated-server client class separation (`InventoryCollectionsClient` `@Mod(dist = Dist.CLIENT)`).
- Bounded **`CustomPacketPayload` + `StreamCodec`** networking (Protocol `nf2`) with chunked sync, monotonic generations, O(1) delta sync, rate limiting, and correlated `requestId` / `S2CConfigMutationAckPayload` confirmations.
- Server-authoritative **Category Editor** with stable ASCII/hashed ID generation (supports Chinese and duplicate names without overwrite), draft preservation on failure/timeout/disconnect, ordered multi-step saves (`CREATE/UPDATE -> REORDER -> BATCH_CAPS`), and crisp single-pass background rendering under Minecraft 1.21.1 menu blur.
- **One-Click Deposit** protecting hotbar by default (`Shift+Click` includes hotbar) with authoritative `activeMenu.slots` verification (unique active player inventory indices `9..35` / `0..8`, `mayPickup`, stack consistency; armor/offhand/cursor/external containers are never touched).
- **Zero-Mixin Quiver auto-feed** for Bows and Crossbows (`QUIVER_FIRST` / `INVENTORY_FIRST` / `DISABLED`, explicit held/offhand ammo always wins).
- Nested container blocking updated for 1.21.1 `CONTAINER`, `BUNDLE_CONTENTS`, `CONTAINER_LOOT`, `BLOCK_ENTITY_DATA`, `CUSTOM_DATA`, and NeoForge `Capabilities.ItemHandler.ITEM`.
- **`201/201` bilingual `en_us`/`zh_cn` lang keys** with offline Unicode/ICU4J-derived Pinyin search (`THIRD_PARTY_NOTICES.txt`; no runtime ICU4J dependency).
- Optional SlashBlade integration stays safely dormant unless a compatible `slashblade` mod is loaded.

## Verification Scope
- **Automated:** `329` core unit tests + `6` NeoForge 1.21.1 NBT/V4/bytecode integration tests + `9` real `StreamCodec` wire, handler, state-machine, bilingual, and single-pass render audit tests (`0` failures), plus isolated `runServer` startup smoke test.
- **Live Client Acceptance:** Accepted in singleplayer multi-mod testing (based on `1.0.1-neoforge-alpha.2`; only version/metadata/doc strings changed for `1.0.1`).
- **Not Yet Live-Tested:** Dedicated multiplayer server sessions with multiple players, `nf1`↔`nf2` cross-version live rejection, and every possible third-party modded container screen.

## Known Limitations
- **Shulker boxes & nested containers are intentionally unsupported/blocked** to prevent NBT overflow and item-loss risks.
- **Special modded containers:** Screens or custom `Slot` subclasses that remap indices, return cloned stacks from `getItem()`, or bypass standard `activeMenu.slots` conventions are conservatively skipped rather than mutated; full compatibility with all third-party mods is not claimed.
- **ACK-loss / timeout boundary:** If a mutation succeeds on the server but the S2C acknowledgement is lost in transit, the client editor times out after 8 seconds and keeps the draft without silently closing (the server state remains authoritative and syncs on reopen/`/invcoll resync`).
- **Legacy saves:** No automatic/silent `V3 -> V4` migration is included; non-V4 save compounds are refused and preserved verbatim.

See [`BUILD.md`](BUILD.md) for reproducible build instructions and [`CHANGELOG.md`](CHANGELOG.md) for release history.
