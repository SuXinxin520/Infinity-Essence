package com.infinity.essence.data;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.registry.ModBlocks;
import com.infinity.essence.registry.ModCreativeTabs;
import com.infinity.essence.registry.ModItems;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.text.CollationKey;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Manages Creative-Tab item ordering, 3-tier Ultimate catalogs, and exact tab grouping:
 * 1. Unrestricted Creative (soul-bound): ALL items & ALL tabs (including own mod tab & OP/blacklisted items).
 * 2. Standard Creative: ALL items & tabs EXCEPT permanent blacklist (and own mod items when recursion is prevented).
 * 3. Survival Ultimate: Vanilla survival-obtainable items + allowed whitelist items only.
 */
public final class EssenceCatalog {

    public enum SortMode {
        CREATIVE_TAB,
        NAME_ASC,
        ID_ASC,
        ADDED_ORDER;

        public SortMode next(boolean includeAddedOrder) {
            return switch (this) {
                case CREATIVE_TAB -> NAME_ASC;
                case NAME_ASC -> ID_ASC;
                case ID_ASC -> includeAddedOrder ? ADDED_ORDER : CREATIVE_TAB;
                case ADDED_ORDER -> CREATIVE_TAB;
            };
        }

        public static SortMode parseOrDefault(@Nullable String raw) {
            if (raw == null || raw.isEmpty()) {
                return CREATIVE_TAB;
            }
            try {
                return SortMode.valueOf(raw.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return CREATIVE_TAB;
            }
        }
    }

    /**
     * Items that are strictly creative/operator/unobtainable in survival mode, excluded from Survival Ultimate Bucket.
     */
    private static final Set<ResourceLocation> SURVIVAL_UNOBTAINABLE_IDS = Set.of(
            ResourceLocation.withDefaultNamespace("bedrock"),
            ResourceLocation.withDefaultNamespace("command_block"),
            ResourceLocation.withDefaultNamespace("repeating_command_block"),
            ResourceLocation.withDefaultNamespace("chain_command_block"),
            ResourceLocation.withDefaultNamespace("command_block_minecart"),
            ResourceLocation.withDefaultNamespace("barrier"),
            ResourceLocation.withDefaultNamespace("light"),
            ResourceLocation.withDefaultNamespace("structure_block"),
            ResourceLocation.withDefaultNamespace("structure_void"),
            ResourceLocation.withDefaultNamespace("jigsaw"),
            ResourceLocation.withDefaultNamespace("debug_stick"),
            ResourceLocation.withDefaultNamespace("knowledge_book"),
            ResourceLocation.withDefaultNamespace("spawner"),
            ResourceLocation.withDefaultNamespace("trial_spawner"),
            ResourceLocation.withDefaultNamespace("vault"),
            ResourceLocation.withDefaultNamespace("end_portal_frame"),
            ResourceLocation.withDefaultNamespace("reinforced_deepslate"),
            ResourceLocation.withDefaultNamespace("petrified_oak_slab"),
            ResourceLocation.withDefaultNamespace("player_head"),
            ResourceLocation.withDefaultNamespace("frogspawn"),
            ResourceLocation.withDefaultNamespace("infested_stone"),
            ResourceLocation.withDefaultNamespace("infested_cobblestone"),
            ResourceLocation.withDefaultNamespace("infested_stone_bricks"),
            ResourceLocation.withDefaultNamespace("infested_mossy_stone_bricks"),
            ResourceLocation.withDefaultNamespace("infested_cracked_stone_bricks"),
            ResourceLocation.withDefaultNamespace("infested_chiseled_stone_bricks"),
            ResourceLocation.withDefaultNamespace("infested_deepslate")
    );

    public record CreativeCategory(
            ResourceLocation id,
            Component title,
            ItemStack icon,
            Set<Item> items,
            List<Item> orderedItems,
            @Nullable CreativeModeTab tabRef
    ) {}

    public record TabGroup(
            CreativeCategory primary,
            Component title,
            ItemStack icon,
            List<CreativeCategory> subTabs
    ) {
        public boolean hasSubTabs() {
            return subTabs.size() > 1;
        }
    }

    private static final Collator CHINA_COLLATOR = Collator.getInstance(Locale.CHINA);

    private static volatile Map<Item, Integer> creativeOrderCache = null;
    private static volatile List<EssenceEntry> survivalCatalogCache = null;
    private static volatile List<EssenceEntry> creativeCatalogCache = null;
    private static volatile List<EssenceEntry> unrestrictedCreativeCatalogCache = null;
    private static volatile List<CreativeCategory> creativeCategoriesCache = null;
    private static volatile @Nullable CreativeCategory opCategoryCache = null;
    private static final Map<SortMode, List<EssenceEntry>> SORTED_SURVIVAL_CACHE = new EnumMap<>(SortMode.class);
    private static final Map<SortMode, List<EssenceEntry>> SORTED_CREATIVE_CACHE = new EnumMap<>(SortMode.class);
    private static final Map<SortMode, List<EssenceEntry>> SORTED_UNRESTRICTED_CREATIVE_CACHE = new EnumMap<>(SortMode.class);

    private EssenceCatalog() {}

    public static synchronized void invalidateCache() {
        creativeOrderCache = null;
        survivalCatalogCache = null;
        creativeCatalogCache = null;
        unrestrictedCreativeCatalogCache = null;
        creativeCategoriesCache = null;
        opCategoryCache = null;
        SORTED_SURVIVAL_CACHE.clear();
        SORTED_CREATIVE_CACHE.clear();
        SORTED_UNRESTRICTED_CREATIVE_CACHE.clear();
    }

    public static boolean isOwnModItem(Item item) {
        return item == ModItems.BLANK_ESSENCE_BUCKET.get()
                || item == ModItems.ESSENCE_BUCKET.get()
                || item == ModItems.FUSED_ESSENCE_BUCKET.get()
                || item == ModItems.ULTIMATE_ESSENCE_BUCKET.get()
                || item == ModItems.CREATIVE_ULTIMATE_ESSENCE_BUCKET.get()
                || item == ModBlocks.ESSENCE_CRYSTAL_BLOCK.asItem();
    }

