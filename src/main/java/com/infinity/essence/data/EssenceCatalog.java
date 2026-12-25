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
 * Manages Creative-Tab item ordering, 3-tier Ultimate catalogs, and exact tab grouping (1.20.1 Forge):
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

    private static final Set<ResourceLocation> SURVIVAL_UNOBTAINABLE_IDS = Set.of(
            new ResourceLocation("minecraft", "bedrock"),
            new ResourceLocation("minecraft", "command_block"),
            new ResourceLocation("minecraft", "repeating_command_block"),
            new ResourceLocation("minecraft", "chain_command_block"),
            new ResourceLocation("minecraft", "command_block_minecart"),
            new ResourceLocation("minecraft", "barrier"),
            new ResourceLocation("minecraft", "light"),
            new ResourceLocation("minecraft", "structure_block"),
            new ResourceLocation("minecraft", "structure_void"),
            new ResourceLocation("minecraft", "jigsaw"),
            new ResourceLocation("minecraft", "debug_stick"),
            new ResourceLocation("minecraft", "knowledge_book"),
            new ResourceLocation("minecraft", "spawner"),
            new ResourceLocation("minecraft", "trial_spawner"),
            new ResourceLocation("minecraft", "vault"),
            new ResourceLocation("minecraft", "end_portal_frame"),
            new ResourceLocation("minecraft", "reinforced_deepslate"),
            new ResourceLocation("minecraft", "petrified_oak_slab"),
            new ResourceLocation("minecraft", "player_head"),
            new ResourceLocation("minecraft", "frogspawn"),
            new ResourceLocation("minecraft", "infested_stone"),
            new ResourceLocation("minecraft", "infested_cobblestone"),
            new ResourceLocation("minecraft", "infested_stone_bricks"),
            new ResourceLocation("minecraft", "infested_mossy_stone_bricks"),
            new ResourceLocation("minecraft", "infested_cracked_stone_bricks"),
            new ResourceLocation("minecraft", "infested_chiseled_stone_bricks"),
            new ResourceLocation("minecraft", "infested_deepslate")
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
                || item == ModBlocks.ESSENCE_CRYSTAL_BLOCK.get().asItem();
    }

    private static synchronized void ensureBuilt(@Nullable HolderLookup.Provider registries) {
        if (creativeOrderCache != null && survivalCatalogCache != null
                && creativeCatalogCache != null && unrestrictedCreativeCatalogCache != null
                && creativeCategoriesCache != null) {
            return;
        }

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
        CreativeModeTab ownTab = ModCreativeTabs.ESSENCE_TAB.isPresent() ? ModCreativeTabs.ESSENCE_TAB.get() : null;

        // Walk CreativeModeTabs.allTabs() first (preserves sorted order), then BuiltInRegistries.CREATIVE_MODE_TAB
        // so sub-tabs hidden by tab-grouper mods (like FarmingTales Creative Tabs) are also discovered & built!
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
                        ModBlocks.ESSENCE_CRYSTAL_BLOCK.get().asItem()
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

        List<EssenceEntry> survivalList = new ArrayList<>(survivalItems.size());
        Set<ResourceLocation> seenSurvival = new HashSet<>();
        for (Item item : survivalItems) {
            EssenceEntry entry = EssenceEntry.fromItem(item, null);
            if (seenSurvival.add(entry.canonicalItemId())) {
                survivalList.add(entry);
            }
        }

        EssenceEntry scoopEmptyEntry = EssenceEntry.creativeEmptyBucketEntry();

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

    public static List<TabGroup> getGroupedCategoriesForEntries(List<EssenceEntry> entries,
                                                                @Nullable HolderLookup.Provider registries) {
        List<CreativeCategory> flat = getCategoriesForEntries(entries, registries);
        if (flat.isEmpty()) {
            return List.of();
        }

        if (FarmingTalesTabsCompat.isAvailable()) {
            return groupByFarmingTales(flat);
        }
        return groupByExactNamespace(flat);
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

    private static List<TabGroup> groupByExactNamespace(List<CreativeCategory> flat) {
        List<TabGroup> result = new ArrayList<>();
        Map<String, List<CreativeCategory>> nsBuckets = new LinkedHashMap<>();
        Map<String, Integer> nsResultIndex = new HashMap<>();

        for (CreativeCategory cat : flat) {
            String ns = cat.id().getNamespace();
            if ("minecraft".equals(ns)) {
                result.add(new TabGroup(cat, cat.title(), cat.icon(), List.of(cat)));
                continue;
            }
            List<CreativeCategory> subs = nsBuckets.get(ns);
            if (subs == null) {
                subs = new ArrayList<>();
                subs.add(cat);
                nsBuckets.put(ns, subs);
                nsResultIndex.put(ns, result.size());
                result.add(null);
            } else {
                subs.add(cat);
            }
        }

        for (Map.Entry<String, List<CreativeCategory>> e : nsBuckets.entrySet()) {
            List<CreativeCategory> subs = e.getValue();
            CreativeCategory primary = subs.get(0);
            result.set(nsResultIndex.get(e.getKey()), new TabGroup(primary, primary.title(), primary.icon(), List.copyOf(subs)));
        }
        return result;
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
