package com.infinity.essence.client;

import com.infinity.essence.data.EssenceWaypointData.WaypointEntry;
import com.infinity.essence.network.EnderWarpActionPacket;
import com.infinity.essence.network.ModNetworking;
import com.infinity.essence.network.OpenEnderWarpScreenPacket;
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
import net.minecraft.world.level.Level;


import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Waystone-style warp selection screen for Ender Pearl Essence.
 * - Vanilla Minecraft beveled panel with Shimmer / Create-Purple colored title.
 * - Strict info order per row: Name | Dimension | Coordinates | Distance.
 * - Waystones-style vertically stacked ▲ / ▼ mini reorder buttons flush to the right of each warp button.
 */
public class EnderWarpScreen extends Screen {

    private static final UUID NIL_UUID = new UUID(0L, 0L);

    private static final ResourceLocation VANILLA_WIDGETS =
            new ResourceLocation("minecraft", "textures/gui/widgets.png");

    private static final int PANEL_W = 256;
    private static final int PANEL_H = 228;
    private static final int ROWS_PER_PAGE = 5;
    private static final int ROW_H = 22;

    private final OpenEnderWarpScreenPacket data;
    private final List<WaypointEntry> allWaypoints;
    private final boolean hasCurrentWaypoint;

    private int leftPos;
    private int topPos;

    private EditBox renameBox;
    private Button saveNameButton;
    private EditBox searchBox;
    private Button prevButton;
    private Button nextButton;
    private final List<Button> rowButtons = new ArrayList<>();
    private final List<MiniArrowButton> upButtons = new ArrayList<>();
    private final List<MiniArrowButton> downButtons = new ArrayList<>();

    private List<WaypointEntry> filteredWaypoints = List.of();
    private int currentPage = 0;
    private int totalPages = 1;

    public EnderWarpScreen(OpenEnderWarpScreenPacket data) {
        super(Component.translatable("screen.infinity_essence.warp.title"));
        this.data = data;
        this.allWaypoints = new ArrayList<>(data.waypoints());
        this.hasCurrentWaypoint = !NIL_UUID.equals(data.currentWaypointId());
    }

