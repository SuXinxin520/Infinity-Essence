package com.infinity.essence.compat.create;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.util.DurabilityRepairHelper;
import com.simibubi.create.AllDataComponents;
import com.simibubi.create.content.equipment.armor.BacktankItem;
import com.simibubi.create.content.equipment.armor.BacktankUtil;
import com.simibubi.create.content.equipment.toolbox.ToolboxInventory;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.IItemHandlerModifiable;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Optional Create Backtank pressurized air refill helper.
 * Only classloaded when the "create" mod is present (guarded by ModList.get().isLoaded("create")).
 *
 * Refills Copper Backtanks, Netherite Backtanks, Create Jetpacks, and any Create addon pressurized air
 * sources across:
 * 1. All direct player slots (armor, hotbar, main backpack, offhand, cursor, Curios, Accessories).
 * 2. Nested backpacks & item containers (when refillBacktanksInContainers is enabled):
 *    - Create: Storage (fxntstorage) live worn backpack cache, open BackpackMenu, & inventory backpacks
 *    - Sophisticated Backpacks & any NeoForge Capabilities.ItemHandler.ITEM backpack/pouch
 *    - Create Toolbox & Wearable Toolbox (AllDataComponents.TOOLBOX_INVENTORY)
 *    - Vanilla Shulker Boxes & generic DataComponents.CONTAINER containers
 *    - Vanilla Bundles (DataComponents.BUNDLE_CONTENTS)
 */
public final class CreateBacktankCompat {

    private static final int MAX_CONTAINER_DEPTH = 2;

