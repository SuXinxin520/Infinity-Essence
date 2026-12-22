package com.infinity.essence.client;

import com.infinity.essence.data.EssenceWaypointData.WaypointEntry;
import com.infinity.essence.network.EnderWarpActionPayload;
import com.infinity.essence.network.OpenEnderWarpScreenPayload;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Waystone-style warp selection screen opened when touching Ender Pearl Essence.
 * Uses crisp vanilla Minecraft stone-gray beveled GUI styling matching vanilla buttons.
 */
public class EnderWarpScreen extends Screen {

    private static final int PANEL_W = 248;
    private static final int PANEL_H = 224;
    private static final int ROWS_PER_PAGE = 5;
    private static final int ROW_H = 22;

    private final OpenEnderWarpScreenPayload data;
    private final List<WaypointEntry> allWaypoints;

    private int leftPos;
    private int topPos;

    private EditBox renameBox;
    private Button saveNameButton;
    private EditBox searchBox;
    private Button prevButton;
    private Button nextButton;
    private final List<Button> rowButtons = new ArrayList<>();

    private List<WaypointEntry> filteredWaypoints = List.of();
    private int currentPage = 0;
    private int totalPages = 1;

    public EnderWarpScreen(OpenEnderWarpScreenPayload data) {
        super(Component.translatable("screen.infinity_essence.warp.title"));
        this.data = data;
        this.allWaypoints = new ArrayList<>(data.waypoints());
    }

    @Override
    protected void init() {
        super.init();

        this.leftPos = (this.width - PANEL_W) / 2;
        this.topPos = (this.height - PANEL_H) / 2;

        // Current waypoint name edit box + Save button
        String currentName = findCurrentName();
        this.renameBox = new EditBox(this.font, leftPos + 10, topPos + 24, 178, 18,
                Component.translatable("screen.infinity_essence.warp.rename"));
        this.renameBox.setMaxLength(32);
        this.renameBox.setValue(currentName);
        this.renameBox.setFocused(false);
        this.addRenderableWidget(this.renameBox);

        this.saveNameButton = Button.builder(Component.translatable("screen.infinity_essence.warp.save_name"), btn -> {
            String trimmed = this.renameBox.getValue().trim();
            if (!trimmed.isEmpty()) {
                PacketDistributor.sendToServer(EnderWarpActionPayload.rename(data.currentWaypointId(), trimmed));
                updateLocalName(trimmed);
                refreshList();
            }
        }).bounds(leftPos + 192, topPos + 24, 46, 18).build();
        this.addRenderableWidget(this.saveNameButton);

        // Search box (unfocused on open)
        this.searchBox = new EditBox(this.font, leftPos + 10, topPos + 48, PANEL_W - 20, 18,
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

        // 5 Waypoint row buttons
        this.rowButtons.clear();
        for (int i = 0; i < ROWS_PER_PAGE; i++) {
            final int rowIndex = i;
            Button rowBtn = Button.builder(Component.empty(), btn -> onClickRow(rowIndex))
                    .bounds(leftPos + 10, topPos + 72 + i * ROW_H, PANEL_W - 20, 20)
                    .build();
            this.rowButtons.add(rowBtn);
            this.addRenderableWidget(rowBtn);
        }

        // Pagination buttons
        this.prevButton = Button.builder(Component.translatable("screen.infinity_essence.fused.prev"), btn -> {
            if (currentPage > 0) {
                currentPage--;
                updateRowButtons();
            }
        }).bounds(leftPos + 10, topPos + PANEL_H - 26, 48, 18).build();
        this.addRenderableWidget(this.prevButton);

        this.nextButton = Button.builder(Component.translatable("screen.infinity_essence.fused.next"), btn -> {
            if (currentPage < totalPages - 1) {
                currentPage++;
                updateRowButtons();
            }
        }).bounds(leftPos + PANEL_W - 58, topPos + PANEL_H - 26, 48, 18).build();
        this.addRenderableWidget(this.nextButton);

        this.setFocused(null);
        refreshList();
    }

    private String findCurrentName() {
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
                        || entry.dimension().toString().toLowerCase(Locale.ROOT).contains(query)) {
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
            int idx = start + i;
            if (idx < filteredWaypoints.size()) {
                WaypointEntry entry = filteredWaypoints.get(idx);
                boolean isCurrent = entry.id().equals(data.currentWaypointId());
                boolean sameDim = entry.dimension().equals(data.currentDimension());
                boolean allowed = !isCurrent && (sameDim || data.allowCrossDimension());

                String label = buildRowLabel(entry, isCurrent, sameDim);
                btn.visible = true;
                btn.active = allowed;
                btn.setMessage(Component.literal(label));
            } else {
                btn.visible = false;
                btn.active = false;
            }
        }
        if (prevButton != null) {
            prevButton.active = currentPage > 0;
        }
        if (nextButton != null) {
            nextButton.active = currentPage < totalPages - 1;
        }
    }

    private String buildRowLabel(WaypointEntry entry, boolean isCurrent, boolean sameDim) {
        String name = entry.name();
        if (name.length() > 18) {
            name = name.substring(0, 17) + "…";
        }
        if (isCurrent) {
            return name + " [" + Component.translatable("screen.infinity_essence.warp.current_tag").getString() + "]";
        }
        if (sameDim) {
            int dist = (int) Math.round(Math.sqrt(entry.pos().distSqr(data.currentPos())));
            return name + " (" + dist + "m)";
        }
        return name + " [" + formatDimension(entry.dimension()) + "]";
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
        if (target.id().equals(data.currentWaypointId())) {
            return;
        }
        PacketDistributor.sendToServer(EnderWarpActionPayload.teleport(target.id()));
        this.onClose();
    }

    @Override
    public void renderBackground(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        guiGraphics.fill(0, 0, this.width, this.height, 0x80101010);
        FusedEssenceScreen.drawVanillaPanel(guiGraphics, leftPos, topPos, PANEL_W, PANEL_H);
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        super.render(guiGraphics, mouseX, mouseY, partialTick);

        String titleText = this.title.getString();
        int tw = this.font.width(titleText);
        guiGraphics.drawString(this.font, titleText, leftPos + (PANEL_W - tw) / 2, topPos + 9, 0xFF404040, false);

        if (filteredWaypoints.size() <= 1 && (searchBox == null || searchBox.getValue().isBlank())) {
            String hint = Component.translatable("screen.infinity_essence.warp.need_more").getString();
            int hw = this.font.width(hint);
            guiGraphics.drawString(this.font, hint, leftPos + (PANEL_W - hw) / 2, topPos + 148, 0xFF555555, false);
        }

        // Cost hint or page info in bottom center
        String footer = data.xpCostLevels() > 0
                ? Component.translatable("screen.infinity_essence.warp.page_with_cost",
                currentPage + 1, totalPages, data.xpCostLevels()).getString()
                : Component.translatable("screen.infinity_essence.fused.page_info",
                currentPage + 1, totalPages, filteredWaypoints.size()).getString();
        int fw = this.font.width(footer);
        guiGraphics.drawString(this.font, footer, leftPos + (PANEL_W - fw) / 2, topPos + PANEL_H - 21, 0xFF404040, false);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (this.renameBox != null && !this.renameBox.isMouseOver(mouseX, mouseY)) {
            this.renameBox.setFocused(false);
        }
        if (this.searchBox != null && !this.searchBox.isMouseOver(mouseX, mouseY)) {
            this.searchBox.setFocused(false);
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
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
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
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
}