    @Override
    protected void init() {
        super.init();

        this.leftPos = (this.width - PANEL_W) / 2;
        this.topPos = (this.height - PANEL_H) / 2;

        // Current waypoint name edit box + Save button
        String currentName = findCurrentName();
        this.renameBox = new EditBox(this.font, leftPos + 10, topPos + 26, 186, 18,
                Component.translatable("screen.infinity_essence.warp.rename"));
        this.renameBox.setMaxLength(32);
        if (hasCurrentWaypoint) {
            this.renameBox.setValue(currentName);
            this.renameBox.setEditable(true);
        } else {
            this.renameBox.setValue("");
            this.renameBox.setHint(Component.translatable("screen.infinity_essence.warp.rename_stand_hint")
                    .withStyle(ChatFormatting.GRAY));
            this.renameBox.setEditable(false);
        }
        this.renameBox.setFocused(false);
        this.addRenderableWidget(this.renameBox);

        this.saveNameButton = Button.builder(Component.translatable("screen.infinity_essence.warp.save_name"), btn -> {
            if (!hasCurrentWaypoint) return;
            String trimmed = this.renameBox.getValue().trim();
            if (!trimmed.isEmpty()) {
                ModNetworking.sendToServer(EnderWarpActionPacket.rename(data.currentWaypointId(), trimmed));
                updateLocalName(trimmed);
                refreshList();
            }
        }).bounds(leftPos + 200, topPos + 26, 46, 18).build();
        this.saveNameButton.active = hasCurrentWaypoint;
        this.addRenderableWidget(this.saveNameButton);

        // Search box (unfocused on open)
        this.searchBox = new EditBox(this.font, leftPos + 10, topPos + 50, PANEL_W - 20, 18,
                Component.translatable("screen.infinity_essence.warp.search"));
        this.searchBox.setHint(Component.translatable("screen.infinity_essence.warp.search_hint")
                .withStyle(ChatFormatting.GRAY));
        this.searchBox.setMaxLength(48);
        this.searchBox.setResponder(text -> {
            this.currentPage = 0;
            refreshList();
        });
        this.searchBox.setFocused(false);
        this.addRenderableWidget(this.searchBox);

        // 5 Waypoint rows: [Main Warp Button (216px)] + Waystones-style stacked [▲ / ▼ (18x10 each)] flush right!
        this.rowButtons.clear();
        this.upButtons.clear();
        this.downButtons.clear();
        for (int i = 0; i < ROWS_PER_PAGE; i++) {
            final int rowIndex = i;
            int ry = topPos + 74 + i * ROW_H;

            Button rowBtn = Button.builder(Component.empty(), btn -> onClickRow(rowIndex))
                    .bounds(leftPos + 10, ry, 216, 20)
                    .build();
            this.rowButtons.add(rowBtn);
            this.addRenderableWidget(rowBtn);

            MiniArrowButton upBtn = new MiniArrowButton(leftPos + 228, ry, 18, 10, true,
                    btn -> onMoveRow(rowIndex, -1));
            this.upButtons.add(upBtn);
            this.addRenderableWidget(upBtn);

            MiniArrowButton downBtn = new MiniArrowButton(leftPos + 228, ry + 10, 18, 10, false,
                    btn -> onMoveRow(rowIndex, 1));
            this.downButtons.add(downBtn);
            this.addRenderableWidget(downBtn);
        }

        // Pagination buttons
        this.prevButton = Button.builder(Component.translatable("screen.infinity_essence.fused.prev"), btn -> {
            if (currentPage > 0) {
                currentPage--;
                updateRowButtons();
            }
        }).bounds(leftPos + 10, topPos + PANEL_H - 26, 46, 18).build();
        this.addRenderableWidget(this.prevButton);

        this.nextButton = Button.builder(Component.translatable("screen.infinity_essence.fused.next"), btn -> {
            if (currentPage < totalPages - 1) {
                currentPage++;
                updateRowButtons();
            }
        }).bounds(leftPos + PANEL_W - 56, topPos + PANEL_H - 26, 46, 18).build();
        this.addRenderableWidget(this.nextButton);

        this.setFocused(null);
        refreshList();
    }

    private String findCurrentName() {
        if (!hasCurrentWaypoint) return "";
        for (WaypointEntry entry : allWaypoints) {
            if (entry.id().equals(data.currentWaypointId())) {
                return entry.name();
            }
        }
        return "";
    }

    private void updateLocalName(String newName) {
        for (int i = 0; i < allWaypoints.size(); i++) {
            WaypointEntry entry = allWaypoints.get(i);
            if (entry.id().equals(data.currentWaypointId())) {
                allWaypoints.set(i, new WaypointEntry(entry.id(), entry.dimension(), entry.pos(), newName));
                break;
            }
        }
    }

    private void refreshList() {
        String query = this.searchBox != null ? this.searchBox.getValue().trim().toLowerCase(Locale.ROOT) : "";
        if (query.isEmpty()) {
            this.filteredWaypoints = new ArrayList<>(allWaypoints);
        } else {
            List<WaypointEntry> matched = new ArrayList<>();
            for (WaypointEntry entry : allWaypoints) {
                if (entry.name().toLowerCase(Locale.ROOT).contains(query)
                        || entry.dimension().toString().toLowerCase(Locale.ROOT).contains(query)
                        || formatDimension(entry.dimension()).toLowerCase(Locale.ROOT).contains(query)) {
                    matched.add(entry);
                }
            }
            this.filteredWaypoints = matched;
        }
        this.totalPages = Math.max(1, (int) Math.ceil((double) this.filteredWaypoints.size() / ROWS_PER_PAGE));
        this.currentPage = Math.max(0, Math.min(this.currentPage, this.totalPages - 1));
        updateRowButtons();
    }

