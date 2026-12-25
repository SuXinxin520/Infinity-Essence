package com.infinity.essence.client;

import com.infinity.essence.data.EssenceCatalog;
import com.infinity.essence.data.EssenceCatalog.CreativeCategory;
import com.infinity.essence.data.EssenceCatalog.SortMode;
import com.infinity.essence.data.EssenceCatalog.TabGroup;
import com.infinity.essence.data.EssenceEntry;
import com.infinity.essence.item.FusedEssenceBucketItem;
import com.infinity.essence.network.FusedBucketActionPayload;
import com.infinity.essence.util.EssenceVisuals;
import com.mojang.math.Axis;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 100% vanilla-textured Creative-Inventory-style selection GUI (without bottom hotbar)
 * for Fused & Ultimate Essence Buckets (1.21.1 NeoForge):
 * - Renders directly with vanilla Minecraft Creative Inventory textures & sprites so any
 *   UI resource pack or GUI mod reskins it automatically.
 * - Groups main mod tabs on the top/bottom bars and places their sub-tabs/addons on a
 *   left vertical vanilla tab sidebar paginated via top-right < / > buttons (and mouse wheel).
 * - Right-clicking the Search box clears the query immediately.
 */
public class FusedEssenceScreen extends Screen {

    private static final ResourceLocation CREATIVE_ITEMS_BG =
            ResourceLocation.withDefaultNamespace("textures/gui/container/creative_inventory/tab_items.png");
    private static final ResourceLocation CREATIVE_SEARCH_BG =
            ResourceLocation.withDefaultNamespace("textures/gui/container/creative_inventory/tab_item_search.png");
    private static final ResourceLocation GENERIC_54_BG =
            ResourceLocation.withDefaultNamespace("textures/gui/container/generic_54.png");

    private static final ResourceLocation SCROLLER_SPRITE =
            ResourceLocation.withDefaultNamespace("container/creative_inventory/scroller");
    private static final ResourceLocation SCROLLER_DISABLED_SPRITE =
            ResourceLocation.withDefaultNamespace("container/creative_inventory/scroller_disabled");

    private static final ResourceLocation[] TOP_UNSELECTED_TABS = new ResourceLocation[7];
    private static final ResourceLocation[] TOP_SELECTED_TABS = new ResourceLocation[7];
    private static final ResourceLocation[] BOTTOM_UNSELECTED_TABS = new ResourceLocation[7];
    private static final ResourceLocation[] BOTTOM_SELECTED_TABS = new ResourceLocation[7];

    static {
        for (int i = 0; i < 7; i++) {
            int n = i + 1;
            TOP_UNSELECTED_TABS[i] = ResourceLocation.withDefaultNamespace("container/creative_inventory/tab_top_unselected_" + n);
            TOP_SELECTED_TABS[i] = ResourceLocation.withDefaultNamespace("container/creative_inventory/tab_top_selected_" + n);
            BOTTOM_UNSELECTED_TABS[i] = ResourceLocation.withDefaultNamespace("container/creative_inventory/tab_bottom_unselected_" + n);
            BOTTOM_SELECTED_TABS[i] = ResourceLocation.withDefaultNamespace("container/creative_inventory/tab_bottom_selected_" + n);
        }
    }

    private static final int COLS = 9;
    private static final int ROWS = 5;
    private static final int VISIBLE_SLOTS = COLS * ROWS;
    private static final int SLOT_SIZE = 18;

    private static final int PANEL_W = 195;
    private static final int PANEL_H = 115;

    private static final int GRID_OFFSET_X = 8;
    private static final int GRID_OFFSET_Y = 17;

    private static final int SCROLLBAR_OFFSET_X = 175;
    private static final int SCROLLBAR_OFFSET_Y = 18;
    private static final int SCROLLBAR_W = 12;
    private static final int SCROLLBAR_H = 89;
    private static final int THUMB_H = 15;

    private static final int TAB_W = 26;
    private static final int TAB_H = 28;
    private static final int TAB_TEX_H = 32;
    private static final int TAB_STRIDE = 27;
    private static final int LEFT_TABS_PER_ROW = 5;
    private static final int CATEGORY_TABS_PER_PAGE = LEFT_TABS_PER_ROW * 2;
    private static final int RIGHT_TAB_0_X = 141;
    private static final int RIGHT_TAB_1_X = 169;

    // Left vertical sidebar for grouped sub-tabs / addon tabs
    private static final int SIDEBAR_VISIBLE = 4;
    private static final int SIDEBAR_TAB_H = 26;
    private static final int SIDEBAR_TOP_OFFSET = 6;

    private enum ActiveTabKind {
        CATEGORY,
        FAVORITES,
        SEARCH,
        OPERATOR
    }

    private record MainTab(
            boolean isAll,
            Component title,
            ItemStack icon,
            List<CreativeCategory> subTabs
    ) {
        boolean hasSubTabs() {
            return subTabs.size() > 1;
        }
    }

    private final InteractionHand hand;

    private int leftPos;
    private int topPos;
    private int gridLeft;
    private int gridTop;
    private int scrollX;
    private int scrollY;

    private EditBox searchBox;
    private Button prevTabPageButton;
    private Button nextTabPageButton;
    private Button prevSubTabButton;
    private Button nextSubTabButton;
    private Button sortButton;
    @Nullable
    private Button emptyModeButton;

    private SortMode currentSortMode = SortMode.CREATIVE_TAB;
    private List<EssenceEntry> allOrderedEntries = List.of();
    private List<MainTab> mainTabs = List.of();
    @Nullable
    private CreativeCategory opCategory = null;

    private ActiveTabKind activeTabKind = ActiveTabKind.CATEGORY;
    private int activeMainIndex = 0;
    private int activeSubIndex = 0;
    private int subTabPage = 0;
    private int tabPage = 0;
    private int totalTabPages = 1;

    private List<EssenceEntry> filteredEntries = List.of();
    private Set<ResourceLocation> pouredIds = Set.of();
    private Set<ResourceLocation> favoriteIds = Set.of();
    @Nullable
    private EssenceEntry currentSelected = null;

    private int scrollRow = 0;
    private int maxScrollRow = 0;
    private boolean draggingScrollbar = false;

    public FusedEssenceScreen(InteractionHand hand) {
        super(Component.translatable("screen.infinity_essence.fused.title"));
        this.hand = hand;
    }

