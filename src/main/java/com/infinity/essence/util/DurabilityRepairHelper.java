package com.infinity.essence.util;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.config.ModConfigs;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.IItemHandlerModifiable;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Optional;
import java.util.function.Predicate;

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
        return forEachPlayerItem(player, DurabilityRepairHelper::repairStack);
    }

    /**
     * Applies {@code action} to every ItemStack held, worn, carried on cursor, or equipped in
     * Curios/Accessories slots by {@code player}. Returns true if any stack was modified and
     * automatically marks inventory changed / broadcasts container updates.
     */
    public static boolean forEachPlayerItem(ServerPlayer player, Predicate<ItemStack> action) {
        boolean modifiedAny = false;
        Inventory inv = player.getInventory();

        // 1. Hotbar (0..8) + Main backpack (9..35)
        for (int i = 0; i < inv.items.size(); i++) {
            if (action.test(inv.items.get(i))) {
                modifiedAny = true;
            }
        }

        // 2. Armor slots
        for (int i = 0; i < inv.armor.size(); i++) {
            if (action.test(inv.armor.get(i))) {
                modifiedAny = true;
            }
        }

        // 3. Offhand
        for (int i = 0; i < inv.offhand.size(); i++) {
            if (action.test(inv.offhand.get(i))) {
                modifiedAny = true;
            }
        }

        // 4. Cursor / carried stack (when a GUI / inventory screen is open)
        if (player.containerMenu != null) {
            ItemStack carried = player.containerMenu.getCarried();
            if (action.test(carried)) {
                modifiedAny = true;
            }
        }

        // 5. Optional trinket / accessory slots (Curios API & Accessories)
        if (applyToCurios(player, action)) {
            modifiedAny = true;
        }
        if (applyToAccessories(player, action)) {
            modifiedAny = true;
        }

        if (modifiedAny) {
            inv.setChanged();
            if (player.containerMenu != null) {
                player.containerMenu.broadcastChanges();
            }
        }
        return modifiedAny;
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

    private static boolean applyToCurios(ServerPlayer player, Predicate<ItemStack> action) {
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

        boolean modifiedAny = false;
        try {
            Object optObj = curiosGetInventoryMethod.invoke(null, player);
            Object curiosHandler = unwrapOptionalOrLazy(optObj); if (curiosHandler != null) {
                
                Object equipped = curiosGetEquippedMethod.invoke(curiosHandler);
                if (equipped instanceof IItemHandler itemHandler) {
                    for (int i = 0; i < itemHandler.getSlots(); i++) {
                        ItemStack stack = itemHandler.getStackInSlot(i);
                        if (action.test(stack)) {
                            modifiedAny = true;
                            if (itemHandler instanceof IItemHandlerModifiable modifiable) {
                                modifiable.setStackInSlot(i, stack);
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            InfinityEssenceMod.LOGGER.debug("Curios slot processing skipped: {}", t.toString());
        }
        return modifiedAny;
    }

    private static Object unwrapOptionalOrLazy(Object obj) { if (obj instanceof Optional<?> opt) return opt.orElse(null); if (obj instanceof net.minecraftforge.common.util.LazyOptional<?> lazy) return lazy.orElse(null); return null; }

    private static boolean applyToAccessories(ServerPlayer player, Predicate<ItemStack> action) {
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

        boolean modifiedAny = false;
        try {
            Object optObj = accessoriesGetOptionallyMethod.invoke(null, player);
            Object cap = unwrapOptionalOrLazy(optObj);
            if (cap != null) {
                Object listObj = accessoriesGetAllEquippedMethod.invoke(cap);
                if (listObj instanceof Collection<?> entries) {
                    for (Object entry : entries) {
                        Object stackObj = accessoriesEntryStackMethod.invoke(entry);
                        if (stackObj instanceof ItemStack stack && action.test(stack)) {
                            modifiedAny = true;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            InfinityEssenceMod.LOGGER.debug("Accessories slot processing skipped: {}", t.toString());
        }
        return modifiedAny;
    }
}