    private static synchronized void ensureBuilt(@Nullable HolderLookup.Provider registries) {
        if (creativeOrderCache != null && survivalCatalogCache != null
                && creativeCatalogCache != null && unrestrictedCreativeCatalogCache != null
                && creativeCategoriesCache != null) {
            return;
        }

        // Ensure Creative Mode Tabs have populated display items (safe on both client & server)
        CreativeModeTab.ItemDisplayParameters fallbackParams = null;
        if (registries != null) {
            try {
                fallbackParams = new CreativeModeTab.ItemDisplayParameters(FeatureFlags.VANILLA_SET, true, registries);
                CreativeModeTab buildingTab = BuiltInRegistries.CREATIVE_MODE_TAB.get(CreativeModeTabs.BUILDING_BLOCKS);
                if (buildingTab != null && buildingTab.getDisplayItems().isEmpty()) {
                    CreativeModeTabs.tryRebuildTabContents(FeatureFlags.VANILLA_SET, true, registries);
                }
            } catch (Throwable t) {
                InfinityEssenceMod.LOGGER.debug("CreativeModeTabs rebuild skipped: {}", t.toString());
            }
        }

        Map<Item, Integer> orderMap = new HashMap<>();
        LinkedHashSet<Item> survivalItems = new LinkedHashSet<>();
        LinkedHashSet<Item> creativeItems = new LinkedHashSet<>();
        LinkedHashSet<Item> unrestrictedItems = new LinkedHashSet<>();
        List<CreativeCategory> categories = new ArrayList<>();
        CreativeCategory opCategory = null;

        int orderCounter = 0;
        CreativeModeTab ownTab = ModCreativeTabs.ESSENCE_TAB.isBound() ? ModCreativeTabs.ESSENCE_TAB.get() : null;

        // Walk official CreativeModeTabs.allTabs() first (preserves sorted display order),
        // then BuiltInRegistries.CREATIVE_MODE_TAB so sub-tabs hidden by tab-grouper mods are never missed!
        LinkedHashSet<CreativeModeTab> allCategoryTabs = new LinkedHashSet<>();
        for (CreativeModeTab tab : CreativeModeTabs.allTabs()) {
            if (tab.getType() == CreativeModeTab.Type.CATEGORY) {
                allCategoryTabs.add(tab);
            }
        }
        for (CreativeModeTab tab : BuiltInRegistries.CREATIVE_MODE_TAB) {
            if (tab.getType() == CreativeModeTab.Type.CATEGORY) {
                allCategoryTabs.add(tab);
            }
        }

        for (CreativeModeTab tab : allCategoryTabs) {
            ResourceKey<CreativeModeTab> tabKey = BuiltInRegistries.CREATIVE_MODE_TAB.getResourceKey(tab).orElse(null);
            if (tabKey == null) continue;
            boolean isOpTab = tabKey.equals(CreativeModeTabs.OP_BLOCKS);
            boolean isSpawnEggTab = tabKey.equals(CreativeModeTabs.SPAWN_EGGS);
            boolean isOwnTab = (tab == ownTab);

            // Hidden tabs (e.g. folded into a sidebar by a modpack tab-grouper) may have empty displayItems until built
            if (tab.getDisplayItems().isEmpty() && fallbackParams != null) {
                try {
                    tab.buildContents(fallbackParams);
                } catch (Throwable t) {
                    InfinityEssenceMod.LOGGER.debug("Tab buildContents skipped for {}: {}", tabKey.location(), t.toString());
                }
            }

            LinkedHashSet<Item> orderedTabItems = new LinkedHashSet<>();
            ItemStack fallbackIcon = ItemStack.EMPTY;

            for (ItemStack stack : tab.getDisplayItems()) {
                if (stack.isEmpty()) continue;
                Item item = stack.getItem();
                if (item == Items.AIR) continue;

                orderedTabItems.add(item);
                if (fallbackIcon.isEmpty()) {
                    fallbackIcon = stack.copyWithCount(1);
                }

                if (!orderMap.containsKey(item)) {
                    orderMap.put(item, orderCounter++);
                }

                // Tier 1 (Unrestricted Creative): EVERY item with zero blacklist or recursion restrictions
                unrestrictedItems.add(item);

                // Tier 2 (Standard Creative): respects preventEssenceRecursion & filters permanent blacklist below
                if (!ModConfigs.preventEssenceRecursion || !isOwnModItem(item)) {
                    creativeItems.add(item);
                }

                // Tier 3 (Survival Ultimate): vanilla survival-obtainable items only
                if (!isOpTab && !isSpawnEggTab && !isOwnTab && isVanillaSurvivalObtainable(item)) {
                    survivalItems.add(item);
                }
            }

            // Ensure all own-mod items (including Fused Bucket & Crystal Block) are browsable inside own tab
            if (isOwnTab) {
                Item[] ownAll = {
                        ModItems.BLANK_ESSENCE_BUCKET.get(),
                        ModItems.ESSENCE_BUCKET.get(),
                        ModItems.FUSED_ESSENCE_BUCKET.get(),
                        ModItems.ULTIMATE_ESSENCE_BUCKET.get(),
                        ModItems.CREATIVE_ULTIMATE_ESSENCE_BUCKET.get(),
                        ModBlocks.ESSENCE_CRYSTAL_BLOCK.asItem()
                };
                for (Item ownItem : ownAll) {
                    if (ownItem != Items.AIR) {
                        orderedTabItems.add(ownItem);
                        if (!orderMap.containsKey(ownItem)) {
                            orderMap.put(ownItem, orderCounter++);
                        }
                        unrestrictedItems.add(ownItem);
                        if (!ModConfigs.preventEssenceRecursion) {
                            creativeItems.add(ownItem);
                        }
                    }
                }
            }

            if (!orderedTabItems.isEmpty()) {
                ItemStack icon = ItemStack.EMPTY;
                try {
                    icon = tab.getIconItem().copy();
                } catch (Throwable ignored) {
                }
                if (icon.isEmpty()) {
                    icon = fallbackIcon;
                }
                List<Item> orderedList = List.copyOf(orderedTabItems);
                CreativeCategory cat = new CreativeCategory(
                        tabKey.location(),
                        tab.getDisplayName(),
                        icon,
                        Set.copyOf(orderedList),
                        orderedList,
                        tab
                );
                if (isOpTab) {
                    opCategory = cat;
                } else {
                    categories.add(cat);
                }
            }
        }

        // Supplement OP items if OP tab wasn't populated (e.g. dedicated server or OP tab disabled during build)
        LinkedHashSet<Item> opFallbackOrdered = new LinkedHashSet<>();
        for (ResourceLocation id : SURVIVAL_UNOBTAINABLE_IDS) {
            Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(Items.AIR);
            if (item != Items.AIR) {
                if (!orderMap.containsKey(item)) {
                    orderMap.put(item, orderCounter++);
                }
                unrestrictedItems.add(item);
                creativeItems.add(item);
                opFallbackOrdered.add(item);
            }
        }
        if (opCategory == null && !opFallbackOrdered.isEmpty()) {
            CreativeModeTab opTabRef = BuiltInRegistries.CREATIVE_MODE_TAB.get(CreativeModeTabs.OP_BLOCKS);
            Component opTitle = opTabRef != null ? opTabRef.getDisplayName() : Component.translatable("itemGroup.op");
            List<Item> opList = List.copyOf(opFallbackOrdered);
            opCategory = new CreativeCategory(
                    CreativeModeTabs.OP_BLOCKS.location(),
                    opTitle,
                    new ItemStack(Items.COMMAND_BLOCK),
                    Set.copyOf(opList),
                    opList,
                    opTabRef
            );
        }

        // Supplemental scan over BuiltInRegistries.ITEM so ZERO registered items are ever missing
        boolean survivalWasEmpty = survivalItems.isEmpty();
        for (Item item : BuiltInRegistries.ITEM) {
            if (item == Items.AIR) continue;
            if (!orderMap.containsKey(item)) {
                orderMap.put(item, orderCounter++);
            }
            unrestrictedItems.add(item);
            if (!ModConfigs.preventEssenceRecursion || !isOwnModItem(item)) {
                creativeItems.add(item);
            }
            if (survivalWasEmpty && isVanillaSurvivalObtainable(item)) {
                survivalItems.add(item);
            }
        }

        // Append explicitly whitelisted items to Survival Ultimate Bucket (blacklist ALWAYS takes priority!)
        if (!ModConfigs.survivalUltimateWhitelist.isEmpty()) {
            for (ResourceLocation wlId : ModConfigs.survivalUltimateWhitelist) {
                Item item = BuiltInRegistries.ITEM.getOptional(wlId).orElse(Items.AIR);
                if (item != Items.AIR && isWhitelistItemAllowed(item)) {
                    if (!orderMap.containsKey(item)) {
                        orderMap.put(item, orderCounter++);
                    }
                    survivalItems.add(item);
                }
            }
        }

        // Build final Tier 3 (Survival Ultimate)
        List<EssenceEntry> survivalList = new ArrayList<>(survivalItems.size());
        Set<ResourceLocation> seenSurvival = new HashSet<>();
        for (Item item : survivalItems) {
            EssenceEntry entry = EssenceEntry.fromItem(item, null);
            if (seenSurvival.add(entry.canonicalItemId())) {
                survivalList.add(entry);
            }
        }

        // Dedicated Scoop-Fluid Empty Bucket entry (completely separate from vanilla minecraft:bucket!)
        EssenceEntry scoopEmptyEntry = EssenceEntry.creativeEmptyBucketEntry();

        // Build final Tier 2 (Standard Creative Ultimate: excludes permanent blacklist, ignores custom blacklist)
        List<EssenceEntry> creativeList = new ArrayList<>(creativeItems.size() + 1);
        Set<ResourceLocation> seenCreative = new HashSet<>();
        creativeList.add(scoopEmptyEntry);
        seenCreative.add(scoopEmptyEntry.canonicalItemId());
        for (Item item : creativeItems) {
            EssenceEntry entry = EssenceEntry.fromItem(item, null);
            if (!isItemPermanentlyBlacklisted(item, entry) && seenCreative.add(entry.canonicalItemId())) {
                creativeList.add(entry);
            }
        }

        // Build final Tier 1 (Unrestricted Creative Ultimate: ALL items, zero blacklist, zero recursion block)
        List<EssenceEntry> unrestrictedList = new ArrayList<>(unrestrictedItems.size() + 1);
        Set<ResourceLocation> seenUnrestricted = new HashSet<>();
        unrestrictedList.add(scoopEmptyEntry);
        seenUnrestricted.add(scoopEmptyEntry.canonicalItemId());
        for (Item item : unrestrictedItems) {
            EssenceEntry entry = EssenceEntry.fromItem(item, null);
            if (seenUnrestricted.add(entry.canonicalItemId())) {
                unrestrictedList.add(entry);
            }
        }

        creativeOrderCache = orderMap;
        survivalCatalogCache = List.copyOf(survivalList);
        creativeCatalogCache = List.copyOf(creativeList);
        unrestrictedCreativeCatalogCache = List.copyOf(unrestrictedList);
        creativeCategoriesCache = List.copyOf(categories);
        opCategoryCache = opCategory;
    }

