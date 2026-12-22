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
 * Vanilla-styled, non-blurry, categorized, searchable, paginated, sortable selection GUI
 * for Fused & Ultimate Essence Buckets.
 * - Top Creative-like category tab strip with "★ Favorites" pinned first, followed by "All" and Creative Tabs.
 * - Right-click any slot to favorite/unfavorite (persisted on the bucket).
 * - Colored Shimmer/Create-Purple header title with crisp vanilla panel & zero pagination overlap.
 */
public class FusedEssenceScreen extends Screen {

    private static final int COLS = 9;
    private static final int ROWS = 5;
    private static final int PAGE_SIZE = COLS * ROWS;
    private static final int SLOT_SIZE = 20;

    private static final int PANEL_W = 256;
    private static final int PANEL_H = 198;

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
    private int activeTabIndex = 1; // Index 0 = Favorites (first!), Index 1 = All (default active on open)
    private int tabPage = 0;
    private int totalTabPages = 1;

    private List<EssenceEntry> filteredEntries = List.of();
    private Set<ResourceLocation> pouredIds = Set.of();
    private Set<ResourceLocation> favoriteIds = Set.of();
    @Nullable
    private EssenceEntry currentSelected = null;
    private int currentPage = 0;
    private int totalPages = 1;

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
        this.gridLeft = this.leftPos + (PANEL_W - COLS * SLOT_SIZE) / 2;
        this.gridTop = this.topPos + 60;

        ItemStack stack = getBucketStack();
        if (stack != null) {
            this.currentSortMode = FusedEssenceBucketItem.getSortMode(stack);
        }

        // Top tab strip pagination arrows
        this.prevTabPageButton = Button.builder(Component.literal("<"), btn -> {
            if (tabPage > 0) {
                tabPage--;
                updatePageButtons();
            }
        }).bounds(leftPos + 4, topPos - 21, 18, 18).build();
        this.addRenderableWidget(this.prevTabPageButton);

        this.nextTabPageButton = Button.builder(Component.literal(">"), btn -> {
            if (tabPage < totalTabPages - 1) {
                tabPage++;
                updatePageButtons();
            }
        }).bounds(leftPos + PANEL_W - 22, topPos - 21, 18, 18).build();
        this.addRenderableWidget(this.nextTabPageButton);

