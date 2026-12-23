package com.infinity.essence.mixin.core;

import com.infinity.essence.item.FusedEssenceBucketItem;
import net.minecraft.core.NonNullList;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Prevents soul-bound items from being dropped out of GUIs or transferred into external containers
 * while still allowing free rearrangement inside the player's own inventory.
 */
@Mixin(AbstractContainerMenu.class)
public abstract class AbstractContainerMenuMixin {

    @Shadow
    @Final
    public NonNullList<Slot> slots;

    @Shadow
    public abstract ItemStack getCarried();

    @Shadow
    public abstract void setCarried(ItemStack stack);

    @Inject(method = "doClick", at = @At("HEAD"), cancellable = true)
    private void infinity_essence$guardSoulBoundClick(int slotId, int button, ClickType clickType, Player player, CallbackInfo ci) {
        if (player == null || player.getAbilities().instabuild) {
            return;
        }

        ItemStack carried = this.getCarried();
        boolean carriedSoulBound = FusedEssenceBucketItem.isSoulBound(carried);

        Slot targetSlot = (slotId >= 0 && slotId < this.slots.size()) ? this.slots.get(slotId) : null;
        ItemStack targetStack = targetSlot != null ? targetSlot.getItem() : ItemStack.EMPTY;
        boolean targetSoulBound = FusedEssenceBucketItem.isSoulBound(targetStack);
        boolean targetInPlayerInv = targetSlot != null && targetSlot.container instanceof Inventory;

        // 1. Block throwing out of GUI (clicking outside or pressing Q)
        if (slotId == -999 && carriedSoulBound) {
            ci.cancel();
            return;
        }
        if (clickType == ClickType.THROW && (targetSoulBound || carriedSoulBound)) {
            ci.cancel();
            return;
        }

        // 2. Block placing carried soul-bound item into any non-player-inventory slot (chests, crafting grid, anvil, etc.)
        if (carriedSoulBound && targetSlot != null && !targetInPlayerInv) {
            ci.cancel();
            return;
        }

        // 3. Block number-key / offhand swap moving a soul-bound item into an external container slot
        if (clickType == ClickType.SWAP && targetSlot != null && !targetInPlayerInv) {
            ItemStack swapStack = (button == 40)
                    ? player.getOffhandItem()
                    : (button >= 0 && button < 9 ? player.getInventory().getItem(button) : ItemStack.EMPTY);
            if (FusedEssenceBucketItem.isSoulBound(swapStack)) {
                ci.cancel();
                return;
            }
        }

        // 4. Block Shift-clicking a soul-bound item when an external container is open
        if (clickType == ClickType.QUICK_MOVE && targetSoulBound) {
            if (!((Object) this instanceof InventoryMenu)) {
                ci.cancel();
                return;
            }
            // Even in InventoryMenu, disallow shift-clicking out if somehow inside a crafting slot
            if (!targetInPlayerInv) {
                ci.cancel();
            }
        }
    }

    @Inject(method = "removed", at = @At("HEAD"))
    private void infinity_essence$returnCarriedSoulBoundOnClose(Player player, CallbackInfo ci) {
        if (player == null || player.level().isClientSide || player.getAbilities().instabuild) {
            return;
        }
        ItemStack carried = this.getCarried();
        if (FusedEssenceBucketItem.isSoulBound(carried)) {
            this.setCarried(ItemStack.EMPTY);
            if (!player.getInventory().add(carried)) {
                // Guarantee retention even if inventory is completely full: place in offhand or slot 0 swap
                ItemStack existing = player.getInventory().getItem(0);
                player.getInventory().setItem(0, carried);
                if (!existing.isEmpty()) {
                    player.drop(existing, false);
                }
            }
        }
    }
}