    private static final TagKey<Item> PRESSURIZED_AIR_SOURCES =
            TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("create", "pressurized_air_sources"));

    // Cached reflection handles for Create: Storage (fxntstorage) live worn backpack & open menu
    private static volatile boolean fxntChecked = false;
    private static Class<?> fxntBackpackMenuClass = null;
    private static Field fxntMenuContainerField = null;
    private static Method fxntMenuGetTypeMethod = null;
    private static Object fxntMenuTypeWorn = null;
    private static Method fxntGetEquippedBackpackMethod = null;
    private static Method fxntGetOrCreateWornBackpackMethod = null;
    private static Method fxntContainerGetItemHandlerMethod = null;
    private static Method fxntContainerSetDataChangedMethod = null;

    private CreateBacktankCompat() {}

    public static boolean refillAllPlayerBacktanks(ServerPlayer player) {
        if (ModConfigs.backtankAirPercentPerInterval <= 0.0 && ModConfigs.backtankAirFlatPerInterval <= 0.0) {
            return false;
        }
        try {
            boolean refilledAny = false;
            Set<ItemStack> alreadyProcessedContainers = Collections.newSetFromMap(new IdentityHashMap<>());

            if (ModConfigs.refillBacktanksInContainers && ModList.get().isLoaded("fxntstorage")) {
                if (refillFxntLiveBackpacks(player, alreadyProcessedContainers)) {
                    refilledAny = true;
                }
            }

            if (DurabilityRepairHelper.forEachPlayerItem(player,
                    stack -> processStackOrContainer(stack, 0, alreadyProcessedContainers))) {
                refilledAny = true;
            }

            if (refilledAny && player.containerMenu != null) {
                player.containerMenu.broadcastChanges();
            }
            return refilledAny;
        } catch (Throwable t) {
            InfinityEssenceMod.LOGGER.debug("Create Backtank air refill skipped: {}", t.toString());
            return false;
        }
    }

    private static boolean processStackOrContainer(ItemStack stack, int depth, Set<ItemStack> skipContainers) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        if (refillBacktankStack(stack)) {
            return true;
        }
        if (!ModConfigs.refillBacktanksInContainers || depth >= MAX_CONTAINER_DEPTH) {
            return false;
        }
        if (skipContainers.contains(stack)) {
            return false;
        }

        boolean modified = false;

        // 1. Create Toolbox / Wearable Toolbox (AllDataComponents.TOOLBOX_INVENTORY)
        if (AllDataComponents.TOOLBOX_INVENTORY != null) {
            ToolboxInventory toolboxInv = stack.get(AllDataComponents.TOOLBOX_INVENTORY);
            if (toolboxInv != null) {
                if (processItemHandler(toolboxInv, depth + 1, skipContainers)) {
                    modified = true;
                }
                return modified;
            }
        }

        // 2. Unworn FXNT Storage backpack in inventory:
        //    Its item capability uses player == null so setChanged() is a no-op; mutate DataComponents.CONTAINER directly.
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        boolean isFxntBackpack = "fxntstorage".equals(itemId.getNamespace()) && stack.has(DataComponents.CONTAINER);

        // 3. NeoForge IItemHandler capability (Sophisticated Backpacks, Traveler's Backpack, modded bags)
        if (!isFxntBackpack) {
            IItemHandler capHandler = stack.getCapability(Capabilities.ItemHandler.ITEM);
            if (capHandler != null) {
                if (processItemHandler(capHandler, depth + 1, skipContainers)) {
                    modified = true;
                }
                return modified;
            }
        }

        // 4. Vanilla Shulker Boxes, unworn FXNT Backpacks, and generic DataComponents.CONTAINER items
        ItemContainerContents containerContents = stack.get(DataComponents.CONTAINER);
        if (containerContents != null) {
            int slots = containerContents.getSlots();
            if (slots > 0) {
                NonNullList<ItemStack> items = NonNullList.withSize(slots, ItemStack.EMPTY);
                containerContents.copyInto(items);
                boolean innerChanged = false;
                for (int i = 0; i < items.size(); i++) {
                    if (processStackOrContainer(items.get(i), depth + 1, skipContainers)) {
                        innerChanged = true;
                    }
                }
                if (innerChanged) {
                    stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(items));
                    modified = true;
                }
            }
        }

        // 5. Vanilla Bundles (DataComponents.BUNDLE_CONTENTS)
        BundleContents bundleContents = stack.get(DataComponents.BUNDLE_CONTENTS);
        if (bundleContents != null && !bundleContents.isEmpty()) {
            List<ItemStack> updated = new ArrayList<>();
            boolean innerChanged = false;
            for (ItemStack item : bundleContents.itemsCopy()) {
                if (processStackOrContainer(item, depth + 1, skipContainers)) {
                    innerChanged = true;
                }
                updated.add(item);
            }
            if (innerChanged) {
                stack.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(updated));
                modified = true;
            }
        }

        return modified;
    }

    private static boolean processItemHandler(IItemHandler handler, int depth, Set<ItemStack> skipContainers) {
        boolean modified = false;
        int slots = handler.getSlots();
        IItemHandlerModifiable modifiable = handler instanceof IItemHandlerModifiable m ? m : null;
        for (int i = 0; i < slots; i++) {
            ItemStack inner = handler.getStackInSlot(i);
            if (!inner.isEmpty() && processStackOrContainer(inner, depth, skipContainers)) {
                modified = true;
                if (modifiable != null) {
                    modifiable.setStackInSlot(i, inner);
                }
            }
        }
        return modified;
    }

    /**
     * Handles Create: Storage (fxntstorage) live BackpackContainer instances:
     * - If the player currently has a BackpackMenu open, refills directly inside menu.container.
     * - For the player's worn backpack (Curios back slot or chestplate slot), refills directly inside
     *   FXNT's cached BackpackContainer so both JetpackHandler and DataComponents.CONTAINER stay in sync.
     */
    private static boolean refillFxntLiveBackpacks(ServerPlayer player, Set<ItemStack> alreadyProcessedContainers) {
        initFxntReflection();
        if (fxntContainerGetItemHandlerMethod == null || fxntContainerSetDataChangedMethod == null) {
            return false;
        }

        boolean modifiedAny = false;
        boolean handledWornViaMenu = false;

        try {
            // A. Currently open FXNT BackpackMenu (worn, inventory, or block)
            if (fxntBackpackMenuClass != null && fxntMenuContainerField != null
                    && player.containerMenu != null && fxntBackpackMenuClass.isInstance(player.containerMenu)) {
                Object menuContainer = fxntMenuContainerField.get(player.containerMenu);
                if (menuContainer != null) {
                    if (refillFxntContainerObject(menuContainer, alreadyProcessedContainers)) {
                        modifiedAny = true;
                    }
                    if (fxntMenuGetTypeMethod != null && fxntMenuTypeWorn != null) {
                        Object menuType = fxntMenuGetTypeMethod.invoke(player.containerMenu);
                        if (menuType == fxntMenuTypeWorn) {
                            handledWornViaMenu = true;
                        }
                    }
                }
            }

            // B. Worn FXNT Backpack (Curios slot or chestplate slot)
            if (fxntGetEquippedBackpackMethod != null && fxntGetOrCreateWornBackpackMethod != null) {
                Object wornObj = fxntGetEquippedBackpackMethod.invoke(null, player);
                if (wornObj instanceof ItemStack wornStack && !wornStack.isEmpty()) {
                    alreadyProcessedContainers.add(wornStack);
                    if (!handledWornViaMenu) {
                        Object liveContainer = fxntGetOrCreateWornBackpackMethod.invoke(null, player, wornStack);
                        if (liveContainer != null && refillFxntContainerObject(liveContainer, alreadyProcessedContainers)) {
                            modifiedAny = true;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            InfinityEssenceMod.LOGGER.debug("FXNT Storage live backpack refill skipped: {}", t.toString());
        }

        return modifiedAny;
    }

    private static boolean refillFxntContainerObject(Object backpackContainer, Set<ItemStack> skipContainers) throws Throwable {
        Object handlerObj = fxntContainerGetItemHandlerMethod.invoke(backpackContainer);
        if (handlerObj instanceof IItemHandler itemHandler) {
            if (processItemHandler(itemHandler, 1, skipContainers)) {
                fxntContainerSetDataChangedMethod.invoke(backpackContainer);
                return true;
            }
        }
        return false;
    }

    private static void initFxntReflection() {
        if (fxntChecked) {
            return;
        }
        synchronized (CreateBacktankCompat.class) {
            if (fxntChecked) {
                return;
            }
            try {
                Class<?> iContainerClass = Class.forName("net.fxnt.fxntstorage.backpack.inventory.IBackpackContainer");
                fxntContainerGetItemHandlerMethod = iContainerClass.getMethod("getItemHandler");
                fxntContainerSetDataChangedMethod = iContainerClass.getMethod("setDataChanged");

                Class<?> helperClass = Class.forName("net.fxnt.fxntstorage.backpack.util.BackpackHelper");
                fxntGetEquippedBackpackMethod = helperClass.getMethod("getEquippedBackpackStack", LivingEntity.class);

                Class<?> cacheClass = Class.forName("net.fxnt.fxntstorage.backpack.inventory.BackpackContainer$Cache");
                fxntGetOrCreateWornBackpackMethod = cacheClass.getMethod("getOrCreateWornBackpack", Player.class, ItemStack.class);

                fxntBackpackMenuClass = Class.forName("net.fxnt.fxntstorage.backpack.client.menu.BackpackMenu");
                fxntMenuContainerField = fxntBackpackMenuClass.getField("container");
                fxntMenuGetTypeMethod = fxntBackpackMenuClass.getMethod("getBackpackType");
                Class<?> typeEnumClass = Class.forName("net.fxnt.fxntstorage.backpack.client.menu.BackpackMenu$BackpackType");
                for (Object constant : typeEnumClass.getEnumConstants()) {
                    if ("WORN".equals(constant.toString())) {
                        fxntMenuTypeWorn = constant;
                        break;
                    }
                }
            } catch (Throwable t) {
                InfinityEssenceMod.LOGGER.debug("FXNT Storage reflection init skipped: {}", t.toString());
            }
            fxntChecked = true;
        }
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
        int currentAir = BacktankUtil.getAir(stack);
        if (currentAir >= maxAir) {
            return false;
        }
        double rawRefill = maxAir * ModConfigs.backtankAirPercentPerInterval + ModConfigs.backtankAirFlatPerInterval;
        if (rawRefill <= 0.0) {
            return false;
        }
        int addAir = Math.max(1, (int) Math.round(rawRefill));
        int nextAir = Math.min(maxAir, currentAir + addAir);
        if (nextAir > currentAir) {
            stack.set(AllDataComponents.BACKTANK_AIR, nextAir);
            return true;
        }
        return false;
    }
}
