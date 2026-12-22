package com.infinity.essence.client;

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
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Crisp, non-blurry, searchable, paginated, sortable selection GUI for Fused & Ultimate Essence Buckets.
 * - Overrides renderBackground() so Minecraft 1.21.1's Gaussian menu blur NEVER blurs the panel or title!
 * - Search box is intentionally NOT focused on open.
 * - Already-poured entries are visually grayed out with a subtle checkmark badge.
 */
public class FusedEssenceScreen extends Screen {

    private static final int COLS = 9;
    private static final int ROWS = 5;
    private static final int PAGE_SIZE = COLS * ROWS;
    private static final int SLOT_SIZE = 20;

    private static final int PANEL_W = 220;
    private static final int PANEL_H = 206;

    private final InteractionHand hand;

    private int leftPos;
    private int topPos;
    private int gridLeft;
    private int gridTop;

    private EditBox searchBox;
    private Button clearSearchButton;
    private Button sortButton;
    private Button prevButton;
    private Button nextButton;

    private SortMode currentSortMode = SortMode.CREATIVE_TAB;
    private List<EssenceEntry> filteredEntries = List.of();
    private Set<ResourceLocation> pouredIds = Set.of();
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
        this.topPos = (this.height - PANEL_H) / 2;
        this.gridLeft = this.leftPos + (PANEL_W - COLS * SLOT_SIZE) / 2;
        this.gridTop = this.topPos + 58;

        ItemStack stack = getBucketStack();
        if (stack != null) {
            this.currentSortMode = FusedEssenceBucketItem.getSortMode(stack);
        }

        // Search box: intentionally NOT focused when screen opens!
        this.searchBox = new EditBox(this.font, leftPos + 10, topPos + 30, 118, 18,
                Component.translatable("screen.infinity_essence.fused.search"));
        this.searchBox.setHint(Component.translatable("screen.infinity_essence.fused.search_hint")
                .withStyle(ChatFormatting.GRAY));
        this.searchBox.setMaxLength(64);
        this.searchBox.setResponder(text -> {
            this.currentPage = 0;
            refreshEntries();
        });
        this.searchBox.setFocused(false);
        this.addRenderableWidget(this.searchBox);

        this.clearSearchButton = Button.builder(Component.literal("×"), btn -> {
            this.searchBox.setValue("");
            this.searchBox.setFocused(false);
            this.setFocused(null);
        }).bounds(leftPos + 130, topPos + 30, 18, 18).build();
        this.addRenderableWidget(this.clearSearchButton);

        this.sortButton = Button.builder(sortButtonText(), btn -> cycleSortMode())
                .bounds(leftPos + 152, topPos + 30, 58, 18)
                .build();
        this.addRenderableWidget(this.sortButton);

        this.prevButton = Button.builder(Component.translatable("screen.infinity_essence.fused.prev"), btn -> {
            if (currentPage > 0) {
                currentPage--;
                updatePageButtons();
            }
        }).bounds(leftPos + 10, topPos + PANEL_H - 26, 48, 18).build();
        this.addRenderableWidget(this.prevButton);

        this.nextButton = Button.builder(Component.translatable("screen.infinity_essence.fused.next"), btn -> {
            if (currentPage < totalPages - 1) {
                currentPage++;
                updatePageButtons();
            }
        }).bounds(leftPos + PANEL_W - 58, topPos + PANEL_H - 26, 48, 18).build();
        this.addRenderableWidget(this.nextButton);

        // Explicitly ensure nothing (especially searchBox) is focused on open!
        this.setFocused(null);
        this.searchBox.setFocused(false);

