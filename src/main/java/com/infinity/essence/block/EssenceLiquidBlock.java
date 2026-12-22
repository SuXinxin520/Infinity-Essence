package com.infinity.essence.block;

import com.infinity.essence.compat.create.CreateBacktankCompat;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.fluid.EssenceFluid;
import com.infinity.essence.item.EssenceBucketItem;
import com.infinity.essence.registry.ModBlockEntities;
import com.infinity.essence.registry.ModBlocks;
import com.infinity.essence.registry.ModFluids;
import com.infinity.essence.util.DurabilityRepairHelper;
import com.infinity.essence.util.EssenceVisuals;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.phys.AABB;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class EssenceLiquidBlock extends LiquidBlock implements EntityBlock {

    public static final String TAG_ESSENCE_LAST_HIT_TICK = "infinity_essence_last_hit";

    private static final double MAX_VANILLA_FOOD = 20.0;
    private static final double MAX_VANILLA_SATURATION = 20.0;

    private static final Map<UUID, Long> LAST_EFFECT_TICK = new ConcurrentHashMap<>();

    public EssenceLiquidBlock(FlowingFluid fluid, Properties properties) {
        super(fluid, properties);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new EssenceFluidBlockEntity(pos, state);
    }

    @Nullable
    @Override
    @SuppressWarnings("unchecked")
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide || type != ModBlockEntities.ESSENCE_FLUID_BE.get()) {
            return null;
        }
        return (BlockEntityTicker<T>) (BlockEntityTicker<EssenceFluidBlockEntity>) EssenceFluidBlockEntity::serverTick;
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        applyPendingOrInheritedData(level, pos, state);
        // IMPORTANT: Do NOT call setBlockAndUpdate(pos, ESSENCE_CRYSTAL_BLOCK) synchronously inside onPlace(),
        // because LevelChunk#setBlockState will overwrite our newly created EssenceCrystalBlockEntity with
        // an EssenceFluidBlockEntity right after onPlace() returns!
        // Instead, schedule a 1-tick block tick so conversion runs cleanly right after setBlockState completes.
        if (!level.isClientSide && touchesWater(level, pos)) {
            boolean isSource = state.getValue(LEVEL) == 0;
            if (!isSource || !ModConfigs.protectSourceFromWater) {
                level.scheduleTick(pos, this, 1);
                return;
            }
        }
        super.onPlace(state, level, pos, oldState, movedByPiston);
    }

    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (!tryReactWithWater(level, pos, state)) {
            level.scheduleTick(pos, state.getFluidState().getType(), this.fluid.getTickDelay(level));
        }
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighborBlock,
                                   BlockPos neighborPos, boolean movedByPiston) {
        if (tryReactWithWater(level, pos, state)) {
            return;
        }
        super.neighborChanged(state, level, pos, neighborBlock, neighborPos, movedByPiston);
    }

    private static boolean touchesWater(Level level, BlockPos pos) {
        for (Direction dir : Direction.values()) {
            if (level.getFluidState(pos.relative(dir)).is(FluidTags.WATER)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks whether {@code stateToBreak} at {@code targetPos} matches what an adjacent Essence + Water
     * generator would produce at {@code targetPos} (used by the optional Create Mechanical Drill Mixin
     * to run true zero-destroy cobblegen optimization without breaking or regenerating the block).
     */
    public static boolean matchesGeneratorOutput(Level level, BlockPos targetPos, BlockState stateToBreak) {
        if (stateToBreak.isAir()) {
            return false;
        }
        boolean hasWater = false;
        boolean waterCanFlowIn = false;
        boolean hasMatchingEssence = false;
        boolean essenceCanFlowIn = false;

        for (Direction dir : Direction.values()) {
            BlockPos adjPos = targetPos.relative(dir);
            var fluidState = level.getFluidState(adjPos);
            if (fluidState.is(FluidTags.WATER)) {
                hasWater = true;
                if (dir != Direction.DOWN) {
                    waterCanFlowIn = true;
                }
            } else if (fluidState.getFluidType() == ModFluids.ESSENCE_FLUID_TYPE.get()) {
                if (essenceMatchesState(level, adjPos, targetPos, stateToBreak)) {
                    hasMatchingEssence = true;
                    if (dir != Direction.DOWN) {
                        essenceCanFlowIn = true;
                    }
                }
            }
        }
        return hasWater && hasMatchingEssence && (waterCanFlowIn || essenceCanFlowIn);
    }

    private static boolean essenceMatchesState(Level level, BlockPos essencePos, BlockPos targetPos, BlockState stateToBreak) {
        ResourceLocation boundBlockId = null;
        ResourceLocation boundItemId = null;
        if (level.getBlockEntity(essencePos) instanceof EssenceFluidBlockEntity be && be.hasBoundTarget()) {
            boundBlockId = be.getBoundBlockId();
            boundItemId = be.getBoundItemId();
        } else {
            EssenceFluid.PendingBoundData near = EssenceFluid.findBoundDataNear(level, essencePos, null);
            if (near != null && near.hasTarget()) {
                boundBlockId = near.blockId();
                boundItemId = near.itemId();
            }
        }

        if (boundBlockId != null) {
            Block targetBlock = BuiltInRegistries.BLOCK.getOptional(boundBlockId).orElse(Blocks.AIR);
            if (targetBlock == Blocks.AIR) {
                return false;
            }
            if (targetBlock.defaultBlockState().blocksMotion()) {
                return stateToBreak.is(targetBlock);
            }
            Item asItem = targetBlock.asItem();
            if (asItem != Items.AIR) {
                boundItemId = BuiltInRegistries.ITEM.getKey(asItem);
            }
        }

        if (boundItemId != null && ModConfigs.nonBlockMode == ModConfigs.NonBlockMode.CRYSTAL_BLOCK
                && stateToBreak.is(ModBlocks.ESSENCE_CRYSTAL_BLOCK.get())) {
            if (level.getBlockEntity(targetPos) instanceof EssenceCrystalBlockEntity crystalBe) {
                return Objects.equals(crystalBe.getBoundItemId(), boundItemId);
            }
        }
        return false;
    }

    private void applyPendingOrInheritedData(Level level, BlockPos pos, BlockState state) {
        if (level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be) {
            EssenceFluid.PendingBoundData pending = EssenceFluid.PENDING_BOUND_DATA.get();
            if (pending != null) {
                if (pending.hasTarget()) {
                    if (!be.hasBoundTarget()) {
                        be.setBoundData(pending.blockId(), pending.itemId(), pending.extraNbt());
                    }
                } else if (pending.isBlank()) {
                    be.setBlankSource();
                } else if (pending.isPurified()) {
                    be.setPurifiedSource();
                }
                return;
            }
            // Only flowing cells (LEVEL > 0) inherit from adjacent Essence blocks;
            // source blocks (LEVEL == 0) placed without pending data (e.g., Create Hose Pulley / Pipe / Infinite Water)
            // intentionally remain purified unbound Essence so the infinite-water Easter egg works cleanly!
            boolean isFlowing = state.hasProperty(LEVEL) && state.getValue(LEVEL) > 0;
            if (isFlowing && !be.hasBoundTarget() && !be.isBlankSource()) {
                EssenceFluid.PendingBoundData near = EssenceFluid.findBoundDataNear(level, pos, null);
                if (near != null) {
                    if (near.hasTarget()) {
                        be.setBoundData(near.blockId(), near.itemId(), near.extraNbt());
                    } else if (near.isBlank()) {
                        be.setBlankSource();
                    }
                }
            }
        }
    }

    private boolean tryReactWithWater(Level level, BlockPos pos, BlockState state) {
        if (level.isClientSide) {
            return false;
        }

        boolean touchesWater = false;
        for (Direction dir : Direction.values()) {
            if (level.getFluidState(pos.relative(dir)).is(FluidTags.WATER)) {
                touchesWater = true;
                break;
            }
        }
        if (!touchesWater) {
            return false;
        }

        boolean isSource = state.getValue(LEVEL) == 0;
        if (isSource && ModConfigs.protectSourceFromWater) {
            return false;
        }

        ResourceLocation boundBlockId = null;
        ResourceLocation boundItemId = null;
        CompoundTag boundExtraNbt = null;
        if (level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be && be.hasBoundTarget()) {
            boundBlockId = be.getBoundBlockId();
            boundItemId = be.getBoundItemId();
            boundExtraNbt = be.getBoundExtraNbt();
        } else {
            EssenceFluid.PendingBoundData near = EssenceFluid.findBoundDataNear(level, pos, null);
            if (near != null && near.hasTarget()) {
                boundBlockId = near.blockId();
                boundItemId = near.itemId();
                boundExtraNbt = near.extraNbt();
            }
        }

        if (boundBlockId == null && boundItemId == null) {
            return false;
        }

        return produceBoundOutputAt(level, pos, boundBlockId, boundItemId, boundExtraNbt);
    }

    /**
     * Called when flowing Water touches an adjacent Essence block (source or flowing):
     * reads the Essence block's bound target and converts the flowing Water cell into that output,
     * leaving the Essence source intact!
     */
    public static boolean reactFromWaterSide(Level level, BlockPos waterPos, BlockPos essencePos) {
        if (level.isClientSide) {
            return false;
        }
        ResourceLocation boundBlockId = null;
        ResourceLocation boundItemId = null;
        CompoundTag boundExtraNbt = null;

        if (level.getBlockEntity(essencePos) instanceof EssenceFluidBlockEntity be && be.hasBoundTarget()) {
            boundBlockId = be.getBoundBlockId();
            boundItemId = be.getBoundItemId();
            boundExtraNbt = be.getBoundExtraNbt();
        } else {
            EssenceFluid.PendingBoundData near = EssenceFluid.findBoundDataNear(level, essencePos, null);
            if (near != null && near.hasTarget()) {
                boundBlockId = near.blockId();
                boundItemId = near.itemId();
                boundExtraNbt = near.extraNbt();
            }
        }

        if (boundBlockId == null && boundItemId == null) {
            return false;
        }
        return produceBoundOutputAt(level, waterPos, boundBlockId, boundItemId, boundExtraNbt);
    }

    public static boolean produceBoundOutputAt(Level level, BlockPos pos,
                                               @Nullable ResourceLocation boundBlockId,
                                               @Nullable ResourceLocation boundItemId,
                                               @Nullable CompoundTag boundExtraNbt) {
        if (boundBlockId != null) {
            return placeBoundBlockAt(level, pos, boundBlockId, boundExtraNbt);
        }
        if (boundItemId != null) {
            return produceNonBlockItemAt(level, pos, boundItemId, boundExtraNbt);
        }
        return false;
    }

    private static boolean placeBoundBlockAt(Level level, BlockPos pos, ResourceLocation boundId, @Nullable CompoundTag boundNbt) {
        Block targetBlock = BuiltInRegistries.BLOCK.getOptional(boundId).orElse(Blocks.AIR);
        if (targetBlock == Blocks.AIR) {
            return false;
        }

        BlockState targetState = targetBlock.defaultBlockState();
        // Safety net for legacy buckets bound to fragile/non-solid blocks (e.g. redstone_wire, tripwire, flowers):
        // route them to Essence Crystal / Drop Item so water never washes them away!
        if (!targetState.blocksMotion()) {
            Item asItem = targetBlock.asItem();
            if (asItem != Items.AIR) {
                return produceNonBlockItemAt(level, pos, BuiltInRegistries.ITEM.getKey(asItem), null);
            }
        }

        level.setBlockAndUpdate(pos, targetState);

        if (ModConfigs.shouldPreserveBlockNbt(boundId) && boundNbt != null) {
            BlockEntity placedBe = level.getBlockEntity(pos);
            if (placedBe != null) {
                CompoundTag copy = boundNbt.copy();
                copy.putInt("x", pos.getX());
                copy.putInt("y", pos.getY());
                copy.putInt("z", pos.getZ());
                placedBe.loadWithComponents(copy, level.registryAccess());
                placedBe.setChanged();
                level.sendBlockUpdated(pos, targetState, targetState, Block.UPDATE_ALL);
            }
        }

        playSolidifyEffects(level, pos);
        return true;
    }

    private static boolean produceNonBlockItemAt(Level level, BlockPos pos, ResourceLocation itemId, @Nullable CompoundTag extraNbt) {
        Item item = BuiltInRegistries.ITEM.getOptional(itemId).orElse(Items.AIR);
        if (item == Items.AIR) {
            return false;
        }

        if (ModConfigs.nonBlockMode == ModConfigs.NonBlockMode.CRYSTAL_BLOCK) {
            BlockState crystalState = ModBlocks.ESSENCE_CRYSTAL_BLOCK.get().defaultBlockState();
            level.setBlockAndUpdate(pos, crystalState);
            if (level.getBlockEntity(pos) instanceof EssenceCrystalBlockEntity crystalBe) {
                crystalBe.setBoundItem(itemId, extraNbt);
            }
            playSolidifyEffects(level, pos);
            return true;
        }

        // DROP_ITEM mode: enforce nearby ItemEntity cap to prevent AFK lag
        AABB checkArea = new AABB(pos).inflate(3.0);
        int nearbyItems = level.getEntitiesOfClass(ItemEntity.class, checkArea).size();
        if (nearbyItems >= ModConfigs.dropItemMaxNearbyEntities) {
            return false;
        }

        level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());

        int multiplier = ModConfigs.nonBlockOutputMultiplier;
        if (multiplier > 0) {
            ItemStack template = ItemStack.EMPTY;
            if (ModConfigs.shouldPreserveItemNbt(itemId) && extraNbt != null) {
                template = ItemStack.parseOptional(level.registryAccess(), extraNbt);
                if (!template.isEmpty()) {
                    template.setCount(1);
                }
            }
            if (template.isEmpty()) {
                template = new ItemStack(item, 1);
            }

            List<ItemStack> stacks = EssenceCrystalBlockEntity.splitIntoStacks(template, multiplier);
            for (ItemStack stack : stacks) {
                ItemEntity spawned = new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, stack);
                spawned.setDeltaMovement(
                        (level.random.nextDouble() - 0.5) * 0.08,
                        0.22,
                        (level.random.nextDouble() - 0.5) * 0.08
                );
                spawned.setDefaultPickUpDelay();
                level.addFreshEntity(spawned);
            }
        }
        playSolidifyEffects(level, pos);
        return true;
    }

    private static void playSolidifyEffects(Level level, BlockPos pos) {
        level.playSound(null, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.7f,
                1.0f + (level.random.nextFloat() - level.random.nextFloat()) * 0.25f);

        if (level instanceof ServerLevel serverLevel) {
            DustParticleOptions dust = new DustParticleOptions(EssenceVisuals.getParticleColor(level.random.nextFloat()), 1.0f);
            serverLevel.sendParticles(dust, pos.getX() + 0.5, pos.getY() + 0.85, pos.getZ() + 0.5,
                    8, 0.3, 0.2, 0.3, 0.02);
            serverLevel.sendParticles(ParticleTypes.END_ROD, pos.getX() + 0.5, pos.getY() + 0.9, pos.getZ() + 0.5,
                    3, 0.25, 0.15, 0.25, 0.01);
        }
    }

    @Override
    public ItemStack pickupBlock(@Nullable Player player, LevelAccessor level, BlockPos pos, BlockState state) {
        if (state.getValue(LEVEL) == 0) {
            ResourceLocation boundBlockId = null;
            ResourceLocation boundItemId = null;
            CompoundTag boundExtraNbt = null;
            boolean isBlankSource = false;
            if (level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be) {
                if (be.hasBoundTarget()) {
                    boundBlockId = be.getBoundBlockId();
                    boundItemId = be.getBoundItemId();
                    boundExtraNbt = be.getBoundExtraNbt();
                } else if (be.isBlankSource()) {
                    isBlankSource = true;
                }
            }
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL_IMMEDIATE);
            if (boundBlockId != null) {
                return EssenceBucketItem.createBoundBlockBucket(boundBlockId, boundExtraNbt);
            }
            if (boundItemId != null) {
                return EssenceBucketItem.createBoundItemBucket(boundItemId, boundExtraNbt);
            }
            if (isBlankSource) {
                return EssenceBucketItem.createUnboundFallback();
            }
            return EssenceBucketItem.createPurifiedEssenceBucket();
        }
        return ItemStack.EMPTY;
    }

    @Override
    protected void entityInside(BlockState state, Level level, BlockPos pos, Entity entity) {
        if (entity.isOnFire()) {
            entity.clearFire();
        }

        if (level.isClientSide) {
            return;
        }

        if (entity instanceof ServerPlayer player) {
            if (ModConfigs.enablePlayerRecovery) {
                handlePlayerContact(level, player);
            }
        } else if (ModConfigs.enableHostileExecution && entity instanceof LivingEntity living && entity instanceof Enemy) {
            handleHostileContact(level, living);
        }
    }

    private static void handlePlayerContact(Level level, ServerPlayer player) {
        long now = level.getGameTime();
        long interval = ModConfigs.playerEffectIntervalTicks;
        Long lastTick = LAST_EFFECT_TICK.get(player.getUUID());
        if (lastTick != null && now - lastTick < interval) {
            return;
        }
        LAST_EFFECT_TICK.put(player.getUUID(), now);

        boolean anyEffectEnabled = false;

        // 1. Health recovery (independent toggle)
        if (ModConfigs.enableHealthRecovery) {
            anyEffectEnabled = true;
            double healAmount = player.getMaxHealth() * ModConfigs.healPercentPerInterval + ModConfigs.healFlatPerInterval;
            if (healAmount > 0.0 && player.getHealth() < player.getMaxHealth()) {
                player.heal((float) healAmount);
            }
        }

        // 2. Food & hidden saturation recovery (independent toggles)
        FoodData foodData = player.getFoodData();
        if (ModConfigs.enableFoodRecovery) {
            anyEffectEnabled = true;
            double rawFood = MAX_VANILLA_FOOD * ModConfigs.foodPercentPerInterval + ModConfigs.foodFlatPerInterval;
            if (rawFood > 0.0 && foodData.getFoodLevel() < 20) {
                int foodToAdd = Math.max(1, (int) Math.round(rawFood));
                foodData.setFoodLevel(Math.min(20, foodData.getFoodLevel() + foodToAdd));
            }
        }
        if (ModConfigs.enableSaturationRecovery) {
            anyEffectEnabled = true;
            double rawSaturation = MAX_VANILLA_SATURATION * ModConfigs.saturationPercentPerInterval + ModConfigs.saturationFlatPerInterval;
            if (rawSaturation > 0.0) {
                float maxSat = Math.min((float) MAX_VANILLA_SATURATION, (float) foodData.getFoodLevel());
                if (foodData.getSaturationLevel() < maxSat) {
                    foodData.setSaturation(Math.min(maxSat, foodData.getSaturationLevel() + (float) rawSaturation));
                }
            }
        }

        // 3. Durability repair across all slots (independent toggle)
        if (ModConfigs.enableDurabilityRecovery) {
            anyEffectEnabled = true;
            DurabilityRepairHelper.repairAllPlayerEquipment(player);
        }

        // 4. XP gain (independent toggle)
        if (ModConfigs.enableXpGain) {
            anyEffectEnabled = true;
            int minXp = ModConfigs.xpPerIntervalMin;
            int maxXp = ModConfigs.xpPerIntervalMax;
            int xpToGive = (maxXp <= minXp) ? minXp : (minXp + level.random.nextInt(maxXp - minXp + 1));
            if (xpToGive > 0) {
                player.giveExperiencePoints(xpToGive);
            }
        }

        // 5. Optional Create Backtank pressurized air refill across all slots
        if (ModConfigs.enableCreateBacktankRefill && ModList.get().isLoaded("create")) {
            anyEffectEnabled = true;
            CreateBacktankCompat.refillAllPlayerBacktanks(player);
        }

        if (anyEffectEnabled && level instanceof ServerLevel serverLevel) {
            DustParticleOptions dust = new DustParticleOptions(EssenceVisuals.getParticleColor(level.random.nextFloat()), 0.85f);
            serverLevel.sendParticles(dust,
                    player.getX(), player.getY() + 0.9, player.getZ(),
                    4, 0.35, 0.45, 0.35, 0.01);
        }
    }

    private static void handleHostileContact(Level level, LivingEntity mob) {
        if (!mob.isAlive()) {
            return;
        }

        long now = level.getGameTime();
        mob.getPersistentData().putLong(TAG_ESSENCE_LAST_HIT_TICK, now);

        if (ModConfigs.hostileInstantKill) {
            mob.hurt(level.damageSources().genericKill(), Float.MAX_VALUE);
            if (level instanceof ServerLevel serverLevel) {
                DustParticleOptions dust = new DustParticleOptions(EssenceVisuals.getParticleColor(level.random.nextFloat()), 1.1f);
                serverLevel.sendParticles(dust, mob.getX(), mob.getY() + mob.getBbHeight() * 0.5, mob.getZ(),
                        10, 0.35, 0.4, 0.35, 0.03);
            }
            return;
        }

        long interval = ModConfigs.hostileDamageIntervalTicks;
        Long lastTick = LAST_EFFECT_TICK.get(mob.getUUID());
        if (lastTick != null && now - lastTick < interval) {
            return;
        }
        LAST_EFFECT_TICK.put(mob.getUUID(), now);

        double damage = mob.getMaxHealth() * ModConfigs.hostileDamagePercentPerInterval + ModConfigs.hostileDamageFlatPerInterval;
        if (damage > 0.0) {
            mob.hurt(level.damageSources().magic(), (float) damage);
            if (level instanceof ServerLevel serverLevel) {
                DustParticleOptions dust = new DustParticleOptions(EssenceVisuals.getParticleColor(level.random.nextFloat()), 1.0f);
                serverLevel.sendParticles(dust, mob.getX(), mob.getY() + mob.getBbHeight() * 0.5, mob.getZ(),
                        6, 0.3, 0.35, 0.3, 0.02);
            }
        }
    }

    public static void clearEntityTracker(UUID uuid) {
        LAST_EFFECT_TICK.remove(uuid);
    }

    public static void clearAllTrackers() {
        LAST_EFFECT_TICK.clear();
    }
}