    private static boolean isItemPermanentlyBlacklisted(Item item, EssenceEntry entry) {
        if (ModConfigs.isPermanentlyBlacklisted(entry.id()) || ModConfigs.isPermanentlyBlacklisted(entry.canonicalItemId())) {
            return true;
        }
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(item);
        if (ModConfigs.isPermanentlyBlacklisted(itemId)) {
            return true;
        }
        if (item instanceof BlockItem blockItem) {
            ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(blockItem.getBlock());
            if (ModConfigs.isPermanentlyBlacklisted(blockId)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isVanillaSurvivalObtainable(Item item) {
        if (item == Items.AIR) return false;
        if (item instanceof SpawnEggItem) return false;
        if (ModConfigs.preventEssenceRecursion && isOwnModItem(item)) return false;

        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(item);
        if (!"minecraft".equals(itemId.getNamespace())) return false;
        if (SURVIVAL_UNOBTAINABLE_IDS.contains(itemId)) return false;
        if (ModConfigs.isBlacklisted(itemId)) return false;

        if (EssenceEntry.shouldTreatAsPlaceableBlock(item)) {
            ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(((BlockItem) item).getBlock());
            if (!"minecraft".equals(blockId.getNamespace())) return false;
            if (SURVIVAL_UNOBTAINABLE_IDS.contains(blockId)) return false;
            if (ModConfigs.isBlacklisted(blockId)) return false;
        }
        return true;
    }

    private static boolean isWhitelistItemAllowed(Item item) {
        if (item == Items.AIR) return false;
        if (ModConfigs.preventEssenceRecursion && isOwnModItem(item)) return false;
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(item);
        if (ModConfigs.isBlacklisted(itemId)) return false;
        if (EssenceEntry.shouldTreatAsPlaceableBlock(item)) {
            ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(((BlockItem) item).getBlock());
            if (ModConfigs.isBlacklisted(blockId)) return false;
        }
        return true;
    }

    @Nullable
    public static CreativeCategory getOpCategory(@Nullable HolderLookup.Provider registries) {
        ensureBuilt(registries);
        return opCategoryCache;
    }

    public static List<EssenceEntry> getSurvivalCatalog(@Nullable HolderLookup.Provider registries) {
        ensureBuilt(registries);
        return survivalCatalogCache;
    }

    public static List<EssenceEntry> getCreativeCatalog(@Nullable HolderLookup.Provider registries) {
        ensureBuilt(registries);
        return creativeCatalogCache;
    }

    public static List<EssenceEntry> getUnrestrictedCreativeCatalog(@Nullable HolderLookup.Provider registries) {
        ensureBuilt(registries);
        return unrestrictedCreativeCatalogCache;
    }

    /**
     * Returns only the Creative Mode Tabs that contain at least one item from {@code entries}.
     */
    public static List<CreativeCategory> getCategoriesForEntries(List<EssenceEntry> entries,
                                                                 @Nullable HolderLookup.Provider registries) {
        ensureBuilt(registries);
        if (entries.isEmpty() || creativeCategoriesCache.isEmpty()) {
            return List.of();
        }
        Set<Item> presentItems = new HashSet<>(entries.size());
        for (EssenceEntry entry : entries) {
            if (entry.isCreativeEmptyMode()) continue;
            Item item = entry.resolveItem();
            if (item != Items.AIR) {
                presentItems.add(item);
            }
        }
        List<CreativeCategory> matched = new ArrayList<>();
        for (CreativeCategory cat : creativeCategoriesCache) {
            for (Item item : presentItems) {
                if (cat.items().contains(item)) {
                    matched.add(cat);
                    break;
                }
            }
        }
        return matched;
    }

    /**
     * Groups matching Creative categories into main tabs (top/bottom bar) + sub/addon tabs (left vertical sidebar),
     * controlled by hot-reloadable {@link ModConfigs#tabGroupMode}:
     * - {@code SMART_FAMILY}: curated mod-family grouping + same-namespace multi-tab merging + core libraries last + 4-tier ordering.
     * - {@code MODPACK_NATIVE}: mirrors FarmingTales Creative Tabs (when installed) or vanilla flat tabs.
     * - {@code FLAT}: completely flat, no left-sidebar folding.
     */
    public static List<TabGroup> getGroupedCategoriesForEntries(List<EssenceEntry> entries,
                                                                @Nullable HolderLookup.Provider registries) {
        List<CreativeCategory> flat = getCategoriesForEntries(entries, registries);
        if (flat.isEmpty()) {
            return List.of();
        }

        return switch (ModConfigs.tabGroupMode) {
            case FLAT -> groupFlat(flat);
            case MODPACK_NATIVE -> FarmingTalesTabsCompat.isAvailable()
                    ? groupByFarmingTales(flat)
                    : groupFlat(flat);
            case SMART_FAMILY -> groupBySmartFamily(flat);
        };
    }

    private static List<TabGroup> groupFlat(List<CreativeCategory> flat) {
        List<TabGroup> result = new ArrayList<>(flat.size());
        for (CreativeCategory cat : flat) {
            result.add(new TabGroup(cat, cat.title(), cat.icon(), List.of(cat)));
        }
        return result;
    }

    private static List<TabGroup> groupByFarmingTales(List<CreativeCategory> flat) {
        Set<String> presentTabIds = new HashSet<>(flat.size());
        for (CreativeCategory cat : flat) {
            presentTabIds.add(cat.id().toString());
        }

        List<TabGroup> result = new ArrayList<>();
        Map<String, List<CreativeCategory>> rootBuckets = new LinkedHashMap<>();
        Map<String, Integer> rootResultIndex = new HashMap<>();

        for (CreativeCategory cat : flat) {
            String rootId = FarmingTalesTabsCompat.resolveRootId(cat.id());
            if (rootId == null || !presentTabIds.contains(rootId)) {
                result.add(new TabGroup(cat, cat.title(), cat.icon(), List.of(cat)));
                continue;
            }
            List<CreativeCategory> subs = rootBuckets.get(rootId);
            if (subs == null) {
                subs = new ArrayList<>();
                subs.add(cat);
                rootBuckets.put(rootId, subs);
                rootResultIndex.put(rootId, result.size());
                result.add(null);
            } else {
                subs.add(cat);
            }
        }

        for (Map.Entry<String, List<CreativeCategory>> e : rootBuckets.entrySet()) {
            String rootId = e.getKey();
            List<CreativeCategory> subs = e.getValue();
            List<String> order = FarmingTalesTabsCompat.orderForRoot(rootId);
            subs.sort((a, b) -> {
                String idA = a.id().toString();
                String idB = b.id().toString();
                if (idA.equals(rootId) && !idB.equals(rootId)) return -1;
                if (idB.equals(rootId) && !idA.equals(rootId)) return 1;
                int idxA = order.indexOf(idA);
                int idxB = order.indexOf(idB);
                if (idxA >= 0 && idxB >= 0) return Integer.compare(idxA, idxB);
                if (idxA >= 0) return -1;
                if (idxB >= 0) return 1;
                return 0;
            });

            CreativeCategory primary = subs.get(0);
            Component groupTitle = FarmingTalesTabsCompat.customTitle(primary.tabRef(), primary.title());
            ItemStack groupIcon = FarmingTalesTabsCompat.customIcon(primary.tabRef(), primary.icon());
            result.set(rootResultIndex.get(rootId), new TabGroup(primary, groupTitle, groupIcon, List.copyOf(subs)));
        }
        return result;
    }

    private static List<TabGroup> groupBySmartFamily(List<CreativeCategory> flat) {
        List<TabGroup> result = new ArrayList<>();
        Map<String, List<CreativeCategory>> familyBuckets = new LinkedHashMap<>();
        Map<String, Integer> familyResultIndex = new HashMap<>();

        for (CreativeCategory cat : flat) {
            String ns = cat.id().getNamespace();
            if ("minecraft".equals(ns) || InfinityEssenceMod.MODID.equals(ns)) {
                result.add(new TabGroup(cat, cat.title(), cat.icon(), List.of(cat)));
                continue;
            }
            String familyKey = resolveSmartFamilyKey(cat.id());
            List<CreativeCategory> subs = familyBuckets.get(familyKey);
            if (subs == null) {
                subs = new ArrayList<>();
                subs.add(cat);
                familyBuckets.put(familyKey, subs);
                familyResultIndex.put(familyKey, result.size());
                result.add(null);
            } else {
                subs.add(cat);
            }
        }

        for (Map.Entry<String, List<CreativeCategory>> e : familyBuckets.entrySet()) {
            String familyKey = e.getKey();
            List<CreativeCategory> subs = e.getValue();
            if (subs.size() > 1) {
                subs.sort(Comparator.comparingInt(c -> smartFamilySubTabPriority(familyKey, c)));
            }
            CreativeCategory primary = subs.get(0);
            Component groupTitle = FarmingTalesTabsCompat.customTitle(primary.tabRef(), primary.title());
            ItemStack groupIcon = FarmingTalesTabsCompat.customIcon(primary.tabRef(), primary.icon());
            result.set(familyResultIndex.get(familyKey), new TabGroup(primary, groupTitle, groupIcon, List.copyOf(subs)));
        }

        // 4-tier main-tab ordering (stable sort preserves relative order within each tier):
        // Tier 0: Vanilla minecraft tabs
        // Tier 1: Own mod tab (infinity_essence)
        // Tier 2: Mod families (>= 2 sub-tabs) & large standalone content mods (> 12 items)
        // Tier 3: Small scattered single-tab mods (<= 12 items) pushed to the very end
        result.sort(Comparator.comparingInt(EssenceCatalog::smartFamilyMainTier));
        return result;
    }

    private static int smartFamilyMainTier(TabGroup group) {
        String ns = group.primary().id().getNamespace();
        if ("minecraft".equals(ns)) return 0;
        if (InfinityEssenceMod.MODID.equals(ns)) return 1;
        if (group.subTabs().size() >= 2 || group.primary().items().size() > 12) return 2;
        return 3;
    }

    private static String resolveSmartFamilyKey(ResourceLocation tabId) {
        String ns = tabId.getNamespace();

        if (FarmingTalesTabsCompat.isAvailable()
                && (FarmingTalesTabsCompat.isFarmingPackTab(tabId)
                || "farmingtales".equals(ns)
                || "farmingtales_core".equals(ns))) {
            return "family:farmingtales_pack";
        }

        return switch (ns) {
            // Create & addons + core libraries (flywheel, ponder)
            case "create", "createaddition", "create_connected", "createdieselgenerators",
                 "create_central_kitchen", "railways", "cmparallelpipes", "createlazytick",
                 "createultimine", "copycats", "bellsandwhistles", "interiors", "tfmg",
                 "sliceanddice", "design_decor", "createbigcannons", "create_enchantment_industry",
                 "create_sa", "create_confectionery", "create_jetpack", "create_stuff_additions",
                 "create_things_and_misc", "farmingtales_create_block_display",
                 "farmingtales_create_basket_wrench_compat", "farmingtales_tavern_create_belt_compat",
                 "farm_and_charm_automation", "flywheel", "ponder" -> "family:create";

            // Let's Do series + core library (doapi)
            case "farm_and_charm", "bakery", "farmingtales_bakery_addon", "vinery", "meadow",
                 "brewery", "herbalbrews", "candlelight", "beachparty", "bloomingnature",
                 "furniture", "nethervinery", "wildernature", "doapi" -> "family:letsdo";

            // Kaleidoscope Cookery & Tavern
            case "kaleidoscope_cookery", "kaleidoscope_chinesefood", "kaleidoscope_grilling",
                 "kaleidoscope_tavern", "kaleidoscope_world_liquor" -> "family:kaleidoscope_food";

            // Kaleidoscope Doll (separate family from Cookery)
            case "kaleidoscope_doll" -> "family:kaleidoscope_doll";

            // Farmer's Delight & addons
            case "farmersdelight", "displaydelight", "collectorsreap", "youkaisfeasts",
                 "brewinandchewin", "nethersdelight", "endersdelight", "oceansdelight",
                 "corn_delight", "culturaldelights", "miners_delight", "chefsdelight" -> "family:farmersdelight";

            // Touhou Little Maid & addons
            case "touhou_little_maid", "maid_restaurant", "maid_kitchen_expansion",
                 "farmingtales_maid_ordertocook", "fox_trot_brew", "muhc", "solmaid",
                 "maid_storage_manager" -> "family:touhou_little_maid";

            // Refined Storage & addons
            case "refinedstorage", "refinedstorageaddons", "rsrequestify", "rsinfinitybooster",
                 "extrastorage", "cabletiers", "rebornstorage", "refinedcooking" -> "family:refinedstorage";

            // Sophisticated series (Backpacks -> Storage -> Core library)
            case "sophisticatedbackpacks", "sophisticatedstorage", "sophisticatedcore" -> "family:sophisticated";

            // Yuushya Townscape
            case "yuushya", "yuushya_modelling" -> "family:yuushya";

            // Automobility & addons
            case "automobility", "riautomobility", "moremobility",
                 "farmingtales_automobility_replant" -> "family:automobility";

            // L_Ender's Cataclysm (items + blocks + Lionfish API core library)
            case "cataclysm", "lionfishapi" -> "family:cataclysm";

            // Paper Kite Manor
            case "papercraft_magic_decoration" -> "family:papercraft_manor";

            // Supplementaries & Moonlight library
            case "supplementaries", "amendments", "suppsquared", "moonlight" -> "family:supplementaries";

            // Bountiful Fares
            case "bountifulfares", "bf_blockpack" -> "family:bountifulfares";

            // Immersive Aircraft
            case "immersive_aircraft", "man_of_many_planes" -> "family:immersive_aircraft";

            // Integrated Dungeons & Structures + API library
            case "idas", "integrated_cataclysm", "integrated_stronghold",
                 "integrated_villages", "integrated_api" -> "family:idas";

            // Quark + Zeta library
            case "quark", "quark_oddities", "zeta" -> "family:quark";

            // Applied Energistics 2 & addons
            case "ae2", "ae2wtlib", "extendedae", "megacells", "appbot", "appmek",
                 "advanced_ae", "ae2things", "merequester" -> "family:ae2";

            // Mekanism suite
            case "mekanism", "mekanismgenerators", "mekanismtools", "mekanismadditions" -> "family:mekanism";

            default -> {
                if (ns.startsWith("create_")) yield "family:create";
                if (ns.contains("delight")) yield "family:farmersdelight";
                if (ns.startsWith("mcw")) yield "family:macaw";
                if (ns.startsWith("ftb") || "certain_questing_additions".equals(ns)) yield "family:ftb";
                if (ns.startsWith("sdm")) yield "family:sdm";
                // Fallback: merge all tabs registered under the exact same mod namespace
                yield "ns:" + ns;
            }
        };
    }

    private static int smartFamilySubTabPriority(String familyKey, CreativeCategory cat) {
        String fullId = cat.id().toString();
        String ns = cat.id().getNamespace();
        String path = cat.id().getPath().toLowerCase(Locale.ROOT);

        return switch (familyKey) {
            case "family:farmingtales_pack" -> {
                if ("farmingtales_core".equals(ns)) yield 9000;
                int idx = FarmingTalesTabsCompat.farmingPackIndex(cat.id());
                yield idx >= 0 ? idx : 500;
            }
            case "family:create" -> switch (ns) {
                case "create" -> "base".equals(path) ? 10 : ("palettes".equals(path) ? 15 : 20);
                case "createaddition" -> 30;
                case "create_connected" -> 40;
                case "createdieselgenerators" -> 50;
                case "create_central_kitchen" -> 60;
                case "railways" -> "main".equals(path) ? 70 : ("tracks".equals(path) ? 71 : ("palettes".equals(path) ? 72 : 75));
                case "cmparallelpipes" -> 80;
                case "createlazytick" -> 90;
                case "createultimine" -> 100;
                case "copycats" -> 110;
                case "bellsandwhistles" -> 120;
                case "interiors" -> 130;
                case "tfmg" -> 140;
                case "sliceanddice" -> 150;
                case "design_decor" -> 160;
                case "farmingtales_create_block_display",
                     "farmingtales_create_basket_wrench_compat",
                     "farmingtales_tavern_create_belt_compat",
                     "farm_and_charm_automation" -> 700;
                case "flywheel" -> 9000;
                case "ponder" -> 9010;
                default -> 500;
            };
            case "family:letsdo" -> switch (ns) {
                case "farm_and_charm" -> 10;
                case "bakery" -> 20;
                case "farmingtales_bakery_addon" -> 25;
                case "vinery" -> 30;
                case "meadow" -> 40;
                case "brewery" -> 50;
                case "herbalbrews" -> 60;
                case "candlelight" -> 70;
                case "beachparty" -> 80;
                case "bloomingnature" -> 90;
                case "furniture" -> 100;
                case "nethervinery" -> 110;
                case "wildernature" -> 120;
                case "doapi" -> 9000;
                default -> 500;
            };
            case "family:kaleidoscope_food" -> switch (ns) {
                case "kaleidoscope_cookery" -> 10;
                case "kaleidoscope_chinesefood" -> 20;
                case "kaleidoscope_grilling" -> 30;
                case "kaleidoscope_tavern" -> 40;
                case "kaleidoscope_world_liquor" -> 50;
                default -> 500;
            };
            case "family:kaleidoscope_doll" -> "kaleidoscope_doll:vanilla_doll".equals(fullId) ? 10 : 20;
            case "family:farmersdelight" -> switch (ns) {
                case "farmersdelight" -> 10;
                case "displaydelight" -> 20;
                case "collectorsreap" -> 30;
                case "youkaisfeasts" -> 40;
                case "brewinandchewin" -> 50;
                default -> 100;
            };
            case "family:touhou_little_maid" -> switch (ns) {
                case "touhou_little_maid" -> 10;
                case "maid_restaurant" -> 20;
                case "maid_kitchen_expansion" -> 30;
                case "farmingtales_maid_ordertocook" -> 40;
                case "fox_trot_brew" -> 50;
                case "muhc" -> 60;
                case "solmaid" -> 70;
                case "maid_storage_manager" -> 80;
                default -> 500;
            };
            case "family:refinedstorage" -> switch (ns) {
                case "refinedstorage" -> "general".equals(path) ? 10 : 15;
                case "refinedstorageaddons" -> 20;
                case "rsrequestify" -> 30;
                case "rsinfinitybooster" -> 40;
                case "extrastorage" -> 50;
                case "cabletiers" -> 60;
                case "rebornstorage" -> 70;
                case "refinedcooking" -> 80;
                default -> 500;
            };
            case "family:sophisticated" -> switch (ns) {
                case "sophisticatedbackpacks" -> 10;
                case "sophisticatedstorage" -> 20;
                case "sophisticatedcore" -> 9000;
                default -> 500;
            };
            case "family:yuushya" -> switch (ns) {
                case "yuushya" -> "item".equals(path) ? 10 : 20;
                case "yuushya_modelling" -> 30;
                default -> 500;
            };
            case "family:automobility" -> switch (ns) {
                case "automobility" -> "automobility".equals(path) ? 10 : ("automobility_prefabs".equals(path) ? 20 : 25);
                case "riautomobility" -> "components".equals(path) ? 30 : ("custom_components".equals(path) ? 35 : 40);
                case "moremobility" -> 50;
                case "farmingtales_automobility_replant" -> 60;
                default -> 500;
            };
            case "family:macaw" -> switch (ns) {
                case "mcwwindows" -> 10;
                case "mcwstairs" -> 20;
                case "mcwfences" -> 30;
                case "mcwdoors" -> 40;
                case "mcwroofs" -> 50;
                case "mcwbridges" -> 60;
                case "mcwlights" -> 70;
                case "mcwfurnitures" -> 80;
                case "mcwtrpdoors" -> 90;
                case "mcwpaths" -> 100;
                case "mcwpaintings" -> 110;
                default -> 200;
            };
            case "family:cataclysm" -> {
                if ("lionfishapi".equals(ns)) yield 9000;
                if (path.contains("item")) yield 10;
                if (path.contains("block")) yield 20;
                yield 30;
            }
            case "family:papercraft_manor" -> switch (path) {
                case "manor_main" -> 10;
                case "manor_food" -> 20;
                case "manor_decoration" -> 30;
                default -> 50;
            };
            case "family:supplementaries" -> switch (ns) {
                case "supplementaries" -> 10;
                case "amendments" -> 20;
                case "suppsquared" -> 30;
                case "moonlight" -> 9000;
                default -> 500;
            };
            case "family:bountifulfares" -> "bountifulfares".equals(ns) ? 10 : 20;
            case "family:immersive_aircraft" -> "immersive_aircraft".equals(ns) ? 10 : 20;
            case "family:ftb" -> switch (ns) {
                case "ftbquests" -> 10;
                case "ftbchunks" -> 20;
                case "ftbteams" -> 30;
                case "ftbultimine" -> 40;
                case "certain_questing_additions" -> 50;
                case "ftblibrary" -> 9000;
                default -> 100;
            };
            case "family:sdm" -> switch (ns) {
                case "sdmshoprework" -> 10;
                case "sdm_economy" -> 20;
                case "sdm_villager_trades" -> 30;
                case "sdm_ui_lib" -> 8900;
                case "sdmcore" -> 9000;
                default -> 100;
            };
            case "family:idas" -> switch (ns) {
                case "idas" -> 10;
                case "integrated_cataclysm" -> 20;
                case "integrated_stronghold" -> 30;
                case "integrated_villages" -> 40;
                case "integrated_api" -> 9000;
                default -> 100;
            };
            case "family:quark" -> switch (ns) {
                case "quark" -> 10;
                case "quark_oddities" -> 20;
                case "zeta" -> 9000;
                default -> 100;
            };
            case "family:ae2" -> switch (ns) {
                case "ae2" -> 10;
                case "ae2wtlib" -> 20;
                case "extendedae" -> 30;
                case "megacells" -> 40;
                case "appbot" -> 50;
                case "appmek" -> 60;
                case "advanced_ae" -> 70;
                default -> 100;
            };
            case "family:mekanism" -> switch (ns) {
                case "mekanism" -> 10;
                case "mekanismgenerators" -> 20;
                case "mekanismtools" -> 30;
                case "mekanismadditions" -> 40;
                default -> 100;
            };
            default -> {
                if (path.contains("core") || path.contains("api") || path.contains("lib")) yield 9000;
                if (path.contains("main") || path.contains("base") || path.contains("general") || path.contains("item")) yield 10;
                if (path.contains("block")) yield 20;
                yield 50;
            }
        };
    }

    public static int getCreativeOrderIndex(EssenceEntry entry, @Nullable HolderLookup.Provider registries) {
        if (entry.isCreativeEmptyMode()) {
            return -1;
        }
        ensureBuilt(registries);
        Item item = entry.resolveItem();
        return creativeOrderCache.getOrDefault(item, Integer.MAX_VALUE);
    }

    public static List<EssenceEntry> sortEntries(List<EssenceEntry> entries, SortMode mode, @Nullable HolderLookup.Provider registries) {
        return sortEntries(entries, mode, registries, false);
    }

    /**
     * Returns a sorted copy of the given entries list according to the requested SortMode.
     * When pinEmptyBucketFirst is true (Creative Ultimate Bucket), the dedicated Scoop-Fluid Empty Bucket stays at index 0.
     */
    public static List<EssenceEntry> sortEntries(List<EssenceEntry> entries, SortMode mode,
                                                 @Nullable HolderLookup.Provider registries,
                                                 boolean pinEmptyBucketFirst) {
        if (entries.size() <= 1 || mode == SortMode.ADDED_ORDER) {
            return entries;
        }

        if (entries == survivalCatalogCache) {
            synchronized (SORTED_SURVIVAL_CACHE) {
                List<EssenceEntry> cached = SORTED_SURVIVAL_CACHE.get(mode);
                if (cached != null) return cached;
                List<EssenceEntry> computed = List.copyOf(computeSorted(entries, mode, registries, false));
                SORTED_SURVIVAL_CACHE.put(mode, computed);
                return computed;
            }
        }
        if (entries == creativeCatalogCache && pinEmptyBucketFirst) {
            synchronized (SORTED_CREATIVE_CACHE) {
                List<EssenceEntry> cached = SORTED_CREATIVE_CACHE.get(mode);
                if (cached != null) return cached;
                List<EssenceEntry> computed = List.copyOf(computeSorted(entries, mode, registries, true));
                SORTED_CREATIVE_CACHE.put(mode, computed);
                return computed;
            }
        }
        if (entries == unrestrictedCreativeCatalogCache && pinEmptyBucketFirst) {
            synchronized (SORTED_UNRESTRICTED_CREATIVE_CACHE) {
                List<EssenceEntry> cached = SORTED_UNRESTRICTED_CREATIVE_CACHE.get(mode);
                if (cached != null) return cached;
                List<EssenceEntry> computed = List.copyOf(computeSorted(entries, mode, registries, true));
                SORTED_UNRESTRICTED_CREATIVE_CACHE.put(mode, computed);
                return computed;
            }
        }

        return computeSorted(entries, mode, registries, pinEmptyBucketFirst);
    }

    private static List<EssenceEntry> computeSorted(List<EssenceEntry> entries, SortMode mode,
                                                    @Nullable HolderLookup.Provider registries,
                                                    boolean pinEmptyBucketFirst) {
        EssenceEntry pinnedFirst = null;
        List<EssenceEntry> sorted = new ArrayList<>(entries.size());
        for (EssenceEntry e : entries) {
            if (pinEmptyBucketFirst && pinnedFirst == null && e.isCreativeEmptyMode()) {
                pinnedFirst = e;
            } else {
                sorted.add(e);
            }
        }
        switch (mode) {
            case CREATIVE_TAB -> {
                ensureBuilt(registries);
                record OrderKey(EssenceEntry entry, int order, String id) {}
                List<OrderKey> keyed = new ArrayList<>(sorted.size());
                for (EssenceEntry e : sorted) {
                    keyed.add(new OrderKey(e, getCreativeOrderIndex(e, registries), e.id().toString()));
                }
                keyed.sort(Comparator.comparingInt(OrderKey::order).thenComparing(OrderKey::id));
                sorted.clear();
                for (OrderKey k : keyed) sorted.add(k.entry());
            }
            case NAME_ASC -> {
                record NameKey(EssenceEntry entry, CollationKey nameKey, String id) {}
                List<NameKey> keyed = new ArrayList<>(sorted.size());
                synchronized (CHINA_COLLATOR) {
                    for (EssenceEntry e : sorted) {
                        keyed.add(new NameKey(e, CHINA_COLLATOR.getCollationKey(e.getDisplayName().getString()), e.id().toString()));
                    }
                }
                keyed.sort((a, b) -> {
                    int cmp = a.nameKey().compareTo(b.nameKey());
                    return cmp != 0 ? cmp : a.id().compareTo(b.id());
                });
                sorted.clear();
                for (NameKey k : keyed) sorted.add(k.entry());
            }
            case ID_ASC -> {
                record IdKey(EssenceEntry entry, String id) {}
                List<IdKey> keyed = new ArrayList<>(sorted.size());
                for (EssenceEntry e : sorted) {
                    keyed.add(new IdKey(e, e.id().toString()));
                }
                keyed.sort(Comparator.comparing(IdKey::id));
                sorted.clear();
                for (IdKey k : keyed) sorted.add(k.entry());
            }
            case ADDED_ORDER -> {}
        }
        if (pinnedFirst != null) {
            sorted.add(0, pinnedFirst);
        }
        return sorted;
    }

    /**
     * Optional zero-dependency reflection bridge for FarmingTales Creative Tabs mod
     * (cn.farmingtales.creativetabs.TabGroups / ExtraTabGroups / FarmingTabIds).
     */
    private static final class FarmingTalesTabsCompat {
        private static boolean initialized = false;
        private static boolean available = false;
        private static Map<String, String> rootsByNamespace = Map.of();
        private static List<String> farmingOrder = List.of();
        private static final Map<String, List<String>> orderByRoot = new HashMap<>();
        @Nullable
        private static Method extraRootForMethod;
        @Nullable
        private static Method titleMethod;
        @Nullable
        private static Method iconMethod;

        @SuppressWarnings("unchecked")
        private static void init() {
            if (initialized) return;
            initialized = true;
            try {
                Class<?> tabGroupsCls = Class.forName("cn.farmingtales.creativetabs.TabGroups");
                Class<?> extraCls = Class.forName("cn.farmingtales.creativetabs.ExtraTabGroups");
                Class<?> farmingCls = Class.forName("cn.farmingtales.creativetabs.FarmingTabIds");

                Field rootsField = tabGroupsCls.getDeclaredField("ROOTS");
                rootsField.setAccessible(true);
                Object rootsObj = rootsField.get(null);
                if (rootsObj instanceof Map<?, ?> map) {
                    rootsByNamespace = (Map<String, String>) map;
                }

                Field farmingOrderField = farmingCls.getDeclaredField("ORDER");
                farmingOrderField.setAccessible(true);
                Object orderObj = farmingOrderField.get(null);
                if (orderObj instanceof List<?> list) {
                    farmingOrder = (List<String>) list;
                    orderByRoot.put("kubejs:tab", farmingOrder);
                }

                extraRootForMethod = extraCls.getMethod("rootFor", ResourceLocation.class);
                titleMethod = tabGroupsCls.getMethod("title", CreativeModeTab.class);
                iconMethod = tabGroupsCls.getMethod("icon", CreativeModeTab.class);

                for (Field f : extraCls.getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                        f.setAccessible(true);
                        Object groupObj = f.get(null);
                        if (groupObj != null && groupObj.getClass().getName().endsWith("ExtraTabGroups$Group")) {
                            Method rootM = groupObj.getClass().getMethod("root");
                            Method orderM = groupObj.getClass().getMethod("order");
                            Object r = rootM.invoke(groupObj);
                            Object o = orderM.invoke(groupObj);
                            if (r instanceof String rs && o instanceof List<?> ol) {
                                orderByRoot.put(rs, (List<String>) ol);
                            }
                        }
                    }
                }
                available = true;
            } catch (Throwable ignored) {
                available = false;
            }
        }

        static boolean isAvailable() {
            init();
            return available;
        }

        static boolean isFarmingPackTab(ResourceLocation tabId) {
            init();
            return available && farmingOrder.contains(tabId.toString());
        }

        static int farmingPackIndex(ResourceLocation tabId) {
            init();
            return available ? farmingOrder.indexOf(tabId.toString()) : -1;
        }

        @Nullable
        static String resolveRootId(ResourceLocation tabId) {
            init();
            if (!available) return null;
            String root = rootsByNamespace.get(tabId.getNamespace());
            if (farmingOrder.contains(tabId.toString())) {
                root = "kubejs:tab";
            }
            if (root == null && extraRootForMethod != null) {
                try {
                    Object res = extraRootForMethod.invoke(null, tabId);
                    if (res instanceof String s) {
                        root = s;
                    }
                } catch (Throwable ignored) {
                }
            }
            return root;
        }

        static List<String> orderForRoot(String rootId) {
            init();
            return orderByRoot.getOrDefault(rootId, List.of());
        }

        static Component customTitle(@Nullable CreativeModeTab tab, Component fallback) {
            if (!available || tab == null || titleMethod == null) return fallback;
            try {
                Object res = titleMethod.invoke(null, tab);
                if (res instanceof Component c) return c;
            } catch (Throwable ignored) {
            }
            return fallback;
        }

        static ItemStack customIcon(@Nullable CreativeModeTab tab, ItemStack fallback) {
            if (!available || tab == null || iconMethod == null) return fallback;
            try {
                Object res = iconMethod.invoke(null, tab);
                if (res instanceof ItemStack st && !st.isEmpty()) return st.copy();
            } catch (Throwable ignored) {
            }
            return fallback;
        }
    }
}
