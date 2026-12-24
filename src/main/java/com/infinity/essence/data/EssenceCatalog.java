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
 * and sorting modes for Fused & Ultimate Essence Buckets.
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
            Set<Item> items
    ) {}

    public record TabGroup(
            CreativeCategory primary,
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
        CreativeModeTab ownTab = ModCreativeTabs.ESSENCE_TAB.isBound() ? ModCreativeTabs.ESSENCE_TAB.get() : null;

        // Walk official CreativeModeTabs.allTabs() first, then scan BuiltInRegistries.CREATIVE_MODE_TAB
        // so addon tabs hidden by modpack tab-grouper mods are still discovered and grouped cleanly!
        LinkedHashSet<CreativeModeTab> allCategoryTabs = new LinkedHashSet<>();
        for (CreativeModeTab tab : CreativeModeTabs.allTabs()) {
            if (tab.getType() == CreativeModeTab.Type.CATEGORY && (!ModConfigs.preventEssenceRecursion || tab != ownTab)) {
                allCategoryTabs.add(tab);
            }
        }
        for (CreativeModeTab tab : BuiltInRegistries.CREATIVE_MODE_TAB) {
            if (tab.getType() == CreativeModeTab.Type.CATEGORY && (!ModConfigs.preventEssenceRecursion || tab != ownTab)) {
                allCategoryTabs.add(tab);
            }
        }

        for (CreativeModeTab tab : allCategoryTabs) {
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

                // Creative Ultimate: everything in creative tabs (respecting recursion toggle if enabled)
                if (!ModConfigs.preventEssenceRecursion || !isOwnModItem(item)) {
                    creativeItems.add(item);
                }

                // Survival Ultimate: vanilla (minecraft:) survival-obtainable items only (no modded items by default)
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

        // Fallback / supplemental scan over BuiltInRegistries.ITEM (covers dedicated servers if creative tabs were empty)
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
            // Ensure OP items like command blocks / barriers / bedrock are always present in Creative Ultimate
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
        List<EssenceEntry> unrestrictedCreativeList = new ArrayList<>(creativeItems.size() + 1);
        Set<ResourceLocation> seenUnrestricted = new HashSet<>();
        // Pin vanilla Empty Bucket (minecraft:bucket) as the VERY FIRST entry (index 0) of Creative Ultimate Bucket!
        EssenceEntry emptyBucketEntry = EssenceEntry.ofItem(ResourceLocation.withDefaultNamespace("bucket"), null);
        creativeList.add(emptyBucketEntry);
        seenCreative.add(emptyBucketEntry.canonicalItemId());
        unrestrictedCreativeList.add(emptyBucketEntry);
        seenUnrestricted.add(emptyBucketEntry.canonicalItemId());
        for (Item item : creativeItems) {
            EssenceEntry entry = EssenceEntry.fromItem(item, null);
            ResourceLocation canon = entry.canonicalItemId();
            if (seenUnrestricted.add(canon)) {
                unrestrictedCreativeList.add(entry);
            }
            if (!isItemPermanentlyBlacklisted(item, entry) && seenCreative.add(canon)) {
                creativeList.add(entry);
            }
        }

        creativeOrderCache = orderMap;
        survivalCatalogCache = List.copyOf(survivalList);
        creativeCatalogCache = List.copyOf(creativeList);
        unrestrictedCreativeCatalogCache = List.copyOf(unrestrictedCreativeList);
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
        if (item instanceof net.minecraft.world.item.BlockItem blockItem) {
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
     * Groups matching Creative categories into main tabs (top/bottom bar) + sub/addon tabs (left vertical sidebar):
     * - Vanilla (minecraft:) tabs stay standalone on the top/bottom bar.
     * - Multi-tab mods and known/prefix-matched addon ecosystems fold cleanly into a single main tab with
     *   all sub-tabs/addons accessible on the left vertical sidebar!
     */
    public static List<TabGroup> getGroupedCategoriesForEntries(List<EssenceEntry> entries,
                                                                @Nullable HolderLookup.Provider registries) {
        List<CreativeCategory> flat = getCategoriesForEntries(entries, registries);
        if (flat.isEmpty()) {
            return List.of();
        }

        // Collect all present modded namespaces for dynamic prefix-based addon detection
        Set<String> presentModNamespaces = new HashSet<>();
        for (CreativeCategory cat : flat) {
            String ns = cat.id().getNamespace();
            if (!"minecraft".equals(ns)) {
                presentModNamespaces.add(ns);
            }
        }

        List<TabGroup> result = new ArrayList<>();
        Map<String, List<CreativeCategory>> familyBuckets = new java.util.LinkedHashMap<>();
        Map<String, Integer> familyResultIndex = new HashMap<>();

        for (CreativeCategory cat : flat) {
            String ns = cat.id().getNamespace();
            if ("minecraft".equals(ns)) {
                result.add(new TabGroup(cat, List.of(cat)));
                continue;
            }

            String family = resolveModFamilyKey(ns, presentModNamespaces);
            List<CreativeCategory> groupList = familyBuckets.get(family);
            if (groupList == null) {
                groupList = new ArrayList<>();
                groupList.add(cat);
                familyBuckets.put(family, groupList);
                familyResultIndex.put(family, result.size());
                result.add(null); // placeholder filled below
            } else {
                groupList.add(cat);
            }
        }

        for (Map.Entry<String, List<CreativeCategory>> e : familyBuckets.entrySet()) {
            String family = e.getKey();
            List<CreativeCategory> subs = e.getValue();
            // Promote the core/root mod tab to index 0 so it serves as the main tab icon & title
            int primaryIdx = findPrimaryTabIndex(family, subs);
            if (primaryIdx > 0) {
                CreativeCategory primary = subs.remove(primaryIdx);
                subs.add(0, primary);
            }
            result.set(familyResultIndex.get(family), new TabGroup(subs.get(0), List.copyOf(subs)));
        }
        return result;
    }

    private static int findPrimaryTabIndex(String family, List<CreativeCategory> subs) {
        for (int i = 0; i < subs.size(); i++) {
            String ns = subs.get(i).id().getNamespace();
            if (ns.equals(family)) {
                return i;
            }
        }
        return 0;
    }

    private static String resolveModFamilyKey(String ns, Set<String> presentNamespaces) {
        // 1. Well-known major mod + addon ecosystems
        if (ns.equals("create") || ns.startsWith("create_") || ns.startsWith("create")
                || ns.equals("railways") || ns.equals("flywheel") || ns.equals("copycats")
                || ns.equals("bellsandwhistles") || ns.equals("interiors") || ns.equals("tfmg")
                || ns.equals("sliceanddice") || ns.equals("design_decor")) {
            return "create";
        }
        if (ns.equals("farmersdelight") || ns.contains("delight")
                || ns.equals("brewinandchewin") || ns.equals("farm_and_charm")
                || ns.equals("bountifulfares") || ns.equals("youkaisfeasts")
                || ns.equals("youkaishomecoming") || ns.equals("crockpot")
                || ns.equals("cookingforblockheads") || ns.equals("kaleidoscope_cookery")
                || ns.equals("kaleidoscope_chinesefood") || ns.equals("kaleidoscope_tavern")
                || ns.equals("kaleidoscope_world_liquor") || ns.equals("kaleidoscope_grilling")) {
            return presentNamespaces.contains("farmersdelight") ? "farmersdelight" : "delight_family";
        }
        if (ns.equals("refinedstorage") || ns.startsWith("refinedstorage")
                || ns.equals("rsrequestify") || ns.equals("rsinfinitybooster")
                || ns.equals("extrastorage") || ns.equals("cabletiers") || ns.equals("rebornstorage")) {
            return "refinedstorage";
        }
        if (ns.startsWith("sophisticated")) {
            return presentNamespaces.contains("sophisticatedbackpacks") ? "sophisticatedbackpacks" : "sophisticated";
        }
        if (ns.startsWith("yuushya")) {
            return "yuushya";
        }
        if (ns.equals("automobility") || ns.equals("riautomobility") || ns.equals("moremobility")) {
            return "automobility";
        }
        if (ns.equals("vinery") || ns.equals("bakery") || ns.equals("brewery") || ns.equals("meadow")
                || ns.equals("beachparty") || ns.equals("candlelight") || ns.equals("herbalbrews")
                || ns.equals("bloomingnature") || ns.equals("camping") || ns.startsWith("letsdo")) {
            return "letsdo_family";
        }
        if (ns.equals("ae2") || ns.startsWith("ae2") || ns.equals("appmek") || ns.equals("appbot")
                || ns.equals("megacells") || ns.equals("expatternprovider") || ns.equals("extendedae")) {
            return "ae2";
        }
        if (ns.equals("mekanism") || ns.startsWith("mekanism")) {
            return "mekanism";
        }
        if (ns.startsWith("mcw")) {
            return "mcw";
        }
        if (ns.startsWith("ftb")) {
            return "ftb";
        }
        if (ns.startsWith("xaero")) {
            return "xaero";
        }
        if (ns.startsWith("kaleidoscope")) {
            return "kaleidoscope";
        }

        // 2. Dynamic prefix matching: if namespace B starts with "<A>_" where A is another present mod (len >= 4)
        String bestParent = ns;
        for (String candidate : presentNamespaces) {
            if (!candidate.equals(ns) && candidate.length() >= 4
                    && (ns.startsWith(candidate + "_") || ns.startsWith(candidate))) {
                if (bestParent.equals(ns) || candidate.length() < bestParent.length()) {
                    bestParent = candidate;
                }
            }
        }
        return bestParent;
    }

    public static int getCreativeOrderIndex(EssenceEntry entry, @Nullable HolderLookup.Provider registries) {
        ensureBuilt(registries);
        Item item = entry.resolveItem();
        return creativeOrderCache.getOrDefault(item, Integer.MAX_VALUE);
    }

    public static List<EssenceEntry> sortEntries(List<EssenceEntry> entries, SortMode mode, @Nullable HolderLookup.Provider registries) {
        return sortEntries(entries, mode, registries, false);
    }

    /**
     * Returns a sorted copy of the given entries list according to the requested SortMode.
     * When pinEmptyBucketFirst is true (Creative Ultimate Bucket), minecraft:bucket stays pinned at index 0.
     */
    public static List<EssenceEntry> sortEntries(List<EssenceEntry> entries, SortMode mode,
                                                 @Nullable HolderLookup.Provider registries,
                                                 boolean pinEmptyBucketFirst) {
        if (entries.size() <= 1 || mode == SortMode.ADDED_ORDER) {
            return entries;
        }

        // Fast O(1) cached path for the large Survival & Creative Ultimate catalogs!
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
        ResourceLocation bucketId = ResourceLocation.withDefaultNamespace("bucket");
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
                // Precompute O(N) keys so comparator never touches registry or map lookups in O(N log N)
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
                // Precompute O(N) CollationKeys ONCE (~50x faster than Collator.compare in O(N log N)!)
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
