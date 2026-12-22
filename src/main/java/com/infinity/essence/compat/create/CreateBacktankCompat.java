package com.infinity.essence.compat.create;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.util.DurabilityRepairHelper;
import com.simibubi.create.content.equipment.armor.BacktankItem;
import com.simibubi.create.content.equipment.armor.BacktankUtil;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.IItemHandlerModifiable;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * Optional Create Backtank pressurized air refill helper for 1.20.1 Forge (compatible with Create 0.5.1 & 6.0.x).
 * Only classloaded when the "create" mod is present.
 */
public final class CreateBacktankCompat {

    private static final int MAX_CONTAINER_DEPTH = 2;

    private static final TagKey<Item> PRESSURIZED_AIR_SOURCES =
            TagKey.create(Registries.ITEM, new ResourceLocation("create", "pressurized_air_sources"));

    private CreateBacktankCompat() {}

    public static boolean refillAllPlayerBacktanks(ServerPlayer player) {
        if (ModConfigs.backtankAirPercentPerInterval <= 0.0 && ModConfigs.backtankAirFlatPerInterval <= 0.0) {
            return false;
        }
        try {
            Set<ItemStack> visited = Collections.newSetFromMap(new IdentityHashMap<>());
            boolean refilledAny = DurabilityRepairHelper.forEachPlayerItem(player,
                    stack -> processStackOrContainer(stack, 0, visited));
            if (refilledAny && player.containerMenu != null) {
                player.containerMenu.broadcastChanges();
            }
            return refilledAny;
        } catch (Throwable t) {
            InfinityEssenceMod.LOGGER.debug("Create Backtank air refill skipped: {}", t.toString());
            return false;
        }
    }

    private static boolean processStackOrContainer(ItemStack stack, int depth, Set<ItemStack> visited) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        if (refillBacktankStack(stack)) {
            return true;
        }
        if (!ModConfigs.refillBacktanksInContainers || depth >= MAX_CONTAINER_DEPTH) {
            return false;
        }
        if (!visited.add(stack)) {
            return false;
        }

        boolean modified = false;

        // 1. Forge IItemHandler capability (Sophisticated Backpacks, Traveler's Backpack, modded bags)
        IItemHandler capHandler = stack.getCapability(ForgeCapabilities.ITEM_HANDLER).orElse(null);
        if (capHandler != null) {
            if (processItemHandler(capHandler, depth + 1, visited)) {
                modified = true;
            }
            return modified;
        }

        CompoundTag tag = stack.getTag();
        if (tag == null) {
            return false;
        }

        // 2. Vanilla Shulker Boxes (BlockEntityTag.Items)
        if (tag.contains("BlockEntityTag", Tag.TAG_COMPOUND)) {
            CompoundTag beTag = tag.getCompound("BlockEntityTag");
            if (beTag.contains("Items", Tag.TAG_LIST)) {
                NonNullList<ItemStack> items = NonNullList.withSize(27, ItemStack.EMPTY);
                ContainerHelper.loadAllItems(beTag, items);
                boolean innerChanged = false;
                for (ItemStack inner : items) {
                    if (processStackOrContainer(inner, depth + 1, visited)) {
                        innerChanged = true;
                    }
                }
                if (innerChanged) {
                    ContainerHelper.saveAllItems(beTag, items);
                    modified = true;
                }
            }
        }

        // 3. Vanilla Bundles (Items list on root tag)
        if (tag.contains("Items", Tag.TAG_LIST)) {
            ListTag list = tag.getList("Items", Tag.TAG_COMPOUND);
            boolean innerChanged = false;
            for (int i = 0; i < list.size(); i++) {
                CompoundTag itemTag = list.getCompound(i);
                ItemStack inner = ItemStack.of(itemTag);
                if (!inner.isEmpty() && processStackOrContainer(inner, depth + 1, visited)) {
                    list.set(i, inner.save(new CompoundTag()));
                    innerChanged = true;
                }
            }
            if (innerChanged) {
                modified = true;
            }
        }

        return modified;
    }

    private static boolean processItemHandler(IItemHandler handler, int depth, Set<ItemStack> visited) {
        boolean modified = false;
        int slots = handler.getSlots();
        IItemHandlerModifiable modifiable = handler instanceof IItemHandlerModifiable m ? m : null;
        for (int i = 0; i < slots; i++) {
            ItemStack inner = handler.getStackInSlot(i);
            if (!inner.isEmpty() && processStackOrContainer(inner, depth, visited)) {
                modified = true;
                if (modifiable != null) {
                    modifiable.setStackInSlot(i, inner);
                }
            }
        }
        return modified;
    }

    private static boolean refillBacktankStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        if (!stack.is(PRESSURIZED_AIR_SOURCES) && !(stack.getItem() instanceof BacktankItem)) {
            return false;
        }
        int maxAir = BacktankUtil.maxAir(stack);
        if (maxAir <= 0) {
            return false;
        }
        float currentAir = BacktankUtil.getAir(stack);
        if (currentAir >= maxAir) {
            return false;
        }
        double rawRefill = maxAir * ModConfigs.backtankAirPercentPerInterval + ModConfigs.backtankAirFlatPerInterval;
        if (rawRefill <= 0.0) {
            return false;
        }
        float addAir = (float) Math.max(1.0, Math.round(rawRefill));
        float nextAir = Math.min(maxAir, currentAir + addAir);
        if (nextAir > currentAir) {
            stack.getOrCreateTag().putFloat("Air", nextAir);
            return true;
        }
        return false;
    }
}
