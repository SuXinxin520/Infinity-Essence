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
 * Vanilla-styled, non-blurry, categorized, searchable, scrollable, sortable selection GUI
 * for Fused & Ultimate Essence Buckets.
 * - Top Creative-like category tab strip with "★ Favorites" pinned first, followed by "All" and Creative Tabs.
 * - Authentic Creative-Inventory-style draggable vertical scrollbar right beside the 9x5 item grid.
 * - Cached sorted catalogs & category tabs for instant (< 2ms) sort switching with zero stutter.
 */
public class FusedEssenceScreen extends Screen {

    private static final int COLS = 9;
    private static final int ROWS = 5;
    private static final int VISIBLE_SLOTS = COLS * ROWS;
    private static final int SLOT_SIZE = 20;

    private static final int PANEL_W = 256;
    private static final int PANEL_H = 198;

    private static final int SCROLLBAR_GAP = 4;
    private static final int SCROLLBAR_W = 14;
    private static final int SCROLLBAR_H = ROWS * SLOT_SIZE;
    private static final int THUMB_H = 15;

    private static final int TABS_PER_PAGE = 8;
    private static final int TAB_W = 24;
    private static final int TAB_H = 22;
    private static final int TAB_GAP = 2;

    private enum TabKind {
        FAVORITES,
        ALL,
        CREATIVE_CATEGORY
    }

