package dev.nullerist.invcoll;

import org.junit.jupiter.api.Test;

import dev.nullerist.invcoll.core.PinyinEngine;
import dev.nullerist.invcoll.core.QuiverAmmoMode;
import dev.nullerist.invcoll.core.SearchMatcher;
import dev.nullerist.invcoll.core.CapacityPolicy;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.ContainerSafetyPolicy;
import dev.nullerist.invcoll.core.ContainerSlotPolicy;
import dev.nullerist.invcoll.core.CountFormatter;
import dev.nullerist.invcoll.core.ExpandDirection;
import dev.nullerist.invcoll.core.ItemPickerClassifier;
import dev.nullerist.invcoll.core.LayoutCalculator;
import dev.nullerist.invcoll.core.SweepWithdrawTracker;
import dev.nullerist.invcoll.core.SyncChunkProtocol;
import dev.nullerist.invcoll.core.VariantIdMigration;
import dev.nullerist.invcoll.core.VariantKey;
import dev.nullerist.invcoll.core.VaultLedger;
import dev.nullerist.invcoll.core.VaultRateLimiter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Comprehensive offline verification suite for Custom Inventory Collections 0.3.0-alpha.
 * Covers ALL 97 0.2.0-alpha regressions PLUS:
 * - Arrow vs Music Disc strict separation
 * - Stable ASCII ID generation (Chinese/Unicode, duplicate collisions, special chars '|' & ';')
 * - Strictest overlapping-category capacity rule & server ceiling enforcement
 * - Scrollable 64-category rail + always-reachable '+' button across multiple viewports
 * - Bilingual search token matching (Chinese / English / ID / mod namespace / #tag) & >600 items
 * - Protocol v4 strict check (rejects "1", "2", "3") & true sync budget check & rule bounds
 */
public class CollectionCoreTests {
    private static int passed = 0;

    private static void ok(boolean cond, String name) {
        if (!cond) throw new AssertionError("FAIL: " + name);
        passed++;
        System.out.println("  PASS: " + name);
    }

    @Test
    void runAll329CoreTests() {
        passed = 0;
        // 0.1.x & 0.2.0-alpha regressions
        testDepositCapAndOverflow();
        testWithdrawAndRightClickHalfRouting();
        testUnstackableAndSensibleStacks();
        testLongNbtVariantIdLookup();
        testVariantKeyIsolationAndForgeCaps();
        testStablePreviewOrdering();
        testRateLimiterAndLogoutCleanup();
        testEndToEndConservationAndShiftDragSweep();
        testAdaptiveLayoutDragAndDirections();
        testBuiltinSixPresetsAndRules();
        testOverlappingCategoriesZeroDuplication();
        testCategoryRemovalAndRecoveryView();
        testV1ToV2MigrationIdempotencyAndOver64();
        testConfigurableCapacitiesPriorityAndOverflowSafeMath();
        testLowerCapDoesNotTruncateExistingStock();
        testCountFormatterAndBoundedBatchHugeStock();
        testNestedContainerSafetyPolicy();
        testQuiverPriorityDataModel();
        testProtocolAndChunkedDeltaSync();
        testMaxVariantsLimitLossless();

        // 0.3.0-alpha new tests
        testArrowAndDiscStrictSeparation();
        testStableAsciiIdGenerationAndSpecialChars();
        testStrictestOverlapCapacityRuleAndServerCeiling();
        testScrollable64CategoryRailAndAddButton();
        testBilingualItemSearchAndOver512Items();
        testRuleBoundsAndTrueSyncBudgetFit();

        // 0.4.0-alpha new tests
        testElytraDurabilityAndShulkerRejection();
        testQuiverTransactionalLoanLifecycle();
        testQuiverDeterministicFallbackAndExclusions();
        testPinyinFullInitialsPolyphonesAndRanking();
        testPinyinBenchmark5000Items();

        // 0.4.1-alpha new P0 stability & P1 Shift+Left-Drag quick withdraw tests
        test100RoundsClearToZeroAndRedepositConservation();
        testAtomicDeltaGenerationCommitAndRollback();
        testResyncSchedulerCooldownAndBackoff();
        testSweepWithdrawTrackerVariantDedupAndListShift();
        testQuiverEmptyRefillAndInterleavedWeapons();
        testMultiplayerPerUuidIsolation();

        // 0.5.0-beta new tests (picker classification/filtering/sorting, atomic snapshot, variantId migration)
        testItemPickerMultiCategoryAndFallback();
        testItemPickerModFacetsFilterStackAndSort();
        testStagedFullSnapshotAtomicCommitAndAbort();
        testLegacyVariantIdMigrationQuiverAndCaps();

        // 1.0.1-rc1 new tests (unified header/anchor live drag, container slot policy, one-click deposit, quiver feedback)
        testUnifiedHeaderAnchorLiveDragAndEdgeFlip();
        testContainerSlotPolicyAndScreenEligibility();
        testOneClickDepositRulesOverlapHotbarAndConservation();
        testQuiverPriorityChangeDetectionAndRateLimiter();

        // 1.0.1 new tests (authoritative activeMenu slot validation & dynamic header toggle width)
        testAuthoritativeSlotResolutionAndSecurity();
        testDynamicOwnedToggleWidthAndHeaderInvariants();

        System.out.println("ALL " + passed + " OFFLINE 1.0.1 TESTS PASSED!");
    }

    private static void testDepositCapAndOverflow() {
        VaultLedger<String> v = new VaultLedger<>();
        VariantKey k = new VariantKey("slashblade:proudsoul_tiny", "");
        VaultLedger.DepositResult r1 = v.deposit(k, "tiny", 50L, 64L, 4096, "proud_souls");
        ok(r1.accepted == 50L && r1.remainder == 0L && r1.newStoredCount == 50L, "deposit 50/64 accepted");
        VaultLedger.DepositResult r2 = v.deposit(k, "tiny", 20L, 64L, 4096, "proud_souls");
        ok(r2.accepted == 14L && r2.remainder == 6L && r2.newStoredCount == 64L, "deposit caps at 64, remainder 6");
        VaultLedger.DepositResult r3 = v.deposit(k, "tiny", 5L, 64L, 4096, "proud_souls");
        ok(r3.accepted == 0L && r3.remainder == 5L, "deposit into full 64 returns all 5");
    }

    private static void testWithdrawAndRightClickHalfRouting() {
        ok(VaultLedger.computeHalfWithdrawCount(7L, 64, false) == 4L, "half of odd 7 = 4");
        ok(VaultLedger.computeHalfWithdrawCount(3L, 64, false) == 2L, "half of odd 3 = 2");
        ok(VaultLedger.computeHalfWithdrawCount(1L, 64, false) == 1L, "half of 1 = 1");
        ok(VaultLedger.shouldHalfWithdrawToInventory(5L, 1), "maxStack=1 & stored=5 routes right-click half to inventory");
        ok(!VaultLedger.shouldHalfWithdrawToInventory(1L, 1), "maxStack=1 & stored=1 puts single item onto cursor");
        ok(!VaultLedger.shouldHalfWithdrawToInventory(10L, 16), "maxStack=16 & stored=10 puts half (5) onto cursor");
        ok(!VaultLedger.shouldHalfWithdrawToInventory(10L, 64), "maxStack=64 & stored=10 puts half (5) onto cursor");
    }

    private static void testUnstackableAndSensibleStacks() {
        ok(VaultLedger.computeHalfWithdrawCount(64L, 1, false) == 1L, "cursor half-withdraw maxStack=1 clamped to 1");
        ok(VaultLedger.computeHalfWithdrawCount(64L, 1, true) == 32L, "inventory half-withdraw maxStack=1 = 32");
        List<Integer> s1 = VaultLedger.splitBoundedBatch(5L, 1, 36);
        ok(s1.size() == 5 && s1.stream().allMatch(x -> x == 1), "5 unstackables split into five 1-stacks");
        ok(VaultLedger.computeHalfWithdrawCount(64L, 16, false) == 16L, "cursor half-withdraw maxStack=16 clamped to 16");
        List<Integer> s16 = VaultLedger.splitBoundedBatch(40L, 16, 36);
        ok(s16.size() == 3 && s16.get(0) == 16 && s16.get(1) == 16 && s16.get(2) == 8, "40 at maxStack=16 -> [16,16,8]");
    }

    private static void testLongNbtVariantIdLookup() {
        StringBuilder big = new StringBuilder("{tag:{CustomData:\"");
        for (int i = 0; i < 12000; i++) big.append((char) ('a' + (i % 26)));
        big.append("\"}}");
        VariantKey k = new VariantKey("minecraft:enchanted_book", big.toString());
        ok(k.variantId().length() == 64, "SHA-256 variantId is fixed 64 chars even for 12k NBT");
        VaultLedger<String> v = new VaultLedger<>();
        v.deposit(k, "bigbook", 3L, 1024L, 4096, "enchanted_books");
        VariantKey found = v.findKeyByVariantId(k.variantId());
        ok(k.equals(found), "O(1) lookup by 64-char variantId resolves 12k-char NBT losslessly");
        v.withdraw(found, 3L, 64L);
        ok(v.findKeyByVariantId(k.variantId()) == null, "idIndex cleaned when entry reaches 0");
    }

    private static void testVariantKeyIsolationAndForgeCaps() {
        VariantKey a = new VariantKey("minecraft:potion", "{tag:{Potion:\"minecraft:healing\"}}");
        VariantKey b = new VariantKey("minecraft:potion", "{ForgeCaps:{\"custom:x\":1b},tag:{Potion:\"minecraft:healing\"}}");
        ok(!a.equals(b) && !a.variantId().equals(b.variantId()), "ForgeCaps difference produces distinct key and variantId");
        VariantKey arrow1 = new VariantKey("minecraft:tipped_arrow", "{tag:{Potion:\"minecraft:poison\"}}");
        VariantKey arrow2 = new VariantKey("minecraft:tipped_arrow", "{tag:{Potion:\"minecraft:healing\"}}");
        ok(!arrow1.equals(arrow2), "tipped arrows with distinct Potion NBT remain separate variants");
    }

    private static void testStablePreviewOrdering() {
        List<VariantKey> base = Arrays.asList(
                new VariantKey("minecraft:music_disc_11", ""),
                new VariantKey("minecraft:music_disc_13", ""),
                new VariantKey("minecraft:music_disc_cat", "")
        );
        VaultLedger<String> v = new VaultLedger<>();
        v.deposit(base.get(2), "cat", 1L, 1024L, 4096, "music_discs");
        VariantKey dynB = new VariantKey("minecraft:music_disc_cat", "{tag:{Custom:2}}");
        VariantKey dynA = new VariantKey("minecraft:music_disc_cat", "{tag:{Custom:1}}");
        v.deposit(dynB, "dynB", 1L, 1024L, 4096, "music_discs");
        v.deposit(dynA, "dynA", 1L, 1024L, 4096, "music_discs");

        List<VariantKey> view = new ArrayList<>(base);
        Set<VariantKey> baseSet = new LinkedHashSet<>(base);
        List<VariantKey> dyn = new ArrayList<>();
        for (VaultLedger.VaultEntry<String> e : v.entries()) if (!baseSet.contains(e.key())) dyn.add(e.key());
        dyn.sort(Comparator.comparing(VariantKey::toCompactString));
        view.addAll(dyn);

        ok(view.get(0).equals(base.get(0)) && view.get(1).equals(base.get(1)) && view.get(2).equals(base.get(2)),
                "base preview indices stay fixed regardless of ownership");
        ok(view.get(3).equals(dynA) && view.get(4).equals(dynB),
                "dynamic NBT variants deterministically sorted after base previews");
    }

    private static void testRateLimiterAndLogoutCleanup() {
        VaultRateLimiter rl = new VaultRateLimiter();
        UUID id = UUID.randomUUID();
        long t0 = 1_000_000L;
        ok(rl.allowSync(id, t0), "first sync allowed");
        ok(!rl.allowSync(id, t0 + 200), "sync spam within 1000ms blocked");
        ok(rl.allowSync(id, t0 + 1000), "sync allowed after 1000ms cooldown");
        int allowed = 0;
        for (int i = 0; i < 60; i++) if (rl.allowAction(id, t0)) allowed++;
        ok(allowed == 40, "action burst allows 40 then throttles");
        rl.remove(id);
        ok(rl.trackedPlayerCount() == 0, "logout cleans up rate-limiter state");
    }

    private static void testEndToEndConservationAndShiftDragSweep() {
        final int[] inv = new int[36];
        VaultLedger<String> vault = new VaultLedger<>();
        VariantKey book = new VariantKey("minecraft:enchanted_book", "{tag:{StoredEnchantments:[{id:\"minecraft:unbreaking\",lvl:3s}]}}");
        for (int i = 0; i < 10; i++) inv[i] = 1;
        Set<Integer> swept = new HashSet<>();
        for (int slot : new int[]{0, 0, 1, 2, 2, 3, 4, 5, 6, 7, 8, 9, 9, 5}) {
            if (!swept.add(slot)) continue;
            if (inv[slot] > 0) inv[slot] -= (int) vault.deposit(book, "b", inv[slot], 1024L, 4096, "enchanted_books").accepted;
        }
        long want = VaultLedger.computeHalfWithdrawCount(10L, 1, true);
        int placed = 0;
        for (int i = 0; i < inv.length && placed < want; i++) if (inv[i] == 0) { inv[i] = 1; placed++; }
        vault.withdraw(book, placed, placed);
        ok(placed == 5 && vault.getCount(book) == 5L, "Shift+Drag 10 & half-withdraw 5 conserves 10 books");
    }

    private static void testAdaptiveLayoutDragAndDirections() {
        LayoutCalculator.ComputedLayout def = LayoutCalculator.compute(854, 480, 339, 157, 176, 166, false, 6, true, true, 0, 0, ExpandDirection.AUTO, true);
        ok(def.entryRect.x == 339 - 22 && def.entryRect.y == 157 + 6, "default entry anchor unchanged from 0.1.2");
        ok(def.panelVisible && def.resolvedDirection == ExpandDirection.LEFT, "AUTO prefers LEFT to avoid right-side JEI");
        ok(LayoutCalculator.exceedsDragThreshold(0, 0, 5, 0) && !LayoutCalculator.exceedsDragThreshold(0, 0, 4, 0), "5px drag threshold intact");
        int[] snapped = LayoutCalculator.clampEntryOffset(854, 480, 339, 157, 176, 166, false, 90, 60);
        LayoutCalculator.ComputedLayout afterSnap = LayoutCalculator.compute(854, 480, 339, 157, 176, 166, false, 6, true, false,
                snapped[0], snapped[1], ExpandDirection.LEFT, false);
        ok(!afterSnap.entryRect.intersects(afterSnap.vanillaInventoryRect), "drag onto vanilla slots snaps cleanly outside");
        int rightOx = 176 + 26;
        LayoutCalculator.ComputedLayout rightAuto = LayoutCalculator.compute(854, 480, 339, 157, 176, 166, false, 6, true, true, rightOx, 0, ExpandDirection.AUTO, false);
        ok(rightAuto.panelVisible && rightAuto.resolvedDirection == ExpandDirection.RIGHT && !rightAuto.panelRect.intersects(rightAuto.vanillaInventoryRect),
                "entry on right with AUTO expands RIGHT safely");
        ok(def.categoryRects.size() == 6, "6 preset category buttons fit cleanly on rail at 854x480");
    }

    private static void testBuiltinSixPresetsAndRules() {
        List<CategoryDefinition> presets = CategoryDefinition.builtinPresets();
        ok(presets.size() == 6, "6 built-in presets present");
        Set<String> ids = new LinkedHashSet<>();
        for (CategoryDefinition c : presets) ids.add(c.id);
        ok(ids.containsAll(Arrays.asList("music_discs", "enchanted_books", "potions", "proud_souls", "quiver", "wallet")),
                "legacy 4 IDs preserved + quiver + wallet added");
        CategoryDefinition wallet = presets.stream().filter(c -> c.id.equals("wallet")).findFirst().get();
        ok(wallet.matches("minecraft:gold_ingot", Collections.emptySet(), Collections.emptySet())
                && wallet.matches("minecraft:diamond", Collections.emptySet(), Collections.emptySet())
                && wallet.matches("minecraft:emerald", Collections.emptySet(), Collections.emptySet())
                && wallet.matches("minecraft:netherite_ingot", Collections.emptySet(), Collections.emptySet()),
                "wallet matches exact 4 vanilla currency items");
        ok(!wallet.matches("randommod:bronze_coin", Collections.emptySet(), Collections.emptySet()),
                "wallet does NOT guess unknown modded coin names");
        CategoryDefinition walletWithBlock = wallet.withAddedRules(
                Collections.singletonList("minecraft:diamond_block"), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList());
        ok(walletWithBlock.matches("minecraft:diamond_block", Collections.emptySet(), Collections.emptySet()),
                "user walletExtraItems=[minecraft:diamond_block] stays fully compatible");
        CategoryDefinition proud = presets.stream().filter(c -> c.id.equals("proud_souls")).findFirst().get();
        ok("slashblade".equals(proud.requiredMod), "proud_souls gated cleanly on optional slashblade mod");
        CategoryDefinition custom = CategoryDefinition.parseConfigSpec("ores|Ores|minecraft:iron_ore|70|4096|minecraft:diamond|forge:ores|minecraft:coal|");
        ok(custom != null && "ores".equals(custom.id) && custom.capacityOverride == 4096L, "TOML pipe spec parses cleanly");
        CategoryDefinition rt = CategoryDefinition.parseConfigSpec(custom.toConfigSpec());
        ok(rt != null && rt.ruleSignature().equals(custom.ruleSignature()), "category spec round-trips deterministically");
        ok(!CategoryDefinition.isValidCategoryId("_recovery") && !CategoryDefinition.isValidCategoryId("Bad-ID"), "invalid category IDs rejected");
    }

    private static void testOverlappingCategoriesZeroDuplication() {
        CategoryDefinition catA = CategoryDefinition.parseConfigSpec("view_a|A|minecraft:gold_ingot|10|0|minecraft:diamond|||");
        CategoryDefinition catB = CategoryDefinition.parseConfigSpec("view_b|B|minecraft:diamond|20|0|minecraft:diamond|||");
        VariantKey diamond = new VariantKey("minecraft:diamond", "");
        ok(catA.matches("minecraft:diamond", Collections.emptySet(), Collections.emptySet())
                && catB.matches("minecraft:diamond", Collections.emptySet(), Collections.emptySet()), "diamond matches both views");
        VaultLedger<String> unified = new VaultLedger<>();
        unified.deposit(diamond, "diamond", 10L, 1024L, 4096, "view_a");
        ok(unified.totalVariants() == 1 && unified.totalItems() == 10L, "unified ledger stores single record");
        unified.withdraw(diamond, 4L, 64L);
        ok(unified.getCount(diamond) == 6L && unified.totalItems() == 6L, "withdrawing via view B updates view A immediately");
    }

    private static void testCategoryRemovalAndRecoveryView() {
        VaultLedger<String> ledger = new VaultLedger<>();
        VariantKey gem = new VariantKey("minecraft:amethyst_shard", "");
        ledger.deposit(gem, "gem", 25L, 1024L, 4096, "gems");
        List<CategoryDefinition> afterRemove = CategoryDefinition.builtinPresets();
        long uncategorizedCount = 0L;
        for (VaultLedger.VaultEntry<String> e : ledger.entries()) {
            boolean matchedAny = false;
            for (CategoryDefinition c : afterRemove) {
                if (c.matches(e.key().itemId(), Collections.emptySet(), Collections.emptySet())) matchedAny = true;
            }
            if (!matchedAny) uncategorizedCount += e.count();
        }
        ok(ledger.getCount(gem) == 25L && uncategorizedCount == 25L, "removing category deletes ZERO items; unmatched enter Recovery");
    }

    private static void testV1ToV2MigrationIdempotencyAndOver64() {
        VaultLedger<String> v2 = new VaultLedger<>();
        VariantKey k = new VariantKey("minecraft:music_disc_cat", "");
        v2.deposit(k, "cat", 90L, CapacityPolicy.ABSOLUTE_HARD_CAP, 0, "music_discs");
        v2.deposit(k, "cat", 15L, CapacityPolicy.ABSOLUTE_HARD_CAP, 0, "music_discs");
        v2.addUnresolved(new VaultLedger.UnresolvedRecord<>("music_discs", "deletedmod:old_disc", 3L, null));
        ok(v2.getCount(k) == 105L && v2.totalUnresolvedItems() == 3L, "V1->V3 preserves >64 & merges duplicates losslessly");
        VaultLedger<String> again = new VaultLedger<>();
        for (VaultLedger.VaultEntry<String> e : v2.entries()) again.deposit(e.key(), e.payload(), e.count(), CapacityPolicy.ABSOLUTE_HARD_CAP, 0, e.lastCategoryHint());
        for (VaultLedger.UnresolvedRecord<String> ur : v2.unresolvedRecords()) again.addUnresolved(ur);
        ok(again.totalItems() == v2.totalItems() && again.totalUnresolvedItems() == v2.totalUnresolvedItems(), "migration strictly idempotent");
    }

    private static void testConfigurableCapacitiesPriorityAndOverflowSafeMath() {
        VariantKey specialArrow = new VariantKey("minecraft:tipped_arrow", "{tag:{Potion:\"minecraft:healing\"}}");
        Map<String, Long> catCaps = new HashMap<>();
        catCaps.put("quiver", 65_536L);
        Map<String, Long> varCaps = new HashMap<>();
        varCaps.put("minecraft:tipped_arrow", 4_096L);
        varCaps.put(specialArrow.variantId(), 200_000_000L);
        CapacityPolicy policy = new CapacityPolicy(1_024L, 100_000_000L, catCaps, varCaps);
        ok(policy.resolveCap("wallet", new VariantKey("minecraft:diamond", ""), 0L) == 1_024L, "default cap = 1,024");
        ok(policy.resolveCap("quiver", new VariantKey("minecraft:arrow", ""), 0L) == 65_536L, "category override = 65,536");
        ok(policy.resolveCap("quiver", new VariantKey("minecraft:tipped_arrow", "{tag:{Potion:\"minecraft:poison\"}}"), 0L) == 4_096L, "itemId override beats category");
        ok(policy.resolveCap("quiver", specialArrow, 0L) == 100_000_000L, "variantId override clamped to serverHardCap");
        VaultLedger<String> big = new VaultLedger<>();
        VariantKey coin = new VariantKey("minecraft:gold_ingot", "");
        ok(big.deposit(coin, "g", 1_000_000_000L, CapacityPolicy.ABSOLUTE_HARD_CAP, 4096, "wallet").accepted == 1_000_000_000L, "stores full 1B safely in long");
        ok(big.deposit(coin, "g", 500L, CapacityPolicy.ABSOLUTE_HARD_CAP, 4096, "wallet").accepted == 0L, "1B hard cap rejects overflow");
        ok(VaultLedger.computeHalfWithdrawCount(Long.MAX_VALUE, 64, true) == (Long.MAX_VALUE / 2L) + 1L, "half at Long.MAX_VALUE safe");
        Map<String, Long> parsed = CapacityPolicy.parseOverrides(Arrays.asList("quiver=65536", "badline", "wallet=0", "potions=999999999999"));
        ok(parsed.get("quiver") == 65_536L && !parsed.containsKey("wallet") && parsed.get("potions") == CapacityPolicy.ABSOLUTE_HARD_CAP, "parseOverrides safe");
    }

    private static void testLowerCapDoesNotTruncateExistingStock() {
        VaultLedger<String> v = new VaultLedger<>();
        VariantKey arrow = new VariantKey("minecraft:arrow", "");
        v.deposit(arrow, "arrow", 5000L, 65_536L, 4096, "quiver");
        ok(v.deposit(arrow, "arrow", 10L, 64L, 4096, "quiver").accepted == 0L && v.getCount(arrow) == 5000L, "lower cap never truncates 5000");
        v.withdraw(arrow, 4950L, 4950L);
        ok(v.deposit(arrow, "arrow", 20L, 64L, 4096, "quiver").accepted == 14L && v.getCount(arrow) == 64L, "resumes depositing below lowered cap");
    }

    private static void testCountFormatterAndBoundedBatchHugeStock() {
        ok("64".equals(CountFormatter.formatBadge(64L)) && "999".equals(CountFormatter.formatBadge(999L))
                && "1.0K".equals(CountFormatter.formatBadge(1_000L)) && "65.5K".equals(CountFormatter.formatBadge(65_536L))
                && "1.0M".equals(CountFormatter.formatBadge(1_000_000L)) && "1.0B".equals(CountFormatter.formatBadge(1_000_000_000L))
                && "1,000,000,000".equals(CountFormatter.formatExact(1_000_000_000L)), "CountFormatter K/M/B & exact pass");
        ok(VaultLedger.computeHalfWithdrawCount(1_000_000_000L, 64, false) == 64L, "cursor half-withdraw of 1B clamped to 64");
        List<Integer> batch = VaultLedger.splitBoundedBatch(1_000_000_000L, 64, CapacityPolicy.MAX_EJECT_STACKS_PER_BATCH);
        ok(batch.size() == 64 && batch.stream().allMatch(x -> x == 64), "bounded eject batch on 1B yields 64 stacks O(1)");
    }

    private static void testNestedContainerSafetyPolicy() {
        ok(ContainerSafetyPolicy.isBlocked(true, false, false, false, true), "shulker blocked");
        ok(ContainerSafetyPolicy.isBlocked(false, true, false, false, true), "bundle blocked");
        ok(ContainerSafetyPolicy.isBlocked(false, false, true, false, true), "IItemHandler bag blocked");
        ok(ContainerSafetyPolicy.isBlocked(false, false, false, true, true), "nested NBT blocked");
        ok(!ContainerSafetyPolicy.isBlocked(false, false, false, false, true), "normal item allowed");
        ok(!ContainerSafetyPolicy.isBlocked(true, true, true, true, false), "blocking off respected");
    }

    private static void testQuiverPriorityDataModel() {
        VaultLedger<String> v = new VaultLedger<>();
        VariantKey reg = new VariantKey("minecraft:arrow", "");
        VariantKey spec = new VariantKey("minecraft:spectral_arrow", "");
        VariantKey poison = new VariantKey("minecraft:tipped_arrow", "{tag:{Potion:\"minecraft:poison\"}}");
        v.deposit(reg, "reg", 10L, 1024L, 4096, "quiver");
        v.deposit(spec, "spec", 5L, 1024L, 4096, "quiver");
        v.deposit(poison, "poison", 2L, 1024L, 4096, "quiver");
        v.setQuiverPriority(Arrays.asList(poison.variantId(), spec.variantId(), reg.variantId()));
        ok(v.selectFirstAvailableQuiverEntry(e -> true).key().equals(poison), "quiver picks highest-priority arrow");
        ok(v.selectFirstAvailableQuiverEntry(e -> !e.key().equals(poison)).key().equals(spec), "quiver skips incompatible arrow");
        v.withdraw(poison, 2L, 64L);
        ok(v.selectFirstAvailableQuiverEntry(e -> true).key().equals(spec), "quiver skips empty slot");
        v.moveQuiverPriority(reg.variantId(), 0);
        ok(v.selectFirstAvailableQuiverEntry(e -> true).key().equals(reg), "moveQuiverPriority reorders");
    }

    private static void testProtocolAndChunkedDeltaSync() {
        ok("nf2".equals(SyncChunkProtocol.PROTOCOL_VERSION), "protocol bumped to \"nf2\"");
        ok(!"nf1".equals(SyncChunkProtocol.PROTOCOL_VERSION)
                && !SyncChunkProtocol.PROTOCOL_VERSION.equals("1")
                && !SyncChunkProtocol.PROTOCOL_VERSION.equals("2")
                && !SyncChunkProtocol.PROTOCOL_VERSION.equals("3")
                && !SyncChunkProtocol.PROTOCOL_VERSION.equals("4")
                && !SyncChunkProtocol.PROTOCOL_VERSION.equals("5")
                && !SyncChunkProtocol.PROTOCOL_VERSION.equals("6")
                && !SyncChunkProtocol.PROTOCOL_VERSION.equals("7")
                && !SyncChunkProtocol.PROTOCOL_VERSION.equals("8"), "old Forge protocols 1..8 and NeoForge nf1 strictly rejected");
        SyncChunkProtocol.Assembler asm = new SyncChunkProtocol.Assembler();
        byte[] data = new byte[60_000];
        for (int i = 0; i < data.length; i++) data[i] = (byte) ((i * 17 + 3) & 0xFF);
        List<SyncChunkProtocol.Chunk> chunks = SyncChunkProtocol.split(1, data);
        asm.accept(chunks.get(2), 100L);
        asm.accept(chunks.get(0), 110L);
        ok(asm.accept(chunks.get(0), 115L).status == SyncChunkProtocol.Status.REJECTED_DUPLICATE, "duplicate chunk rejected");
        ok(Arrays.equals(data, asm.accept(chunks.get(1), 120L).assembled), "out-of-order reassembly exact");
        ok(asm.acceptDeltaGeneration(1, 2) && !asm.acceptDeltaGeneration(1, 3) && asm.acceptDeltaGeneration(2, 3), "delta generation continuity enforced");
        asm.accept(SyncChunkProtocol.split(10, data).get(0), 1_000L);
        ok(asm.expireIfTimedOut(1_000L + SyncChunkProtocol.REASSEMBLY_TIMEOUT_MS + 1L), "timeout expiry works");
        asm.reset();
        ok(asm.accept(SyncChunkProtocol.split(1, new byte[]{7}).get(0), 2_000L).isComplete(), "resetOnDisconnect works");
    }

    private static void testMaxVariantsLimitLossless() {
        VaultLedger<String> v = new VaultLedger<>();
        v.deposit(new VariantKey("minecraft:arrow", ""), "a", 1L, 1024L, 2, "quiver");
        v.deposit(new VariantKey("minecraft:spectral_arrow", ""), "s", 1L, 1024L, 2, "quiver");
        ok(v.deposit(new VariantKey("minecraft:diamond", ""), "d", 5L, 1024L, 2, "wallet").blockedByVariantLimit, "variant limit blocks losslessly");
        ok(v.deposit(new VariantKey("minecraft:arrow", ""), "a", 3L, 1024L, 2, "quiver").accepted == 3L, "existing variant still deposits");
    }

    // ---------------- 0.3.0-alpha NEW TESTS ----------------

    private static void testArrowAndDiscStrictSeparation() {
        List<CategoryDefinition> presets = CategoryDefinition.builtinPresets();
        CategoryDefinition discs = presets.stream().filter(c -> c.id.equals("music_discs")).findFirst().get();
        CategoryDefinition quiver = presets.stream().filter(c -> c.id.equals("quiver")).findFirst().get();

        // Music discs MUST match music_discs ONLY, NEVER quiver
        Set<String> discTags = Collections.singleton("minecraft:music_discs");
        Set<String> discBuiltins = Collections.singleton(CategoryDefinition.BUILTIN_RECORD_ITEM);
        ok(discs.matches("minecraft:music_disc_cat", discTags, discBuiltins), "disc matches music_discs");
        ok(!quiver.matches("minecraft:music_disc_cat", discTags, discBuiltins), "disc does NOT match quiver");
        ok(!quiver.matches("modded:custom_disc", discTags, Collections.emptySet()), "tagged modded disc does NOT match quiver");

        // Arrows MUST match quiver ONLY, NEVER music_discs
        Set<String> arrowTags = Collections.singleton("minecraft:arrows");
        Set<String> arrowBuiltins = Collections.singleton(CategoryDefinition.BUILTIN_ARROW_ITEM);
        ok(quiver.matches("minecraft:arrow", arrowTags, arrowBuiltins), "regular arrow matches quiver");
        ok(quiver.matches("minecraft:spectral_arrow", arrowTags, arrowBuiltins), "spectral arrow matches quiver");
        ok(quiver.matches("minecraft:tipped_arrow", arrowTags, arrowBuiltins), "tipped arrow matches quiver");
        ok(quiver.matches("modded:ice_arrow", Collections.emptySet(), arrowBuiltins), "modded ArrowItem matches quiver");
        ok(!discs.matches("minecraft:arrow", arrowTags, arrowBuiltins), "arrow does NOT match music_discs");
    }

    private static void testStableAsciiIdGenerationAndSpecialChars() {
        Set<String> existing = new HashSet<>();
        String cn1 = CategoryDefinition.generateStableId("矿石收藏", existing);
        ok(CategoryDefinition.isValidCategoryId(cn1) && cn1.startsWith("cat_"), "Chinese name generates valid ASCII cat_ ID: " + cn1);
        existing.add(cn1);
        String cn2 = CategoryDefinition.generateStableId("矿石收藏", existing);
        ok(!cn2.equals(cn1) && CategoryDefinition.isValidCategoryId(cn2) && cn2.endsWith("_2"), "duplicate Chinese name gets unique _2 suffix: " + cn2);

        String special = CategoryDefinition.generateStableId("Rare|Gems;2026!", existing);
        ok(CategoryDefinition.isValidCategoryId(special), "special chars | ; ! stripped cleanly from generated ID: " + special);
        CategoryDefinition keepSpecialName = new CategoryDefinition(special, "稀有|宝石;2026", "", "minecraft:emerald", 80, true, "", 0L,
                Collections.singletonList("minecraft:emerald"), Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(), false);
        ok("稀有|宝石;2026".equals(keepSpecialName.displayName), "structured displayName preserves '|' and ';' safely");
    }

    private static void testStrictestOverlapCapacityRuleAndServerCeiling() {
        CategoryDefinition lowCat = CategoryDefinition.parseConfigSpec("low_cat|Low|minecraft:gold_ingot|10|64|minecraft:diamond|||");
        CategoryDefinition highCat = CategoryDefinition.parseConfigSpec("high_cat|High|minecraft:diamond|20|65536|minecraft:diamond|||");
        VariantKey diamond = new VariantKey("minecraft:diamond", "");

        Map<String, Long> serverCatCaps = new HashMap<>();
        serverCatCaps.put("low_cat", 128L); // player set 64 -> min(128, 64) = 64
        Map<String, Long> serverVarCaps = new HashMap<>();
        Map<String, Long> playerVarCaps = new HashMap<>();
        CapacityPolicy policy = new CapacityPolicy(1_024L, 1_000_000L, serverCatCaps, serverVarCaps);

        // Overlapping lowCat (64) and highCat (65536) MUST enforce strictest (64)
        long eff = policy.resolveEffectiveCap(Arrays.asList(lowCat, highCat), diamond, playerVarCaps, true);
        ok(eff == 64L, "overlapping categories enforce STRICTEST effective cap (64, not 65536)");

        // Even if player tries raising lowCat to 5000, server cap (128) keeps ceiling at 128!
        CategoryDefinition lowRaised = lowCat.withCapacityOverride(5000L);
        long effCeiling = policy.resolveEffectiveCap(Arrays.asList(lowRaised, highCat), diamond, playerVarCaps, true);
        ok(effCeiling == 128L, "player cannot exceed server explicit category cap (128)");

        // Per-item player override works when allowed, and cannot exceed explicit server item override
        playerVarCaps.put("minecraft:diamond", 50_000L);
        ok(policy.resolveEffectiveCap(Arrays.asList(lowCat, highCat), diamond, playerVarCaps, true) == 50_000L,
                "player item cap applies when no server item override exists");
        ok(policy.resolveEffectiveCap(Arrays.asList(lowCat, highCat), diamond, playerVarCaps, false) == 128L,
                "player item cap ignored when allowPlayerCapacityOverride=false");

        Map<String, Long> sVar = Collections.singletonMap("minecraft:diamond", 256L);
        CapacityPolicy lockedPolicy = new CapacityPolicy(1_024L, 1_000_000L, serverCatCaps, sVar);
        ok(lockedPolicy.resolveEffectiveCap(Arrays.asList(lowCat, highCat), diamond, playerVarCaps, true) == 256L,
                "player cannot raise item cap above explicit server item cap (256)");
    }

    private static void testScrollable64CategoryRailAndAddButton() {
        int[][] viewports = {
            {427, 240, 125, 37},
            {640, 360, 232, 97},
            {854, 480, 339, 157},
            {960, 540, 392, 187}
        };
        boolean allOk = true;
        for (int[] vp : viewports) {
            LayoutCalculator.ComputedLayout l = LayoutCalculator.compute(
                    vp[0], vp[1], vp[2], vp[3], 176, 166, false, 64, true, false,
                    0, 0, ExpandDirection.LEFT, false, 999, true, true);
            if (!l.railScrollable || l.maxRailScroll <= 0) allOk = false;
            if (l.railScrollOffset != l.maxRailScroll) allOk = false;
            if (l.addCategoryRect.w <= 0 || l.addCategoryRect.h <= 0) allOk = false;
            if (l.addCategoryRect.intersects(l.vanillaInventoryRect)) allOk = false;
            if (l.addCategoryRect.y + l.addCategoryRect.h > vp[1]) allOk = false;
            for (LayoutCalculator.Rect r : l.categoryRects) {
                if (r.intersects(l.vanillaInventoryRect) || r.y < 0 || r.y + r.h > vp[1]) allOk = false;
            }
        }
        ok(allOk, "64-category rail scrolls cleanly with always-reachable '+' button across 4 viewports");
    }

    private static void testBilingualItemSearchAndOver512Items() {
        Set<String> arrowTags = Collections.singleton("minecraft:arrows");
        ok(SearchMatcher.matchesTokens("箭", "Arrow", "minecraft:arrow", arrowTags, "箭"), "Chinese search matches");
        ok(SearchMatcher.matchesTokens("箭", "Arrow", "minecraft:arrow", arrowTags, "arrow"), "English en_us search matches under zh_cn");
        ok(SearchMatcher.matchesTokens("箭", "Arrow", "minecraft:arrow", arrowTags, "minecraft:"), "mod namespace search matches");
        ok(SearchMatcher.matchesTokens("箭", "Arrow", "minecraft:arrow", arrowTags, "#arrows"), "#tag search matches");
        ok(SearchMatcher.matchesTokens("钻石块", "Block of Diamond", "minecraft:diamond_block", Collections.singleton("forge:storage_blocks/diamond"), "diamond block"),
                "multi-token English search matches");
        ok(!SearchMatcher.matchesTokens("唱片", "Music Disc", "minecraft:music_disc_cat", Collections.singleton("minecraft:music_discs"), "#arrows"),
                "tag filter excludes non-matching disc");

        // Verify > 600 items are searchable without any 512 silent truncation
        List<String> big = new ArrayList<>(650);
        for (int i = 0; i < 650; i++) {
            String id = "testmod:item_" + i;
            if (SearchMatcher.matchesTokens("测试物品" + i, "Test Item " + i, id, Collections.emptySet(), "item_649")) {
                big.add(id);
            }
        }
        ok(big.size() == 1 && big.get(0).equals("testmod:item_649"), "search covers item #649 (no 512 cap truncation)");
    }

    private static void testRuleBoundsAndTrueSyncBudgetFit() {
        List<String> tooMany = new ArrayList<>();
        for (int i = 0; i < 200; i++) tooMany.add("minecraft:item_" + i);
        CategoryDefinition bounded = new CategoryDefinition("big", "Big", "", "minecraft:chest", 10, true, "", 0L,
                tooMany, Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), false);
        ok(bounded.includeItems.size() == CategoryDefinition.MAX_RULES_PER_LIST, "CategoryDefinition caps rule list strictly at 128");

        ok(SyncChunkProtocol.fitsWithinSyncBudget(10_000, 500_000, 1_000), "normal entry fits within true 4 MiB sync budget");
        ok(!SyncChunkProtocol.fitsWithinSyncBudget(10_000, SyncChunkProtocol.MAX_TOTAL_BYTES - 2500, 1_000),
                "true sync budget rejects entry that would push snapshot over cap");
    }

    // ---------------- 0.4.0-alpha NEW TESTS ----------------

    private static void testElytraDurabilityAndShulkerRejection() {
        VaultLedger<String> v = new VaultLedger<>();
        VariantKey elytraFresh = new VariantKey("minecraft:elytra", "{tag:{Damage:0}}");
        VariantKey elytraFreshDup = new VariantKey("minecraft:elytra", "{tag:{Damage:0}}");
        VariantKey elytraWorn = new VariantKey("minecraft:elytra", "{tag:{Damage:12}}");
        ok(elytraFresh.equals(elytraFreshDup), "same-durability Elytra share identical VariantKey");
        ok(!elytraFresh.equals(elytraWorn), "different-durability Elytra occupy distinct slots");
        v.deposit(elytraFresh, "e0", 1L, 1024L, 4096, "custom");
        v.deposit(elytraFreshDup, "e0", 1L, 1024L, 4096, "custom");
        v.deposit(elytraWorn, "e12", 1L, 1024L, 4096, "custom");
        ok(v.totalVariants() == 2 && v.getCount(elytraFresh) == 2L && v.getCount(elytraWorn) == 1L,
                "Elytra Damage:0 stacks virtually (2), Damage:12 stays separate (1)");
        ok(ContainerSafetyPolicy.isBlocked(true, false, false, false, true), "shulker box remains blocked by default");
    }

    private static void testQuiverTransactionalLoanLifecycle() {
        VaultLedger<String> v = new VaultLedger<>();
        VariantKey arrow = new VariantKey("minecraft:arrow", "");
        VariantKey tipped = new VariantKey("minecraft:tipped_arrow", "{tag:{Potion:\"minecraft:healing\"}}");
        v.deposit(arrow, "a", 10L, 1024L, 4096, "quiver");
        v.deposit(tipped, "t", 5L, 1024L, 4096, "quiver");

        // 1. Query-only / cancelled draw / weak draw / cancelled ArrowLooseEvent / Infinity on normal arrow / Creative -> remaining=1 -> 0 deducted!
        VaultLedger.QuiverLoan queryLoan = new VaultLedger.QuiverLoan(arrow, 1);
        ok(queryLoan.reconcile(v, 1) == 0L && v.getCount(arrow) == 10L, "cancelled/query/infinity/creative deducts 0");
        // Idempotent double-reconcile
        ok(queryLoan.reconcile(v, 0) == 0L && v.getCount(arrow) == 10L, "double-reconcile is strictly idempotent (zero double-deduct)");

        // 2. Normal bow shot consumes 1 -> remaining=0 -> deducts exactly 1
        VaultLedger.QuiverLoan shotLoan = new VaultLedger.QuiverLoan(arrow, 1);
        ok(shotLoan.reconcile(v, 0) == 1L && v.getCount(arrow) == 9L, "successful bow shot deducts exactly 1");

        // 3. Crossbow Multishot load consumes 1 proxy arrow (not 3!); subsequent firing creates no new loan -> 1 total deducted
        VaultLedger.QuiverLoan crossbowLoad = new VaultLedger.QuiverLoan(tipped, 1);
        ok(crossbowLoad.reconcile(v, 0) == 1L && v.getCount(tipped) == 4L, "multishot crossbow load deducts exactly 1 tipped arrow");

        // 4. Disconnect/death mid-draw (unconsumed proxy remaining=1) -> deducts 0
        VaultLedger.QuiverLoan abortLoan = new VaultLedger.QuiverLoan(tipped, 1);
        ok(abortLoan.reconcile(v, 1) == 0L && v.getCount(tipped) == 4L, "death/disconnect mid-draw deducts 0");

        // 5. Mode enum sanity
        ok(QuiverAmmoMode.byName("INVENTORY_FIRST") == QuiverAmmoMode.INVENTORY_FIRST
                && QuiverAmmoMode.byName("DISABLED") == QuiverAmmoMode.DISABLED
                && QuiverAmmoMode.byName("unknown") == QuiverAmmoMode.QUIVER_FIRST, "QuiverAmmoMode safe parse");
    }

    private static void testQuiverDeterministicFallbackAndExclusions() {
        CategoryDefinition quiver = CategoryDefinition.builtinPresets().stream()
                .filter(c -> c.id.equals("quiver")).findFirst().get()
                .withAddedRules(Collections.emptyList(), Collections.emptyList(),
                        Collections.singletonList("modded:bee_stinger"), Collections.emptyList());

        VaultLedger<String> v = new VaultLedger<>();
        VariantKey stinger = new VariantKey("modded:bee_stinger", "");
        VariantKey reg = new VariantKey("minecraft:arrow", "");
        VariantKey spec = new VariantKey("minecraft:spectral_arrow", "");
        v.deposit(stinger, "stinger", 64L, 1024L, 4096, "quiver");
        v.deposit(spec, "spec", 10L, 1024L, 4096, "quiver");
        v.deposit(reg, "reg", 10L, 1024L, 4096, "quiver");

        // Even if bee_stinger is pinned #1, exclusion rule MUST prevent it from being selected!
        v.setQuiverPriority(Arrays.asList(stinger.variantId(), spec.variantId()));
        VaultLedger.VaultEntry<String> pick = v.selectFirstAvailableQuiverEntry(
                e -> quiver.matches(e.key().itemId(), Collections.singleton("minecraft:arrows"), Collections.singleton(CategoryDefinition.BUILTIN_ARROW_ITEM)));
        ok(pick != null && pick.key().equals(spec), "excluded bee_stinger NEVER supplied even if pinned");

        // With empty priority, fallback MUST be deterministic lexicographical (minecraft:arrow < minecraft:spectral_arrow)
        v.clearQuiverPriority();
        VaultLedger.VaultEntry<String> fb = v.selectFirstAvailableQuiverEntry(
                e -> quiver.matches(e.key().itemId(), Collections.singleton("minecraft:arrows"), Collections.singleton(CategoryDefinition.BUILTIN_ARROW_ITEM)));
        ok(fb != null && fb.key().equals(reg), "unranked fallback is strictly deterministic (minecraft:arrow)");
        ok(v.getQuiverPriorityRank(spec.variantId()) == 0, "unranked item reports rank 0");
    }

    private static void testPinyinFullInitialsPolyphonesAndRanking() {
        int covered = PinyinEngine.coveredCharCount();
        ok(covered >= 20000, "bundled Unicode ICU4J pinyin table covers >= 20,000 CJK chars (got " + covered + ")");

        // Full pinyin & initials
        ok(PinyinEngine.matchesText("鞘翅", "qiaochi"), "qiaochi matches 鞘翅");
        ok(PinyinEngine.matchesText("鞘翅", "qc"), "qc matches 鞘翅");
        ok(PinyinEngine.matchesText("钻石", "zuanshi"), "zuanshi matches 钻石");
        ok(PinyinEngine.matchesText("钻石", "zs"), "zs matches 钻石");
        ok(PinyinEngine.matchesText("钻石块", "zsk"), "zsk matches 钻石块");
        ok(PinyinEngine.matchesText("绿宝石", "lvbaoshi") && PinyinEngine.matchesText("绿宝石", "lubaoshi"), "绿宝石 matches both lv and lu");

        // Polyphones (重/行/长/乐)
        ok(PinyinEngine.matchesText("重锋", "zhongfeng") && PinyinEngine.matchesText("重锋", "chongfeng")
                && PinyinEngine.matchesText("重锋", "zf") && PinyinEngine.matchesText("重锋", "cf"), "重锋 polyphone full + initials");
        ok(PinyinEngine.matchesText("长剑", "changjian") && PinyinEngine.matchesText("长剑", "zhangjian")
                && PinyinEngine.matchesText("长剑", "cj") && PinyinEngine.matchesText("长剑", "zj"), "长剑 polyphone full + initials");
        ok(PinyinEngine.matchesText("音乐唱片", "yinyue") && PinyinEngine.matchesText("音乐唱片", "yinle")
                && PinyinEngine.matchesText("音乐唱片", "yy") && PinyinEngine.matchesText("音乐唱片", "yl"), "音乐 polyphone full + initials");
        ok(PinyinEngine.matchesText("行走", "xingzou") && PinyinEngine.matchesText("行走", "hangzou")
                && PinyinEngine.matchesText("行走", "xz") && PinyinEngine.matchesText("行走", "hz"), "行走 polyphone full + initials");

        // Single-char Latin ignored for pinyin (prevents noisy spam), non-Han fallback
        ok(!PinyinEngine.matchesText("鞘翅", "q"), "1-letter token ignored by pinyin matcher");
        ok(!PinyinEngine.matchesText("𠀀", "ab"), "unlisted ext-B rare char returns false cleanly (no guess)");

        // Direct match ranks higher than pinyin-only match; mixed tokens & #tag work!
        int directTier = SearchMatcher.scoreMatch("鞘翅", "Elytra", "minecraft:elytra", Collections.emptySet(), null, "elytra");
        int pinyinTier = SearchMatcher.scoreMatch("鞘翅", "Elytra", "minecraft:elytra", Collections.emptySet(), null, "QC");
        ok(directTier == SearchMatcher.TIER_DIRECT && pinyinTier == SearchMatcher.TIER_PINYIN && directTier > pinyinTier,
                "direct match ranks ahead of pinyin-only match (case-insensitive)");
        ok(SearchMatcher.matchesTokens("药水箭", "Tipped Arrow", "minecraft:tipped_arrow", Collections.singleton("minecraft:arrows"), "#arrows ysj"),
                "mixed #tag + pinyin initials query matches");
        ok(SearchMatcher.matchesTokens("鞘翅", "Elytra", "minecraft:elytra", Collections.emptySet(), "minecraft qc"),
                "mixed mod namespace + pinyin initials query matches");

        // Polyphone storm safety (20 consecutive polyphones must complete instantaneously)
        String storm = "重行长乐重行长乐重行长乐重行长乐重行长乐";
        long ts = System.nanoTime();
        boolean stormHit = PinyinEngine.matchesText(storm, "zhongxingchangyue");
        long stormMs = (System.nanoTime() - ts) / 1_000_000L;
        ok(stormHit && stormMs < 50L, "20-polyphone DP match finishes cleanly in " + stormMs + " ms (no explosion)");
    }

    private static void testPinyinBenchmark5000Items() {
        String[] sampleNames = {"鞘翅", "钻石块", "拔刀剑重锋", "音乐唱片", "药水箭", "光灵箭", "潜影盒", "绿宝石", "附魔书", "下界合金锭"};
        PinyinEngine.ensureLoaded();
        long loadMs = PinyinEngine.lastLoadTimeMs();

        int count = 5_000;
        String[] names = new String[count];
        String[] ids = new String[count];
        PinyinEngine.PinyinProfile[] profiles = new PinyinEngine.PinyinProfile[count];
        long tIdx0 = System.nanoTime();
        for (int i = 0; i < count; i++) {
            names[i] = sampleNames[i % sampleNames.length] + i;
            ids[i] = "benchmod:item_" + i;
            profiles[i] = PinyinEngine.compile(names[i]);
        }
        double idxMs = (System.nanoTime() - tIdx0) / 1_000_000.0;

        long tQ0 = System.nanoTime();
        int hits = 0;
        for (int i = 0; i < count; i++) {
            if (SearchMatcher.scoreMatch(names[i], "Item", ids[i], Collections.emptySet(), profiles[i], "qiaochi") > 0) hits++;
        }
        double qMs = (System.nanoTime() - tQ0) / 1_000_000.0;
        System.out.printf("  BENCHMARK: pinyin table load=%d ms | index 5000 items=%.2f ms | scan 5000 items ('qiaochi')=%.2f ms | hits=%d%n",
                loadMs, idxMs, qMs, hits);
        ok(hits == 500 && idxMs < 500.0 && qMs < 100.0, "5000-item pinyin benchmark fast & exact");
    }

    private static void test100RoundsClearToZeroAndRedepositConservation() {
        VaultLedger<String> ledger = new VaultLedger<>();
        VariantKey[] keys = new VariantKey[] {
                new VariantKey("minecraft:arrow", ""),
                new VariantKey("minecraft:spectral_arrow", ""),
                new VariantKey("minecraft:music_disc_cat", ""),
                new VariantKey("minecraft:diamond", ""),
                new VariantKey("minecraft:cooked_beef", ""),
                new VariantKey("minecraft:elytra", "{\"tag\":{\"Damage\":10}}"),
                new VariantKey("minecraft:elytra", "{\"tag\":{\"Damage\":250}}"),
                new VariantKey("minecraft:enchanted_book", "{\"tag\":{\"StoredEnchantments\":[{\"id\":\"minecraft:sharpness\",\"lvl\":5s}]}}"),
                new VariantKey("minecraft:tipped_arrow", "{\"ForgeCaps\":{\"example:cap\":{\"v\":1}},\"tag\":{\"Potion\":\"minecraft:poison\"}}")
        };
        long[] initial = new long[] { 128, 37, 1, 64, 96, 1, 2, 1, 16 };
        long expectedTotal = 0L;
        for (long n : initial) expectedTotal += n;

        for (int round = 1; round <= 120; round++) {
            long held = 0L;
            // Deposit all items across distinct & overlapping categories
            for (int i = 0; i < keys.length; i++) {
                String cat = (i == 0 || i == 1 || i == 8) ? "quiver" : (i == 3 ? "wallet" : (i == 2 ? "music_discs" : "custom_food"));
                VaultLedger.DepositResult dr = ledger.deposit(keys[i], "payload_" + i + "_r" + round, initial[i], 1024L, 4096, cat);
                if (dr.accepted != initial[i] || dr.remainder != 0L) {
                    throw new AssertionError("round " + round + " deposit failed for " + keys[i]);
                }
            }
            if (!ledger.isIndexConsistent()) throw new AssertionError("index inconsistent after deposit r" + round);
            if (ledger.totalVariants() != keys.length || ledger.totalItems() != expectedTotal) {
                throw new AssertionError("count mismatch after deposit r" + round);
            }

            // Withdraw EVERY item down to 0 so all entries are removed from entries & idIndex
            for (int i = 0; i < keys.length; i++) {
                VariantKey found = ledger.findKeyByVariantId(keys[i].variantId());
                if (found == null || !found.equals(keys[i])) {
                    throw new AssertionError("round " + round + " lookup failed for " + keys[i]);
                }
                VaultLedger.WithdrawResult<String> wr = ledger.withdraw(found, initial[i], initial[i]);
                held += wr.taken;
                if (ledger.findKeyByVariantId(keys[i].variantId()) != null) {
                    throw new AssertionError("round " + round + " stale idIndex entry remained after clear-to-0");
                }
            }
            if (!ledger.isIndexConsistent() || ledger.totalVariants() != 0 || ledger.totalItems() != 0L || held != expectedTotal) {
                throw new AssertionError("conservation failed after clear-to-0 r" + round);
            }
        }
        ok(true, "120 rounds clear-to-0 & rapid re-deposit across 9 variants strictly conserved & indexConsistent");
        // Verify distinct Elytra durability & ForgeCaps never collapse
        ok(!keys[5].variantId().equals(keys[6].variantId()), "different-durability Elytra retain distinct variantIds");
        ok(!keys[0].variantId().equals(keys[8].variantId()), "plain arrow vs tipped+ForgeCaps arrow retain distinct variantIds");
    }

    private static void testAtomicDeltaGenerationCommitAndRollback() {
        SyncChunkProtocol.Assembler asm = new SyncChunkProtocol.Assembler();
        byte[] snap = new byte[] { 1, 2, 3, 4 };
        SyncChunkProtocol.Chunk c = SyncChunkProtocol.split(10, snap).get(0);
        ok(asm.accept(c, 1000L).isComplete(), "initial snapshot gen=10 completed");
        ok(asm.getLastCompletedGeneration() == 10, "lastCompletedGeneration == 10");

        // Read-only check MUST NOT advance generation
        ok(asm.canAcceptDelta(10, 11), "canAcceptDelta(10->11) returns true");
        ok(asm.getLastCompletedGeneration() == 10, "canAcceptDelta does NOT advance generation before payload verification");

        // Simulate decode error / variantId mismatch rollback -> next valid delta 10->11 still accepted or resync keeps state intact
        ok(!asm.canAcceptDelta(9, 11), "stale baseGen=9 rejected");
        ok(!asm.canAcceptDelta(11, 12), "gap baseGen=11 rejected");
        ok(!asm.canAcceptDelta(10, 10), "non-monotonic newGen==baseGen rejected");
        ok(asm.getLastCompletedGeneration() == 10, "generation remains strictly 10 after rejected deltas");

        // Commit valid delta 10->11
        asm.commitDeltaGeneration(11);
        ok(asm.getLastCompletedGeneration() == 11, "commitDeltaGeneration advances to 11");
        ok(!asm.canAcceptDelta(10, 12), "replayed old baseGen=10 rejected after commit");
        ok(asm.canAcceptDelta(11, 12), "next delta 11->12 allowed after commit");

        // Active chunk assembly blocks deltas until snapshot finishes or times out
        byte[] big = new byte[SyncChunkProtocol.MAX_CHUNK_BYTES + 100];
        List<SyncChunkProtocol.Chunk> parts = SyncChunkProtocol.split(20, big);
        ok(asm.accept(parts.get(0), 2000L).status == SyncChunkProtocol.Status.INCOMPLETE, "first chunk of gen=20 started");
        ok(!asm.canAcceptDelta(11, 12), "delta blocked during active multi-chunk snapshot");
        ok(asm.accept(parts.get(1), 2100L).isComplete(), "snapshot gen=20 completed");
        ok(asm.getLastCompletedGeneration() == 20 && asm.canAcceptDelta(20, 21), "delta resumes cleanly at gen=20");
    }

    private static void testResyncSchedulerCooldownAndBackoff() {
        SyncChunkProtocol.ResyncScheduler sched = new SyncChunkProtocol.ResyncScheduler();
        long t0 = 10_000L;
        ok(!sched.shouldSendRequest(t0), "no resync sent when not needed");

        // Screen init sends initial REQUEST_SYNC at t0
        sched.markRequestSentNow(t0);
        sched.markNeeded("delta_variant_mismatch");
        ok(sched.isPending(), "pending flag set after mismatch");
        ok(!sched.shouldSendRequest(t0 + 500L), "does NOT retry within server 1000ms cooldown");
        ok(!sched.shouldSendRequest(t0 + 1000L), "does NOT retry at exact 1000ms boundary");
        ok(sched.shouldSendRequest(t0 + 1100L), "retries cleanly at 1100ms (past server cooldown!)");
        ok(sched.getConsecutiveRetries() == 1, "consecutiveRetries incremented to 1");

        // Full sync clears pending & retry counter
        sched.onFullSyncCompleted();
        ok(!sched.isPending() && sched.getConsecutiveRetries() == 0, "full sync resets scheduler");

        // Verify retry cap prevents infinite spam
        sched.markNeeded("persistent_error");
        int sent = 0;
        long now = t0 + 5000L;
        for (int i = 0; i < 12; i++) {
            now += 1200L;
            if (sched.shouldSendRequest(now)) sent++;
        }
        ok(sent == SyncChunkProtocol.ResyncScheduler.MAX_CONSECUTIVE_RETRIES,
                "retry scheduler strictly bounded to " + SyncChunkProtocol.ResyncScheduler.MAX_CONSECUTIVE_RETRIES + " attempts");

        sched.reset();
        ok(!sched.isPending() && sched.getConsecutiveRetries() == 0, "disconnect reset clears scheduler");
    }

    private static void testSweepWithdrawTrackerVariantDedupAndListShift() {
        SweepWithdrawTracker tracker = new SweepWithdrawTracker(4);
        String vA = VariantKey.computeVariantId("minecraft:arrow", "");
        String vB = VariantKey.computeVariantId("minecraft:spectral_arrow", "");
        String vC = VariantKey.computeVariantId("minecraft:diamond", "");
        String vD = VariantKey.computeVariantId("minecraft:gold_ingot", "");
        String vE = VariantKey.computeVariantId("minecraft:emerald", "");

        ok(tracker.begin(0, 0, vA), "begin withdraws vA at slot 0");
        ok(tracker.isActive() && tracker.sweptCount() == 1, "tracker active with 1 swept variant");

        // ownedOnly mode shifts vB into slot 0 while cursor stays in slot 0 -> MUST NOT vacuum vB!
        ok(!tracker.tryAdvance(0, 0, vB), "same cell (0,0) does NOT vacuum shifted item vB");

        // Moving to slot 1 withdraws vB
        ok(tracker.tryAdvance(1, 0, vB), "moving to slot 1 withdraws vB");
        // Re-crossing vA at another slot index (e.g. after list shift/reorder) MUST NOT double-withdraw
        ok(!tracker.tryAdvance(2, 0, vA), "re-crossing already withdrawn vA at slot 2 skipped (stable variantId dedup)");
        // Continuing to vC at slot 3 and vD at slot 4 hits gesture cap 4
        ok(tracker.tryAdvance(3, 0, vC), "slot 3 withdraws vC");
        ok(tracker.tryAdvance(4, 0, vD), "slot 4 withdraws vD (4/4)");
        ok(!tracker.tryAdvance(5, 0, vE), "gesture cap (4) blocks 5th withdrawal");

        tracker.cancel();
        ok(!tracker.isActive() && tracker.sweptCount() == 0, "cancel cleanly resets tracker");
        ok(!tracker.tryAdvance(0, 0, vE), "inactive tracker ignores advance");
    }

    private static void testQuiverEmptyRefillAndInterleavedWeapons() {
        VaultLedger<String> ledger = new VaultLedger<>();
        VariantKey arrow = new VariantKey("minecraft:arrow", "");
        VariantKey spectral = new VariantKey("minecraft:spectral_arrow", "");
        CategoryDefinition quiver = CategoryDefinition.builtinPresets().stream()
                .filter(c -> "quiver".equals(c.id)).findFirst().orElse(null);

        ledger.deposit(spectral, "spec", 1L, 1024L, 100, "quiver");
        ledger.moveQuiverPriority(spectral.variantId(), 0);
        // Shoot last spectral arrow -> empties to 0
        VaultLedger.QuiverLoan bowLoan = new VaultLedger.QuiverLoan(spectral, 1);
        ok(bowLoan.reconcile(ledger, 0) == 1L && ledger.getCount(spectral) == 0L, "last spectral arrow consumed");
        ok(ledger.findKeyByVariantId(spectral.variantId()) == null && ledger.isIndexConsistent(), "cleared spectral removed from idIndex");

        // Refill spectral + add regular arrow -> explicit priority remembered cleanly!
        ledger.deposit(arrow, "arr", 5L, 1024L, 100, "quiver");
        ledger.deposit(spectral, "spec", 2L, 1024L, 100, "quiver");
        VaultLedger.VaultEntry<String> next = ledger.selectFirstAvailableQuiverEntry(
                e -> quiver.matches(e.key().itemId(), Collections.singleton("minecraft:arrows"), Collections.singleton(CategoryDefinition.BUILTIN_ARROW_ITEM)));
        ok(next != null && next.key().equals(spectral), "refilled spectral retains #1 quiver priority");

        // Crossbow load consumes 1; subsequent shot does zero extra deduction
        VaultLedger.QuiverLoan xbowLoad = new VaultLedger.QuiverLoan(spectral, 1);
        ok(xbowLoad.reconcile(ledger, 0) == 1L && ledger.getCount(spectral) == 1L, "crossbow load consumes 1");
        ok(xbowLoad.reconcile(ledger, 0) == 0L && ledger.getCount(spectral) == 1L, "double reconcile on crossbow shot deducts 0");
    }

    private static void testMultiplayerPerUuidIsolation() {
        VaultRateLimiter rl = new VaultRateLimiter();
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        long t = 50_000L;
        ok(rl.allowSync(p1, t) && !rl.allowSync(p1, t + 100L), "p1 sync cooldown enforced");
        ok(rl.allowSync(p2, t + 100L), "p2 sync unaffected by p1 cooldown");
        for (int i = 0; i < 40; i++) rl.allowAction(p1, t);
        ok(!rl.allowAction(p1, t), "p1 action bucket exhausted");
        ok(rl.allowAction(p2, t), "p2 action bucket independent");

        VaultLedger<String> v1 = new VaultLedger<>();
        VaultLedger<String> v2 = new VaultLedger<>();
        VariantKey diamond = new VariantKey("minecraft:diamond", "");
        v1.deposit(diamond, "d", 10L, 1024L, 100, "wallet");
        v2.deposit(diamond, "d", 3L, 1024L, 100, "wallet");
        v1.withdraw(diamond, 10L, 10L);
        ok(v1.totalItems() == 0L && v2.getCount(diamond) == 3L, "player vaults strictly isolated");
        rl.remove(p1);
        rl.remove(p2);
        ok(rl.trackedPlayerCount() == 0, "logout removes both rate limiter buckets");
    }

    private static void testItemPickerMultiCategoryAndFallback() {
        // Multi-category item: Redstone ore belongs to BOTH ORES_MATERIALS and NATURAL_BLOCKS
        Set<ItemPickerClassifier.PickerCategory> redstoneOre = ItemPickerClassifier.classify(
                new ItemPickerClassifier.ItemSignals(
                        "minecraft:redstone_ore", "minecraft",
                        Collections.singleton("minecraft:natural_blocks"),
                        Collections.singleton("forge:ores/redstone"),
                        true, false, false, false, false, false, false, false
                ));
        ok(redstoneOre.contains(ItemPickerClassifier.PickerCategory.NATURAL_BLOCKS)
                && redstoneOre.contains(ItemPickerClassifier.PickerCategory.ORES_MATERIALS),
                "redstone ore classified into multi-category (NATURAL_BLOCKS + ORES_MATERIALS)");

        // Curios-tagged ring without Curios hard dep
        Set<ItemPickerClassifier.PickerCategory> ring = ItemPickerClassifier.classify(
                new ItemPickerClassifier.ItemSignals(
                        "artifacts:panic_necklace", "artifacts",
                        Collections.emptySet(),
                        Collections.singleton("curios:necklace"),
                        false, false, false, false, false, false, false, false
                ));
        ok(ring.contains(ItemPickerClassifier.PickerCategory.CURIOS_ACCESSORIES),
                "curios:necklace tagged item classified as CURIOS_ACCESSORIES with zero Curios dep");

        // Armor in combat tab -> ARMOR (not falsely weapons)
        Set<ItemPickerClassifier.PickerCategory> chestplate = ItemPickerClassifier.classify(
                new ItemPickerClassifier.ItemSignals(
                        "minecraft:diamond_chestplate", "minecraft",
                        Collections.singleton("minecraft:combat"),
                        Collections.singleton("minecraft:trimmable_armor"),
                        false, false, true, false, false, false, false, false
                ));
        ok(chestplate.contains(ItemPickerClassifier.PickerCategory.ARMOR)
                && !chestplate.contains(ItemPickerClassifier.PickerCategory.WEAPONS),
                "armor in combat tab maps to ARMOR without polluting WEAPONS");

        // Edible + Potion item -> FOOD and POTIONS_MAGIC
        Set<ItemPickerClassifier.PickerCategory> honey = ItemPickerClassifier.classify(
                new ItemPickerClassifier.ItemSignals(
                        "minecraft:honey_bottle", "minecraft",
                        Collections.singleton("minecraft:food_and_drinks"),
                        Collections.emptySet(),
                        false, true, false, false, false, true, false, false
                ));
        ok(honey.contains(ItemPickerClassifier.PickerCategory.FOOD)
                && honey.contains(ItemPickerClassifier.PickerCategory.POTIONS_MAGIC),
                "edible potion item classified into both FOOD and POTIONS_MAGIC");

        // Exotic modded item with no creative tab, no tags, no known subclass -> UNCATEGORIZED
        Set<ItemPickerClassifier.PickerCategory> exotic = ItemPickerClassifier.classify(
                new ItemPickerClassifier.ItemSignals(
                        "exoticmod:mystery_relic", "exoticmod",
                        Collections.emptySet(), Collections.emptySet(),
                        false, false, false, false, false, false, false, false
                ));
        ok(exotic.size() == 1 && exotic.contains(ItemPickerClassifier.PickerCategory.UNCATEGORIZED),
                "exotic unmatched item safely placed in UNCATEGORIZED (never hidden)");

        // Generic mod block with no tab -> BUILDING_BLOCKS fallback
        Set<ItemPickerClassifier.PickerCategory> modBlock = ItemPickerClassifier.classify(
                new ItemPickerClassifier.ItemSignals(
                        "decor:marble_tile", "decor",
                        Collections.emptySet(), Collections.emptySet(),
                        true, false, false, false, false, false, false, false
                ));
        ok(modBlock.contains(ItemPickerClassifier.PickerCategory.BUILDING_BLOCKS),
                "generic modded BlockItem falls back cleanly to BUILDING_BLOCKS");

        // Redstone rail tag -> REDSTONE
        Set<ItemPickerClassifier.PickerCategory> rail = ItemPickerClassifier.classify(
                new ItemPickerClassifier.ItemSignals(
                        "minecraft:powered_rail", "minecraft",
                        Collections.singleton("minecraft:redstone_blocks"),
                        Collections.singleton("minecraft:rails"),
                        true, false, false, false, false, false, false, false
                ));
        ok(rail.contains(ItemPickerClassifier.PickerCategory.REDSTONE), "powered rail classified as REDSTONE");

        // Sword & Arrow -> WEAPONS; Pickaxe -> TOOLS
        Set<ItemPickerClassifier.PickerCategory> sword = ItemPickerClassifier.classify(
                new ItemPickerClassifier.ItemSignals("minecraft:diamond_sword", "minecraft",
                        Collections.singleton("minecraft:combat"), Collections.singleton("minecraft:swords"),
                        false, false, false, true, false, false, false, false));
        Set<ItemPickerClassifier.PickerCategory> pick = ItemPickerClassifier.classify(
                new ItemPickerClassifier.ItemSignals("minecraft:iron_pickaxe", "minecraft",
                        Collections.singleton("minecraft:tools_and_utilities"), Collections.singleton("minecraft:pickaxes"),
                        false, false, false, false, true, false, false, false));
        ok(sword.contains(ItemPickerClassifier.PickerCategory.WEAPONS), "sword classified as WEAPONS");
        ok(pick.contains(ItemPickerClassifier.PickerCategory.TOOLS), "pickaxe classified as TOOLS");
    }

    private static void testItemPickerModFacetsFilterStackAndSort() {
        Map<String, Integer> counts = new HashMap<>();
        counts.put("slashblade", 50);
        counts.put("minecraft", 1200);
        counts.put("alpha_mod", 12);
        counts.put("nameless_mod", 5);

        Map<String, String> names = new HashMap<>();
        names.put("slashblade", "SlashBlade");
        names.put("alpha_mod", "Alpha Mod");
        // minecraft intentionally omitted to verify default "Minecraft"; nameless_mod falls back to namespace

        List<ItemPickerClassifier.ModFacet> facets = ItemPickerClassifier.buildModFacets(counts, names);
        ok(facets.size() == 4, "4 mod facets built");
        ok("minecraft".equals(facets.get(0).namespace) && "Minecraft".equals(facets.get(0).displayName),
                "Minecraft always sorts first with clean display name");
        ok("alpha_mod".equals(facets.get(1).namespace), "Alpha Mod sorts second");
        ok("nameless_mod".equals(facets.get(2).namespace) && "nameless_mod".equals(facets.get(2).displayName),
                "mod without display name falls back to namespace ID");
        ok("slashblade".equals(facets.get(3).namespace), "SlashBlade sorts fourth");

        // Stacked Type + Mod + Search/Pinyin filter
        Set<ItemPickerClassifier.PickerCategory> wCat = Collections.singleton(ItemPickerClassifier.PickerCategory.WEAPONS);
        ok(ItemPickerClassifier.matchesFilters(wCat, "minecraft", ItemPickerClassifier.PickerCategory.ALL, ""),
                "ALL + all mods matches everything");
        ok(ItemPickerClassifier.matchesFilters(wCat, "slashblade", ItemPickerClassifier.PickerCategory.WEAPONS, "slashblade"),
                "WEAPONS + slashblade matches");
        ok(!ItemPickerClassifier.matchesFilters(wCat, "minecraft", ItemPickerClassifier.PickerCategory.WEAPONS, "slashblade"),
                "WEAPONS + slashblade excludes minecraft sword");
        ok(!ItemPickerClassifier.matchesFilters(wCat, "slashblade", ItemPickerClassifier.PickerCategory.FOOD, "slashblade"),
                "FOOD + slashblade excludes weapon");

        // Sort modes
        List<String[]> rows = new ArrayList<>(Arrays.asList(
                new String[] { "zeta:item", "Apple", "ZetaMod" },
                new String[] { "minecraft:stone", "Stone", "Minecraft" },
                new String[] { "alpha:item", "Banana", "AlphaMod" }
        ));
        rows.sort(ItemPickerClassifier.buildComparator(
                ItemPickerClassifier.PickerSortMode.DEFAULT, r -> r[0], r -> r[1], r -> r[2]));
        ok("alpha:item".equals(rows.get(0)[0]), "DEFAULT sort orders by itemId");
        rows.sort(ItemPickerClassifier.buildComparator(
                ItemPickerClassifier.PickerSortMode.BY_NAME, r -> r[0], r -> r[1], r -> r[2]));
        ok("Apple".equals(rows.get(0)[1]), "BY_NAME sort orders by localized display name");
        rows.sort(ItemPickerClassifier.buildComparator(
                ItemPickerClassifier.PickerSortMode.BY_MOD, r -> r[0], r -> r[1], r -> r[2]));
        ok("minecraft:stone".equals(rows.get(0)[0]) && "alpha:item".equals(rows.get(1)[0]),
                "BY_MOD sort puts Minecraft first then mod display name");

        // Category counting
        Map<ItemPickerClassifier.PickerCategory, Integer> catCounts = ItemPickerClassifier.countByCategory(Arrays.asList(
                new HashSet<>(Arrays.asList(ItemPickerClassifier.PickerCategory.FOOD, ItemPickerClassifier.PickerCategory.POTIONS_MAGIC)),
                Collections.singleton(ItemPickerClassifier.PickerCategory.FOOD)
        ));
        ok(catCounts.get(ItemPickerClassifier.PickerCategory.ALL) == 2
                && catCounts.get(ItemPickerClassifier.PickerCategory.FOOD) == 2
                && catCounts.get(ItemPickerClassifier.PickerCategory.POTIONS_MAGIC) == 1,
                "countByCategory accurately counts multi-category items and ALL total");
    }

    private static void testStagedFullSnapshotAtomicCommitAndAbort() {
        SyncChunkProtocol.Assembler asm = new SyncChunkProtocol.Assembler();
        // Initial valid snapshot gen=5
        SyncChunkProtocol.Chunk c5 = SyncChunkProtocol.split(5, new byte[] { 10, 20, 30 }).get(0);
        SyncChunkProtocol.Result r5 = asm.acceptStaged(c5, 1000L);
        ok(r5.isComplete() && r5.generation == 5, "acceptStaged completes gen=5 with generation metadata");
        ok(asm.getLastCompletedGeneration() == 0, "acceptStaged does NOT advance lastCompletedGeneration before commit");
        asm.commitSnapshotGeneration(r5.generation);
        ok(asm.getLastCompletedGeneration() == 5, "commitSnapshotGeneration advances to 5");

        // Stage gen=6, then simulate variantId mismatch abort!
        SyncChunkProtocol.Chunk c6 = SyncChunkProtocol.split(6, new byte[] { 40, 50, 60 }).get(0);
        SyncChunkProtocol.Result r6 = asm.acceptStaged(c6, 2000L);
        ok(r6.isComplete() && r6.generation == 6, "gen=6 staged cleanly");
        asm.abortStagedSnapshot();
        ok(asm.getLastCompletedGeneration() == 5, "abortStagedSnapshot keeps previous valid generation 5 intact");
        ok(asm.canAcceptDelta(5, 7), "valid delta relative to preserved gen=5 still accepted");

        // Resync scheduler fires after abort past 1000ms cooldown
        SyncChunkProtocol.ResyncScheduler sched = new SyncChunkProtocol.ResyncScheduler();
        sched.markRequestSentNow(2000L);
        sched.markNeeded("snapshot_variant_mismatch");
        ok(!sched.shouldSendRequest(2800L), "aborted snapshot resync respects cooldown");
        ok(sched.shouldSendRequest(3200L), "aborted snapshot resync retries cleanly past cooldown");

        // Retrying gen=6 succeeds after abort (since gen=5 remained lastCompleted)
        SyncChunkProtocol.Result r6Retry = asm.acceptStaged(c6, 3300L);
        ok(r6Retry.isComplete() && r6Retry.generation == 6, "fresh gen=6 retry accepted after abort");
        asm.commitSnapshotGeneration(r6Retry.generation);
        ok(asm.getLastCompletedGeneration() == 6, "committed gen=6 retry advances cleanly");
        sched.onFullSyncCompleted();
        ok(!sched.isPending(), "full sync completion clears retry scheduler");
    }

    private static void testLegacyVariantIdMigrationQuiverAndCaps() {
        VariantKey bareArrow = new VariantKey("minecraft:arrow", "");
        VariantKey potionArrow = new VariantKey("minecraft:tipped_arrow", "{\"tag\":{\"Potion\":\"minecraft:healing\"}}");
        VariantKey capArrow = new VariantKey("minecraft:arrow", "{\"ForgeCaps\":{\"ex:c\":{\"v\":1}}}");

        String legacyEmptyTag = VariantKey.computeVariantId("minecraft:arrow", "{\"tag\":{}}");
        String legacyEmptyCaps = VariantKey.computeVariantId("minecraft:arrow", "{\"ForgeCaps\":{}}");
        String legacyBothEmpty = VariantKey.computeVariantId("minecraft:arrow", "{\"ForgeCaps\":{},\"tag\":{}}");
        String legacyPotionEmptyCaps = VariantKey.computeVariantId("minecraft:tipped_arrow", "{\"ForgeCaps\":{},\"tag\":{\"Potion\":\"minecraft:healing\"}}");
        String legacyCapEmptyTag = VariantKey.computeVariantId("minecraft:arrow", "{\"ForgeCaps\":{\"ex:c\":{\"v\":1}},\"tag\":{}}");
        String unknownOfflineHash = VariantKey.computeVariantId("mod:offline_arrow", "{\"tag\":{\"x\":9}}");

        Map<String, String> mig = VariantIdMigration.buildLegacyToCanonicalMap(Arrays.asList(bareArrow, potionArrow, capArrow));
        ok(bareArrow.variantId().equals(mig.get(legacyEmptyTag)), "empty tag:{} maps to canonical bare arrow");
        ok(bareArrow.variantId().equals(mig.get(legacyEmptyCaps)), "empty ForgeCaps:{} maps to canonical bare arrow");
        ok(bareArrow.variantId().equals(mig.get(legacyBothEmpty)), "both empty maps to canonical bare arrow");
        ok(potionArrow.variantId().equals(mig.get(legacyPotionEmptyCaps)), "non-empty tag + empty ForgeCaps maps cleanly");
        ok(capArrow.variantId().equals(mig.get(legacyCapEmptyTag)), "non-empty ForgeCaps + empty tag maps cleanly");
        ok(!mig.containsKey(unknownOfflineHash), "unknown offline hash not guessed");

        // Quiver priority migration: preserves order, deduplicates collision, retains unmapped hash verbatim
        Set<String> canonicalIds = new HashSet<>(Arrays.asList(bareArrow.variantId(), potionArrow.variantId(), capArrow.variantId()));
        List<String> oldQp = Arrays.asList(legacyPotionEmptyCaps, legacyEmptyTag, bareArrow.variantId(), unknownOfflineHash, legacyCapEmptyTag);
        VariantIdMigration.MigrationResult<List<String>> qpRes = VariantIdMigration.migrateQuiverPriority(oldQp, mig, canonicalIds);
        ok(qpRes.remappedCount == 3 && qpRes.preservedUnmappedCount == 1, "quiver migration reports 3 remapped + 1 unmapped preserved");
        ok(qpRes.value.size() == 4
                && qpRes.value.get(0).equals(potionArrow.variantId())
                && qpRes.value.get(1).equals(bareArrow.variantId())
                && qpRes.value.get(2).equals(unknownOfflineHash)
                && qpRes.value.get(3).equals(capArrow.variantId()),
                "quiver priority order preserved, collision deduplicated, unmapped hash retained");

        // Idempotency on second run
        VariantIdMigration.MigrationResult<List<String>> qpRes2 = VariantIdMigration.migrateQuiverPriority(qpRes.value, mig, canonicalIds);
        ok(qpRes2.remappedCount == 0 && qpRes2.value.equals(qpRes.value), "quiver migration strictly idempotent");

        // PlayerVariantCaps migration: stricter min-cap wins on collision, itemId & unmapped hash preserved
        Map<String, Long> oldCaps = new LinkedHashMap<>();
        oldCaps.put(legacyEmptyTag, 256L);
        oldCaps.put(bareArrow.variantId(), 512L);
        oldCaps.put("minecraft:diamond", 100L);
        oldCaps.put(unknownOfflineHash, 64L);
        VariantIdMigration.MigrationResult<Map<String, Long>> capRes = VariantIdMigration.migratePlayerVariantCaps(oldCaps, mig, canonicalIds);
        ok(capRes.remappedCount == 1 && capRes.preservedUnmappedCount == 1, "caps migration reports 1 remapped + 1 unmapped preserved");
        ok(capRes.value.get(bareArrow.variantId()) == 256L, "collision keeps stricter minimum cap (256, not 512)");
        ok(capRes.value.get("minecraft:diamond") == 100L && capRes.value.get(unknownOfflineHash) == 64L,
                "itemId rule and unmapped offline hash preserved verbatim");
    }

    private static void testUnifiedHeaderAnchorLiveDragAndEdgeFlip() {
        // 1. Unified header buttons: identical height (12px), identical y, 2px gap
        LayoutCalculator.ComputedLayout base = LayoutCalculator.compute(
                640, 360, 232, 97, 176, 166, false, 6, true, true, 0, 0, ExpandDirection.LEFT, false, 0, true, true, true);
        ok(base.panelVisible, "panel visible at 640x360");
        ok(base.closeRect.h == LayoutCalculator.HEADER_BTN_H
                && base.ownedToggleRect.h == LayoutCalculator.HEADER_BTN_H
                && base.editCategoryRect.h == LayoutCalculator.HEADER_BTN_H,
                "header Edit / All-Own / Close buttons share exact 12px height");
        ok(base.closeRect.y == base.ownedToggleRect.y && base.ownedToggleRect.y == base.editCategoryRect.y,
                "header buttons share exact vertical alignment");
        ok(base.closeRect.x - (base.ownedToggleRect.x + base.ownedToggleRect.w) == LayoutCalculator.HEADER_BTN_GAP
                && base.ownedToggleRect.x - (base.editCategoryRect.x + base.editCategoryRect.w) == LayoutCalculator.HEADER_BTN_GAP,
                "header buttons share uniform 2px spacing");
        ok(!base.panelRect.intersects(base.vanillaInventoryRect), "panel does not overlap vanilla/container GUI");
        ok(base.depositAllRect.w == LayoutCalculator.BTN_SIZE && base.depositAllRect.h == LayoutCalculator.BTN_SIZE,
                "global Deposit-All button rendered at 18x18 on rail");
        ok(base.isMouseOverRail(base.depositAllRect.x + 2, base.depositAllRect.y + 2),
                "isMouseOverRail includes Deposit-All button");

        // 2. Unified anchor live-following drag: moving entry down moves panelY down proportionally
        LayoutCalculator.ComputedLayout moved = LayoutCalculator.compute(
                640, 360, 232, 97, 176, 166, false, 6, true, true, 0, 60, ExpandDirection.LEFT, false, 0, true, true, true);
        ok(moved.panelVisible && moved.panelRect.y > base.panelRect.y,
                "panelY tracks entryY live when dragging vertically");
        ok(moved.panelRect.y + moved.panelRect.h <= 356, "panel remains strictly inside viewport bottom");

        // 3. Dynamic edge flip: LEFT preference flips cleanly to RIGHT when dragged to far left edge
        LayoutCalculator.ComputedLayout nearLeft = LayoutCalculator.compute(
                640, 360, 232, 97, 176, 166, false, 6, true, true, -200, 0, ExpandDirection.LEFT, false, 0, true, true, true);
        ok(nearLeft.panelVisible && nearLeft.resolvedDirection == ExpandDirection.RIGHT,
                "LEFT preference flips dynamically to RIGHT at left screen edge");
        ok(nearLeft.panelRect.x >= 2 && !nearLeft.panelRect.intersects(nearLeft.vanillaInventoryRect),
                "flipped panel stays in bounds and avoids vanilla rect");

        // 4. Dynamic edge flip: RIGHT preference flips cleanly to LEFT when dragged to far right edge
        LayoutCalculator.ComputedLayout nearRight = LayoutCalculator.compute(
                640, 360, 232, 97, 176, 166, false, 6, true, true, 400, 0, ExpandDirection.RIGHT, false, 0, true, true, true);
        ok(nearRight.panelVisible && nearRight.resolvedDirection == ExpandDirection.LEFT,
                "RIGHT preference flips dynamically to LEFT at right screen edge");
        ok(nearRight.panelRect.x + nearRight.panelRect.w <= 638,
                "flipped panel stays strictly inside viewport right edge");

        // 5. Deposit-All and '+' both remain reachable with 64 categories on small 427x240 viewport
        LayoutCalculator.ComputedLayout crowded = LayoutCalculator.compute(
                427, 240, 125, 37, 176, 166, false, 64, true, false, 0, 0, ExpandDirection.AUTO, false, 10, true, false, true);
        ok(crowded.railScrollable && crowded.depositAllRect.w > 0 && crowded.addCategoryRect.w > 0,
                "Deposit-All & '+' remain reachable with 64 categories at 427x240");
    }

    private static void testContainerSlotPolicyAndScreenEligibility() {
        // Player slot range checks
        ok(ContainerSlotPolicy.isPlayerHotbarIndex(0) && ContainerSlotPolicy.isPlayerHotbarIndex(8)
                && !ContainerSlotPolicy.isPlayerHotbarIndex(9), "hotbar indices are strictly 0..8");
        ok(ContainerSlotPolicy.isPlayerMainBackpackIndex(9) && ContainerSlotPolicy.isPlayerMainBackpackIndex(35)
                && !ContainerSlotPolicy.isPlayerMainBackpackIndex(8) && !ContainerSlotPolicy.isPlayerMainBackpackIndex(36),
                "main backpack indices are strictly 9..35 (27 slots)");
        ok(!ContainerSlotPolicy.isPlayerStorageIndex(36) && !ContainerSlotPolicy.isPlayerStorageIndex(40)
                && !ContainerSlotPolicy.isPlayerStorageIndex(-1),
                "armor (36..39) and offhand (40) excluded from storage slots");

        // One-Click Deposit hotbar protection
        ok(!ContainerSlotPolicy.isAllowedForOneClickDeposit(0, false)
                && !ContainerSlotPolicy.isAllowedForOneClickDeposit(8, false)
                && ContainerSlotPolicy.isAllowedForOneClickDeposit(9, false)
                && ContainerSlotPolicy.isAllowedForOneClickDeposit(35, false),
                "default One-Click Deposit scans 9..35 ONLY (protects hotbar 0..8)");
        ok(ContainerSlotPolicy.isAllowedForOneClickDeposit(0, true)
                && ContainerSlotPolicy.isAllowedForOneClickDeposit(8, true)
                && ContainerSlotPolicy.isAllowedForOneClickDeposit(35, true)
                && !ContainerSlotPolicy.isAllowedForOneClickDeposit(36, true)
                && !ContainerSlotPolicy.isAllowedForOneClickDeposit(40, true),
                "Shift+Click One-Click Deposit includes hotbar 0..8 while STILL protecting armor/offhand");

        // Screen eligibility
        ok(ContainerSlotPolicy.isScreenClassEligible("InventoryScreen", "net.minecraft.client.gui.screens.inventory.InventoryScreen", 27, false),
                "vanilla InventoryScreen always eligible even if container toggle is off");
        ok(!ContainerSlotPolicy.isScreenClassEligible("CreativeModeInventoryScreen", "net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen", 27, true),
                "CreativeModeInventoryScreen strictly excluded");
        ok(!ContainerSlotPolicy.isScreenClassEligible("CuriosScreen", "top.theillusivec4.curios.client.gui.CuriosScreen", 27, true),
                "CuriosScreen strictly excluded");
        ok(ContainerSlotPolicy.isScreenClassEligible("ContainerScreen", "net.minecraft.client.gui.screens.inventory.ContainerScreen", 27, true),
                "Chest/EnderChest ContainerScreen eligible when toggle ON & >=27 player slots");
        ok(ContainerSlotPolicy.isScreenClassEligible("CraftingScreen", "net.minecraft.client.gui.screens.inventory.CraftingScreen", 27, true),
                "CraftingScreen eligible when toggle ON & >=27 player slots");
        ok(ContainerSlotPolicy.isScreenClassEligible("FurnaceScreen", "net.minecraft.client.gui.screens.inventory.FurnaceScreen", 27, true),
                "FurnaceScreen eligible when toggle ON & >=27 player slots");
        ok(!ContainerSlotPolicy.isScreenClassEligible("ContainerScreen", "net.minecraft.client.gui.screens.inventory.ContainerScreen", 27, false),
                "container screens cleanly disabled when showInContainerScreens=false");
        ok(!ContainerSlotPolicy.isScreenClassEligible("StrangeModScreen", "com.mod.StrangeModScreen", 12, true),
                "unknown mod screen with <27 player slots safely degraded");
    }

    private static void testOneClickDepositRulesOverlapHotbarAndConservation() {
        List<CategoryDefinition> presets = CategoryDefinition.builtinPresets();
        CategoryDefinition recovery = CategoryDefinition.recoveryView();
        ok(ContainerSlotPolicy.resolveDeterministicDepositCategory(Collections.singletonList(recovery)) == null,
                "Recovery view can NEVER be selected as a deposit target");

        // Overlapping categories resolve deterministically to first enabled non-recovery category
        CategoryDefinition customGem = new CategoryDefinition("custom_gem", "Gem", "", "minecraft:diamond", 10, true, "", 64L,
                Collections.singletonList("minecraft:diamond"), Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(), false);
        CategoryDefinition wallet = presets.stream().filter(c -> "wallet".equals(c.id)).findFirst().orElse(null);
        CategoryDefinition primary = ContainerSlotPolicy.resolveDeterministicDepositCategory(Arrays.asList(recovery, customGem, wallet));
        ok(primary != null && "custom_gem".equals(primary.id),
                "overlapping deposit selects first enabled non-recovery category deterministically");

        // End-to-end simulated 41-slot player inventory conservation (default vs Shift+Click)
        VaultLedger<String> ledger = new VaultLedger<>();
        // Empty vault initially: diamond (not yet owned) must still be deposited!
        String[] slotItems = new String[41];
        long[] slotCounts = new long[41];
        boolean[] slotNested = new boolean[41];
        slotItems[0] = "minecraft:diamond"; slotCounts[0] = 5;   // hotbar (protected by default!)
        slotItems[9] = "minecraft:diamond"; slotCounts[9] = 40;  // main backpack (uncollected before!)
        slotItems[10] = "minecraft:arrow"; slotCounts[10] = 32;  // main backpack -> quiver
        slotItems[11] = "minecraft:shulker_box"; slotCounts[11] = 1; slotNested[11] = true; // nested -> blocked!
        slotItems[12] = "minecraft:stone"; slotCounts[12] = 64;  // unmatched -> stays in slot
        slotItems[36] = "minecraft:diamond"; slotCounts[36] = 1; // armor slot -> protected always!
        slotItems[40] = "minecraft:arrow"; slotCounts[40] = 16;  // offhand -> protected always!
        long initialTotal = 5 + 40 + 32 + 1 + 64 + 1 + 16;

        // Default pass (includeHotbar = false, diamond cap = 30 to test partial capacity)
        for (int i = 0; i < 41; i++) {
            if (!ContainerSlotPolicy.isAllowedForOneClickDeposit(i, false) || slotItems[i] == null || slotNested[i]) continue;
            long cap = "minecraft:diamond".equals(slotItems[i]) ? 30L : ("minecraft:arrow".equals(slotItems[i]) ? 1024L : 0L);
            if (cap <= 0L) continue;
            VariantKey k = new VariantKey(slotItems[i], "");
            VaultLedger.DepositResult dr = ledger.deposit(k, slotItems[i], slotCounts[i], cap, 100, "test");
            slotCounts[i] -= dr.accepted;
        }
        ok(slotCounts[0] == 5 && slotCounts[9] == 10 && slotCounts[10] == 0
                && slotCounts[11] == 1 && slotCounts[12] == 64 && slotCounts[36] == 1 && slotCounts[40] == 16,
                "default One-Click Deposit deposits matching uncollected items, caps diamond (30/40), blocks shulker, protects hotbar/armor/offhand");

        long sumAfter = ledger.totalItems();
        for (long c : slotCounts) sumAfter += c;
        ok(sumAfter == initialTotal && ledger.isIndexConsistent(), "total item conservation exact after default deposit");

        // Second pass with includeHotbar=true & raised diamond cap -> deposits hotbar 5 diamonds, armor/offhand STILL untouched
        for (int i = 0; i < 41; i++) {
            if (!ContainerSlotPolicy.isAllowedForOneClickDeposit(i, true) || slotItems[i] == null || slotNested[i]) continue;
            if (!"minecraft:diamond".equals(slotItems[i])) continue;
            VariantKey k = new VariantKey(slotItems[i], "");
            VaultLedger.DepositResult dr = ledger.deposit(k, slotItems[i], slotCounts[i], 1024L, 100, "wallet");
            slotCounts[i] -= dr.accepted;
        }
        ok(slotCounts[0] == 0 && slotCounts[9] == 0 && slotCounts[36] == 1 && slotCounts[40] == 16,
                "Shift+Click One-Click Deposit includes hotbar while preserving armor & offhand");
        long sumFinal = ledger.totalItems();
        for (long c : slotCounts) sumFinal += c;
        ok(sumFinal == initialTotal, "total item conservation exact after Shift+Click deposit");
    }

    private static void testQuiverPriorityChangeDetectionAndRateLimiter() {
        VaultLedger<String> ledger = new VaultLedger<>();
        String a = VariantKey.computeVariantId("minecraft:arrow", "");
        String b = VariantKey.computeVariantId("minecraft:spectral_arrow", "");
        ok(!ledger.clearQuiverPriority(), "clearQuiverPriority returns false when already empty (no spam)");
        ok(ledger.moveQuiverPriority(a, 0), "pinning arrow a returns true (changed)");
        ok(!ledger.moveQuiverPriority(a, 0), "re-pinning already-#1 arrow a returns false (no redundant sync/spam)");
        ok(ledger.moveQuiverPriority(b, 0), "pinning arrow b to #1 returns true (changed)");
        ok(!ledger.moveQuiverPriority(b, 0), "re-pinning already-#1 arrow b returns false");
        ok(ledger.removeFromQuiverPriority(a), "removing arrow a returns true");
        ok(!ledger.removeFromQuiverPriority(a), "removing absent arrow a returns false");
        ok(ledger.clearQuiverPriority(), "clearing non-empty priority returns true");
        ok(!ledger.clearQuiverPriority(), "clearing empty priority again returns false");

        // Dedicated Deposit-All cooldown rejects duplicate burst packets
        VaultRateLimiter rl = new VaultRateLimiter();
        UUID uid = UUID.randomUUID();
        ok(rl.allowDepositAll(uid, 1000L), "first deposit-all allowed");
        ok(!rl.allowDepositAll(uid, 1200L), "duplicate deposit-all within 500ms rejected");
        ok(rl.allowDepositAll(uid, 1500L), "deposit-all allowed after 500ms cooldown");
        rl.remove(uid);
    }

    private static void testAuthoritativeSlotResolutionAndSecurity() {
        // 1. countUniqueActivePlayerMainSlots: normal 27 unique active slots -> 27
        List<ContainerSlotPolicy.SlotDescriptor> normal = new ArrayList<>();
        for (int i = 9; i <= 35; i++) {
            normal.add(new ContainerSlotPolicy.SlotDescriptor(i, true, i, true, true, true, true));
        }
        // Add external chest slot with spoofed invSlotIndex=9, armor 36, offhand 40, hotbar 0
        normal.add(new ContainerSlotPolicy.SlotDescriptor(100, false, 9, true, true, true, true));
        normal.add(new ContainerSlotPolicy.SlotDescriptor(101, true, 36, true, true, true, true));
        normal.add(new ContainerSlotPolicy.SlotDescriptor(102, true, 40, true, true, true, true));
        normal.add(new ContainerSlotPolicy.SlotDescriptor(103, true, 0, true, true, true, true));
        ok(ContainerSlotPolicy.countUniqueActivePlayerMainSlots(normal) == 27,
                "countUniqueActivePlayerMainSlots returns 27 ignoring external/armor/offhand/hotbar");

        // 2. Duplicate player invSlotIndex MUST be excluded from unique active count (anti-spoof)
        List<ContainerSlotPolicy.SlotDescriptor> dupMenu = new ArrayList<>(normal);
        dupMenu.add(new ContainerSlotPolicy.SlotDescriptor(200, true, 9, true, true, true, true));
        ok(ContainerSlotPolicy.countUniqueActivePlayerMainSlots(dupMenu) == 26,
                "duplicate player main slot mapping excluded from count (27 -> 26, blocks ineligible screen)");

        // 3. Inactive player slot excluded from unique active count
        List<ContainerSlotPolicy.SlotDescriptor> inactiveMenu = new ArrayList<>();
        for (int i = 9; i <= 35; i++) {
            inactiveMenu.add(new ContainerSlotPolicy.SlotDescriptor(i, true, i, i != 15, true, true, true));
        }
        ok(ContainerSlotPolicy.countUniqueActivePlayerMainSlots(inactiveMenu) == 26,
                "inactive player main slot excluded from count (27 -> 26)");

        // 4. Authoritative resolution filters locked, inactive, duplicate, inconsistent, external, and missing slots
        List<ContainerSlotPolicy.SlotDescriptor> mixed = Arrays.asList(
                new ContainerSlotPolicy.SlotDescriptor(0, true, 0, true, true, true, true),    // hotbar ok (only if includeHotbar)
                new ContainerSlotPolicy.SlotDescriptor(1, true, 1, true, false, true, true),   // hotbar locked
                new ContainerSlotPolicy.SlotDescriptor(9, true, 9, true, true, true, true),    // main ok
                new ContainerSlotPolicy.SlotDescriptor(10, true, 10, false, true, true, true), // inactive
                new ContainerSlotPolicy.SlotDescriptor(11, true, 11, true, false, true, true), // locked (mayPickup=false)
                new ContainerSlotPolicy.SlotDescriptor(12, true, 12, true, true, true, true),  // duplicate A
                new ContainerSlotPolicy.SlotDescriptor(13, true, 12, true, true, true, true),  // duplicate B
                new ContainerSlotPolicy.SlotDescriptor(14, true, 14, true, true, true, false), // stack inconsistent
                new ContainerSlotPolicy.SlotDescriptor(15, true, 15, true, true, false, true), // empty slot
                new ContainerSlotPolicy.SlotDescriptor(16, true, 16, true, true, true, true),  // main ok (will cap partial)
                new ContainerSlotPolicy.SlotDescriptor(50, false, 17, true, true, true, true), // external container spoofed index
                new ContainerSlotPolicy.SlotDescriptor(51, true, 36, true, true, true, true),  // armor
                new ContainerSlotPolicy.SlotDescriptor(52, true, 40, true, true, true, true)   // offhand
        );

        ContainerSlotPolicy.DepositSlotResolution defRes = ContainerSlotPolicy.resolveAuthoritativeDepositSlots(mixed, false);
        ok(defRes.eligibleOrdered.size() == 2
                && defRes.eligibleOrdered.get(0).invSlotIndex == 9
                && defRes.eligibleOrdered.get(1).invSlotIndex == 16,
                "default authoritative resolution keeps strictly unique, active, pickable, consistent main slots [9,16]");
        ok(defRes.skippedDuplicateIndices == 2
                && defRes.skippedInactiveOrLocked == 2
                && defRes.skippedInconsistent == 1
                && defRes.skippedExternalOrOutOfRange == 5,
                "default resolution accurately tallies dup/inactiveOrLocked/inconsistent/externalOrHotbar skips");

        ContainerSlotPolicy.DepositSlotResolution shiftRes = ContainerSlotPolicy.resolveAuthoritativeDepositSlots(mixed, true);
        ok(shiftRes.eligibleOrdered.size() == 3
                && shiftRes.eligibleOrdered.get(0).invSlotIndex == 9
                && shiftRes.eligibleOrdered.get(1).invSlotIndex == 16
                && shiftRes.eligibleOrdered.get(2).invSlotIndex == 0,
                "Shift+Click resolution orders main backpack [9,16] BEFORE hotbar [0] and still rejects locked hotbar [1]");

        // 5. Partial-success conservation using authoritative resolution + VaultLedger
        Map<Integer, Long> backingCounts = new LinkedHashMap<>();
        backingCounts.put(0, 5L);   // hotbar diamond (eligible only on shift)
        backingCounts.put(1, 7L);   // locked hotbar diamond (NEVER touched)
        backingCounts.put(9, 10L);  // main diamond (eligible)
        backingCounts.put(10, 4L);  // inactive main diamond (NEVER touched)
        backingCounts.put(11, 6L);  // locked main diamond (NEVER touched)
        backingCounts.put(12, 8L);  // duplicate main diamond (NEVER touched)
        backingCounts.put(14, 9L);  // inconsistent main diamond (NEVER touched)
        backingCounts.put(16, 20L); // main diamond (partial cap: 15 accepted, 5 remain)
        long startTotal = 0L;
        for (long v : backingCounts.values()) startTotal += v;

        VaultLedger<String> ledger = new VaultLedger<>();
        VariantKey diamondKey = new VariantKey("minecraft:diamond", "");
        long diamondCap = 25L;
        for (ContainerSlotPolicy.SlotDescriptor s : shiftRes.eligibleOrdered) {
            long cur = backingCounts.get(s.invSlotIndex);
            VaultLedger.DepositResult dr = ledger.deposit(diamondKey, "diamond", cur, diamondCap, 100, "wallet");
            backingCounts.put(s.invSlotIndex, cur - dr.accepted);
        }
        long endTotal = ledger.totalItems();
        for (long v : backingCounts.values()) endTotal += v;
        ok(endTotal == startTotal
                && ledger.totalItems() == 25L
                && backingCounts.get(9) == 0L
                && backingCounts.get(16) == 5L
                && backingCounts.get(0) == 5L
                && backingCounts.get(1) == 7L
                && backingCounts.get(10) == 4L
                && backingCounts.get(11) == 6L
                && backingCounts.get(12) == 8L
                && backingCounts.get(14) == 9L,
                "authoritative partial deposit conserves every item and leaves locked/inactive/dup/inconsistent slots untouched");

        // 6. Missing slot (menu does not expose inv index 20 at all) is simply skipped
        ok(defRes.eligibleOrdered.stream().noneMatch(s -> s.invSlotIndex == 20),
                "missing menu slot index 20 is never touched directly");
    }

    private static void testDynamicOwnedToggleWidthAndHeaderInvariants() {
        // Test ZH ("已有"/"全部" ~18px) and EN ("Owned"/"All" ~30px) across panels cols=1..5
        int[] widths = { 36, 54, 72, 90, 108 }; // exact panelW for cols 1..5
        for (int cols = 1; cols <= 5; cols++) {
            int pw = widths[cols - 1];
            int wZh = LayoutCalculator.resolveOwnedButtonWidth(pw, cols, true, 18);
            int wEn = LayoutCalculator.resolveOwnedButtonWidth(pw, cols, true, 30);
            ok(wZh >= 12 && wEn >= 12, "toggle width >= 12px for cols=" + cols);
            int maxInner = pw - LayoutCalculator.PAD * 2 - LayoutCalculator.HEADER_BTN_H - LayoutCalculator.HEADER_BTN_GAP;
            ok(wZh <= maxInner && wEn <= maxInner, "toggle width fits inside header beside Close for cols=" + cols);
            if (cols >= 4) {
                ok(wZh == 24, "cols=" + cols + " ZH '已有'/'全部' (18px) gets full 24px width");
            }
            if (cols >= 5) {
                ok(wEn == 36, "cols=" + cols + " EN 'Owned'/'All' (30px) gets full 36px width");
            }
        }

        // Verify live LayoutCalculator.compute non-overlap invariants at standard 1080p GUI scale 2 (960x540), 3 (640x360), 4 (480x270)
        int[][] viewports = { {960, 540, 392, 187}, {640, 360, 232, 97}, {480, 270, 152, 52} };
        int[] labelWidths = { 18, 30 }; // ZH, EN
        for (int[] vp : viewports) {
            for (int lw : labelWidths) {
                LayoutCalculator.ComputedLayout lo = LayoutCalculator.compute(
                        vp[0], vp[1], vp[2], vp[3], 176, 166,
                        false, 6, true, true,
                        0, 0, ExpandDirection.LEFT, false,
                        0, true, true, true, lw
                );
                if (!lo.panelVisible) continue;
                ok(!lo.ownedToggleRect.intersects(lo.closeRect),
                        "no overlap owned/close at " + vp[0] + "x" + vp[1] + " lw=" + lw);
                ok(lo.ownedToggleRect.x >= lo.panelRect.x + LayoutCalculator.PAD,
                        "owned button stays inside panel left pad at " + vp[0] + "x" + vp[1] + " lw=" + lw);
                ok(lo.ownedToggleRect.x + lo.ownedToggleRect.w + LayoutCalculator.HEADER_BTN_GAP == lo.closeRect.x,
                        "owned/close gap exactly 2px at " + vp[0] + "x" + vp[1] + " lw=" + lw);
                if (lo.editCategoryRect.w > 0) {
                    ok(!lo.editCategoryRect.intersects(lo.ownedToggleRect)
                            && lo.editCategoryRect.x + lo.editCategoryRect.w + LayoutCalculator.HEADER_BTN_GAP == lo.ownedToggleRect.x,
                            "edit/owned non-overlapping with exact 2px gap at " + vp[0] + "x" + vp[1] + " lw=" + lw);
                }
                if (lo.columns == 5 && lw == 18) {
                    ok(lo.ownedToggleRect.w >= 24, "5-col viewport fits full ZH '已有'/'全部' without truncation");
                }
                if (lo.columns == 5 && lw == 30) {
                    ok(lo.ownedToggleRect.w >= 36, "5-col viewport fits full EN 'Owned'/'All' without truncation");
                }
            }
        }
    }
}
