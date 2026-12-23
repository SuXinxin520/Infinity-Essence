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
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import org.jetbrains.annotations.Nullable;

import java.text.CollationKey;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Manages Creative-Tab item ordering, Survival All-Items catalog, Creative All-Items catalog,
 * and cached O(N) sorting modes for Fused & Ultimate Essence Buckets (1.20.1 Forge).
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
            Set<Item> items
    ) {}

    private static final Collator CHINA_COLLATOR = Collator.getInstance(Locale.CHINA);

    private static volatile Map<Item, Integer> creativeOrderCache = null;
    private static volatile List<EssenceEntry> survivalCatalogCache = null;
    private static volatile List<EssenceEntry> creativeCatalogCache = null;
    private static volatile List<CreativeCategory> creativeCategoriesCache = null;
    private static volatile @Nullable CreativeCategory opCategoryCache = null;
    private static final Map<SortMode, List<EssenceEntry>> SORTED_SURVIVAL_CACHE = new EnumMap<>(SortMode.class);
    private static final Map<SortMode, List<EssenceEntry>> SORTED_CREATIVE_CACHE = new EnumMap<>(SortMode.class);

    private EssenceCatalog() {}

    public static synchronized void invalidateCache() {
        creativeOrderCache = null;
        survivalCatalogCache = null;
        creativeCatalogCache = null;
        creativeCategoriesCache = null;
        opCategoryCache = null;
        SORTED_SURVIVAL_CACHE.clear();
        SORTED_CREATIVE_CACHE.clear();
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
                && creativeCatalogCache != null && creativeCategoriesCache != null) {
            return;
        }

        try {
            CreativeModeTab buildingTab = BuiltInRegistries.CREATIVE_MODE_TAB.get(CreativeModeTabs.BUILDING_BLOCKS);
            if (buildingTab != null && buildingTab.getDisplayItems().isEmpty() && registries != null) {
                CreativeModeTabs.tryRebuildTabContents(FeatureFlags.VANILLA_SET, true, registries);
            }
        } catch (Throwable t) {
            InfinityEssenceMod.LOGGER.debug("CreativeModeTabs rebuild skipped: {}", t.toString());
        }

        Map<Item, Integer> orderMap = new HashMap<>();
        LinkedHashSet<Item> survivalItems = new LinkedHashSet<>();
        LinkedHashSet<Item> creativeItems = new LinkedHashSet<>();
        List<CreativeCategory> categories = new ArrayList<>();
        CreativeCategory opCategory = null;

        int orderCounter = 0;
        CreativeModeTab ownTab = ModCreativeTabs.ESSENCE_TAB.isPresent() ? ModCreativeTabs.ESSENCE_TAB.get() : null;

        for (CreativeModeTab tab : CreativeModeTabs.allTabs()) {
            if (tab.getType() != CreativeModeTab.Type.CATEGORY) {
                continue;
            }
            if (tab == ownTab) {
                continue;
            }

            ResourceKey<CreativeModeTab> tabKey = BuiltInRegistries.CREATIVE_MODE_TAB.getResourceKey(tab).orElse(null);
            boolean isOpTab = tabKey != null && tabKey.equals(CreativeModeTabs.OP_BLOCKS);
            boolean isSpawnEggTab = tabKey != null && tabKey.equals(CreativeModeTabs.SPAWN_EGGS);

            Set<Item> tabItemSet = new HashSet<>();
            ItemStack fallbackIcon = ItemStack.EMPTY;

            for (ItemStack stack : tab.getDisplayItems()) {
                if (stack.isEmpty()) continue;
                Item item = stack.getItem();
                if (item == Items.AIR) continue;

                tabItemSet.add(item);
                if (fallbackIcon.isEmpty()) {
                    fallbackIcon = stack.copyWithCount(1);
                }

                if (!orderMap.containsKey(item)) {
                    orderMap.put(item, orderCounter++);
                }

                if (!ModConfigs.preventEssenceRecursion || !isOwnModItem(item)) {
                    creativeItems.add(item);
                }

                if (!isOpTab && !isSpawnEggTab && isVanillaSurvivalObtainable(item)) {
                    survivalItems.add(item);
                }
            }

            if (!tabItemSet.isEmpty() && tabKey != null) {
                ItemStack icon = ItemStack.EMPTY;
                try {
                    icon = tab.getIconItem().copy();
                } catch (Throwable ignored) {
                }
                if (icon.isEmpty()) {
                    icon = fallbackIcon;
                }
                CreativeCategory cat = new CreativeCategory(tabKey.location(), tab.getDisplayName(), icon, Set.copyOf(tabItemSet));
                if (isOpTab) {
                    opCategory = cat;
                } else {
                    categories.add(cat);
                }
            }
        }

        if (creativeItems.isEmpty()) {
            for (Item item : BuiltInRegistries.ITEM) {
                if (item == Items.AIR) continue;
                if (!orderMap.containsKey(item)) {
                    orderMap.put(item, orderCounter++);
                }
                if (!ModConfigs.preventEssenceRecursion || !isOwnModItem(item)) {
                    creativeItems.add(item);
                }
                if (isVanillaSurvivalObtainable(item)) {
                    survivalItems.add(item);
                }
            }
        } else {
            Set<Item> opFallbackItems = new HashSet<>();
            for (ResourceLocation id : SURVIVAL_UNOBTAINABLE_IDS) {
                Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(Items.AIR);
                if (item != Items.AIR) {
                    if (!orderMap.containsKey(item)) {
                        orderMap.put(item, orderCounter++);
                    }
                    creativeItems.add(item);
                    opFallbackItems.add(item);
                }
            }
            if (opCategory == null && !opFallbackItems.isEmpty()) {
                CreativeModeTab opTabRef = BuiltInRegistries.CREATIVE_MODE_TAB.get(CreativeModeTabs.OP_BLOCKS);
                Component opTitle = opTabRef != null ? opTabRef.getDisplayName() : Component.translatable("itemGroup.op");
                opCategory = new CreativeCategory(
                        CreativeModeTabs.OP_BLOCKS.location(),
                        opTitle,
                        new ItemStack(Items.COMMAND_BLOCK),
                        Set.copyOf(opFallbackItems)
                );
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

        List<EssenceEntry> creativeList = new ArrayList<>(creativeItems.size() + 1);
        Set<ResourceLocation> seenCreative = new HashSet<>();
        EssenceEntry emptyBucketEntry = EssenceEntry.ofItem(new ResourceLocation("minecraft", "bucket"), null);
        creativeList.add(emptyBucketEntry);
        seenCreative.add(emptyBucketEntry.canonicalItemId());
        for (Item item : creativeItems) {
            EssenceEntry entry = EssenceEntry.fromItem(item, null);
            if (seenCreative.add(entry.canonicalItemId())) {
                creativeList.add(entry);
            }
        }

        creativeOrderCache = orderMap;
        survivalCatalogCache = List.copyOf(survivalList);
        creativeCatalogCache = List.copyOf(creativeList);
        creativeCategoriesCache = List.copyOf(categories);
        opCategoryCache = opCategory;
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
            ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(((net.minecraft.world.item.BlockItem) item).getBlock());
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
            ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(((net.minecraft.world.item.BlockItem) item).getBlock());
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

    public static List<CreativeCategory> getCategoriesForEntries(List<EssenceEntry> entries,
                                                                 @Nullable HolderLookup.Provider registries) {
        ensureBuilt(registries);
        if (entries.isEmpty() || creativeCategoriesCache.isEmpty()) {
            return List.of();
        }
        Set<Item> presentItems = new HashSet<>(entries.size());
        for (EssenceEntry entry : entries) {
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

    public static int getCreativeOrderIndex(EssenceEntry entry, @Nullable HolderLookup.Provider registries) {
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

        return computeSorted(entries, mode, registries, pinEmptyBucketFirst);
    }

    private static List<EssenceEntry> computeSorted(List<EssenceEntry> entries, SortMode mode,
                                                    @Nullable HolderLookup.Provider registries,
                                                    boolean pinEmptyBucketFirst) {
        ResourceLocation bucketId = new ResourceLocation("minecraft", "bucket");
        EssenceEntry pinnedFirst = null;
        List<EssenceEntry> sorted = new ArrayList<>(entries.size());
        for (EssenceEntry e : entries) {
            if (pinEmptyBucketFirst && pinnedFirst == null && !e.isBlock() && bucketId.equals(e.id())) {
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
}