        // Search box: intentionally NOT focused when screen opens
        this.searchBox = new EditBox(this.font, leftPos + 10, topPos + 26, 154, 18,
                Component.translatable("screen.infinity_essence.fused.search"));
        this.searchBox.setHint(Component.translatable("screen.infinity_essence.fused.search_hint")
                .withStyle(ChatFormatting.GRAY));
        this.searchBox.setMaxLength(64);
        this.searchBox.setResponder(text -> {
            this.currentPage = 0;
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

        // Bottom item grid pagination buttons (wide 144px center clearance so page text NEVER overlaps!)
        this.prevButton = Button.builder(Component.translatable("screen.infinity_essence.fused.prev"), btn -> {
            if (currentPage > 0) {
                currentPage--;
                updatePageButtons();
            }
        }).bounds(leftPos + 10, topPos + PANEL_H - 26, 46, 18).build();
        this.addRenderableWidget(this.prevButton);

        this.nextButton = Button.builder(Component.translatable("screen.infinity_essence.fused.next"), btn -> {
            if (currentPage < totalPages - 1) {
                currentPage++;
                updatePageButtons();
            }
        }).bounds(leftPos + PANEL_W - 56, topPos + PANEL_H - 26, 46, 18).build();
        this.addRenderableWidget(this.nextButton);

        this.setFocused(null);
        this.searchBox.setFocused(false);

        rebuildAllData();
        jumpToSelectedPage();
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
        this.currentPage = 0;
        rebuildAllData();
    }

    private Component sortButtonText() {
        return switch (currentSortMode) {
            case CREATIVE_TAB -> Component.translatable("screen.infinity_essence.fused.sort_creative");
            case NAME_ASC -> Component.translatable("screen.infinity_essence.fused.sort_name");
            case ID_ASC -> Component.translatable("screen.infinity_essence.fused.sort_id");
            case ADDED_ORDER -> Component.translatable("screen.infinity_essence.fused.sort_added");
        };
    }

    private void rebuildAllData() {
        Minecraft mc = Minecraft.getInstance();
        ItemStack stack = getBucketStack();
        if (stack == null || mc.level == null || !(stack.getItem() instanceof FusedEssenceBucketItem fused)) {
            this.allOrderedEntries = List.of();
            this.categoryTabs = List.of();
            this.filteredEntries = List.of();
            this.pouredIds = Set.of();
            this.favoriteIds = Set.of();
            this.currentSelected = null;
            this.totalPages = 1;
            this.currentPage = 0;
            this.totalTabPages = 1;
            this.tabPage = 0;
            updatePageButtons();
            return;
        }

        this.allOrderedEntries = fused.getOrderedEntries(stack, mc.level.registryAccess());
        this.currentSelected = fused.getSelectedEntry(stack, mc.level.registryAccess());
        this.pouredIds = FusedEssenceBucketItem.getPouredIds(stack);
        this.favoriteIds = FusedEssenceBucketItem.getFavoriteIds(stack);

        List<CategoryTab> tabs = new ArrayList<>();
        // Tab 0: Favorites (FIRST!)
        tabs.add(new CategoryTab(
                TabKind.FAVORITES,
                Component.translatable("screen.infinity_essence.fused.tab_favorites"),
                new ItemStack(Items.NETHER_STAR),
                null
        ));
        // Tab 1: All
        tabs.add(new CategoryTab(
                TabKind.ALL,
                Component.translatable("screen.infinity_essence.fused.tab_all"),
                new ItemStack(Items.COMPASS),
                null
        ));
        // Tab 2..N: Matching Creative Mode Tabs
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

        this.totalPages = Math.max(1, (int) Math.ceil((double) this.filteredEntries.size() / PAGE_SIZE));
        this.currentPage = Math.max(0, Math.min(this.currentPage, this.totalPages - 1));
        updatePageButtons();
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

    private void jumpToSelectedPage() {
        if (this.currentSelected == null || this.filteredEntries.isEmpty()) return;
        for (int i = 0; i < this.filteredEntries.size(); i++) {
            if (this.filteredEntries.get(i).sameTarget(this.currentSelected)) {
                this.currentPage = i / PAGE_SIZE;
                updatePageButtons();
                return;
            }
        }
    }

    private void updatePageButtons() {
        if (this.prevButton != null) {
            this.prevButton.active = this.currentPage > 0;
        }
        if (this.nextButton != null) {
            this.nextButton.active = this.currentPage < this.totalPages - 1;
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

    /**
     * Override renderBackground so Minecraft 1.21.1 does NOT apply Gaussian blur over our panel and title.
     * Renders an authentic vanilla Minecraft beveled stone-gray GUI window matching vanilla Button/EditBox widgets.
     */
    @Override
    public void renderBackground(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        guiGraphics.fill(0, 0, this.width, this.height, 0x80101010);
        // Render inactive top tabs behind the main panel edge
        renderCategoryTabs(guiGraphics, mouseX, mouseY, false);
        drawVanillaPanel(guiGraphics, leftPos, topPos, PANEL_W, PANEL_H);
        // Render active top tab seamlessly merging into the panel top border
        renderCategoryTabs(guiGraphics, mouseX, mouseY, true);
    }

    private void renderCategoryTabs(GuiGraphics guiGraphics, int mouseX, int mouseY, boolean activePass) {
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
                // Active vanilla raised tab seamlessly fused with #C6C6C6 panel top
                guiGraphics.fill(tx - 1, ty - 1, tx + TAB_W + 1, topPos, 0xFF000000);
                guiGraphics.fill(tx, ty, tx + TAB_W, ty + th, 0xFFC6C6C6);
                guiGraphics.fill(tx, ty, tx + TAB_W - 1, ty + 2, 0xFFFFFFFF);
                guiGraphics.fill(tx, ty, tx + 2, ty + th, 0xFFFFFFFF);
                guiGraphics.fill(tx + TAB_W - 2, ty + 1, tx + TAB_W, topPos, 0xFF555555);
            } else {
                // Inactive recessed tab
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

        // Colored Shimmer / Create-Purple header title with crisp drop shadow!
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

        // Render 9x5 vanilla item grid
        Minecraft mc = Minecraft.getInstance();
        int startIdx = currentPage * PAGE_SIZE;
        int endIdx = Math.min(filteredEntries.size(), startIdx + PAGE_SIZE);
        EssenceEntry hoveredEntry = null;
        boolean hoveredPoured = false;
        boolean hoveredFav = false;

        for (int slot = 0; slot < PAGE_SIZE; slot++) {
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

        if (filteredEntries.isEmpty()) {
            String emptyKey = (activeTab != null && activeTab.kind() == TabKind.FAVORITES && (searchBox == null || searchBox.getValue().isBlank()))
                    ? "screen.infinity_essence.fused.empty_favorites"
                    : "screen.infinity_essence.fused.empty_search";
            String emptyText = Component.translatable(emptyKey).getString();
            int ew = this.font.width(emptyText);
            guiGraphics.drawString(this.font, emptyText, leftPos + (PANEL_W - ew) / 2, gridTop + 44, 0xFF555555, false);
        }

        // Crisp page indicator centered cleanly between prev/next buttons (144px clear gap!)
        String pageText = Component.translatable("screen.infinity_essence.fused.page_info",
                currentPage + 1, totalPages, filteredEntries.size()).getString();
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

        // Check click on top category tabs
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
                        this.currentPage = 0;
                        applyFilter();
                        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
                    }
                    return true;
                }
            }
        }

        // Check click on item grid slots (left-click = select, right-click = toggle favorite)
        if (button == 0 || button == 1) {
            int startIdx = currentPage * PAGE_SIZE;
            int endIdx = Math.min(filteredEntries.size(), startIdx + PAGE_SIZE);
            for (int slot = 0; slot < PAGE_SIZE; slot++) {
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
                        // Right-click: toggle favorite immediately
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
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY > 0 && currentPage > 0) {
            currentPage--;
            updatePageButtons();
            return true;
        }
        if (scrollY < 0 && currentPage < totalPages - 1) {
            currentPage++;
            updatePageButtons();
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