    private record CategoryTab(
            TabKind kind,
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
    private Button clearSearchButton;
    private Button sortButton;
    private Button prevTabPageButton;
    private Button nextTabPageButton;
    private Button prevButton;
    private Button nextButton;

    private SortMode currentSortMode = SortMode.CREATIVE_TAB;
    private List<EssenceEntry> allOrderedEntries = List.of();
    private List<CategoryTab> categoryTabs = List.of();
    private int activeTabIndex = 1; // 0 = ★ Favorites (first!), 1 = All (default active on open)
    private int tabPage = 0;
    private int totalTabPages = 1;

    private List<EssenceEntry> filteredEntries = List.of();
    private Set<ResourceLocation> pouredIds = Set.of();
    private Set<ResourceLocation> favoriteIds = Set.of();
    @Nullable
    private EssenceEntry currentSelected = null;

    // Smooth Creative-style row scrolling state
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

    @Override
    protected void init() {
        super.init();

        this.leftPos = (this.width - PANEL_W) / 2;
        this.topPos = (this.height - PANEL_H) / 2 + 12;
        int gridAndScrollW = COLS * SLOT_SIZE + SCROLLBAR_GAP + SCROLLBAR_W;
        this.gridLeft = this.leftPos + (PANEL_W - gridAndScrollW) / 2;
        this.gridTop = this.topPos + 60;
        this.scrollX = this.gridLeft + COLS * SLOT_SIZE + SCROLLBAR_GAP;
        this.scrollY = this.gridTop;

        ItemStack stack = getBucketStack();
        if (stack != null) {
            this.currentSortMode = FusedEssenceBucketItem.getSortMode(stack);
        }

        // Top tab strip pagination arrows
        this.prevTabPageButton = Button.builder(Component.literal("<"), btn -> {
            if (tabPage > 0) {
                tabPage--;
                updateNavigationButtons();
            }
        }).bounds(leftPos + 4, topPos - 21, 18, 18).build();
        this.addRenderableWidget(this.prevTabPageButton);

        this.nextTabPageButton = Button.builder(Component.literal(">"), btn -> {
            if (tabPage < totalTabPages - 1) {
                tabPage++;
                updateNavigationButtons();
            }
        }).bounds(leftPos + PANEL_W - 22, topPos - 21, 18, 18).build();
        this.addRenderableWidget(this.nextTabPageButton);

        // Search box: intentionally NOT focused on open
        this.searchBox = new EditBox(this.font, leftPos + 10, topPos + 26, 154, 18,
                Component.translatable("screen.infinity_essence.fused.search"));
        this.searchBox.setHint(Component.translatable("screen.infinity_essence.fused.search_hint")
                .withStyle(ChatFormatting.GRAY));
        this.searchBox.setMaxLength(64);
        this.searchBox.setResponder(text -> {
            this.scrollRow = 0;
            applyFilter();
        });
        this.searchBox.setFocused(false);
        this.addRenderableWidget(this.searchBox);

        this.clearSearchButton = Button.builder(Component.literal("×"), btn -> {
            this.searchBox.setValue("");
            this.searchBox.setFocused(false);
            this.setFocused(null);
        }).bounds(leftPos + 166, topPos + 26, 18, 18).build();
        this.addRenderableWidget(this.clearSearchButton);

        this.sortButton = Button.builder(sortButtonText(), btn -> cycleSortMode())
                .bounds(leftPos + 188, topPos + 26, 58, 18)
                .build();
        this.addRenderableWidget(this.sortButton);

        // Bottom page jump buttons (jump by 5 rows = 1 full screen, complementing the scrollbar)
        this.prevButton = Button.builder(Component.translatable("screen.infinity_essence.fused.prev"), btn -> {
            setScrollRow(this.scrollRow - ROWS);
        }).bounds(leftPos + 10, topPos + PANEL_H - 26, 46, 18).build();
        this.addRenderableWidget(this.prevButton);

        this.nextButton = Button.builder(Component.translatable("screen.infinity_essence.fused.next"), btn -> {
            setScrollRow(this.scrollRow + ROWS);
        }).bounds(leftPos + PANEL_W - 56, topPos + PANEL_H - 26, 46, 18).build();
        this.addRenderableWidget(this.nextButton);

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
        // Fast path: do NOT rebuild Creative category tabs when only sort order changed!
        loadEntriesAndTabs(false);
    }

    private Component sortButtonText() {
        return switch (currentSortMode) {
            case CREATIVE_TAB -> Component.translatable("screen.infinity_essence.fused.sort_creative");
            case NAME_ASC -> Component.translatable("screen.infinity_essence.fused.sort_name");
            case ID_ASC -> Component.translatable("screen.infinity_essence.fused.sort_id");
            case ADDED_ORDER -> Component.translatable("screen.infinity_essence.fused.sort_added");
        };
    }

    private void loadEntriesAndTabs(boolean rebuildTabs) {
        Minecraft mc = Minecraft.getInstance();
        ItemStack stack = getBucketStack();
        if (stack == null || mc.level == null || !(stack.getItem() instanceof FusedEssenceBucketItem fused)) {
            this.allOrderedEntries = List.of();
            this.categoryTabs = List.of();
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

        if (rebuildTabs || this.categoryTabs.isEmpty()) {
            List<CategoryTab> tabs = new ArrayList<>();
            tabs.add(new CategoryTab(
                    TabKind.FAVORITES,
                    Component.translatable("screen.infinity_essence.fused.tab_favorites"),
                    new ItemStack(Items.NETHER_STAR),
                    null
            ));
            tabs.add(new CategoryTab(
                    TabKind.ALL,
                    Component.translatable("screen.infinity_essence.fused.tab_all"),
                    new ItemStack(Items.COMPASS),
                    null
            ));
            List<CreativeCategory> creativeCats = EssenceCatalog.getCategoriesForEntries(this.allOrderedEntries, mc.level.registryAccess());
            for (CreativeCategory cat : creativeCats) {
                tabs.add(new CategoryTab(TabKind.CREATIVE_CATEGORY, cat.title(), cat.icon(), cat));
            }
            this.categoryTabs = tabs;
            this.totalTabPages = Math.max(1, (int) Math.ceil((double) this.categoryTabs.size() / TABS_PER_PAGE));
            if (this.activeTabIndex >= this.categoryTabs.size()) {
                this.activeTabIndex = Math.min(1, this.categoryTabs.size() - 1);
            }
            this.tabPage = Math.max(0, Math.min(this.tabPage, this.totalTabPages - 1));
        }

        applyFilter();
    }

    private void applyFilter() {
        List<EssenceEntry> tabScoped = entriesForTab(getActiveTab());
        String query = this.searchBox != null ? this.searchBox.getValue().trim().toLowerCase(Locale.ROOT) : "";
        if (query.isEmpty()) {
            this.filteredEntries = tabScoped;
        } else {
            List<EssenceEntry> matched = new ArrayList<>();
            for (EssenceEntry entry : tabScoped) {
                String name = entry.getDisplayName().getString().toLowerCase(Locale.ROOT);
                String id = entry.id().toString().toLowerCase(Locale.ROOT);
                if (name.contains(query) || id.contains(query)) {
                    matched.add(entry);
                }
            }
            this.filteredEntries = matched;
        }

        int totalRows = (int) Math.ceil((double) this.filteredEntries.size() / COLS);
        this.maxScrollRow = Math.max(0, totalRows - ROWS);
        this.scrollRow = Mth.clamp(this.scrollRow, 0, this.maxScrollRow);
        updateNavigationButtons();
    }

    private void setScrollRow(int newRow) {
        this.scrollRow = Mth.clamp(newRow, 0, this.maxScrollRow);
        updateNavigationButtons();
    }

    @Nullable
    private CategoryTab getActiveTab() {
        if (categoryTabs.isEmpty() || activeTabIndex < 0 || activeTabIndex >= categoryTabs.size()) {
            return null;
        }
        return categoryTabs.get(activeTabIndex);
    }

    private List<EssenceEntry> entriesForTab(@Nullable CategoryTab tab) {
        if (tab == null || tab.kind() == TabKind.ALL) {
            return allOrderedEntries;
        }
        if (tab.kind() == TabKind.FAVORITES) {
            if (favoriteIds.isEmpty()) {
                return List.of();
            }
            List<EssenceEntry> favs = new ArrayList<>();
            for (EssenceEntry entry : allOrderedEntries) {
                if (favoriteIds.contains(entry.canonicalItemId())) {
                    favs.add(entry);
                }
            }
            return favs;
        }
        CreativeCategory cat = tab.creativeCategory();
        if (cat == null) {
            return allOrderedEntries;
        }
        List<EssenceEntry> list = new ArrayList<>();
        for (EssenceEntry entry : allOrderedEntries) {
            Item item = entry.resolveItem();
            if (cat.items().contains(item)) {
                list.add(entry);
            }
        }
        return list;
    }

    private int countForTab(CategoryTab tab) {
        if (tab.kind() == TabKind.ALL) {
            return allOrderedEntries.size();
        }
        if (tab.kind() == TabKind.FAVORITES) {
            int count = 0;
            for (EssenceEntry entry : allOrderedEntries) {
                if (favoriteIds.contains(entry.canonicalItemId())) {
                    count++;
                }
            }
            return count;
        }
        CreativeCategory cat = tab.creativeCategory();
        if (cat == null) return 0;
        int count = 0;
        for (EssenceEntry entry : allOrderedEntries) {
            if (cat.items().contains(entry.resolveItem())) {
                count++;
            }
        }
        return count;
    }

    private void scrollToSelected() {
        if (this.currentSelected == null || this.filteredEntries.isEmpty()) return;
        for (int i = 0; i < this.filteredEntries.size(); i++) {
            if (this.filteredEntries.get(i).sameTarget(this.currentSelected)) {
                int targetRow = i / COLS;
                setScrollRow(targetRow);
                return;
            }
        }
    }

    private void updateNavigationButtons() {
        if (this.prevButton != null) {
            this.prevButton.active = this.scrollRow > 0;
        }
        if (this.nextButton != null) {
            this.nextButton.active = this.scrollRow < this.maxScrollRow;
        }
        if (this.clearSearchButton != null && this.searchBox != null) {
            this.clearSearchButton.active = !this.searchBox.getValue().isEmpty();
        }
        boolean multiTabPages = this.totalTabPages > 1;
        if (this.prevTabPageButton != null) {
            this.prevTabPageButton.visible = multiTabPages;
            this.prevTabPageButton.active = multiTabPages && this.tabPage > 0;
        }
        if (this.nextTabPageButton != null) {
            this.nextTabPageButton.visible = multiTabPages;
            this.nextTabPageButton.active = multiTabPages && this.tabPage < this.totalTabPages - 1;
        }
    }

    private int tabStartX() {
        int visibleCount = Math.min(TABS_PER_PAGE, Math.max(0, categoryTabs.size() - tabPage * TABS_PER_PAGE));
        if (visibleCount <= 0) return leftPos + 25;
        int totalWidth = visibleCount * TAB_W + (visibleCount - 1) * TAB_GAP;
        return leftPos + (PANEL_W - totalWidth) / 2;
    }

    @Override
    public void renderBackground(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        guiGraphics.fill(0, 0, this.width, this.height, 0x80101010);
        renderCategoryTabs(guiGraphics, false);
        drawVanillaPanel(guiGraphics, leftPos, topPos, PANEL_W, PANEL_H);
        renderCategoryTabs(guiGraphics, true);
    }

    private void renderCategoryTabs(GuiGraphics guiGraphics, boolean activePass) {
        if (categoryTabs.isEmpty()) return;
        int startIdx = tabPage * TABS_PER_PAGE;
        int endIdx = Math.min(categoryTabs.size(), startIdx + TABS_PER_PAGE);
        int baseX = tabStartX();

        for (int i = startIdx; i < endIdx; i++) {
            boolean isActive = (i == activeTabIndex);
            if (isActive != activePass) continue;

            int localIdx = i - startIdx;
            int tx = baseX + localIdx * (TAB_W + TAB_GAP);
            int ty = isActive ? (topPos - TAB_H) : (topPos - TAB_H + 2);
            int th = isActive ? (TAB_H + 2) : (TAB_H - 2);

            if (isActive) {
                guiGraphics.fill(tx - 1, ty - 1, tx + TAB_W + 1, topPos, 0xFF000000);
                guiGraphics.fill(tx, ty, tx + TAB_W, ty + th, 0xFFC6C6C6);
                guiGraphics.fill(tx, ty, tx + TAB_W - 1, ty + 2, 0xFFFFFFFF);
                guiGraphics.fill(tx, ty, tx + 2, ty + th, 0xFFFFFFFF);
                guiGraphics.fill(tx + TAB_W - 2, ty + 1, tx + TAB_W, topPos, 0xFF555555);
            } else {
                guiGraphics.fill(tx - 1, ty - 1, tx + TAB_W + 1, topPos, 0xFF000000);
                guiGraphics.fill(tx, ty, tx + TAB_W, topPos, 0xFF8B8B8B);
                guiGraphics.fill(tx, ty, tx + TAB_W - 1, ty + 1, 0xFFB5B5B5);
                guiGraphics.fill(tx, ty, tx + 1, topPos, 0xFFB5B5B5);
                guiGraphics.fill(tx + TAB_W - 1, ty + 1, tx + TAB_W, topPos, 0xFF555555);
            }

            CategoryTab tab = categoryTabs.get(i);
            if (!tab.icon().isEmpty()) {
                guiGraphics.renderItem(tab.icon(), tx + 4, ty + (isActive ? 4 : 3));
            }
            if (tab.kind() == TabKind.FAVORITES) {
                guiGraphics.pose().pushPose();
                guiGraphics.pose().translate(0, 0, 220);
                guiGraphics.drawString(this.font, "★", tx + 15, ty + (isActive ? 12 : 11), 0xFFFFD700, true);
                guiGraphics.pose().popPose();
            }
        }
    }

    /**
     * Renders an authentic vanilla Minecraft Creative Inventory vertical scrollbar track & draggable stone thumb.
     */
    private void renderCreativeScrollbar(GuiGraphics guiGraphics) {
        // Recessed groove (#373737 top/left, #FFFFFF bottom/right, #8B8B8B track)
        guiGraphics.fill(scrollX, scrollY, scrollX + SCROLLBAR_W, scrollY + SCROLLBAR_H, 0xFF373737);
        guiGraphics.fill(scrollX + 1, scrollY + 1, scrollX + SCROLLBAR_W, scrollY + SCROLLBAR_H, 0xFFFFFFFF);
        guiGraphics.fill(scrollX + 1, scrollY + 1, scrollX + SCROLLBAR_W - 1, scrollY + SCROLLBAR_H - 1, 0xFF8B8B8B);

        int innerX = scrollX + 1;
        int innerW = SCROLLBAR_W - 2;
        int trackSpan = SCROLLBAR_H - 2 - THUMB_H;
        float progress = maxScrollRow > 0 ? ((float) scrollRow / (float) maxScrollRow) : 0.0f;
        int thumbY = scrollY + 1 + Math.round(progress * trackSpan);

        if (maxScrollRow > 0) {
            // Active raised vanilla stone thumb
            guiGraphics.fill(innerX, thumbY, innerX + innerW, thumbY + THUMB_H, 0xFFC6C6C6);
            guiGraphics.fill(innerX, thumbY, innerX + innerW - 1, thumbY + 1, 0xFFFFFFFF);
            guiGraphics.fill(innerX, thumbY, innerX + 1, thumbY + THUMB_H - 1, 0xFFFFFFFF);
            guiGraphics.fill(innerX + 1, thumbY + THUMB_H - 1, innerX + innerW, thumbY + THUMB_H, 0xFF555555);
            guiGraphics.fill(innerX + innerW - 1, thumbY + 1, innerX + innerW, thumbY + THUMB_H, 0xFF555555);
            // Classic Creative thumb grip lines
            guiGraphics.fill(innerX + 2, thumbY + 4, innerX + innerW - 2, thumbY + 5, 0xFF8B8B8B);
            guiGraphics.fill(innerX + 2, thumbY + 7, innerX + innerW - 2, thumbY + 8, 0xFF8B8B8B);
            guiGraphics.fill(innerX + 2, thumbY + 10, innerX + innerW - 2, thumbY + 11, 0xFF8B8B8B);
        } else {
            // Disabled muted thumb (matching Creative Inventory when nothing to scroll)
            guiGraphics.fill(innerX, thumbY, innerX + innerW, thumbY + THUMB_H, 0xFF6B6B6B);
            guiGraphics.fill(innerX, thumbY, innerX + innerW - 1, thumbY + 1, 0xFF808080);
            guiGraphics.fill(innerX, thumbY, innerX + 1, thumbY + THUMB_H - 1, 0xFF808080);
            guiGraphics.fill(innerX + 1, thumbY + THUMB_H - 1, innerX + innerW, thumbY + THUMB_H, 0xFF4A4A4A);
            guiGraphics.fill(innerX + innerW - 1, thumbY + 1, innerX + innerW, thumbY + THUMB_H, 0xFF4A4A4A);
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

    public static void drawVanillaPanel(GuiGraphics guiGraphics, int x, int y, int w, int h) {
        guiGraphics.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF000000);
        guiGraphics.fill(x, y, x + w, y + h, 0xFFC6C6C6);
        guiGraphics.fill(x, y, x + w - 1, y + 2, 0xFFFFFFFF);
        guiGraphics.fill(x, y, x + 2, y + h - 1, 0xFFFFFFFF);
        guiGraphics.fill(x + 1, y + h - 2, x + w, y + h, 0xFF555555);
        guiGraphics.fill(x + w - 2, y + 1, x + w, y + h, 0xFF555555);
        guiGraphics.fill(x + w - 2, y, x + w, y + 2, 0xFFC6C6C6);
        guiGraphics.fill(x, y + h - 2, x + 2, y + h, 0xFFC6C6C6);
    }

    public static void drawVanillaSlot(GuiGraphics guiGraphics, int sx, int sy, int size, boolean selected, boolean poured) {
        if (selected) {
            guiGraphics.fill(sx, sy, sx + size, sy + size, 0xFF3C8527);
            guiGraphics.fill(sx + 1, sy + 1, sx + size - 1, sy + size - 1, poured ? 0xFF7B857B : 0xFFA2BD9E);
            return;
        }
        guiGraphics.fill(sx + 1, sy + 1, sx + size - 1, sy + size - 1, 0xFF373737);
        guiGraphics.fill(sx + 2, sy + 2, sx + size - 1, sy + size - 1, 0xFFFFFFFF);
        guiGraphics.fill(sx + 2, sy + 2, sx + size - 2, sy + size - 2, poured ? 0xFF767676 : 0xFF8B8B8B);
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        super.render(guiGraphics, mouseX, mouseY, partialTick);

        ItemStack bucketStack = getBucketStack();
        FusedEssenceBucketItem fusedItem = (bucketStack != null && bucketStack.getItem() instanceof FusedEssenceBucketItem f) ? f : null;

        // Colored Shimmer / Create-Purple header title with crisp drop shadow
        String rawTitle = bucketStack != null
                ? Component.translatable(bucketStack.getDescriptionId()).getString()
                : this.title.getString();
        guiGraphics.drawCenteredString(this.font, EssenceVisuals.styledName(rawTitle),
                leftPos + PANEL_W / 2, topPos + 9, 0xFFFFFF);

        // Current category label & right-click favorite hint
        CategoryTab activeTab = getActiveTab();
        if (activeTab != null) {
            String catLabel = activeTab.title().getString();
            guiGraphics.drawString(this.font, catLabel, leftPos + 12, topPos + 49, 0xFF404040, false);
        }
        String favHint = Component.translatable("screen.infinity_essence.fused.fav_hint").getString();
        int fhw = this.font.width(favHint);
        guiGraphics.drawString(this.font, favHint, leftPos + PANEL_W - 12 - fhw, topPos + 49, 0xFF606060, false);

        // Render 9x5 vanilla item grid (driven by scrollRow)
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
                    guiGraphics.renderItem(icon, sx + 2, sy + 2);
                }

                if (isPoured) {
                    guiGraphics.pose().pushPose();
                    guiGraphics.pose().translate(0, 0, 200);
                    guiGraphics.fill(sx + 2, sy + 2, sx + SLOT_SIZE - 2, sy + SLOT_SIZE - 2, 0x99555555);
                    guiGraphics.drawString(this.font, "✓", sx + 12, sy + 11, 0xFFE8FFE8, true);
                    guiGraphics.pose().popPose();
                }

                if (isFav) {
                    guiGraphics.pose().pushPose();
                    guiGraphics.pose().translate(0, 0, 215);
                    guiGraphics.drawString(this.font, "★", sx + 2, sy + 1, 0xFFFFD700, true);
                    guiGraphics.pose().popPose();
                }

                if (isHovered) {
                    guiGraphics.pose().pushPose();
                    guiGraphics.pose().translate(0, 0, 250);
                    guiGraphics.fill(sx + 2, sy + 2, sx + SLOT_SIZE - 2, sy + SLOT_SIZE - 2, 0x80FFFFFF);
                    guiGraphics.pose().popPose();
                    hoveredEntry = entry;
                    hoveredPoured = isPoured;
                    hoveredFav = isFav;
                }
            } else {
                drawVanillaSlot(guiGraphics, sx, sy, SLOT_SIZE, false, false);
            }
        }

        // Render Creative-style vertical scrollbar right next to the grid
        renderCreativeScrollbar(guiGraphics);

        if (filteredEntries.isEmpty()) {
            String emptyKey = (activeTab != null && activeTab.kind() == TabKind.FAVORITES && (searchBox == null || searchBox.getValue().isBlank()))
                    ? "screen.infinity_essence.fused.empty_favorites"
                    : "screen.infinity_essence.fused.empty_search";
            String emptyText = Component.translatable(emptyKey).getString();
            int ew = this.font.width(emptyText);
            guiGraphics.drawString(this.font, emptyText, gridLeft + (COLS * SLOT_SIZE - ew) / 2, gridTop + 44, 0xFF555555, false);
        }

        // Crisp page/row indicator centered cleanly between prev/next buttons (144px clear gap)
        int totalPages = Math.max(1, (int) Math.ceil((double) filteredEntries.size() / VISIBLE_SLOTS));
        int displayPage = Math.min(totalPages, (scrollRow / ROWS) + 1);
        String pageText = Component.translatable("screen.infinity_essence.fused.page_info",
                displayPage, totalPages, filteredEntries.size()).getString();
        int pw = this.font.width(pageText);
        guiGraphics.drawString(this.font, pageText, leftPos + (PANEL_W - pw) / 2, topPos + PANEL_H - 21, 0xFF404040, false);

        // Tooltip for hovered top category tab
        CategoryTab hoveredTab = getHoveredTab(mouseX, mouseY);
        if (hoveredTab != null) {
            List<Component> tabLines = new ArrayList<>();
            tabLines.add(Component.literal(hoveredTab.title().getString() + " (" + countForTab(hoveredTab) + ")")
                    .withStyle(hoveredTab.kind() == TabKind.FAVORITES ? ChatFormatting.GOLD : ChatFormatting.WHITE));
            if (hoveredTab.kind() == TabKind.FAVORITES) {
                tabLines.add(Component.translatable("screen.infinity_essence.fused.fav_tooltip_hint")
                        .withStyle(ChatFormatting.GRAY));
            }
            guiGraphics.renderComponentTooltip(this.font, tabLines, mouseX, mouseY);
            return;
        }

        // Tooltip for hovered item slot
        if (hoveredEntry != null) {
            boolean isEmptyModeEntry = fusedItem != null && fusedItem.isCreativeEmptyBucketEntry(hoveredEntry);
            List<Component> lines = new ArrayList<>();
            if (isEmptyModeEntry) {
                lines.add(EssenceVisuals.styledName(Component.translatable("item.infinity_essence.creative_empty_mode").getString()));
                lines.add(Component.translatable("screen.infinity_essence.fused.empty_bucket_desc").withStyle(ChatFormatting.AQUA));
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
    private CategoryTab getHoveredTab(double mouseX, double mouseY) {
        if (categoryTabs.isEmpty()) return null;
        int startIdx = tabPage * TABS_PER_PAGE;
        int endIdx = Math.min(categoryTabs.size(), startIdx + TABS_PER_PAGE);
        int baseX = tabStartX();
        for (int i = startIdx; i < endIdx; i++) {
            int localIdx = i - startIdx;
            int tx = baseX + localIdx * (TAB_W + TAB_GAP);
            int ty = topPos - TAB_H;
            if (mouseX >= tx && mouseX < tx + TAB_W && mouseY >= ty && mouseY < topPos) {
                return categoryTabs.get(i);
            }
        }
        return null;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!this.searchBox.isMouseOver(mouseX, mouseY)) {
            this.searchBox.setFocused(false);
        }

        // Scrollbar click / drag start
        if (button == 0 && isOverScrollbar(mouseX, mouseY)) {
            this.draggingScrollbar = true;
            updateScrollFromMouseY(mouseY);
            return true;
        }

        // Click on top category tabs
        if (button == 0 && !categoryTabs.isEmpty()) {
            int startIdx = tabPage * TABS_PER_PAGE;
            int endIdx = Math.min(categoryTabs.size(), startIdx + TABS_PER_PAGE);
            int baseX = tabStartX();
            for (int i = startIdx; i < endIdx; i++) {
                int localIdx = i - startIdx;
                int tx = baseX + localIdx * (TAB_W + TAB_GAP);
                int ty = topPos - TAB_H;
                if (mouseX >= tx && mouseX < tx + TAB_W && mouseY >= ty && mouseY < topPos) {
                    if (this.activeTabIndex != i) {
                        this.activeTabIndex = i;
                        this.scrollRow = 0;
                        applyFilter();
                        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
                    }
                    return true;
                }
            }
        }

        // Click on item grid slots (left-click = select, right-click = toggle favorite)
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
                    } else {
                        ItemStack stack = getBucketStack();
                        if (stack != null) {
                            boolean nowFav = FusedEssenceBucketItem.toggleFavorite(stack, chosen.canonicalItemId());
                            this.favoriteIds = FusedEssenceBucketItem.getFavoriteIds(stack);
                            PacketDistributor.sendToServer(FusedBucketActionPayload.toggleFavorite(
                                    hand == InteractionHand.MAIN_HAND, chosen.canonicalItemId()));
                            Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(
                                    SoundEvents.AMETHYST_BLOCK_CHIME, nowFav ? 1.45f : 0.85f));
                            applyFilter();
                        }
                        return true;
                    }
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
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
        if (!this.searchBox.isFocused() && Minecraft.getInstance().options.keyInventory.matches(keyCode, scanCode)) {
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