    private void updateRowButtons() {
        int start = currentPage * ROWS_PER_PAGE;
        for (int i = 0; i < ROWS_PER_PAGE; i++) {
            Button btn = rowButtons.get(i);
            MiniArrowButton upBtn = upButtons.get(i);
            MiniArrowButton downBtn = downButtons.get(i);
            int idx = start + i;
            if (idx < filteredWaypoints.size()) {
                WaypointEntry entry = filteredWaypoints.get(idx);
                boolean isCurrent = hasCurrentWaypoint && entry.id().equals(data.currentWaypointId());
                boolean sameDim = entry.dimension().equals(data.currentDimension());
                boolean allowed = !isCurrent && (sameDim || data.allowCrossDimension());

                btn.visible = true;
                btn.active = allowed;
                btn.setMessage(Component.literal(buildRowLabel(entry, isCurrent, sameDim)));

                int masterIdx = indexInMaster(entry);
                upBtn.visible = true;
                upBtn.active = masterIdx > 0;
                downBtn.visible = true;
                downBtn.active = masterIdx >= 0 && masterIdx < allWaypoints.size() - 1;
            } else {
                btn.visible = false;
                btn.active = false;
                upBtn.visible = false;
                upBtn.active = false;
                downBtn.visible = false;
                downBtn.active = false;
            }
        }
        if (prevButton != null) {
            prevButton.active = currentPage > 0;
        }
        if (nextButton != null) {
            nextButton.active = currentPage < totalPages - 1;
        }
    }

    private int indexInMaster(WaypointEntry entry) {
        for (int i = 0; i < allWaypoints.size(); i++) {
            if (allWaypoints.get(i).id().equals(entry.id())) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Formats strictly in order: Name | Dimension | Coordinates | Distance.
     */
    private String buildRowLabel(WaypointEntry entry, boolean isCurrent, boolean sameDim) {
        String dimText = formatDimension(entry.dimension());
        String coordsText = "(" + entry.pos().getX() + ", " + entry.pos().getY() + ", " + entry.pos().getZ() + ")";
        String distText = formatDistance(entry, isCurrent, sameDim);

        String suffix = " | " + dimText + " | " + coordsText + " | " + distText;
        String name = entry.name();
        int maxPixels = 204;
        int suffixW = this.font.width(suffix);
        int availNameW = Math.max(24, maxPixels - suffixW);
        if (this.font.width(name) > availNameW) {
            name = this.font.plainSubstrByWidth(name, Math.max(12, availNameW - this.font.width("…"))) + "…";
        }
        return name + suffix;
    }

    private String formatDistance(WaypointEntry entry, boolean isCurrent, boolean sameDim) {
        if (isCurrent) {
            return Component.translatable("screen.infinity_essence.warp.current_tag").getString();
        }
        if (sameDim) {
            int dist = (int) Math.round(Math.sqrt(entry.pos().distSqr(data.currentPos())));
            return dist + "m";
        }
        return Component.translatable("screen.infinity_essence.warp.cross_dim_tag").getString();
    }

    private static String formatDimension(ResourceLocation dim) {
        if (Level.OVERWORLD.location().equals(dim)) {
            return Component.translatable("screen.infinity_essence.warp.dim_overworld").getString();
        }
        if (Level.NETHER.location().equals(dim)) {
            return Component.translatable("screen.infinity_essence.warp.dim_nether").getString();
        }
        if (Level.END.location().equals(dim)) {
            return Component.translatable("screen.infinity_essence.warp.dim_end").getString();
        }
        return dim.getPath();
    }

    private void onClickRow(int rowIndex) {
        int idx = currentPage * ROWS_PER_PAGE + rowIndex;
        if (idx < 0 || idx >= filteredWaypoints.size()) {
            return;
        }
        WaypointEntry target = filteredWaypoints.get(idx);
        if (hasCurrentWaypoint && target.id().equals(data.currentWaypointId())) {
            return;
        }
        ModNetworking.sendToServer(EnderWarpActionPacket.teleport(target.id()));
        this.onClose();
    }

    private void onMoveRow(int rowIndex, int delta) {
        int idx = currentPage * ROWS_PER_PAGE + rowIndex;
        if (idx < 0 || idx >= filteredWaypoints.size()) {
            return;
        }
        WaypointEntry target = filteredWaypoints.get(idx);
        int masterIdx = indexInMaster(target);
        if (masterIdx < 0) {
            return;
        }
        int newIdx = Math.max(0, Math.min(allWaypoints.size() - 1, masterIdx + delta));
        if (newIdx == masterIdx) {
            return;
        }
        WaypointEntry moved = allWaypoints.remove(masterIdx);
        allWaypoints.add(newIdx, moved);
        ModNetworking.sendToServer(EnderWarpActionPacket.move(target.id(), delta));
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.1f));
        refreshList();
    }