        refreshEntries();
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
        refreshEntries();
    }

    private Component sortButtonText() {
        return switch (currentSortMode) {
            case CREATIVE_TAB -> Component.translatable("screen.infinity_essence.fused.sort_creative");
            case NAME_ASC -> Component.translatable("screen.infinity_essence.fused.sort_name");
            case ID_ASC -> Component.translatable("screen.infinity_essence.fused.sort_id");
            case ADDED_ORDER -> Component.translatable("screen.infinity_essence.fused.sort_added");
        };
    }

    private void refreshEntries() {
        Minecraft mc = Minecraft.getInstance();
        ItemStack stack = getBucketStack();
        if (stack == null || mc.level == null || !(stack.getItem() instanceof FusedEssenceBucketItem fused)) {
            this.filteredEntries = List.of();
            this.pouredIds = Set.of();
            this.currentSelected = null;
            this.totalPages = 1;
            this.currentPage = 0;
            updatePageButtons();
            return;
        }

        List<EssenceEntry> all = fused.getOrderedEntries(stack, mc.level.registryAccess());
        this.currentSelected = fused.getSelectedEntry(stack, mc.level.registryAccess());
        this.pouredIds = FusedEssenceBucketItem.getPouredIds(stack);

        String query = this.searchBox != null ? this.searchBox.getValue().trim().toLowerCase(Locale.ROOT) : "";
        if (query.isEmpty()) {
            this.filteredEntries = all;
        } else {
            List<EssenceEntry> matched = new ArrayList<>();
            for (EssenceEntry entry : all) {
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
    }

    /**
     * Override renderBackground so Minecraft 1.21.1 does NOT apply Gaussian blur over our panel and title.
     * Renders an authentic vanilla Minecraft beveled stone-gray GUI window matching vanilla Button/EditBox widgets.
     */
    @Override
    public void renderBackground(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        // Subtle dim backdrop without Gaussian blur
        guiGraphics.fill(0, 0, this.width, this.height, 0x80101010);
        drawVanillaPanel(guiGraphics, leftPos, topPos, PANEL_W, PANEL_H);
    }

    public static void drawVanillaPanel(GuiGraphics guiGraphics, int x, int y, int w, int h) {
        // Outer 1px black frame
        guiGraphics.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF000000);
        // Classic Minecraft panel interior (#C6C6C6)
        guiGraphics.fill(x, y, x + w, y + h, 0xFFC6C6C6);
        // Top & left raised white highlight (2px)
        guiGraphics.fill(x, y, x + w - 1, y + 2, 0xFFFFFFFF);
        guiGraphics.fill(x, y, x + 2, y + h - 1, 0xFFFFFFFF);
        // Bottom & right raised dark shadow (2px)
        guiGraphics.fill(x + 1, y + h - 2, x + w, y + h, 0xFF555555);
        guiGraphics.fill(x + w - 2, y + 1, x + w, y + h, 0xFF555555);
        // Corner transition pixels
        guiGraphics.fill(x + w - 2, y, x + w, y + 2, 0xFFC6C6C6);
        guiGraphics.fill(x, y + h - 2, x + 2, y + h, 0xFFC6C6C6);
    }

    public static void drawVanillaSlot(GuiGraphics guiGraphics, int sx, int sy, int size, boolean selected, boolean poured) {
        if (selected) {
            // Crisp highlight border around selected vanilla slot
            guiGraphics.fill(sx, sy, sx + size, sy + size, 0xFF3C8527);
            guiGraphics.fill(sx + 1, sy + 1, sx + size - 1, sy + size - 1, poured ? 0xFF7B857B : 0xFFA2BD9E);
            return;
        }
        // Classic Minecraft inset slot bevel (#373737 top/left, #FFFFFF bottom/right, #8B8B8B center)
        guiGraphics.fill(sx + 1, sy + 1, sx + size - 1, sy + size - 1, 0xFF373737);
        guiGraphics.fill(sx + 2, sy + 2, sx + size - 1, sy + size - 1, 0xFFFFFFFF);
        guiGraphics.fill(sx + 2, sy + 2, sx + size - 2, sy + size - 2, poured ? 0xFF767676 : 0xFF8B8B8B);
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        // super.render calls our crisp renderBackground() first, then renders all widgets cleanly on top
        super.render(guiGraphics, mouseX, mouseY, partialTick);

        ItemStack bucketStack = getBucketStack();
        FusedEssenceBucketItem fusedItem = (bucketStack != null && bucketStack.getItem() instanceof FusedEssenceBucketItem f) ? f : null;

        // Classic vanilla dark-gray header title (no drop shadow, matching Chest / Crafting Table UI)
        String rawTitle = bucketStack != null
                ? Component.translatable(bucketStack.getDescriptionId()).getString()
                : this.title.getString();
        int titleW = this.font.width(rawTitle);
        guiGraphics.drawString(this.font, rawTitle, leftPos + (PANEL_W - titleW) / 2, topPos + 10, 0xFF404040, false);

        // Render 9x5 vanilla item grid
        Minecraft mc = Minecraft.getInstance();
        int startIdx = currentPage * PAGE_SIZE;
        int endIdx = Math.min(filteredEntries.size(), startIdx + PAGE_SIZE);
        EssenceEntry hoveredEntry = null;
        boolean hoveredPoured = false;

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
                boolean isSelected = currentSelected != null && currentSelected.sameTarget(entry);
                boolean isHovered = mouseX >= sx && mouseX < sx + SLOT_SIZE && mouseY >= sy && mouseY < sy + SLOT_SIZE;

                drawVanillaSlot(guiGraphics, sx, sy, SLOT_SIZE, isSelected, isPoured);

                ItemStack icon = entry.toDisplayStack(mc.level != null ? mc.level.registryAccess() : null);
                if (!icon.isEmpty()) {
                    guiGraphics.renderItem(icon, sx + 2, sy + 2);
                }

                // Visually gray out already-poured entries on top of the item icon (z=200 sits cleanly over 3D item)
                if (isPoured) {
                    guiGraphics.pose().pushPose();
                    guiGraphics.pose().translate(0, 0, 200);
                    guiGraphics.fill(sx + 2, sy + 2, sx + SLOT_SIZE - 2, sy + SLOT_SIZE - 2, 0x99555555);
                    guiGraphics.drawString(this.font, "✓", sx + 12, sy + 11, 0xFFE8FFE8, true);
                    guiGraphics.pose().popPose();
                }

                if (isHovered) {
                    guiGraphics.pose().pushPose();
                    guiGraphics.pose().translate(0, 0, 250);
                    guiGraphics.fill(sx + 2, sy + 2, sx + SLOT_SIZE - 2, sy + SLOT_SIZE - 2, 0x80FFFFFF);
                    guiGraphics.pose().popPose();
                    hoveredEntry = entry;
                    hoveredPoured = isPoured;
                }
            } else {
                // Empty unused vanilla slot
                drawVanillaSlot(guiGraphics, sx, sy, SLOT_SIZE, false, false);
            }
        }

        if (filteredEntries.isEmpty()) {
            String emptyText = Component.translatable("screen.infinity_essence.fused.empty_search").getString();
            int ew = this.font.width(emptyText);
            guiGraphics.drawString(this.font, emptyText, leftPos + (PANEL_W - ew) / 2, gridTop + 44, 0xFF555555, false);
        }

        // Crisp vanilla dark-gray page indicator
        String pageText = Component.translatable("screen.infinity_essence.fused.page_info",
                currentPage + 1, totalPages, filteredEntries.size()).getString();
        int pw = this.font.width(pageText);
        guiGraphics.drawString(this.font, pageText, leftPos + (PANEL_W - pw) / 2, topPos + PANEL_H - 21, 0xFF404040, false);

        // Tooltip for hovered entry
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
            if (hoveredPoured) {
                lines.add(Component.translatable("screen.infinity_essence.fused.poured_tag").withStyle(ChatFormatting.GRAY));
            }
            if (currentSelected != null && currentSelected.sameTarget(hoveredEntry)) {
                lines.add(Component.translatable("screen.infinity_essence.fused.selected_tag").withStyle(ChatFormatting.GREEN));
            } else {
                lines.add(Component.translatable("screen.infinity_essence.fused.click_to_select").withStyle(ChatFormatting.GRAY));
            }
            guiGraphics.renderComponentTooltip(this.font, lines, mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!this.searchBox.isMouseOver(mouseX, mouseY)) {
            this.searchBox.setFocused(false);
        }

        if (button == 0) {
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
                    PacketDistributor.sendToServer(FusedBucketActionPayload.select(hand == InteractionHand.MAIN_HAND, chosen));
                    Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.AMETHYST_BLOCK_CHIME, 1.25f));
                    this.onClose();
                    return true;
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
