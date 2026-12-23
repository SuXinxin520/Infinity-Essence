package com.infinity.essence.event;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.block.EssenceCrystalBlockEntity;
import com.infinity.essence.block.EssenceLiquidBlock;
import com.infinity.essence.command.EssenceCommand;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.fluidlog.EssenceLogManager;
import com.infinity.essence.item.EssenceBucketItem;
import com.infinity.essence.recipe.EssenceBindingRecipe;
import com.infinity.essence.registry.ModBlocks;
import com.infinity.essence.registry.ModFluids;
import com.infinity.essence.registry.ModItems;
import com.infinity.essence.util.EnchantedBookEssenceHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AnvilUpdateEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.ChunkWatchEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.List;

@EventBusSubscriber(modid = InfinityEssenceMod.MODID, bus = EventBusSubscriber.Bus.GAME)
public class ModEvents {

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        EssenceCommand.register(event.getDispatcher());
    }

    @SubscribeEvent
    public static void onItemCrafted(PlayerEvent.ItemCraftedEvent event) {
        if (!(event.getCrafting().getItem() instanceof EssenceBucketItem)) {
            return;
        }
        int baseRequired = Math.max(1, ModConfigs.requiredItemCount);
        if (baseRequired <= 1) {
            return;
        }

        Container inv = event.getInventory();
        int vesselSlot = -1;
        int occupiedTargetSlots = 0;
        ItemStack sampleTarget = ItemStack.EMPTY;

        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty()) {
                continue;
            }
            if (vesselSlot == -1 && stack.is(ModItems.BLANK_ESSENCE_BUCKET.get())) {
                vesselSlot = i;
                continue;
            }
            if (sampleTarget.isEmpty()) {
                sampleTarget = stack;
            }
            occupiedTargetSlots++;
        }

        if (vesselSlot == -1 || sampleTarget.isEmpty()) {
            return;
        }

        int required = EssenceBindingRecipe.effectiveRequiredCount(sampleTarget);
        int extraToRemove = required - occupiedTargetSlots;
        if (extraToRemove <= 0) {
            return;
        }

        for (int i = 0; i < inv.getContainerSize() && extraToRemove > 0; i++) {
            if (i == vesselSlot) {
                continue;
            }
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && stack.getCount() > 1) {
                int removable = Math.min(extraToRemove, stack.getCount() - 1);
                stack.shrink(removable);
                extraToRemove -= removable;
            }
        }
    }

    @SubscribeEvent
    public static void onAnvilUpdate(AnvilUpdateEvent event) {
        if (!ModConfigs.enableEnchantedBookBucketUpgrade) {
            return;
        }
        ItemStack left = event.getLeft();
        ItemStack right = event.getRight();
        if (!EnchantedBookEssenceHelper.isEnchantedBookBucket(left)
                || !EnchantedBookEssenceHelper.isEnchantedBookBucket(right)) {
            return;
        }
        if (event.getPlayer() == null) {
            return;
        }
        EnchantedBookEssenceHelper.UpgradeResult result =
                EnchantedBookEssenceHelper.tryUpgradeBuckets(left, right, event.getPlayer().registryAccess());
        if (result == null) {
            return;
        }
        ItemStack output = result.output();
        int cost = Math.max(1, result.highestNewLevel());
        String customName = event.getName();
        if (customName != null && !customName.isBlank()) {
            if (!customName.equals(output.getHoverName().getString())) {
                output.set(DataComponents.CUSTOM_NAME, Component.literal(customName));
                cost += 1;
            }
        }
        event.setOutput(output);
        event.setMaterialCost(1);
        event.setCost(Math.min(39, cost));
    }

    @SubscribeEvent
    public static void onLivingDrops(LivingDropsEvent event) {
        int multiplier = ModConfigs.hostileDropMultiplier;
        if (!ModConfigs.enableHostileExecution || multiplier == 1) {
            return;
        }

        LivingEntity entity = event.getEntity();
        if (!(entity instanceof Enemy)) {
            return;
        }

        Level level = entity.level();
        if (level.isClientSide) {
            return;
        }

        long now = level.getGameTime();
        boolean hitByEssence = false;
        if (entity.getPersistentData().contains(EssenceLiquidBlock.TAG_ESSENCE_LAST_HIT_TICK)) {
            long lastHit = entity.getPersistentData().getLong(EssenceLiquidBlock.TAG_ESSENCE_LAST_HIT_TICK);
            long window = Math.max(40L, ModConfigs.hostileDamageIntervalTicks + 20L);
            if (now - lastHit <= window) {
                hitByEssence = true;
            }
        }
        if (!hitByEssence && (level.getBlockState(entity.blockPosition()).is(ModBlocks.ESSENCE_FLUID_BLOCK.get())
                || EssenceLogManager.isEssenceLogged(level, entity.blockPosition()))) {
            hitByEssence = true;
        }
        if (!hitByEssence) {
            return;
        }

        if (multiplier <= 0) {
            event.getDrops().clear();
            return;
        }

        // Smart stack merging so high multipliers (up to 256x) spawn neat full stacks instead of hundreds of tiny entities
        List<ItemEntity> originalDrops = List.copyOf(event.getDrops());
        for (ItemEntity drop : originalDrops) {
            ItemStack baseStack = drop.getItem();
            if (baseStack.isEmpty()) {
                continue;
            }
            int extraTotalCount = baseStack.getCount() * (multiplier - 1);
            if (extraTotalCount <= 0) {
                continue;
            }
            List<ItemStack> extraStacks = EssenceCrystalBlockEntity.splitIntoStacks(baseStack, extraTotalCount);
            for (ItemStack extraStack : extraStacks) {
                ItemEntity extra = new ItemEntity(level, drop.getX(), drop.getY(), drop.getZ(), extraStack);
                extra.setDeltaMovement(
                        drop.getDeltaMovement().x + (level.random.nextDouble() - 0.5) * 0.08,
                        drop.getDeltaMovement().y + 0.04,
                        drop.getDeltaMovement().z + (level.random.nextDouble() - 0.5) * 0.08
                );
                extra.setDefaultPickUpDelay();
                event.getDrops().add(extra);
            }
        }
    }

    @SubscribeEvent
    public static void onLivingDeath(LivingDeathEvent event) {
        EssenceLiquidBlock.clearEntityTracker(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        EssenceLiquidBlock.clearEntityTracker(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel sl && event.getChunk() instanceof LevelChunk chunk) {
            EssenceLogManager.onServerChunkLoad(sl, chunk);
        }
    }

    @SubscribeEvent
    public static void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel sl && event.getChunk() instanceof LevelChunk chunk) {
            EssenceLogManager.onServerChunkUnload(sl, chunk);
        }
    }

    @SubscribeEvent
    public static void onChunkWatchSent(ChunkWatchEvent.Sent event) {
        EssenceLogManager.onChunkWatched(event.getPlayer(), event.getLevel(), event.getChunk());
    }

    @SubscribeEvent
    public static void onLevelTickPost(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel sl) {
            EssenceLogManager.tickServerLevel(sl);
        }
    }

    @SubscribeEvent
    public static void onPlayerTickPost(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            EssenceLogManager.tickPlayerContact(sp);
        }
    }

    @SubscribeEvent
    public static void onNeighborNotify(BlockEvent.NeighborNotifyEvent event) {
        if (!(event.getLevel() instanceof ServerLevel sl)) {
            return;
        }
        BlockPos origin = event.getPos();
        for (Direction dir : Direction.values()) {
            BlockPos adj = origin.relative(dir);
            if (EssenceLogManager.isEssenceLogged(sl, adj)) {
                sl.scheduleTick(adj, ModFluids.ESSENCE_SOURCE.get(), ModFluids.ESSENCE_SOURCE.get().getTickDelay(sl));
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        EssenceLiquidBlock.clearAllTrackers();
        EssenceLogManager.clearAllServerCaches();
    }
}