    /**
     * Draws a crisp 9-sliced vanilla Minecraft container panel using {@code generic_54.png},
     * ensuring 100% compatibility with UI resource packs & GUI overhaul mods.
     */
    public static void drawVanillaPanel(GuiGraphics g, int x, int y, int w, int h) {
        int b = 7;
        // 4 corners
        g.blit(GENERIC_54_BG, x, y, 0, 0, b, b, 256, 256);
        g.blit(GENERIC_54_BG, x + w - b, y, 176 - b, 0, b, b, 256, 256);
        g.blit(GENERIC_54_BG, x, y + h - b, 0, 222 - b, b, b, 256, 256);
        g.blit(GENERIC_54_BG, x + w - b, y + h - b, 176 - b, 222 - b, b, b, 256, 256);

        // Top & bottom borders (tiled from 162px clean edge strip)
        int innerW = w - b * 2;
        for (int dx = 0; dx < innerW; ) {
            int seg = Math.min(162, innerW - dx);
            g.blit(GENERIC_54_BG, x + b + dx, y, b, 0, seg, b, 256, 256);
            g.blit(GENERIC_54_BG, x + b + dx, y + h - b, b, 222 - b, seg, b, 256, 256);
            dx += seg;
        }

        // Left & right borders (tiled from 208px clean edge strip)
        int innerH = h - b * 2;
        for (int dy = 0; dy < innerH; ) {
            int seg = Math.min(208, innerH - dy);
            g.blit(GENERIC_54_BG, x, y + b + dy, 0, b, b, seg, 256, 256);
            g.blit(GENERIC_54_BG, x + w - b, y + b + dy, 176 - b, b, b, seg, 256, 256);
            dy += seg;
        }

        // Interior background (tiled from clean 160x8 top-header fill of generic_54.png)
        for (int dy = 0; dy < innerH; ) {
            int segH = Math.min(8, innerH - dy);
            for (int dx = 0; dx < innerW; ) {
                int segW = Math.min(160, innerW - dx);
                g.blit(GENERIC_54_BG, x + b + dx, y + b + dy, 8, 8, segW, segH, 256, 256);
                dx += segW;
            }
            dy += segH;
        }
    }

