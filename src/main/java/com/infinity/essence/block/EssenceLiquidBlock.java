package com.infinity.essence.block;

import com.infinity.essence.compat.create.CreateBacktankCompat;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.data.EssenceWaypointData;
import com.infinity.essence.fluid.EssenceFluid;
import com.infinity.essence.fluidlog.EssenceLogEntry;
import com.infinity.essence.fluidlog.EssenceLogManager;
import com.infinity.essence.item.EssenceBucketItem;
import com.infinity.essence.network.OpenEnderWarpScreenPayload;
import com.infinity.essence.registry.ModBlockEntities;
import com.infinity.essence.registry.ModBlocks;
import com.infinity.essence.registry.ModFluids;
import com.infinity.essence.util.DurabilityRepairHelper;
import com.infinity.essence.util.EnchantedBookEssenceHelper;
import com.infinity.essence.util.EssenceVisuals;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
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
import net.neoforged.neoforge.network.PacketDistributor;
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
    private static final Map<UUID, Long> ENDER_LAST_CONTACT_TICK = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> ENDER_WARP_COOLDOWN_UNTIL = new ConcurrentHashMap<>();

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
            EssenceLogEntry logged = EssenceLogManager.getEntry(level, essencePos);
            if (logged != null && logged.hasBoundTarget()) {
                boundBlockId = logged.boundBlockId();
                boundItemId = logged.boundItemId();
            } else {
                EssenceFluid.PendingBoundData near = EssenceFluid.findBoundDataNear(level, essencePos, null);
                if (near != null && near.hasTarget()) {
                    boundBlockId = near.blockId();
                    boundItemId = near.itemId();
                }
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
                } else {
                    be.clearBoundData();
                }
                return;
            }
            // Only flowing cells (LEVEL > 0) inherit from adjacent bound Essence blocks;
            // source blocks (LEVEL == 0) placed without pending data remain unbound Essence.
            boolean isFlowing = state.hasProperty(LEVEL) && state.getValue(LEVEL) > 0;
            if (isFlowing && !be.hasBoundTarget()) {
                EssenceFluid.PendingBoundData near = EssenceFluid.findBoundDataNear(level, pos, null);
                if (near != null && near.hasTarget()) {
                    be.setBoundData(near.blockId(), near.itemId(), near.extraNbt());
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
            EssenceLogEntry logged = EssenceLogManager.getEntry(level, essencePos);
            if (logged != null && logged.hasBoundTarget()) {
                boundBlockId = logged.boundBlockId();
                boundItemId = logged.boundItemId();
                boundExtraNbt = logged.boundExtraNbt();
            } else {
                EssenceFluid.PendingBoundData near = EssenceFluid.findBoundDataNear(level, essencePos, null);
                if (near != null && near.hasTarget()) {
                    boundBlockId = near.blockId();
                    boundItemId = near.itemId();
                    boundExtraNbt = near.extraNbt();
                }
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
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (level instanceof ServerLevel sl
                && state.hasProperty(LEVEL) && state.getValue(LEVEL) == 0
                && (!newState.is(this) || !newState.hasProperty(LEVEL) || newState.getValue(LEVEL) != 0)
                && !EssenceLogManager.isPreservingWaypointAt(pos)) {
            EssenceWaypointData.get(sl.getServer()).removeAt(sl.dimension().location(), pos);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    @Override
    public ItemStack pickupBlock(@Nullable Player player, LevelAccessor level, BlockPos pos, BlockState state) {
        if (state.getValue(LEVEL) == 0) {
            ResourceLocation boundBlockId = null;
            ResourceLocation boundItemId = null;
            CompoundTag boundExtraNbt = null;
            if (level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be && be.hasBoundTarget()) {
                boundBlockId = be.getBoundBlockId();
                boundItemId = be.getBoundItemId();
                boundExtraNbt = be.getBoundExtraNbt();
            }
            if (level instanceof ServerLevel sl) {
                EssenceWaypointData.get(sl.getServer()).removeAt(sl.dimension().location(), pos);
            }
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL_IMMEDIATE);
            if (boundBlockId != null) {
                return EssenceBucketItem.createBoundBlockBucket(boundBlockId, boundExtraNbt);
            }
            if (boundItemId != null) {
                return EssenceBucketItem.createBoundItemBucket(boundItemId, boundExtraNbt);
            }
            return EssenceBucketItem.createUnboundFallback();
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
            if (level instanceof ServerLevel serverLevel) {
                handleSpecialPlayerContact(serverLevel, pos, state, player);
            }
        } else if (ModConfigs.enableHostileExecution && entity instanceof LivingEntity living && entity instanceof Enemy) {
            handleHostileContact(level, living);
        } else if (entity instanceof ItemEntity itemEntity && level instanceof ServerLevel serverLevel) {
            if (level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be) {
                EssenceFluidBlockEntity.SpecialType specialType = be.getSpecialType();
                if (specialType == EssenceFluidBlockEntity.SpecialType.ENCHANTED_BOOK
                        && ModConfigs.enableEnchantedBookEssenceEffect) {
                    EnchantedBookEssenceHelper.tryEnchantDroppedItem(serverLevel, pos, be.getBoundExtraNbt(), itemEntity);
                } else if (specialType == EssenceFluidBlockEntity.SpecialType.GRINDSTONE
                        && ModConfigs.enableGrindstoneEssenceEffect) {
                    EnchantedBookEssenceHelper.tryGrindstoneDisenchant(serverLevel, pos, itemEntity, true);
                }
            }
        }
    }

    private static void handleSpecialPlayerContact(ServerLevel level, BlockPos pos, BlockState state, ServerPlayer player) {
        if (!(level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be)) {
            return;
        }
        handleSpecialPlayerContactForType(level, pos, be.getSpecialType(), player);
    }

    public static void handleSpecialPlayerContactForType(ServerLevel level, BlockPos pos,
                                                         EssenceFluidBlockEntity.SpecialType type,
                                                         ServerPlayer player) {
        if (type == EssenceFluidBlockEntity.SpecialType.NONE) {
            return;
        }

        switch (type) {
            case MILK_BUCKET -> {
                if (ModConfigs.enableMilkEssenceEffect) {
                    cureHarmfulEffects(level, player);
                }
            }
            case GOLDEN_APPLE -> {
                if (ModConfigs.enableGoldenAppleEssenceEffect) {
                    applyGoldenAppleEffects(player, false);
                }
            }
            case ENCHANTED_GOLDEN_APPLE -> {
                if (ModConfigs.enableEnchantedGoldenAppleEssenceEffect) {
                    applyGoldenAppleEffects(player, true);
                }
            }
            case ENDER_PEARL -> {
                if (ModConfigs.enableEnderPearlEssenceEffect) {
                    handleEnderPearlContact(level, pos, level.getBlockState(pos), player);
                }
            }
            default -> {}
        }
    }

    private static void cureHarmfulEffects(ServerLevel level, ServerPlayer player) {
        List<Holder<MobEffect>> toRemove = new java.util.ArrayList<>();
        for (MobEffectInstance instance : player.getActiveEffects()) {
            if (instance.getEffect().value().getCategory() == MobEffectCategory.HARMFUL) {
                toRemove.add(instance.getEffect());
            }
        }
        if (toRemove.isEmpty()) {
            return;
        }
        for (Holder<MobEffect> effect : toRemove) {
            player.removeEffect(effect);
        }
        level.playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME,
                SoundSource.PLAYERS, 0.7f, 1.35f);
        level.sendParticles(ParticleTypes.CLOUD,
                player.getX(), player.getY() + 1.0, player.getZ(),
                8, 0.35, 0.45, 0.35, 0.02);
    }

    private static void applyGoldenAppleEffects(ServerPlayer player, boolean enchanted) {
        if (!enchanted) {
            // Exact vanilla Golden Apple effects: Regeneration II (5s) + Absorption I (2min)
            refreshBuff(player, MobEffects.REGENERATION, 100, 1);
            refreshAbsorption(player, 2400, 0);
        } else {
            // Exact vanilla Enchanted Golden Apple effects:
            // Regeneration II (20s) + Absorption IV (2min) + Resistance I (5min) + Fire Resistance I (5min)
            refreshBuff(player, MobEffects.REGENERATION, 400, 1);
            refreshAbsorption(player, 2400, 3);
            refreshBuff(player, MobEffects.DAMAGE_RESISTANCE, 6000, 0);
            refreshBuff(player, MobEffects.FIRE_RESISTANCE, 6000, 0);
        }
    }

    private static void refreshBuff(ServerPlayer player, Holder<MobEffect> effect, int duration, int amplifier) {
        MobEffectInstance current = player.getEffect(effect);
        if (current == null || current.getAmplifier() < amplifier || current.getDuration() < duration - 10) {
            player.addEffect(new MobEffectInstance(effect, duration, amplifier, false, true, true));
        }
    }

    private static void refreshAbsorption(ServerPlayer player, int duration, int amplifier) {
        MobEffectInstance current = player.getEffect(MobEffects.ABSORPTION);
        float expectedAbsorption = (amplifier + 1) * 4.0f;
        if (current == null || current.getAmplifier() < amplifier || current.getDuration() < duration - 10) {
            player.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, duration, amplifier, false, true, true));
            if (player.getAbsorptionAmount() < expectedAbsorption) {
                player.setAbsorptionAmount(expectedAbsorption);
            }
        }
    }

    private static final UUID NIL_WAYPOINT_ID = new UUID(0L, 0L);

    private static void handleEnderPearlContact(ServerLevel level, BlockPos pos, BlockState state, ServerPlayer player) {
        long now = level.getGameTime();
        UUID uuid = player.getUUID();
        Long prevContact = ENDER_LAST_CONTACT_TICK.put(uuid, now);
        Long cooldownUntil = ENDER_WARP_COOLDOWN_UNTIL.get(uuid);

        if (cooldownUntil != null && now < cooldownUntil) {
            return;
        }
        if (prevContact != null && now - prevContact <= 12L) {
            return;
        }

        BlockPos sourcePos = findNearbyEnderPearlSource(level, pos, state);
        if (sourcePos == null) {
            return;
        }

        EssenceWaypointData data = EssenceWaypointData.get(level.getServer());
        EssenceWaypointData.WaypointEntry current = data.ensureWaypoint(level, sourcePos);

        if (ModConfigs.enderPearlOpenMode == ModConfigs.EnderWarpOpenMode.SNEAK_RIGHT_CLICK) {
            player.displayClientMessage(
                    Component.translatable("actionbar.infinity_essence.ender_warp_hint").withStyle(ChatFormatting.AQUA),
                    true);
            return;
        }

        List<EssenceWaypointData.WaypointEntry> allWaypoints = data.getValidWaypoints(level.getServer());
        PacketDistributor.sendToPlayer(player, new OpenEnderWarpScreenPayload(
                current.id(),
                current.dimension(),
                current.pos(),
                ModConfigs.enderPearlTeleportXpLevels,
                ModConfigs.enderPearlCrossDimension,
                allWaypoints
        ));
    }

    /**
     * Opens the Ender Warp GUI for a player on Sneak + Right-Click Air:
     * - If the player is standing in / touching an Ender Pearl Essence pool, anchors to that waypoint (can rename + warp).
     * - Else if allowBucketRemote is true (holding Ender Pearl Essence Bucket anywhere), opens the warp list anchored at player's pos.
     */
    public static boolean openEnderWarpForPlayer(ServerPlayer player, boolean allowBucketRemote) {
        if (!ModConfigs.enableEnderPearlEssenceEffect) {
            return false;
        }
        ServerLevel level = player.serverLevel();
        BlockPos touchingPos = findPlayerTouchingEnderPearlBlock(level, player);
        EssenceWaypointData data = EssenceWaypointData.get(level.getServer());

        if (touchingPos != null) {
            BlockPos sourcePos = findNearbyEnderPearlSource(level, touchingPos, level.getBlockState(touchingPos));
            if (sourcePos != null) {
                EssenceWaypointData.WaypointEntry current = data.ensureWaypoint(level, sourcePos);
                List<EssenceWaypointData.WaypointEntry> allWaypoints = data.getValidWaypoints(level.getServer());
                PacketDistributor.sendToPlayer(player, new OpenEnderWarpScreenPayload(
                        current.id(),
                        current.dimension(),
                        current.pos(),
                        ModConfigs.enderPearlTeleportXpLevels,
                        ModConfigs.enderPearlCrossDimension,
                        allWaypoints
                ));
                return true;
            }
        }

        if (allowBucketRemote || isHoldingEnderPearlBucket(player)) {
            List<EssenceWaypointData.WaypointEntry> allWaypoints = data.getValidWaypoints(level.getServer());
            PacketDistributor.sendToPlayer(player, new OpenEnderWarpScreenPayload(
                    NIL_WAYPOINT_ID,
                    level.dimension().location(),
                    player.blockPosition(),
                    ModConfigs.enderPearlTeleportXpLevels,
                    ModConfigs.enderPearlCrossDimension,
                    allWaypoints
            ));
            return true;
        }
        return false;
    }

    @Nullable
    private static BlockPos findPlayerTouchingEnderPearlBlock(ServerLevel level, ServerPlayer player) {
        BlockPos feet = player.blockPosition();
        BlockPos[] candidates = { feet, feet.above(), feet.below() };
        for (BlockPos candidate : candidates) {
            if (isEnderPearlBlockAt(level, candidate)) {
                return candidate;
            }
        }
        AABB box = player.getBoundingBox().inflate(0.2);
        int minX = (int) Math.floor(box.minX);
        int maxX = (int) Math.floor(box.maxX);
        int minY = (int) Math.floor(box.minY);
        int maxY = (int) Math.floor(box.maxY);
        int minZ = (int) Math.floor(box.minZ);
        int maxZ = (int) Math.floor(box.maxZ);
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    BlockPos p = new BlockPos(x, y, z);
                    if (isEnderPearlBlockAt(level, p)) {
                        return p;
                    }
                }
            }
        }
        return null;
    }

    private static boolean isEnderPearlBlockAt(ServerLevel level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be && be.isEnderPearlEssence()) {
            return true;
        }
        EssenceLogEntry logged = EssenceLogManager.getEntry(level, pos);
        return logged != null && logged.isEnderPearlEssence();
    }

    private static boolean isHoldingEnderPearlBucket(Player player) {
        return isEnderPearlBucketStack(player.getMainHandItem()) || isEnderPearlBucketStack(player.getOffhandItem());
    }

    private static boolean isEnderPearlBucketStack(ItemStack stack) {
        return stack.getItem() instanceof EssenceBucketItem
                && EssenceFluidBlockEntity.ENDER_PEARL_ID.equals(EssenceBucketItem.getBoundItemId(stack));
    }

    @Nullable
    private static BlockPos findNearbyEnderPearlSource(ServerLevel level, BlockPos pos, BlockState state) {
        if (EssenceWaypointData.isValidEnderPearlSource(level, pos)) {
            return pos;
        }
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (int dx = -7; dx <= 7; dx++) {
            for (int dy = -2; dy <= 4; dy++) {
                for (int dz = -7; dz <= 7; dz++) {
                    BlockPos candidate = pos.offset(dx, dy, dz);
                    if (EssenceWaypointData.isValidEnderPearlSource(level, candidate)) {
                        double d = candidate.distSqr(pos);
                        if (d < bestDist) {
                            bestDist = d;
                            best = candidate;
                        }
                    }
                }
            }
        }
        return best;
    }

    public static void markEnderWarpCooldown(UUID playerId, long targetLevelGameTime) {
        ENDER_LAST_CONTACT_TICK.put(playerId, targetLevelGameTime);
        ENDER_WARP_COOLDOWN_UNTIL.put(playerId, targetLevelGameTime + 40L);
    }

    public static void handlePlayerContact(Level level, ServerPlayer player) {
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

    public static void handleHostileContact(Level level, LivingEntity mob) {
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
        ENDER_LAST_CONTACT_TICK.remove(uuid);
        ENDER_WARP_COOLDOWN_UNTIL.remove(uuid);
    }

    public static void clearAllTrackers() {
        LAST_EFFECT_TICK.clear();
        ENDER_LAST_CONTACT_TICK.clear();
        ENDER_WARP_COOLDOWN_UNTIL.clear();
    }

    /**
     * Populated during a SWAP placement onto an existing Essence source (or Essence-logged block)
     * so the calling bucket item can return/give the previous source's bucket without losing it.
     */
    public static final ThreadLocal<ItemStack> SWAPPED_OUT_BUCKET = new ThreadLocal<>();

    /**
     * Replaces (or swaps) the bound Essence inside an already-placed Essence source block (LEVEL == 0)
     * when {@code ModConfigs.sourcePlacementMode} is SWAP or REPLACE, updating waypoints and
     * connected flowing Essence cells cleanly. Returns false if the new Essence is identical to the old one.
     */
    public static boolean replaceSourceAt(@Nullable Player player, Level level, BlockPos pos, boolean captureOldForSwap) {
        BlockState state = level.getBlockState(pos);
        if (!state.is(ModBlocks.ESSENCE_FLUID_BLOCK.get())
                || !state.hasProperty(LEVEL)
                || state.getValue(LEVEL) != 0) {
            return false;
        }
        ResourceLocation oldBlockId = null;
        ResourceLocation oldItemId = null;
        CompoundTag oldExtraNbt = null;
        boolean wasEnderPearl = false;
        if (level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be) {
            oldBlockId = be.getBoundBlockId();
            oldItemId = be.getBoundItemId();
            oldExtraNbt = be.getBoundExtraNbt();
            wasEnderPearl = be.isEnderPearlEssence();
        }

        EssenceFluid.PendingBoundData pending = EssenceFluid.PENDING_BOUND_DATA.get();
        ResourceLocation newBlockId = (pending != null) ? pending.blockId() : null;
        ResourceLocation newItemId = (pending != null) ? pending.itemId() : null;
        CompoundTag newExtraNbt = (pending != null) ? pending.extraNbt() : null;

        // No-op if the source already holds the exact same Essence
        if (Objects.equals(oldBlockId, newBlockId)
                && Objects.equals(oldItemId, newItemId)
                && Objects.equals(oldExtraNbt, newExtraNbt)) {
            return false;
        }

        if (captureOldForSwap && player != null) {
            ItemStack oldBucket;
            if (oldBlockId != null) {
                oldBucket = EssenceBucketItem.createBoundBlockBucket(oldBlockId, oldExtraNbt);
            } else if (oldItemId != null) {
                oldBucket = EssenceBucketItem.createBoundItemBucket(oldItemId, oldExtraNbt);
            } else {
                oldBucket = EssenceBucketItem.createUnboundFallback();
            }
            SWAPPED_OUT_BUCKET.set(oldBucket);
        }

        if (!level.isClientSide && level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be) {
            boolean willBeEnderPearl = newBlockId == null && EssenceFluidBlockEntity.ENDER_PEARL_ID.equals(newItemId);
            if (wasEnderPearl && !willBeEnderPearl && level instanceof ServerLevel sl) {
                EssenceWaypointData.get(sl.getServer()).removeAt(sl.dimension().location(), pos);
            }

            if (newBlockId != null || newItemId != null) {
                be.setBoundData(newBlockId, newItemId, newExtraNbt);
            } else {
                be.clearBoundData();
            }

            // Refresh connected flowing Essence cells that belonged to the previous source target
            java.util.ArrayDeque<BlockPos> queue = new java.util.ArrayDeque<>();
            java.util.HashSet<BlockPos> visited = new java.util.HashSet<>();
            visited.add(pos);
            queue.add(pos);
            int updated = 0;
            while (!queue.isEmpty() && updated < 64) {
                BlockPos cur = queue.poll();
                for (Direction dir : Direction.values()) {
                    BlockPos adj = cur.relative(dir);
                    if (!visited.add(adj)) continue;
                    BlockState adjState = level.getBlockState(adj);
                    if (adjState.is(ModBlocks.ESSENCE_FLUID_BLOCK.get())
                            && adjState.hasProperty(LEVEL)
                            && adjState.getValue(LEVEL) > 0
                            && level.getBlockEntity(adj) instanceof EssenceFluidBlockEntity adjBe) {
                        if (Objects.equals(adjBe.getBoundBlockId(), oldBlockId)
                                && Objects.equals(adjBe.getBoundItemId(), oldItemId)) {
                            if (newBlockId != null || newItemId != null) {
                                adjBe.setBoundData(newBlockId, newItemId, newExtraNbt);
                            } else {
                                adjBe.clearBoundData();
                            }
                            queue.add(adj);
                            updated++;
                        }
                    }
                }
            }
        }
        level.playSound(player, pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 1.0F, 1.15F);
        level.playSound(player, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.7F, 1.25F);
        return true;
    }
}
