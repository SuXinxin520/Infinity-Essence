package com.infinity.essence.client;

import com.infinity.essence.data.EssenceCatalog;
import com.infinity.essence.data.EssenceCatalog.CreativeCategory;
import com.infinity.essence.data.EssenceCatalog.SortMode;
import com.infinity.essence.data.EssenceEntry;
import com.infinity.essence.item.FusedEssenceBucketItem;
import com.infinity.essence.network.FusedBucketActionPayload;
import com.infinity.essence.util.EssenceVisuals;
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
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Authentic vanilla Creative-Inventory-style selection GUI (without bottom player hotbar)
 * for Fused & Ultimate Essence Buckets:
 * - Exact 195x115 Creative panel with 9x5 18x18 slots & 14x90 draggable Creative scrollbar.
 * - Top & Bottom Creative tab rows (5 category tabs on left of each row = 10 per page).
 * - Above top tabs: pagination controls + page indicator; above that: colored title.
 * - Top-right 2 fixed tabs: Favorites & Search Items.
 * - Bottom-right 2 fixed tabs: Operator Utilities (Creative Ultimate only & only when vanilla
 *   Operator Items Tab option is enabled) & Survival Inventory (opens native InventoryScreen).
 */
public class FusedEssenceScreen extends Screen {

    private static final int COLS = 9;
    private static final int ROWS = 5;
    private static final int VISIBLE_SLOTS = COLS * ROWS;
    private static final int SLOT_SIZE = 18;

    // Exact vanilla Creative Inventory width (195), height without bottom hotbar (115)
    private static final int PANEL_W = 195;
    private static final int PANEL_H = 115;

    private static final int GRID_OFFSET_X = 8;
    private static final int GRID_OFFSET_Y = 17;

    private static final int SCROLLBAR_OFFSET_X = 174;
    private static final int SCROLLBAR_W = 14;
    private static final int SCROLLBAR_H = ROWS * SLOT_SIZE; // 90
    private static final int THUMB_H = 15;

    private static final int TAB_W = 26;
    private static final int TAB_H = 28; // visible protrusion outside panel
    private static final int TAB_STRIDE = 27;
    private static final int LEFT_TABS_PER_ROW = 5;
    private static final int CATEGORY_TABS_PER_PAGE = LEFT_TABS_PER_ROW * 2; // 10 per page (5 top + 5 bottom)
    private static final int RIGHT_TAB_0_X = 141; // col 5 (Favorites / Operator Utilities)
    private static final int RIGHT_TAB_1_X = 169; // col 6 (Search / Survival Inventory)

    private enum ActiveTabKind {
        CATEGORY,
        FAVORITES,
        SEARCH,
        OPERATOR
    }

    private record CategoryTab(
            boolean isAll,
            Component title,
            ItemStack icon,
            @Nullable CreativeCategory creativeCategory
    ) {}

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
    private Button sortButton;
    @Nullable
    private Button emptyModeButton;

    private SortMode currentSortMode = SortMode.CREATIVE_TAB;
    private List<EssenceEntry> allOrderedEntries = List.of();
    private List<CategoryTab> categoryTabs = List.of();
    @Nullable
    private CreativeCategory opCategory = null;