    @Nullable
    private ItemStack getBucketStack() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return null;
        ItemStack stack = mc.player.getItemInHand(hand);
        return stack.getItem() instanceof FusedEssenceBucketItem ? stack : null;
    }

    private boolean isCreativeUltimate(@Nullable ItemStack stack) {
        return stack != null
                && stack.getItem() instanceof FusedEssenceBucketItem fused
                && fused.getTier() == FusedEssenceBucketItem.Tier.ULTIMATE_CREATIVE;
    }

    private boolean shouldShowOperatorTab(@Nullable ItemStack stack) {
        if (!isCreativeUltimate(stack) || opCategory == null) {
            return false;
        }
        return Minecraft.getInstance().options.operatorItemsTab().get();
    }

    @Nullable
    private MainTab getActiveMainTab() {
        if (activeTabKind != ActiveTabKind.CATEGORY || mainTabs.isEmpty()
                || activeMainIndex < 0 || activeMainIndex >= mainTabs.size()) {
            return null;
        }
        return mainTabs.get(activeMainIndex);
    }

    @Override
    protected void init() {
        super.init();

        this.leftPos = (this.width - PANEL_W) / 2;
        this.topPos = (this.height - PANEL_H) / 2 + 12;
        this.gridLeft = this.leftPos + GRID_OFFSET_X;
        this.gridTop = this.topPos + GRID_OFFSET_Y;
        this.scrollX = this.leftPos + SCROLLBAR_OFFSET_X;
        this.scrollY = this.topPos + SCROLLBAR_OFFSET_Y;

        ItemStack stack = getBucketStack();
        if (stack != null) {
            this.currentSortMode = FusedEssenceBucketItem.getSortMode(stack);
        }

        // Main tab pagination directly above top tabs (below colored title)
        int navY = topPos - TAB_H - 19;
        this.prevTabPageButton = Button.builder(Component.literal("<"), btn -> {
            if (tabPage > 0) {
                tabPage--;
                updateNavigationButtons();
            }
        }).bounds(leftPos, navY, 20, 16).build();
        this.addRenderableWidget(this.prevTabPageButton);

        this.nextTabPageButton = Button.builder(Component.literal(">"), btn -> {
            if (tabPage < totalTabPages - 1) {
                tabPage++;
                updateNavigationButtons();
            }
        }).bounds(leftPos + PANEL_W - 20, navY, 20, 16).build();
        this.addRenderableWidget(this.nextTabPageButton);

        // Top-right corner mini buttons to paginate the left addon/sub-tab sidebar
        this.prevSubTabButton = Button.builder(Component.literal("<"), btn -> {
            if (subTabPage > 0) {
                subTabPage--;
                updateNavigationButtons();
            }
        }).bounds(leftPos + 162, topPos + 3, 12, 12).build();
        this.prevSubTabButton.visible = false;
        this.addRenderableWidget(this.prevSubTabButton);

        this.nextSubTabButton = Button.builder(Component.literal(">"), btn -> {
            MainTab mt = getActiveMainTab();
            if (mt != null) {
                int maxSubPage = Math.max(0, (int) Math.ceil((double) mt.subTabs().size() / SIDEBAR_VISIBLE) - 1);
                if (subTabPage < maxSubPage) {
                    subTabPage++;
                    updateNavigationButtons();
                }
            }
        }).bounds(leftPos + 175, topPos + 3, 12, 12).build();
        this.nextSubTabButton.visible = false;
        this.addRenderableWidget(this.nextSubTabButton);

        // Vanilla Creative embedded search box (uses tab_item_search.png's own search frame; never focused on open)
        this.searchBox = new EditBox(this.font, leftPos + 82, topPos + 6, 88, 9,
                Component.translatable("itemGroup.search"));
        this.searchBox.setBordered(false);
        this.searchBox.setTextColor(0xFFFFFF);
        this.searchBox.setMaxLength(50);
        this.searchBox.setResponder(text -> {
            this.scrollRow = 0;
            applyFilter();
        });
        this.searchBox.setVisible(false);
        this.searchBox.setFocused(false);
        this.addRenderableWidget(this.searchBox);

        // Compact vanilla buttons neatly below bottom tabs
        int utilY = topPos + PANEL_H + TAB_H + 5;
        boolean showEmptyModeToggle = stack != null && FusedEssenceBucketItem.isSoulBound(stack);
        if (showEmptyModeToggle) {
            this.sortButton = Button.builder(sortButtonText(), btn -> cycleSortMode())
                    .bounds(leftPos + 4, utilY, 88, 16)
                    .build();
            this.addRenderableWidget(this.sortButton);

            this.emptyModeButton = Button.builder(emptyModeButtonText(stack), btn -> toggleEmptyVoidMode())
                    .bounds(leftPos + PANEL_W - 96, utilY, 92, 16)
                    .build();
            this.addRenderableWidget(this.emptyModeButton);
        } else {
            this.sortButton = Button.builder(sortButtonText(), btn -> cycleSortMode())
                    .bounds(leftPos + (PANEL_W - 96) / 2, utilY, 96, 16)
                    .build();
            this.addRenderableWidget(this.sortButton);
            this.emptyModeButton = null;
        }

        this.setFocused(null);
        this.searchBox.setFocused(false);

        loadEntriesAndTabs(true);
        scrollToSelected();
    }

    private void cycleSortMode() {
        ItemStack stack = getBucketStack();
        boolean allowAdded = stack != null
                && stack.getItem() instanceof FusedEssenceBucketItem fused
                && fused.supportsAddedOrderSort();

        this.currentSortMode = this.currentSortMode.next(allowAdded);
        if (stack != null) {
            FusedEssenceBucketItem.setSortMode(stack, this.currentSortMode);
        }
        PacketDistributor.sendToServer(FusedBucketActionPayload.setSortMode(hand == InteractionHand.MAIN_HAND, this.currentSortMode));
        this.sortButton.setMessage(sortButtonText());
        this.scrollRow = 0;
        loadEntriesAndTabs(false);
    }

    private void toggleEmptyVoidMode() {
        ItemStack stack = getBucketStack();
        if (stack == null || !FusedEssenceBucketItem.isSoulBound(stack)) {
            return;
        }
        FusedEssenceBucketItem.toggleEmptyVoidMode(stack);
        PacketDistributor.sendToServer(FusedBucketActionPayload.toggleEmptyVoidMode(hand == InteractionHand.MAIN_HAND));
        if (this.emptyModeButton != null) {
            this.emptyModeButton.setMessage(emptyModeButtonText(stack));
        }
    }

    private Component sortButtonText() {
        String key = switch (currentSortMode) {
            case CREATIVE_TAB -> "screen.infinity_essence.fused.sort_creative";
            case NAME_ASC -> "screen.infinity_essence.fused.sort_name";
            case ID_ASC -> "screen.infinity_essence.fused.sort_id";
            case ADDED_ORDER -> "screen.infinity_essence.fused.sort_added";
        };
        return Component.translatable("screen.infinity_essence.fused.sort_prefix", Component.translatable(key));
    }

    private Component emptyModeButtonText(@Nullable ItemStack stack) {
        boolean voidMode = stack != null && FusedEssenceBucketItem.isEmptyVoidMode(stack);
        return Component.translatable(voidMode
                ? "screen.infinity_essence.fused.empty_mode_void"
                : "screen.infinity_essence.fused.empty_mode_collect");
    }

    private void loadEntriesAndTabs(boolean rebuildTabs) {
        Minecraft mc = Minecraft.getInstance();
        ItemStack stack = getBucketStack();
        if (stack == null || mc.level == null || !(stack.getItem() instanceof FusedEssenceBucketItem fused)) {
            this.allOrderedEntries = List.of();
            this.mainTabs = List.of();
            this.opCategory = null;
            this.filteredEntries = List.of();
            this.pouredIds = Set.of();
            this.favoriteIds = Set.of();
            this.currentSelected = null;
            this.scrollRow = 0;
            this.maxScrollRow = 0;
            this.totalTabPages = 1;
            this.tabPage = 0;
            updateNavigationButtons();
            return;
        }

        this.allOrderedEntries = fused.getOrderedEntries(stack, mc.level.registryAccess());
        this.currentSelected = fused.getSelectedEntry(stack, mc.level.registryAccess());
        this.pouredIds = FusedEssenceBucketItem.getPouredIds(stack);
        this.favoriteIds = FusedEssenceBucketItem.getFavoriteIds(stack);
        this.opCategory = (fused.getTier() == FusedEssenceBucketItem.Tier.ULTIMATE_CREATIVE)
                ? EssenceCatalog.getOpCategory(mc.level.registryAccess())
                : null;

        if (rebuildTabs || this.mainTabs.isEmpty()) {
            List<MainTab> tabs = new ArrayList<>();
            if (fused.getTier() == FusedEssenceBucketItem.Tier.FUSED) {
                tabs.add(new MainTab(
                        true,
                        Component.translatable("screen.infinity_essence.fused.tab_all"),
                        new ItemStack(Items.CHEST),
                        List.of()
                ));
            }
            List<TabGroup> groups = EssenceCatalog.getGroupedCategoriesForEntries(this.allOrderedEntries, mc.level.registryAccess());
            for (TabGroup group : groups) {
                tabs.add(new MainTab(false, group.title(), group.icon(), group.subTabs()));
            }
            if (tabs.isEmpty()) {
                tabs.add(new MainTab(
                        true,
                        Component.translatable("screen.infinity_essence.fused.tab_all"),
                        new ItemStack(Items.BUCKET),
                        List.of()
                ));
            }
            this.mainTabs = tabs;
            this.totalTabPages = Math.max(1, (int) Math.ceil((double) this.mainTabs.size() / CATEGORY_TABS_PER_PAGE));
            if (this.activeMainIndex >= this.mainTabs.size()) {
                this.activeMainIndex = 0;
                this.activeSubIndex = 0;
                this.subTabPage = 0;
            }
            this.tabPage = Mth.clamp(this.tabPage, 0, this.totalTabPages - 1);
            if (this.activeTabKind == ActiveTabKind.OPERATOR && !shouldShowOperatorTab(stack)) {
                this.activeTabKind = ActiveTabKind.CATEGORY;
            }
        }

        applyFilter();
    }

    private void switchToTab(ActiveTabKind kind, int mainIdx, boolean focusSearchBox) {
        boolean changedMain = (kind != this.activeTabKind) || (kind == ActiveTabKind.CATEGORY && mainIdx != this.activeMainIndex);
        this.activeTabKind = kind;
        if (kind == ActiveTabKind.CATEGORY) {
            this.activeMainIndex = Mth.clamp(mainIdx, 0, Math.max(0, mainTabs.size() - 1));
            if (changedMain) {
                this.activeSubIndex = 0;
                this.subTabPage = 0;
            }
        }
        boolean isSearch = (kind == ActiveTabKind.SEARCH);
        if (this.searchBox != null) {
            this.searchBox.setVisible(isSearch);
            if (isSearch && focusSearchBox) {
                this.searchBox.setFocused(true);
                this.setFocused(this.searchBox);
            } else {
                this.searchBox.setFocused(false);
                if (this.getFocused() == this.searchBox) {
                    this.setFocused(null);
                }
            }
        }
        this.scrollRow = 0;
        applyFilter();
    }

    private void selectSubTab(int subIdx) {
        MainTab mt = getActiveMainTab();
        if (mt == null || subIdx < 0 || subIdx >= mt.subTabs().size()) return;
        this.activeSubIndex = subIdx;
        this.scrollRow = 0;
        applyFilter();
    }

    private void applyFilter() {
        List<EssenceEntry> scoped = entriesForActiveTab();
        if (this.activeTabKind == ActiveTabKind.SEARCH && this.searchBox != null) {
            String query = this.searchBox.getValue().trim().toLowerCase(Locale.ROOT);
            if (!query.isEmpty()) {
                List<EssenceEntry> matched = new ArrayList<>();
                for (EssenceEntry entry : scoped) {
                    String name = entry.getDisplayName().getString().toLowerCase(Locale.ROOT);
                    String id = entry.id().toString().toLowerCase(Locale.ROOT);
                    if (name.contains(query) || id.contains(query)) {
                        matched.add(entry);
                    }
                }
                scoped = matched;
            }
        }
        this.filteredEntries = scoped;

        int totalRows = (int) Math.ceil((double) this.filteredEntries.size() / COLS);
        this.maxScrollRow = Math.max(0, totalRows - ROWS);
        this.scrollRow = Mth.clamp(this.scrollRow, 0, this.maxScrollRow);
        updateNavigationButtons();
    }

    private void setScrollRow(int newRow) {
        this.scrollRow = Mth.clamp(newRow, 0, this.maxScrollRow);
        updateNavigationButtons();
    }

    private List<EssenceEntry> entriesForActiveTab() {
        return switch (activeTabKind) {
            case SEARCH -> allOrderedEntries;
            case FAVORITES -> {
                if (favoriteIds.isEmpty()) yield List.of();
                if (currentSortMode == SortMode.CREATIVE_TAB) {
                    Map<ResourceLocation, EssenceEntry> byCanon = new HashMap<>(allOrderedEntries.size());
                    for (EssenceEntry entry : allOrderedEntries) {
                        byCanon.putIfAbsent(entry.canonicalItemId(), entry);
                    }
                    List<EssenceEntry> favs = new ArrayList<>(favoriteIds.size());
                    for (ResourceLocation favId : favoriteIds) {
                        EssenceEntry matched = byCanon.get(favId);
                        if (matched != null) {
                            favs.add(matched);
                        }
                    }
                    yield favs;
                }
                List<EssenceEntry> favs = new ArrayList<>();
                for (EssenceEntry entry : allOrderedEntries) {
                    if (favoriteIds.contains(entry.canonicalItemId())) {
                        favs.add(entry);
                    }
                }
                yield favs;
            }
            case OPERATOR -> opCategory == null ? List.of() : entriesForCategory(opCategory);
            case CATEGORY -> {
                MainTab mt = getActiveMainTab();
                if (mt == null || mt.isAll() || mt.subTabs().isEmpty()) {
                    yield allOrderedEntries;
                }
                int idx = Mth.clamp(activeSubIndex, 0, mt.subTabs().size() - 1);
                yield entriesForCategory(mt.subTabs().get(idx));
            }
        };
    }

    private List<EssenceEntry> entriesForCategory(CreativeCategory category) {
        if (currentSortMode == SortMode.CREATIVE_TAB) {
            Map<Item, EssenceEntry> byItem = new HashMap<>(allOrderedEntries.size());
            for (EssenceEntry entry : allOrderedEntries) {
                if (entry.isCreativeEmptyMode()) continue;
                Item item = entry.resolveItem();
                if (item != Items.AIR) {
                    byItem.putIfAbsent(item, entry);
                }
            }
            List<EssenceEntry> ordered = new ArrayList<>();
            for (Item item : category.orderedItems()) {
                EssenceEntry entry = byItem.get(item);
                if (entry != null) {
                    ordered.add(entry);
                }
            }
            return ordered;
        }
        Set<Item> allowed = category.items();
        List<EssenceEntry> list = new ArrayList<>();
        for (EssenceEntry entry : allOrderedEntries) {
            if (entry.isCreativeEmptyMode()) continue;
            if (allowed.contains(entry.resolveItem())) {
                list.add(entry);
            }
        }
        return list;
    }

    private Component activeTabTitle() {
        return switch (activeTabKind) {
            case FAVORITES -> Component.translatable("screen.infinity_essence.fused.tab_favorites");
            case SEARCH -> Component.translatable("itemGroup.search");
            case OPERATOR -> opCategory != null ? opCategory.title() : Component.translatable("itemGroup.op");
            case CATEGORY -> {
                MainTab mt = getActiveMainTab();
                if (mt == null) yield Component.translatable("screen.infinity_essence.fused.tab_all");
                if (mt.isAll() || mt.subTabs().isEmpty()) yield mt.title();
                int idx = Mth.clamp(activeSubIndex, 0, mt.subTabs().size() - 1);
                yield (idx == 0) ? mt.title() : mt.subTabs().get(idx).title();
            }
        };
    }

    private void scrollToSelected() {
        if (this.currentSelected == null || this.filteredEntries.isEmpty()) return;
        for (int i = 0; i < this.filteredEntries.size(); i++) {
            if (this.filteredEntries.get(i).sameTarget(this.currentSelected)) {
                setScrollRow(i / COLS);
                return;
            }
        }
    }

    private void updateNavigationButtons() {
        if (this.prevTabPageButton != null) {
            this.prevTabPageButton.active = this.tabPage > 0;
        }
        if (this.nextTabPageButton != null) {
            this.nextTabPageButton.active = this.tabPage < this.totalTabPages - 1;
        }
        MainTab mt = getActiveMainTab();
        boolean showSubNav = (mt != null && mt.subTabs().size() > SIDEBAR_VISIBLE);
        int totalSubPages = showSubNav
                ? Math.max(1, (int) Math.ceil((double) mt.subTabs().size() / SIDEBAR_VISIBLE))
                : 1;
        this.subTabPage = Mth.clamp(this.subTabPage, 0, totalSubPages - 1);
        if (this.prevSubTabButton != null) {
            this.prevSubTabButton.visible = showSubNav;
            this.prevSubTabButton.active = showSubNav && this.subTabPage > 0;
        }
        if (this.nextSubTabButton != null) {
            this.nextSubTabButton.visible = showSubNav;
            this.nextSubTabButton.active = showSubNav && this.subTabPage < totalSubPages - 1;
        }
    }

    // ==================== Vanilla Sprite Tab Rendering ====================

    private void drawTopTab(GuiGraphics g, int x, int spriteCol, boolean active, ItemStack icon, boolean starOverlay) {
        int ty = topPos - TAB_H;
        ResourceLocation sprite = active ? TOP_SELECTED_TABS[spriteCol] : TOP_UNSELECTED_TABS[spriteCol];
        g.blitSprite(sprite, x, ty, TAB_W, TAB_TEX_H);

        if (!icon.isEmpty()) {
            g.renderItem(icon, x + 5, active ? (ty + 8) : (ty + 7));
        }
        if (starOverlay) {
            g.pose().pushPose();
            g.pose().translate(0, 0, 220);
            g.drawString(this.font, "★", x + 16, active ? (ty + 15) : (ty + 14), 0xFFFFD700, true);
            g.pose().popPose();
        }
    }

    private void drawBottomTab(GuiGraphics g, int x, int spriteCol, boolean active, ItemStack icon) {
        int by = topPos + PANEL_H - 4;
        ResourceLocation sprite = active ? BOTTOM_SELECTED_TABS[spriteCol] : BOTTOM_UNSELECTED_TABS[spriteCol];
        g.blitSprite(sprite, x, by, TAB_W, TAB_TEX_H);

        if (!icon.isEmpty()) {
            g.renderItem(icon, x + 5, active ? (by + 9) : (by + 8));
        }
    }

    /**
     * Draws a left-side vertical sub-tab by rotating the vanilla Creative top-tab sprite 90° CCW,
     * preserving 100% native resource-pack compatibility!
     */
    private void drawLeftSubTab(GuiGraphics g, int row, boolean active, ItemStack icon) {
        int ly = topPos + SIDEBAR_TOP_OFFSET + row * SIDEBAR_TAB_H;
        int lx = leftPos - TAB_H;
        ResourceLocation sprite = active ? TOP_SELECTED_TABS[1] : TOP_UNSELECTED_TABS[1];

        g.pose().pushPose();
        g.pose().translate(lx, ly + TAB_W, 0);
        g.pose().mulPose(Axis.ZP.rotationDegrees(-90.0f));
        g.blitSprite(sprite, 0, 0, TAB_W, TAB_TEX_H);
        g.pose().popPose();

        if (!icon.isEmpty()) {
            g.renderItem(icon, active ? (lx + 8) : (lx + 6), ly + 5);
        }
    }

    private void renderAllTabs(GuiGraphics g, boolean activePass, @Nullable ItemStack bucketStack) {
        int pageBase = tabPage * CATEGORY_TABS_PER_PAGE;

        // Top-left 5 main tabs
        for (int col = 0; col < LEFT_TABS_PER_ROW; col++) {
            int idx = pageBase + col;
            if (idx >= mainTabs.size()) break;
            boolean active = (activeTabKind == ActiveTabKind.CATEGORY && activeMainIndex == idx);
            if (active != activePass) continue;
            MainTab tab = mainTabs.get(idx);
            drawTopTab(g, leftPos + col * TAB_STRIDE, col, active, tab.icon(), false);
        }

        // Top-right 2 fixed tabs: Favorites (col 5) & Search (col 6)
        boolean favActive = (activeTabKind == ActiveTabKind.FAVORITES);
        if (favActive == activePass) {
            drawTopTab(g, leftPos + RIGHT_TAB_0_X, 5, favActive, new ItemStack(Items.NETHER_STAR), true);
        }
        boolean searchActive = (activeTabKind == ActiveTabKind.SEARCH);
        if (searchActive == activePass) {
            drawTopTab(g, leftPos + RIGHT_TAB_1_X, 6, searchActive, new ItemStack(Items.COMPASS), false);
        }

        // Bottom-left 5 main tabs
        for (int col = 0; col < LEFT_TABS_PER_ROW; col++) {
            int idx = pageBase + LEFT_TABS_PER_ROW + col;
            if (idx >= mainTabs.size()) break;
            boolean active = (activeTabKind == ActiveTabKind.CATEGORY && activeMainIndex == idx);
            if (active != activePass) continue;
            MainTab tab = mainTabs.get(idx);
            drawBottomTab(g, leftPos + col * TAB_STRIDE, col, active, tab.icon());
        }

        // Bottom-right 2 fixed tabs: Operator Utilities (conditional) & Survival Inventory
        if (shouldShowOperatorTab(bucketStack)) {
            boolean opActive = (activeTabKind == ActiveTabKind.OPERATOR);
            if (opActive == activePass) {
                ItemStack opIcon = opCategory != null && !opCategory.icon().isEmpty()
                        ? opCategory.icon()
                        : new ItemStack(Items.COMMAND_BLOCK);
                drawBottomTab(g, leftPos + RIGHT_TAB_0_X, 5, opActive, opIcon);
            }
        }
        if (!activePass) {
            drawBottomTab(g, leftPos + RIGHT_TAB_1_X, 6, false, new ItemStack(Items.CHEST));
        }

        // Left vertical sidebar sub-tabs (shown when active main tab has >= 2 sub-tabs)
        MainTab activeMain = getActiveMainTab();
        if (activeMain != null && activeMain.hasSubTabs()) {
            int subStart = subTabPage * SIDEBAR_VISIBLE;
            for (int row = 0; row < SIDEBAR_VISIBLE; row++) {
                int sIdx = subStart + row;
                if (sIdx >= activeMain.subTabs().size()) break;
                boolean subActive = (sIdx == activeSubIndex);
                if (subActive != activePass) continue;
                CreativeCategory sub = activeMain.subTabs().get(sIdx);
                drawLeftSubTab(g, row, subActive, sIdx == 0 ? activeMain.icon() : sub.icon());
            }
        }
    }

    private void renderVanillaCreativePanel(GuiGraphics g) {
        ResourceLocation bg = (activeTabKind == ActiveTabKind.SEARCH) ? CREATIVE_SEARCH_BG : CREATIVE_ITEMS_BG;
        // Top 109px: panel header, 9x5 slots, and scrollbar groove (excludes bottom hotbar!)
        g.blit(bg, leftPos, topPos, 0, 0, PANEL_W, 109, 256, 256);
        // Bottom 6px frame cap from y=130..136 of the vanilla texture
        g.blit(bg, leftPos, topPos + 109, 0, 130, PANEL_W, 6, 256, 256);
        // Cleanly close the bottom lip of the scrollbar track at y=108 using the texture's own track bottom
        g.blit(bg, leftPos + 174, topPos + 108, 174, 129, 14, 2, 256, 256);
    }

    private void renderCreativeScrollbar(GuiGraphics g) {
        int trackSpan = SCROLLBAR_H - THUMB_H;
        float progress = maxScrollRow > 0 ? ((float) scrollRow / (float) maxScrollRow) : 0.0f;
        int thumbY = scrollY + Math.round(progress * trackSpan);
        g.blitSprite(maxScrollRow > 0 ? SCROLLER_SPRITE : SCROLLER_DISABLED_SPRITE,
                scrollX, thumbY, SCROLLBAR_W, THUMB_H);
    }

    @Override
    public void renderBackground(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        guiGraphics.fill(0, 0, this.width, this.height, 0x80101010);
        ItemStack stack = getBucketStack();
        renderAllTabs(guiGraphics, false, stack);
        renderVanillaCreativePanel(guiGraphics);
        renderAllTabs(guiGraphics, true, stack);
    }

    private void updateScrollFromMouseY(double mouseY) {
        if (maxScrollRow <= 0) {
            setScrollRow(0);
            return;
        }
        double trackTop = scrollY + THUMB_H / 2.0;
        double trackSpan = Math.max(1.0, SCROLLBAR_H - THUMB_H);
        double ratio = Mth.clamp((mouseY - trackTop) / trackSpan, 0.0, 1.0);
        setScrollRow((int) Math.round(ratio * maxScrollRow));
    }

    private boolean isOverScrollbar(double mouseX, double mouseY) {
        return mouseX >= scrollX - 1 && mouseX < scrollX + SCROLLBAR_W + 1
                && mouseY >= scrollY - 1 && mouseY < scrollY + SCROLLBAR_H + 1;
    }

    private boolean isOverLeftSidebar(double mouseX, double mouseY) {
        MainTab mt = getActiveMainTab();
        if (mt == null || !mt.hasSubTabs()) return false;
        return mouseX >= leftPos - TAB_H && mouseX < leftPos
                && mouseY >= topPos + SIDEBAR_TOP_OFFSET
                && mouseY < topPos + SIDEBAR_TOP_OFFSET + SIDEBAR_VISIBLE * SIDEBAR_TAB_H;
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        super.render(guiGraphics, mouseX, mouseY, partialTick);

        ItemStack bucketStack = getBucketStack();
        FusedEssenceBucketItem fusedItem = (bucketStack != null && bucketStack.getItem() instanceof FusedEssenceBucketItem f) ? f : null;

        // 1. Colored title at the very top (above pagination bar and top tabs)
        String rawTitle = bucketStack != null
                ? Component.translatable(bucketStack.getDescriptionId()).getString()
                : this.title.getString();
        guiGraphics.drawCenteredString(this.font, EssenceVisuals.styledName(rawTitle),
                leftPos + PANEL_W / 2, topPos - TAB_H - 33, 0xFFFFFF);

        // 2. Main tab page counter centered between < and >
        String tabPageText = (tabPage + 1) + " / " + totalTabPages;
        guiGraphics.drawCenteredString(this.font, Component.literal(tabPageText),
                leftPos + PANEL_W / 2, topPos - TAB_H - 15, 0xFFFFFF);

        // 3. Active tab title inside panel header (trimmed cleanly if sidebar pagination buttons are visible)
        String headerTitle = activeTabTitle().getString();
        MainTab activeMain = getActiveMainTab();
        int maxTitleW = (activeTabKind == ActiveTabKind.SEARCH) ? 70
                : (activeMain != null && activeMain.subTabs().size() > SIDEBAR_VISIBLE ? 148 : 176);
        if (this.font.width(headerTitle) > maxTitleW) {
            headerTitle = this.font.plainSubstrByWidth(headerTitle, Math.max(16, maxTitleW - this.font.width("…"))) + "…";
        }
        guiGraphics.drawString(this.font, headerTitle, leftPos + 8, topPos + 6, 0xFF404040, false);

        // 4. 9x5 item icons & overlays directly inside vanilla tab_items.png slots
        Minecraft mc = Minecraft.getInstance();
        int startIdx = scrollRow * COLS;
        int endIdx = Math.min(filteredEntries.size(), startIdx + VISIBLE_SLOTS);
        EssenceEntry hoveredEntry = null;
        boolean hoveredPoured = false;
        boolean hoveredFav = false;

        for (int slot = 0; slot < VISIBLE_SLOTS; slot++) {
            int entryIdx = startIdx + slot;
            if (entryIdx >= endIdx) break;
            int col = slot % COLS;
            int row = slot / COLS;
            int sx = gridLeft + col * SLOT_SIZE;
            int sy = gridTop + row * SLOT_SIZE;

            EssenceEntry entry = filteredEntries.get(entryIdx);
            boolean isEmptyModeEntry = fusedItem != null && fusedItem.isCreativeEmptyBucketEntry(entry);
            boolean isPoured = !isEmptyModeEntry && pouredIds.contains(entry.canonicalItemId());
            boolean isFav = favoriteIds.contains(entry.canonicalItemId());
            boolean isSelected = currentSelected != null && currentSelected.sameTarget(entry);
            boolean isHovered = mouseX >= sx && mouseX < sx + SLOT_SIZE && mouseY >= sy && mouseY < sy + SLOT_SIZE;

            if (isSelected) {
                guiGraphics.fill(sx + 1, sy + 1, sx + SLOT_SIZE - 1, sy + SLOT_SIZE - 1, 0x7045B845);
            }

            ItemStack icon = entry.toDisplayStack(mc.level != null ? mc.level.registryAccess() : null);
            if (!icon.isEmpty()) {
                guiGraphics.renderItem(icon, sx + 1, sy + 1);
            }

            if (isPoured) {
                guiGraphics.pose().pushPose();
                guiGraphics.pose().translate(0, 0, 200);
                guiGraphics.fill(sx + 1, sy + 1, sx + SLOT_SIZE - 1, sy + SLOT_SIZE - 1, 0x90444444);
                guiGraphics.drawString(this.font, "✓", sx + 10, sy + 9, 0xFFE8FFE8, true);
                guiGraphics.pose().popPose();
            }

            if (isFav) {
                guiGraphics.pose().pushPose();
                guiGraphics.pose().translate(0, 0, 215);
                guiGraphics.drawString(this.font, "★", sx + 1, sy, 0xFFFFD700, true);
                guiGraphics.pose().popPose();
            }

            if (isHovered) {
                guiGraphics.pose().pushPose();
                guiGraphics.pose().translate(0, 0, 250);
                guiGraphics.fill(sx + 1, sy + 1, sx + SLOT_SIZE - 1, sy + SLOT_SIZE - 1, 0x80FFFFFF);
                guiGraphics.pose().popPose();
                hoveredEntry = entry;
                hoveredPoured = isPoured;
                hoveredFav = isFav;
            }
        }

        // 5. Vanilla scrollbar thumb
        renderCreativeScrollbar(guiGraphics);

        if (filteredEntries.isEmpty()) {
            String emptyKey = (activeTabKind == ActiveTabKind.FAVORITES)
                    ? "screen.infinity_essence.fused.empty_favorites"
                    : "screen.infinity_essence.fused.empty_search";
            String emptyText = Component.translatable(emptyKey).getString();
            int ew = this.font.width(emptyText);
            guiGraphics.drawString(this.font, emptyText, gridLeft + (COLS * SLOT_SIZE - ew) / 2, gridTop + 40, 0xFF555555, false);
        }

        // 6. Hovered tab tooltip (top, bottom, and left sidebar!)
        List<Component> tabTooltip = getHoveredTabTooltip(mouseX, mouseY, bucketStack);
        if (tabTooltip != null) {
            guiGraphics.renderComponentTooltip(this.font, tabTooltip, mouseX, mouseY);
            return;
        }

        // 7. Hovered slot tooltip
        if (hoveredEntry != null) {
            boolean isEmptyModeEntry = fusedItem != null && fusedItem.isCreativeEmptyBucketEntry(hoveredEntry);
            List<Component> lines = new ArrayList<>();
            if (isEmptyModeEntry) {
                lines.add(EssenceVisuals.styledName(Component.translatable("item.infinity_essence.creative_empty_mode").getString()));
                boolean voidMode = bucketStack != null && FusedEssenceBucketItem.isEmptyVoidMode(bucketStack);
                lines.add(Component.translatable(voidMode
                        ? "screen.infinity_essence.fused.empty_bucket_desc_void"
                        : "screen.infinity_essence.fused.empty_bucket_desc").withStyle(ChatFormatting.AQUA));
            } else {
                lines.add(EssenceVisuals.styledName(hoveredEntry.getDisplayName().getString()));
                lines.add(Component.literal(hoveredEntry.id().toString()).withStyle(ChatFormatting.DARK_GRAY));
            }
            if (hoveredFav) {
                lines.add(Component.translatable("screen.infinity_essence.fused.favorited_tag").withStyle(ChatFormatting.GOLD));
            }
            if (hoveredPoured) {
                lines.add(Component.translatable("screen.infinity_essence.fused.poured_tag").withStyle(ChatFormatting.GRAY));
            }
            if (currentSelected != null && currentSelected.sameTarget(hoveredEntry)) {
                lines.add(Component.translatable("screen.infinity_essence.fused.selected_tag").withStyle(ChatFormatting.GREEN));
            } else {
                lines.add(Component.translatable("screen.infinity_essence.fused.click_to_select").withStyle(ChatFormatting.GRAY));
            }
            lines.add(Component.translatable(hoveredFav
                    ? "screen.infinity_essence.fused.right_click_unfav"
                    : "screen.infinity_essence.fused.right_click_fav").withStyle(ChatFormatting.DARK_GRAY));
            guiGraphics.renderComponentTooltip(this.font, lines, mouseX, mouseY);
        }
    }

    @Nullable
    private List<Component> getHoveredTabTooltip(double mouseX, double mouseY, @Nullable ItemStack bucketStack) {
        int pageBase = tabPage * CATEGORY_TABS_PER_PAGE;

        // Left vertical sidebar hover
        MainTab activeMain = getActiveMainTab();
        if (activeMain != null && activeMain.hasSubTabs()
                && mouseX >= leftPos - TAB_H && mouseX < leftPos) {
            int subStart = subTabPage * SIDEBAR_VISIBLE;
            for (int row = 0; row < SIDEBAR_VISIBLE; row++) {
                int sIdx = subStart + row;
                if (sIdx >= activeMain.subTabs().size()) break;
                int ly = topPos + SIDEBAR_TOP_OFFSET + row * SIDEBAR_TAB_H;
                if (mouseY >= ly && mouseY < ly + SIDEBAR_TAB_H) {
                    CreativeCategory sub = activeMain.subTabs().get(sIdx);
                    return List.of(sIdx == 0 ? activeMain.title() : sub.title());
                }
            }
        }

        // Top row hover
        if (mouseY >= topPos - TAB_H && mouseY < topPos) {
            for (int col = 0; col < LEFT_TABS_PER_ROW; col++) {
                int idx = pageBase + col;
                if (idx >= mainTabs.size()) break;
                int tx = leftPos + col * TAB_STRIDE;
                if (mouseX >= tx && mouseX < tx + TAB_W) {
                    MainTab mt = mainTabs.get(idx);
                    if (mt.hasSubTabs()) {
                        return List.of(mt.title(),
                                Component.translatable("screen.infinity_essence.fused.group_subtabs_hint", mt.subTabs().size())
                                        .withStyle(ChatFormatting.GRAY));
                    }
                    return List.of(mt.title());
                }
            }
            if (mouseX >= leftPos + RIGHT_TAB_0_X && mouseX < leftPos + RIGHT_TAB_0_X + TAB_W) {
                return List.of(
                        Component.translatable("screen.infinity_essence.fused.tab_favorites").withStyle(ChatFormatting.GOLD),
                        Component.translatable("screen.infinity_essence.fused.fav_tooltip_hint").withStyle(ChatFormatting.GRAY)
                );
            }
            if (mouseX >= leftPos + RIGHT_TAB_1_X && mouseX < leftPos + RIGHT_TAB_1_X + TAB_W) {
                return List.of(
                        Component.translatable("itemGroup.search"),
                        Component.translatable("screen.infinity_essence.fused.search_right_click_clear").withStyle(ChatFormatting.GRAY)
                );
            }
        }

        // Bottom row hover
        int panelBottom = topPos + PANEL_H;
        if (mouseY >= panelBottom && mouseY < panelBottom + TAB_H) {
            for (int col = 0; col < LEFT_TABS_PER_ROW; col++) {
                int idx = pageBase + LEFT_TABS_PER_ROW + col;
                if (idx >= mainTabs.size()) break;
                int tx = leftPos + col * TAB_STRIDE;
                if (mouseX >= tx && mouseX < tx + TAB_W) {
                    MainTab mt = mainTabs.get(idx);
                    if (mt.hasSubTabs()) {
                        return List.of(mt.title(),
                                Component.translatable("screen.infinity_essence.fused.group_subtabs_hint", mt.subTabs().size())
                                        .withStyle(ChatFormatting.GRAY));
                    }
                    return List.of(mt.title());
                }
            }
            if (shouldShowOperatorTab(bucketStack)
                    && mouseX >= leftPos + RIGHT_TAB_0_X && mouseX < leftPos + RIGHT_TAB_0_X + TAB_W) {
                return List.of(opCategory != null ? opCategory.title() : Component.translatable("itemGroup.op"));
            }
            if (mouseX >= leftPos + RIGHT_TAB_1_X && mouseX < leftPos + RIGHT_TAB_1_X + TAB_W) {
                return List.of(Component.translatable("itemGroup.inventory"));
            }
        }
        return null;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        // Right-click on Search box => immediately clear query!
        if (button == 1 && this.searchBox != null && this.searchBox.isVisible()
                && mouseX >= leftPos + 80 && mouseX < leftPos + 172 && mouseY >= topPos + 4 && mouseY < topPos + 16) {
            if (!this.searchBox.getValue().isEmpty()) {
                this.searchBox.setValue("");
                this.scrollRow = 0;
                applyFilter();
                playClick();
            }
            this.searchBox.setFocused(true);
            this.setFocused(this.searchBox);
            return true;
        }

        if (this.searchBox != null && (!this.searchBox.isVisible() || !this.searchBox.isMouseOver(mouseX, mouseY))) {
            this.searchBox.setFocused(false);
        }

        if (button == 0 && isOverScrollbar(mouseX, mouseY)) {
            this.draggingScrollbar = true;
            updateScrollFromMouseY(mouseY);
            return true;
        }

        ItemStack bucketStack = getBucketStack();
        int pageBase = tabPage * CATEGORY_TABS_PER_PAGE;

        // Left vertical sidebar click
        MainTab activeMain = getActiveMainTab();
        if (button == 0 && activeMain != null && activeMain.hasSubTabs()
                && mouseX >= leftPos - TAB_H && mouseX < leftPos) {
            int subStart = subTabPage * SIDEBAR_VISIBLE;
            for (int row = 0; row < SIDEBAR_VISIBLE; row++) {
                int sIdx = subStart + row;
                if (sIdx >= activeMain.subTabs().size()) break;
                int ly = topPos + SIDEBAR_TOP_OFFSET + row * SIDEBAR_TAB_H;
                if (mouseY >= ly && mouseY < ly + SIDEBAR_TAB_H) {
                    selectSubTab(sIdx);
                    playClick();
                    return true;
                }
            }
        }

        // Top tabs click
        if (button == 0 && mouseY >= topPos - TAB_H && mouseY < topPos) {
            for (int col = 0; col < LEFT_TABS_PER_ROW; col++) {
                int idx = pageBase + col;
                if (idx >= mainTabs.size()) break;
                int tx = leftPos + col * TAB_STRIDE;
                if (mouseX >= tx && mouseX < tx + TAB_W) {
                    switchToTab(ActiveTabKind.CATEGORY, idx, false);
                    playClick();
                    return true;
                }
            }
            if (mouseX >= leftPos + RIGHT_TAB_0_X && mouseX < leftPos + RIGHT_TAB_0_X + TAB_W) {
                switchToTab(ActiveTabKind.FAVORITES, activeMainIndex, false);
                playClick();
                return true;
            }
            if (mouseX >= leftPos + RIGHT_TAB_1_X && mouseX < leftPos + RIGHT_TAB_1_X + TAB_W) {
                switchToTab(ActiveTabKind.SEARCH, activeMainIndex, true);
                playClick();
                return true;
            }
        }

        // Bottom tabs click
        int panelBottom = topPos + PANEL_H;
        if (button == 0 && mouseY >= panelBottom && mouseY < panelBottom + TAB_H) {
            for (int col = 0; col < LEFT_TABS_PER_ROW; col++) {
                int idx = pageBase + LEFT_TABS_PER_ROW + col;
                if (idx >= mainTabs.size()) break;
                int tx = leftPos + col * TAB_STRIDE;
                if (mouseX >= tx && mouseX < tx + TAB_W) {
                    switchToTab(ActiveTabKind.CATEGORY, idx, false);
                    playClick();
                    return true;
                }
            }
            if (shouldShowOperatorTab(bucketStack)
                    && mouseX >= leftPos + RIGHT_TAB_0_X && mouseX < leftPos + RIGHT_TAB_0_X + TAB_W) {
                switchToTab(ActiveTabKind.OPERATOR, activeMainIndex, false);
                playClick();
                return true;
            }
            if (mouseX >= leftPos + RIGHT_TAB_1_X && mouseX < leftPos + RIGHT_TAB_1_X + TAB_W) {
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null) {
                    playClick();
                    mc.setScreen(new InventoryScreen(mc.player));
                }
                return true;
            }
        }

        // Grid slots click
        if (button == 0 || button == 1) {
            int startIdx = scrollRow * COLS;
            int endIdx = Math.min(filteredEntries.size(), startIdx + VISIBLE_SLOTS);
            for (int slot = 0; slot < VISIBLE_SLOTS; slot++) {
                int entryIdx = startIdx + slot;
                if (entryIdx >= endIdx) break;
                int col = slot % COLS;
                int row = slot / COLS;
                int sx = gridLeft + col * SLOT_SIZE;
                int sy = gridTop + row * SLOT_SIZE;
                if (mouseX >= sx && mouseX < sx + SLOT_SIZE && mouseY >= sy && mouseY < sy + SLOT_SIZE) {
                    EssenceEntry chosen = filteredEntries.get(entryIdx);
                    if (button == 0) {
                        PacketDistributor.sendToServer(FusedBucketActionPayload.select(hand == InteractionHand.MAIN_HAND, chosen));
                        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.AMETHYST_BLOCK_CHIME, 1.25f));
                        this.onClose();
                        return true;
                    } else if (bucketStack != null) {
                        boolean nowFav = FusedEssenceBucketItem.toggleFavorite(bucketStack, chosen.canonicalItemId());
                        this.favoriteIds = FusedEssenceBucketItem.getFavoriteIds(bucketStack);
                        PacketDistributor.sendToServer(FusedBucketActionPayload.toggleFavorite(
                                hand == InteractionHand.MAIN_HAND, chosen.canonicalItemId()));
                        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(
                                SoundEvents.AMETHYST_BLOCK_CHIME, nowFav ? 1.45f : 0.85f));
                        applyFilter();
                        return true;
                    }
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private void playClick() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (this.draggingScrollbar && button == 0) {
            updateScrollFromMouseY(mouseY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && this.draggingScrollbar) {
            this.draggingScrollbar = false;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY != 0.0 && isOverLeftSidebar(mouseX, mouseY)) {
            MainTab mt = getActiveMainTab();
            if (mt != null && mt.subTabs().size() > SIDEBAR_VISIBLE) {
                int maxSubPage = Math.max(0, (int) Math.ceil((double) mt.subTabs().size() / SIDEBAR_VISIBLE) - 1);
                int nextPage = Mth.clamp(this.subTabPage + (scrollY > 0 ? -1 : 1), 0, maxSubPage);
                if (nextPage != this.subTabPage) {
                    this.subTabPage = nextPage;
                    updateNavigationButtons();
                }
                return true;
            }
        }
        if (maxScrollRow > 0 && scrollY != 0.0) {
            int step = Screen.hasShiftDown() ? ROWS : 1;
            setScrollRow(this.scrollRow + (scrollY > 0 ? -step : step));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if ((this.searchBox == null || !this.searchBox.isFocused())
                && Minecraft.getInstance().options.keyInventory.matches(keyCode, scanCode)) {
            this.onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
