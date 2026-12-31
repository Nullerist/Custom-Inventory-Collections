# Changelog — Minecraft 1.21.1 NeoForge

All notable changes for the **Minecraft 1.21.1 NeoForge** line of **Custom Inventory Collections** (`inventorycollections`).  
*(The `1.20.1 Forge` release remains separate on its own branch/tag and is unchanged.)*

## `1.0.1` (Official NeoForge 1.21.1 Release)
**Target:** Minecraft `1.21.1` · NeoForge `21.1.269` · Java `21` · Protocol **`nf2`** · Save Format **`Version: 4`** (`inventorycollections:vault_v4`)

### English
- Promoted the live-accepted `1.0.1-neoforge-alpha.2` build to official `1.0.1` release (`InventoryCollections-1.21.1-neoforge-1.0.1.jar`) with metadata/documentation updates only — no gameplay, networking, or persistence behavior changed.
- Includes all fixes from `alpha.1` → `alpha.2`:
  - **Category creation & editing:** Server-authoritative stable unique ID generation (supports Chinese and duplicate names with no overwrite), strict validation of preset/recovery/malformed requests, atomic batch cap validation, and correlated `requestId` + `S2CConfigMutationAckPayload` confirmations.
  - **Client save safety:** Single-flight saves, ordered multi-step execution (`CREATE/UPDATE -> REORDER -> BATCH_CAPS`), sync-generation wait before close, and draft preservation on failure/timeout/disconnect.
  - **Category Editor blur fix:** Overrode `renderBackground` to render blurred background once before modal and widgets, eliminating the 1.21.1 double-blur defect without requiring players to disable menu blur.
  - **Protocol `nf2`:** Explicitly separates from old `nf1` and Forge `1.20.1` protocols `1..8`.
- **Known Limitations:** Shulker boxes & nested containers are intentionally blocked; special modded containers with non-standard `Slot` behavior are conservatively skipped; rare lost-ACK timeouts retain client drafts while server state remains authoritative; no silent `V3 -> V4` save migration.

### 中文
- 基于已通过单人多模组实机验收的 `1.0.1-neoforge-alpha.2` 正式收口为 **`1.0.1`**（`InventoryCollections-1.21.1-neoforge-1.0.1.jar`），仅更新版本号、构建元数据与发布文档，未改动任何已验证的游戏逻辑、网络或存档行为。
- 完整包含 `alpha.1 → alpha.2` 全部修复：
  - **分类新建与编辑：** 服务端权威生成稳定唯一 ID（支持中文与重名无覆盖），严格校验预设/恢复区/畸形请求，批量限额原子校验，新增关联 `requestId` 与 `S2CConfigMutationAckPayload` 确认回执。
  - **客户端保存安全：** 单飞防重提、顺序执行多步操作（`CREATE/UPDATE -> REORDER -> BATCH_CAPS`）、等待权威同步代次后再关界面，失败/超时/断线保留全部草稿。
  - **分类编辑界面二次模糊修复：** 覆写 `renderBackground` 确保仅模糊一次，不再要求玩家调低菜单模糊。
  - **协议 `nf2`：** 严格拒绝旧 `nf1` 与 Forge `1.20.1` 旧协议 `1..8`，杜绝静默混用。
- **已知局限：** 潜影盒与嵌套容器按安全设计拒绝存入；非标准自定义 `Slot` 的特殊模组容器会保守跳过（不宣称全兼容）；极端 ACK 丢失时客户端超时保留草稿、服务端状态仍为权威；不自动静默迁移旧 `V3` 存档。
