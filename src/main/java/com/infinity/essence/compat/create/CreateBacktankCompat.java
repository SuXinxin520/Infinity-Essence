package com.infinity.essence.compat.create;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.util.DurabilityRepairHelper;
import com.simibubi.create.AllDataComponents;
import com.simibubi.create.content.equipment.armor.BacktankItem;
import com.simibubi.create.content.equipment.armor.BacktankUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Optional Create Backtank pressurized air refill helper.
 * Only classloaded when the "create" mod is present (guarded by ModList.get().isLoaded("create")).
 * Refills Copper Backtanks, Netherite Backtanks, and any Create addon pressurized air sources
 * across all player slots (armor, hotbar, backpack, offhand, cursor, Curios/Accessories).
 */
public final class CreateBacktankCompat {

    private static final TagKey<Item> PRESSURIZED_AIR_SOURCES =
            TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("create", "pressurized_air_sources"));

    private CreateBacktankCompat() {}

    public static boolean refillAllPlayerBacktanks(ServerPlayer player) {
        if (ModConfigs.backtankAirPercentPerInterval <= 0.0 && ModConfigs.backtankAirFlatPerInterval <= 0.0) {
            return false;
        }
        try {
            return DurabilityRepairHelper.forEachPlayerItem(player, CreateBacktankCompat::refillBacktankStack);
        } catch (Throwable t) {
            InfinityEssenceMod.LOGGER.debug("Create Backtank air refill skipped: {}", t.toString());
            return false;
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