    private ActiveTabKind activeTabKind = ActiveTabKind.CATEGORY;
    private int activeCategoryIndex = 0;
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
        Minecraft mc = Minecraft.getInstance();
        return mc.options.operatorItemsTab().get();
    }

    @Override
    protected void init() {
        super.init();

        this.leftPos = (this.width - PANEL_W) / 2;
        this.topPos = (this.height - PANEL_H) / 2 + 12;
        this.gridLeft = this.leftPos + GRID_OFFSET_X;
        this.gridTop = this.topPos + GRID_OFFSET_Y;
        this.scrollX = this.leftPos + SCROLLBAR_OFFSET_X;
        this.scrollY = this.gridTop;

        ItemStack stack = getBucketStack();
        if (stack != null) {
            this.currentSortMode = FusedEssenceBucketItem.getSortMode(stack);
        }

        // Tab pagination buttons directly above top tabs (below colored title)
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

        // Vanilla Creative-style embedded search box (only shown when Search tab is active; NEVER focused on open)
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

        // Compact utility controls cleanly below bottom tabs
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
            this.categoryTabs = List.of();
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

        if (rebuildTabs || this.categoryTabs.isEmpty()) {
            List<CategoryTab> tabs = new ArrayList<>();
            if (fused.getTier() == FusedEssenceBucketItem.Tier.FUSED) {
                tabs.add(new CategoryTab(
                        true,
                        Component.translatable("screen.infinity_essence.fused.tab_all"),
                        new ItemStack(Items.CHEST),
                        null
                ));
            }
            List<CreativeCategory> creativeCats = EssenceCatalog.getCategoriesForEntries(this.allOrderedEntries, mc.level.registryAccess());
            for (CreativeCategory cat : creativeCats) {
                tabs.add(new CategoryTab(false, cat.title(), cat.icon(), cat));
            }
            if (tabs.isEmpty()) {
                tabs.add(new CategoryTab(
                        true,
                        Component.translatable("screen.infinity_essence.fused.tab_all"),
                        new ItemStack(Items.BUCKET),
                        null
                ));
            }
            this.categoryTabs = tabs;
            this.totalTabPages = Math.max(1, (int) Math.ceil((double) this.categoryTabs.size() / CATEGORY_TABS_PER_PAGE));
            if (this.activeCategoryIndex >= this.categoryTabs.size()) {
                this.activeCategoryIndex = 0;
            }
            this.tabPage = Mth.clamp(this.tabPage, 0, this.totalTabPages - 1);
            if (this.activeTabKind == ActiveTabKind.OPERATOR && !shouldShowOperatorTab(stack)) {
                this.activeTabKind = ActiveTabKind.CATEGORY;
            }
        }

        applyFilter();
    }

    private void switchToTab(ActiveTabKind kind, int categoryIdx, boolean focusSearchBox) {
        this.activeTabKind = kind;
        if (kind == ActiveTabKind.CATEGORY) {
            this.activeCategoryIndex = Mth.clamp(categoryIdx, 0, Math.max(0, categoryTabs.size() - 1));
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
                if (favoriteIds.isEmpty()) {
                    yield List.of();
                }
                List<EssenceEntry> favs = new ArrayList<>();
                for (EssenceEntry entry : allOrderedEntries) {
                    if (favoriteIds.contains(entry.canonicalItemId())) {
                        favs.add(entry);
                    }
                }
                yield favs;
            }
            case OPERATOR -> {
                if (opCategory == null) {
                    yield List.of();
                }
                List<EssenceEntry> list = new ArrayList<>();
                for (EssenceEntry entry : allOrderedEntries) {
                    if (opCategory.items().contains(entry.resolveItem())) {
                        list.add(entry);
                    }
                }
                yield list;
            }
            case CATEGORY -> {
                if (categoryTabs.isEmpty() || activeCategoryIndex < 0 || activeCategoryIndex >= categoryTabs.size()) {
                    yield allOrderedEntries;
                }
                CategoryTab tab = categoryTabs.get(activeCategoryIndex);
                if (tab.isAll() || tab.creativeCategory() == null) {
                    yield allOrderedEntries;
                }
                Set<Item> allowed = tab.creativeCategory().items();
                List<EssenceEntry> list = new ArrayList<>();
                for (EssenceEntry entry : allOrderedEntries) {
                    if (allowed.contains(entry.resolveItem())) {
                        list.add(entry);
                    }
                }
                yield list;
            }
        };
    }

    private Component activeTabTitle() {
        return switch (activeTabKind) {
            case FAVORITES -> Component.translatable("screen.infinity_essence.fused.tab_favorites");
            case SEARCH -> Component.translatable("itemGroup.search");
            case OPERATOR -> opCategory != null ? opCategory.title() : Component.translatable("itemGroup.op");
            case CATEGORY -> {
                if (!categoryTabs.isEmpty() && activeCategoryIndex >= 0 && activeCategoryIndex < categoryTabs.size()) {
                    yield categoryTabs.get(activeCategoryIndex).title();
                }
                yield Component.translatable("screen.infinity_essence.fused.tab_all");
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
    }

    // ==================== Tab Rendering (Top & Bottom Creative Inventory Tabs) ====================

    private void drawTopTab(GuiGraphics g, int x, boolean active, ItemStack icon, boolean starOverlay) {
        int ty = active ? (topPos - TAB_H) : (topPos - TAB_H + 2);
        int th = active ? (TAB_H + 4) : (TAB_H - 2);

        if (active) {
            // Outer black border (top + sides, open at bottom to merge seamlessly into panel)
            g.fill(x + 1, ty, x + TAB_W - 1, ty + 1, 0xFF000000);
            g.fill(x, ty + 1, x + 1, topPos + 2, 0xFF000000);
            g.fill(x + TAB_W - 1, ty + 1, x + TAB_W, topPos + 2, 0xFF000000);
            // Main body overlapping panel top border
            g.fill(x + 1, ty + 1, x + TAB_W - 1, ty + th, 0xFFC6C6C6);
            // White top/left inner highlight
            g.fill(x + 1, ty + 1, x + TAB_W - 2, ty + 3, 0xFFFFFFFF);
            g.fill(x + 1, ty + 1, x + 3, topPos + 2, 0xFFFFFFFF);
            // Dark right inner shadow
            g.fill(x + TAB_W - 3, ty + 2, x + TAB_W - 1, topPos + 2, 0xFF555555);
        } else {
            g.fill(x + 1, ty, x + TAB_W - 1, ty + 1, 0xFF000000);
            g.fill(x, ty + 1, x + 1, topPos, 0xFF000000);
            g.fill(x + TAB_W - 1, ty + 1, x + TAB_W, topPos, 0xFF000000);
            g.fill(x + 1, ty + 1, x + TAB_W - 1, topPos, 0xFF8B8B8B);
            g.fill(x + 1, ty + 1, x + TAB_W - 2, ty + 2, 0xFFB0B0B0);
            g.fill(x + 1, ty + 1, x + 2, topPos, 0xFFB0B0B0);
            g.fill(x + TAB_W - 2, ty + 2, x + TAB_W - 1, topPos, 0xFF555555);
        }

        if (!icon.isEmpty()) {
            g.renderItem(icon, x + 5, active ? (ty + 7) : (ty + 6));
        }
        if (starOverlay) {
            g.pose().pushPose();
            g.pose().translate(0, 0, 220);
            g.drawString(this.font, "★", x + 16, active ? (ty + 15) : (ty + 14), 0xFFFFD700, true);
            g.pose().popPose();
        }
    }

    private void drawBottomTab(GuiGraphics g, int x, boolean active, ItemStack icon) {
        int panelBottom = topPos + PANEL_H;
        int by = active ? (panelBottom - 4) : panelBottom;
        int bottomEdge = active ? (panelBottom + TAB_H) : (panelBottom + TAB_H - 2);

        if (active) {
            g.fill(x + 1, bottomEdge - 1, x + TAB_W - 1, bottomEdge, 0xFF000000);
            g.fill(x, panelBottom - 2, x + 1, bottomEdge - 1, 0xFF000000);
            g.fill(x + TAB_W - 1, panelBottom - 2, x + TAB_W, bottomEdge - 1, 0xFF000000);
            g.fill(x + 1, by, x + TAB_W - 1, bottomEdge - 1, 0xFFC6C6C6);
            // Left white inner highlight
            g.fill(x + 1, panelBottom - 2, x + 3, bottomEdge - 2, 0xFFFFFFFF);
            // Bottom & right dark inner shadow
            g.fill(x + 2, bottomEdge - 3, x + TAB_W - 1, bottomEdge - 1, 0xFF555555);
            g.fill(x + TAB_W - 3, panelBottom - 2, x + TAB_W - 1, bottomEdge - 1, 0xFF555555);
        } else {
            g.fill(x + 1, bottomEdge - 1, x + TAB_W - 1, bottomEdge, 0xFF000000);
            g.fill(x, panelBottom, x + 1, bottomEdge - 1, 0xFF000000);
            g.fill(x + TAB_W - 1, panelBottom, x + TAB_W, bottomEdge - 1, 0xFF000000);
            g.fill(x + 1, panelBottom, x + TAB_W - 1, bottomEdge - 1, 0xFF8B8B8B);
            g.fill(x + 1, panelBottom, x + 2, bottomEdge - 2, 0xFFB0B0B0);
            g.fill(x + 2, bottomEdge - 2, x + TAB_W - 1, bottomEdge - 1, 0xFF555555);
            g.fill(x + TAB_W - 2, panelBottom, x + TAB_W - 1, bottomEdge - 1, 0xFF555555);
        }

        if (!icon.isEmpty()) {
            g.renderItem(icon, x + 5, active ? (panelBottom + 5) : (panelBottom + 4));
        }
    }

    private void renderAllTabs(GuiGraphics g, boolean activePass, @Nullable ItemStack bucketStack) {
        int pageBase = tabPage * CATEGORY_TABS_PER_PAGE;

        // Top-left 5 category tabs
        for (int col = 0; col < LEFT_TABS_PER_ROW; col++) {
            int idx = pageBase + col;
            if (idx >= categoryTabs.size()) break;
            boolean active = (activeTabKind == ActiveTabKind.CATEGORY && activeCategoryIndex == idx);
            if (active != activePass) continue;
            CategoryTab tab = categoryTabs.get(idx);
            drawTopTab(g, leftPos + col * TAB_STRIDE, active, tab.icon(), false);
        }

        // Top-right 2 fixed tabs: Favorites (col 5) & Search (col 6)
        boolean favActive = (activeTabKind == ActiveTabKind.FAVORITES);
        if (favActive == activePass) {
            drawTopTab(g, leftPos + RIGHT_TAB_0_X, favActive, new ItemStack(Items.NETHER_STAR), true);
        }
        boolean searchActive = (activeTabKind == ActiveTabKind.SEARCH);
        if (searchActive == activePass) {
            drawTopTab(g, leftPos + RIGHT_TAB_1_X, searchActive, new ItemStack(Items.COMPASS), false);
        }

        // Bottom-left 5 category tabs
        for (int col = 0; col < LEFT_TABS_PER_ROW; col++) {
            int idx = pageBase + LEFT_TABS_PER_ROW + col;
            if (idx >= categoryTabs.size()) break;
            boolean active = (activeTabKind == ActiveTabKind.CATEGORY && activeCategoryIndex == idx);
            if (active != activePass) continue;
            CategoryTab tab = categoryTabs.get(idx);
            drawBottomTab(g, leftPos + col * TAB_STRIDE, active, tab.icon());
        }

        // Bottom-right 2 fixed tabs: Operator Utilities (conditional) & Survival Inventory (always inactive button)
        if (shouldShowOperatorTab(bucketStack)) {
            boolean opActive = (activeTabKind == ActiveTabKind.OPERATOR);
            if (opActive == activePass) {
                ItemStack opIcon = opCategory != null && !opCategory.icon().isEmpty()
                        ? opCategory.icon()
                        : new ItemStack(Items.COMMAND_BLOCK);
                drawBottomTab(g, leftPos + RIGHT_TAB_0_X, opActive, opIcon);
            }
        }
        if (!activePass) {
            drawBottomTab(g, leftPos + RIGHT_TAB_1_X, false, new ItemStack(Items.CHEST));
        }
    }

    @Override
    public void renderBackground(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        guiGraphics.fill(0, 0, this.width, this.height, 0x80101010);
        ItemStack stack = getBucketStack();
        renderAllTabs(guiGraphics, false, stack);
        drawVanillaPanel(guiGraphics, leftPos, topPos, PANEL_W, PANEL_H);
        renderAllTabs(guiGraphics, true, stack);
    }

    private void renderCreativeScrollbar(GuiGraphics g) {
        g.fill(scrollX, scrollY, scrollX + SCROLLBAR_W, scrollY + SCROLLBAR_H, 0xFF373737);
        g.fill(scrollX + 1, scrollY + 1, scrollX + SCROLLBAR_W, scrollY + SCROLLBAR_H, 0xFFFFFFFF);
        g.fill(scrollX + 1, scrollY + 1, scrollX + SCROLLBAR_W - 1, scrollY + SCROLLBAR_H - 1, 0xFF8B8B8B);

        int innerX = scrollX + 1;
        int innerW = SCROLLBAR_W - 2;
        int trackSpan = SCROLLBAR_H - 2 - THUMB_H;
        float progress = maxScrollRow > 0 ? ((float) scrollRow / (float) maxScrollRow) : 0.0f;
        int thumbY = scrollY + 1 + Math.round(progress * trackSpan);

        if (maxScrollRow > 0) {
            g.fill(innerX, thumbY, innerX + innerW, thumbY + THUMB_H, 0xFFC6C6C6);
            g.fill(innerX, thumbY, innerX + innerW - 1, thumbY + 1, 0xFFFFFFFF);
            g.fill(innerX, thumbY, innerX + 1, thumbY + THUMB_H - 1, 0xFFFFFFFF);
            g.fill(innerX + 1, thumbY + THUMB_H - 1, innerX + innerW, thumbY + THUMB_H, 0xFF555555);
            g.fill(innerX + innerW - 1, thumbY + 1, innerX + innerW, thumbY + THUMB_H, 0xFF555555);
            g.fill(innerX + 2, thumbY + 4, innerX + innerW - 2, thumbY + 5, 0xFF8B8B8B);
            g.fill(innerX + 2, thumbY + 7, innerX + innerW - 2, thumbY + 8, 0xFF8B8B8B);
            g.fill(innerX + 2, thumbY + 10, innerX + innerW - 2, thumbY + 11, 0xFF8B8B8B);
        } else {
            g.fill(innerX, thumbY, innerX + innerW, thumbY + THUMB_H, 0xFF6B6B6B);
            g.fill(innerX, thumbY, innerX + innerW - 1, thumbY + 1, 0xFF808080);
            g.fill(innerX, thumbY, innerX + 1, thumbY + THUMB_H - 1, 0xFF808080);
            g.fill(innerX + 1, thumbY + THUMB_H - 1, innerX + innerW, thumbY + THUMB_H, 0xFF4A4A4A);
            g.fill(innerX + innerW - 1, thumbY + 1, innerX + innerW, thumbY + THUMB_H, 0xFF4A4A4A);
        }
    }

    private void updateScrollFromMouseY(double mouseY) {
        if (maxScrollRow <= 0) {
            setScrollRow(0);
            return;
        }
        double trackTop = scrollY + 1 + THUMB_H / 2.0;
        double trackSpan = Math.max(1.0, SCROLLBAR_H - 2 - THUMB_H);
        double ratio = Mth.clamp((mouseY - trackTop) / trackSpan, 0.0, 1.0);
        setScrollRow((int) Math.round(ratio * maxScrollRow));
    }

    private boolean isOverScrollbar(double mouseX, double mouseY) {
        return mouseX >= scrollX && mouseX < scrollX + SCROLLBAR_W
                && mouseY >= scrollY && mouseY < scrollY + SCROLLBAR_H;
    }

    public static void drawVanillaPanel(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF000000);
        g.fill(x, y, x + w, y + h, 0xFFC6C6C6);
        g.fill(x, y, x + w - 1, y + 2, 0xFFFFFFFF);
        g.fill(x, y, x + 2, y + h - 1, 0xFFFFFFFF);
        g.fill(x + 1, y + h - 2, x + w, y + h, 0xFF555555);
        g.fill(x + w - 2, y + 1, x + w, y + h, 0xFF555555);
        g.fill(x + w - 2, y, x + w, y + 2, 0xFFC6C6C6);
        g.fill(x, y + h - 2, x + 2, y + h, 0xFFC6C6C6);
    }

    public static void drawVanillaSlot(GuiGraphics g, int sx, int sy, int size, boolean selected, boolean poured) {
        if (selected) {
            g.fill(sx, sy, sx + size, sy + size, 0xFF3C8527);
            g.fill(sx + 1, sy + 1, sx + size - 1, sy + size - 1, poured ? 0xFF7B857B : 0xFFA2BD9E);
            return;
        }
        g.fill(sx, sy, sx + size, sy + size, 0xFF373737);
        g.fill(sx + 1, sy + 1, sx + size, sy + size, 0xFFFFFFFF);
        g.fill(sx + 1, sy + 1, sx + size - 1, sy + size - 1, poured ? 0xFF767676 : 0xFF8B8B8B);
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        // Draw embedded Creative dark search box background before widgets so EditBox text renders crisp on top
        super.render(guiGraphics, mouseX, mouseY, partialTick);

        ItemStack bucketStack = getBucketStack();
        FusedEssenceBucketItem fusedItem = (bucketStack != null && bucketStack.getItem() instanceof FusedEssenceBucketItem f) ? f : null;

        // 1. Colored title at the very top (above pagination bar and top tabs)
        String rawTitle = bucketStack != null
                ? Component.translatable(bucketStack.getDescriptionId()).getString()
                : this.title.getString();
        guiGraphics.drawCenteredString(this.font, EssenceVisuals.styledName(rawTitle),
                leftPos + PANEL_W / 2, topPos - TAB_H - 33, 0xFFFFFF);

        // 2. Tab page indicator right between < and > buttons (above top tabs)
        String tabPageText = (tabPage + 1) + " / " + totalTabPages;
        guiGraphics.drawCenteredString(this.font, Component.literal(tabPageText),
                leftPos + PANEL_W / 2, topPos - TAB_H - 15, 0xFFFFFF);

        // 3. Panel top header: active tab title (vanilla dark gray, left-aligned) + embedded Search bar background
        guiGraphics.drawString(this.font, activeTabTitle(), leftPos + 8, topPos + 6, 0xFF404040, false);
        if (activeTabKind == ActiveTabKind.SEARCH && this.searchBox != null) {
            int bx = leftPos + 80;
            int by = topPos + 4;
            int bw = 91;
            int bh = 12;
            guiGraphics.fill(bx, by, bx + bw, by + bh, 0xFF373737);
            guiGraphics.fill(bx + 1, by + 1, bx + bw, by + bh, 0xFFFFFFFF);
            guiGraphics.fill(bx + 1, by + 1, bx + bw - 1, by + bh - 1, 0xFF000000);
            this.searchBox.render(guiGraphics, mouseX, mouseY, partialTick);
        }

        // 4. 9x5 vanilla 18x18 item grid
        Minecraft mc = Minecraft.getInstance();
        int startIdx = scrollRow * COLS;
        int endIdx = Math.min(filteredEntries.size(), startIdx + VISIBLE_SLOTS);
        EssenceEntry hoveredEntry = null;
        boolean hoveredPoured = false;
        boolean hoveredFav = false;

        for (int slot = 0; slot < VISIBLE_SLOTS; slot++) {
            int col = slot % COLS;
            int row = slot / COLS;
            int sx = gridLeft + col * SLOT_SIZE;
            int sy = gridTop + row * SLOT_SIZE;

            int entryIdx = startIdx + slot;
            if (entryIdx < endIdx) {
                EssenceEntry entry = filteredEntries.get(entryIdx);
                boolean isEmptyModeEntry = fusedItem != null && fusedItem.isCreativeEmptyBucketEntry(entry);
                boolean isPoured = !isEmptyModeEntry && pouredIds.contains(entry.canonicalItemId());
                boolean isFav = favoriteIds.contains(entry.canonicalItemId());
                boolean isSelected = currentSelected != null && currentSelected.sameTarget(entry);
                boolean isHovered = mouseX >= sx && mouseX < sx + SLOT_SIZE && mouseY >= sy && mouseY < sy + SLOT_SIZE;

                drawVanillaSlot(guiGraphics, sx, sy, SLOT_SIZE, isSelected, isPoured);

                ItemStack icon = entry.toDisplayStack(mc.level != null ? mc.level.registryAccess() : null);
                if (!icon.isEmpty()) {
                    guiGraphics.renderItem(icon, sx + 1, sy + 1);
                }

                if (isPoured) {
                    guiGraphics.pose().pushPose();
                    guiGraphics.pose().translate(0, 0, 200);
                    guiGraphics.fill(sx + 1, sy + 1, sx + SLOT_SIZE - 1, sy + SLOT_SIZE - 1, 0x99555555);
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
            } else {
                drawVanillaSlot(guiGraphics, sx, sy, SLOT_SIZE, false, false);
            }
        }

        // 5. Vanilla Creative vertical scrollbar
        renderCreativeScrollbar(guiGraphics);

        if (filteredEntries.isEmpty()) {
            String emptyKey = (activeTabKind == ActiveTabKind.FAVORITES)
                    ? "screen.infinity_essence.fused.empty_favorites"
                    : "screen.infinity_essence.fused.empty_search";
            String emptyText = Component.translatable(emptyKey).getString();
            int ew = this.font.width(emptyText);
            guiGraphics.drawString(this.font, emptyText, gridLeft + (COLS * SLOT_SIZE - ew) / 2, gridTop + 40, 0xFF555555, false);
        }

        // 6. Hovered tab tooltip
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

        // Top row hitbox
        if (mouseY >= topPos - TAB_H && mouseY < topPos) {
            for (int col = 0; col < LEFT_TABS_PER_ROW; col++) {
                int idx = pageBase + col;
                if (idx >= categoryTabs.size()) break;
                int tx = leftPos + col * TAB_STRIDE;
                if (mouseX >= tx && mouseX < tx + TAB_W) {
                    return List.of(categoryTabs.get(idx).title());
                }
            }
            if (mouseX >= leftPos + RIGHT_TAB_0_X && mouseX < leftPos + RIGHT_TAB_0_X + TAB_W) {
                return List.of(
                        Component.translatable("screen.infinity_essence.fused.tab_favorites").withStyle(ChatFormatting.GOLD),
                        Component.translatable("screen.infinity_essence.fused.fav_tooltip_hint").withStyle(ChatFormatting.GRAY)
                );
            }
            if (mouseX >= leftPos + RIGHT_TAB_1_X && mouseX < leftPos + RIGHT_TAB_1_X + TAB_W) {
                return List.of(Component.translatable("itemGroup.search"));
            }
        }

        // Bottom row hitbox
        int panelBottom = topPos + PANEL_H;
        if (mouseY >= panelBottom && mouseY < panelBottom + TAB_H) {
            for (int col = 0; col < LEFT_TABS_PER_ROW; col++) {
                int idx = pageBase + LEFT_TABS_PER_ROW + col;
                if (idx >= categoryTabs.size()) break;
                int tx = leftPos + col * TAB_STRIDE;
                if (mouseX >= tx && mouseX < tx + TAB_W) {
                    return List.of(categoryTabs.get(idx).title());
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

        // Top tabs click
        if (button == 0 && mouseY >= topPos - TAB_H && mouseY < topPos) {
            for (int col = 0; col < LEFT_TABS_PER_ROW; col++) {
                int idx = pageBase + col;
                if (idx >= categoryTabs.size()) break;
                int tx = leftPos + col * TAB_STRIDE;
                if (mouseX >= tx && mouseX < tx + TAB_W) {
                    switchToTab(ActiveTabKind.CATEGORY, idx, false);
                    playClick();
                    return true;
                }
            }
            if (mouseX >= leftPos + RIGHT_TAB_0_X && mouseX < leftPos + RIGHT_TAB_0_X + TAB_W) {
                switchToTab(ActiveTabKind.FAVORITES, activeCategoryIndex, false);
                playClick();
                return true;
            }
            if (mouseX >= leftPos + RIGHT_TAB_1_X && mouseX < leftPos + RIGHT_TAB_1_X + TAB_W) {
                switchToTab(ActiveTabKind.SEARCH, activeCategoryIndex, true);
                playClick();
                return true;
            }
        }

        // Bottom tabs click
        int panelBottom = topPos + PANEL_H;
        if (button == 0 && mouseY >= panelBottom && mouseY < panelBottom + TAB_H) {
            for (int col = 0; col < LEFT_TABS_PER_ROW; col++) {
                int idx = pageBase + LEFT_TABS_PER_ROW + col;
                if (idx >= categoryTabs.size()) break;
                int tx = leftPos + col * TAB_STRIDE;
                if (mouseX >= tx && mouseX < tx + TAB_W) {
                    switchToTab(ActiveTabKind.CATEGORY, idx, false);
                    playClick();
                    return true;
                }
            }
            if (shouldShowOperatorTab(bucketStack)
                    && mouseX >= leftPos + RIGHT_TAB_0_X && mouseX < leftPos + RIGHT_TAB_0_X + TAB_W) {
                switchToTab(ActiveTabKind.OPERATOR, activeCategoryIndex, false);
                playClick();
                return true;
            }
            if (mouseX >= leftPos + RIGHT_TAB_1_X && mouseX < leftPos + RIGHT_TAB_1_X + TAB_W) {
                // Opens the genuine Survival Inventory screen (equivalent to pressing E in Survival, cannot switch back)
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null) {
                    playClick();
                    mc.setScreen(new InventoryScreen(mc.player));
                }
                return true;
            }
        }

        // Grid slots click (left = select, right = toggle favorite)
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