    @Override
    public void renderBackground(GuiGraphics guiGraphics) {
        super.renderBackground(guiGraphics);
        FusedEssenceScreen.drawVanillaPanel(guiGraphics, leftPos, topPos, PANEL_W, PANEL_H);
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(guiGraphics);
        super.render(guiGraphics, mouseX, mouseY, partialTick);

        // Colored Shimmer / Create-Purple header title (matching FusedEssenceScreen)
        guiGraphics.drawCenteredString(this.font, EssenceVisuals.styledName(this.title.getString()),
                leftPos + PANEL_W / 2, topPos + 9, 0xFFFFFF);

        boolean noTargets = hasCurrentWaypoint ? filteredWaypoints.size() <= 1 : filteredWaypoints.isEmpty();
        if (noTargets && (searchBox == null || searchBox.getValue().isBlank())) {
            String hint = Component.translatable(allWaypoints.isEmpty()
                    ? "screen.infinity_essence.warp.none_placed"
                    : "screen.infinity_essence.warp.need_more").getString();
            int hw = this.font.width(hint);
            guiGraphics.drawString(this.font, hint, leftPos + (PANEL_W - hw) / 2, topPos + 152, 0xFF555555, false);
        }

        // Bottom page indicator
        String footer = data.xpCostLevels() > 0
                ? Component.translatable("screen.infinity_essence.warp.page_with_cost",
                currentPage + 1, totalPages, data.xpCostLevels()).getString()
                : Component.translatable("screen.infinity_essence.fused.page_info",
                currentPage + 1, totalPages, filteredWaypoints.size()).getString();
        int fw = this.font.width(footer);
        guiGraphics.drawString(this.font, footer, leftPos + (PANEL_W - fw) / 2, topPos + PANEL_H - 21, 0xFF404040, false);

        // Hover tooltips
        int start = currentPage * ROWS_PER_PAGE;
        for (int i = 0; i < ROWS_PER_PAGE; i++) {
            int idx = start + i;
            if (idx >= filteredWaypoints.size()) break;
            WaypointEntry entry = filteredWaypoints.get(idx);
            if (rowButtons.get(i).isMouseOver(mouseX, mouseY)) {
                boolean isCurrent = hasCurrentWaypoint && entry.id().equals(data.currentWaypointId());
                boolean sameDim = entry.dimension().equals(data.currentDimension());
                List<Component> lines = new ArrayList<>();
                lines.add(EssenceVisuals.styledName(entry.name()));
                lines.add(Component.translatable("screen.infinity_essence.warp.tooltip_dim", formatDimension(entry.dimension()))
                        .withStyle(ChatFormatting.AQUA));
                lines.add(Component.translatable("screen.infinity_essence.warp.tooltip_coords",
                        entry.pos().getX(), entry.pos().getY(), entry.pos().getZ()).withStyle(ChatFormatting.GRAY));
                lines.add(Component.translatable("screen.infinity_essence.warp.tooltip_dist",
                        formatDistance(entry, isCurrent, sameDim)).withStyle(ChatFormatting.YELLOW));
                guiGraphics.renderComponentTooltip(this.font, lines, mouseX, mouseY);
                return;
            }
            if (upButtons.get(i).isMouseOver(mouseX, mouseY)) {
                guiGraphics.renderTooltip(this.font, Component.translatable("screen.infinity_essence.warp.move_up"), mouseX, mouseY);
                return;
            }
            if (downButtons.get(i).isMouseOver(mouseX, mouseY)) {
                guiGraphics.renderTooltip(this.font, Component.translatable("screen.infinity_essence.warp.move_down"), mouseX, mouseY);
                return;
            }
        }
        if (this.searchBox != null && this.searchBox.isMouseOver(mouseX, mouseY) && !this.searchBox.getValue().isEmpty()) {
            guiGraphics.renderTooltip(this.font,
                    Component.translatable("screen.infinity_essence.fused.search_right_click_clear")
                            .withStyle(ChatFormatting.GRAY),
                    mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 1 && this.searchBox != null && this.searchBox.isMouseOver(mouseX, mouseY)) {
            if (!this.searchBox.getValue().isEmpty()) {
                this.searchBox.setValue("");
                this.currentPage = 0;
                refreshList();
                Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
            }
            this.searchBox.setFocused(true);
            this.setFocused(this.searchBox);
            return true;
        }
        if (this.renameBox != null && !this.renameBox.isMouseOver(mouseX, mouseY)) {
            this.renameBox.setFocused(false);
        }
        if (this.searchBox != null && !this.searchBox.isMouseOver(mouseX, mouseY)) {
            this.searchBox.setFocused(false);
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        if (scrollY > 0 && currentPage > 0) {
            currentPage--;
            updateRowButtons();
            return true;
        }
        if (scrollY < 0 && currentPage < totalPages - 1) {
            currentPage++;
            updateRowButtons();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        boolean typing = (renameBox != null && renameBox.isFocused())
                || (searchBox != null && searchBox.isFocused());
        if (!typing && Minecraft.getInstance().options.keyInventory.matches(keyCode, scanCode)) {
            this.onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /**
     * Compact Waystones-style half-height stacked ▲ / ▼ arrow button rendered in crisp vanilla beveled style.
     */
    private static class MiniArrowButton extends Button {

        private final boolean up;

        MiniArrowButton(int x, int y, int width, int height, boolean up, OnPress onPress) {
            super(x, y, width, height, Component.empty(), onPress, DEFAULT_NARRATION);
            this.up = up;
        }

        @Override
        protected void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
            int x = getX();
            int y = getY();
            int w = getWidth();
            int h = getHeight();

            // Sample genuine vanilla widgets.png button corners (200x20 button strip at v=46/66/86)
            int v = !this.active ? 46 : (this.isHoveredOrFocused() ? 86 : 66);
            int leftW = w / 2;
            int rightW = w - leftW;
            int topH = h / 2;
            int botH = h - topH;

            guiGraphics.setColor(1.0f, 1.0f, 1.0f, this.alpha);
            guiGraphics.blit(VANILLA_WIDGETS, x, y, 0, v, leftW, topH, 256, 256);
            guiGraphics.blit(VANILLA_WIDGETS, x + leftW, y, 200 - rightW, v, rightW, topH, 256, 256);
            guiGraphics.blit(VANILLA_WIDGETS, x, y + topH, 0, v + 20 - botH, leftW, botH, 256, 256);
            guiGraphics.blit(VANILLA_WIDGETS, x + leftW, y + topH, 200 - rightW, v + 20 - botH, rightW, botH, 256, 256);
            guiGraphics.setColor(1.0f, 1.0f, 1.0f, 1.0f);

            // Pixel-crisp centered triangle arrow (▲ or ▼)
            int arrowColor = this.active ? (this.isHoveredOrFocused() ? 0xFFFFFFA0 : 0xFFFFFFFF) : 0xFFA0A0A0;
            int cx = x + w / 2;
            int cy = y + h / 2;
            if (up) {
                guiGraphics.fill(cx, cy - 2, cx + 1, cy - 1, arrowColor);
                guiGraphics.fill(cx - 1, cy - 1, cx + 2, cy, arrowColor);
                guiGraphics.fill(cx - 2, cy, cx + 3, cy + 1, arrowColor);
                guiGraphics.fill(cx - 3, cy + 1, cx + 4, cy + 2, arrowColor);
            } else {
                guiGraphics.fill(cx - 3, cy - 2, cx + 4, cy - 1, arrowColor);
                guiGraphics.fill(cx - 2, cy - 1, cx + 3, cy, arrowColor);
                guiGraphics.fill(cx - 1, cy, cx + 2, cy + 1, arrowColor);
                guiGraphics.fill(cx, cy + 1, cx + 1, cy + 2, arrowColor);
            }
        }
    }
}
