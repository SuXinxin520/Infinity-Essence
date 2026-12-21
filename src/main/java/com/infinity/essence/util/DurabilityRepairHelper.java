package com.infinity.essence.util;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.config.ModConfigs;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.IItemHandlerModifiable;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Optional;

/**
 * Repairs damaged items across every player slot:
 * - Hotbar & main backpack (Inventory.items)
 * - Offhand (Inventory.offhand)
 * - Armor slots (Inventory.armor)
 * - Cursor / carried item (containerMenu.getCarried)
 * - Trinket / Accessory slots if Curios API or Accessories mod is loaded (soft reflection compat)
 */
public final class DurabilityRepairHelper {

    private static volatile boolean curiosChecked = false;
    private static Method curiosGetInventoryMethod = null;
    private static Method curiosGetEquippedMethod = null;

    private static volatile boolean accessoriesChecked = false;
    private static Method accessoriesGetOptionallyMethod = null;
    private static Method accessoriesGetAllEquippedMethod = null;
    private static Method accessoriesEntryStackMethod = null;

    private DurabilityRepairHelper() {}

    public static boolean repairAllPlayerEquipment(ServerPlayer player) {
        if (ModConfigs.durabilityPercentPerInterval <= 0.0 && ModConfigs.durabilityFlatPerInterval <= 0.0) {
            return false;
        }

        boolean repairedAny = false;
        Inventory inv = player.getInventory();

        // 1. Hotbar (0..8) + Main backpack (9..35)
        for (int i = 0; i < inv.items.size(); i++) {
            if (repairStack(inv.items.get(i))) {
                repairedAny = true;
            }
        }

        // 2. Armor slots
        for (int i = 0; i < inv.armor.size(); i++) {
            if (repairStack(inv.armor.get(i))) {
                repairedAny = true;
            }
        }

        // 3. Offhand
        for (int i = 0; i < inv.offhand.size(); i++) {
            if (repairStack(inv.offhand.get(i))) {
                repairedAny = true;
            }
        }

        // 4. Cursor / carried stack (when a GUI / inventory screen is open)
        if (player.containerMenu != null) {
            ItemStack carried = player.containerMenu.getCarried();
            if (repairStack(carried)) {
                repairedAny = true;
            }
        }

        // 5. Optional trinket / accessory slots (Curios API & Accessories)
        if (repairCurios(player)) {
            repairedAny = true;
        }
        if (repairAccessories(player)) {
            repairedAny = true;
        }

        if (repairedAny) {
            inv.setChanged();
            if (player.containerMenu != null) {
                player.containerMenu.broadcastChanges();
            }
        }
        return repairedAny;
    }

    public static boolean repairStack(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.isDamageableItem() || !stack.isDamaged()) {
            return false;
        }
        int maxDamage = stack.getMaxDamage();
        if (maxDamage <= 0) {
            return false;
        }
        double rawRepair = maxDamage * ModConfigs.durabilityPercentPerInterval + ModConfigs.durabilityFlatPerInterval;
        if (rawRepair <= 0.0) {
            return false;
        }
        int repairAmount = Math.max(1, (int) Math.round(rawRepair));
        int currentDamage = stack.getDamageValue();
        int nextDamage = Math.max(0, currentDamage - repairAmount);
        if (nextDamage < currentDamage) {
            stack.setDamageValue(nextDamage);
            return true;
        }
        return false;
    }

    private static boolean repairCurios(ServerPlayer player) {
        if (!ModList.get().isLoaded("curios")) {
            return false;
        }
        if (!curiosChecked) {
            synchronized (DurabilityRepairHelper.class) {
                if (!curiosChecked) {
                    try {
                        Class<?> apiClass = Class.forName("top.theillusivec4.curios.api.CuriosApi");
                        curiosGetInventoryMethod = apiClass.getMethod("getCuriosInventory", LivingEntity.class);
                        Class<?> handlerClass = Class.forName("top.theillusivec4.curios.api.type.capability.ICuriosItemHandler");
                        curiosGetEquippedMethod = handlerClass.getMethod("getEquippedCurios");
                    } catch (Throwable t) {
                        InfinityEssenceMod.LOGGER.debug("Curios API reflection init skipped: {}", t.toString());
                    }
                    curiosChecked = true;
                }
            }
        }
        if (curiosGetInventoryMethod == null || curiosGetEquippedMethod == null) {
            return false;
        }

        boolean repairedAny = false;
        try {
            Object optObj = curiosGetInventoryMethod.invoke(null, player);
            if (optObj instanceof Optional<?> opt && opt.isPresent()) {
                Object curiosHandler = opt.get();
                Object equipped = curiosGetEquippedMethod.invoke(curiosHandler);
                if (equipped instanceof IItemHandler itemHandler) {
                    for (int i = 0; i < itemHandler.getSlots(); i++) {
                        ItemStack stack = itemHandler.getStackInSlot(i);
                        if (repairStack(stack)) {
                            repairedAny = true;
                            if (itemHandler instanceof IItemHandlerModifiable modifiable) {
                                modifiable.setStackInSlot(i, stack);
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            InfinityEssenceMod.LOGGER.debug("Curios durability repair skipped: {}", t.toString());
        }
        return repairedAny;
    }

    private static boolean repairAccessories(ServerPlayer player) {
        if (!ModList.get().isLoaded("accessories")) {
            return false;
        }
        if (!accessoriesChecked) {
            synchronized (DurabilityRepairHelper.class) {
                if (!accessoriesChecked) {
                    try {
                        Class<?> capClass = Class.forName("io.wispforest.accessories.api.AccessoriesCapability");
                        accessoriesGetOptionallyMethod = capClass.getMethod("getOptionally", LivingEntity.class);
                        accessoriesGetAllEquippedMethod = capClass.getMethod("getAllEquipped");
                        Class<?> refClass = Class.forName("io.wispforest.accessories.api.slot.SlotEntryReference");
                        accessoriesEntryStackMethod = refClass.getMethod("stack");
                    } catch (Throwable t) {
                        InfinityEssenceMod.LOGGER.debug("Accessories API reflection init skipped: {}", t.toString());
                    }
                    accessoriesChecked = true;
                }
            }
        }
        if (accessoriesGetOptionallyMethod == null || accessoriesGetAllEquippedMethod == null || accessoriesEntryStackMethod == null) {
            return false;
        }

        boolean repairedAny = false;
        try {
            Object optObj = accessoriesGetOptionallyMethod.invoke(null, player);
            if (optObj instanceof Optional<?> opt && opt.isPresent()) {
                Object cap = opt.get();
                Object listObj = accessoriesGetAllEquippedMethod.invoke(cap);
                if (listObj instanceof Collection<?> entries) {
                    for (Object entry : entries) {
                        Object stackObj = accessoriesEntryStackMethod.invoke(entry);
                        if (stackObj instanceof ItemStack stack && repairStack(stack)) {
                            repairedAny = true;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            InfinityEssenceMod.LOGGER.debug("Accessories durability repair skipped: {}", t.toString());
        }
        return repairedAny;
    }
}
