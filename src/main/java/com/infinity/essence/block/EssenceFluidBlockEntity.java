package com.infinity.essence.block;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.FireBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class EssenceFluidBlockEntity extends BlockEntity {

    public static final ResourceLocation BONE_MEAL_ID = ResourceLocation.withDefaultNamespace("bone_meal");
    public static final ResourceLocation CLOCK_ID = ResourceLocation.withDefaultNamespace("clock");

    private static final String TAG_BOUND_BLOCK = "BoundBlock";
    private static final String TAG_BOUND_ITEM = "BoundItem";
    private static final String TAG_BOUND_EXTRA_NBT = "BoundExtraNbt";
    private static final String TAG_BLANK_SOURCE = "BlankSource";

    private static final int CLOCK_CACHE_REFRESH_INTERVAL = 20;
    private static final int CLOCK_MAX_STACKED_EXTRA_TICKS = 64;
    private static final float CLOCK_RANDOM_TICK_PROBABILITY = 0.04f;

    /**
     * Per-server-tick acceleration budget tracker so overlapping Clock Essence sources
     * respect clockAllowStacking and never cause runaway lag.
     */
    private static long lastBudgetGameTime = Long.MIN_VALUE;
    private static final Map<Long, Integer> CLOCK_TICK_BUDGET = new HashMap<>();

    public enum SpecialType {
        NONE,
        BONE_MEAL,
        CLOCK
    }

    @Nullable
    private ResourceLocation boundBlockId;

    @Nullable
    private ResourceLocation boundItemId;

    @Nullable
    private CompoundTag boundExtraNbt;

    /**
     * True when placed directly from a Blank Essence Bucket (unbound, non-infinite, scoops back into Blank Bucket).
     * False with no bound target means purified Essence (e.g. pumped by Create Mechanical Pump) — infinite-water Easter egg!
     */
    private boolean blankSource;

    private SpecialType specialType = SpecialType.NONE;

    // Transient Clock Essence target cache (refreshed every 20 ticks for minimal TPS overhead)
    private final List<BlockPos> cachedClockBEs = new ArrayList<>();
    private final List<BlockPos> cachedClockRandomBlocks = new ArrayList<>();
    private long nextClockScanTick = Long.MIN_VALUE;
    private int lastClockScanRadius = -1;

    public EssenceFluidBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.ESSENCE_FLUID_BE.get(), pos, state);
    }

    @Nullable
    public ResourceLocation getBoundBlockId() {
        return boundBlockId;
    }

    @Nullable
    public ResourceLocation getBoundItemId() {
        return boundItemId;
    }

    public boolean isBlankSource() {
        return blankSource && !hasBoundTarget();
    }

    /**
     * Purified unbound Essence (e.g. pumped through Create Mechanical Pump / pipes / Fluid Tank):
     * has no bound target and was not placed directly from a Blank Essence Bucket.
     */
    public boolean isPurifiedInfiniteSource() {
        return !hasBoundTarget() && !blankSource;
    }

    public boolean isBoneMealEssence() {
        return specialType == SpecialType.BONE_MEAL;
    }

    public boolean isClockEssence() {
        return specialType == SpecialType.CLOCK;
    }

    private void updateSpecialType() {
        if (boundBlockId == null && BONE_MEAL_ID.equals(boundItemId)) {
            this.specialType = SpecialType.BONE_MEAL;
        } else if (boundBlockId == null && CLOCK_ID.equals(boundItemId)) {
            this.specialType = SpecialType.CLOCK;
        } else {
            this.specialType = SpecialType.NONE;
        }
        this.nextClockScanTick = Long.MIN_VALUE;
    }

    private boolean isNbtAllowedForCurrentTarget() {
        if (boundBlockId != null) {
            return ModConfigs.shouldPreserveBlockNbt(boundBlockId);
        }
        if (boundItemId != null) {
            return ModConfigs.shouldPreserveItemNbt(boundItemId);
        }
        return false;
    }

    @Nullable
    public CompoundTag getBoundExtraNbt() {
        if (!isNbtAllowedForCurrentTarget() || boundExtraNbt == null) {
            return null;
        }
        return boundExtraNbt.copy();
    }

    public void setBoundData(@Nullable ResourceLocation blockId,
                             @Nullable ResourceLocation itemId,
                             @Nullable CompoundTag extraNbt) {
        this.boundBlockId = blockId;
        this.boundItemId = itemId;
        this.blankSource = false;
        boolean allowNbt = (blockId != null && ModConfigs.shouldPreserveBlockNbt(blockId))
                || (itemId != null && ModConfigs.shouldPreserveItemNbt(itemId));
        this.boundExtraNbt = (allowNbt && extraNbt != null) ? extraNbt.copy() : null;
        updateSpecialType();
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    public void setBlankSource() {
        this.boundBlockId = null;
        this.boundItemId = null;
        this.boundExtraNbt = null;
        this.blankSource = true;
        updateSpecialType();
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    public void setPurifiedSource() {
        this.boundBlockId = null;
        this.boundItemId = null;
        this.boundExtraNbt = null;
        this.blankSource = false;
        updateSpecialType();
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    public boolean hasBoundTarget() {
        return boundBlockId != null || boundItemId != null;
    }

    // ==================== Special Source Block Ticking (Bone Meal & Clock) ====================

    public static void serverTick(Level level, BlockPos pos, BlockState state, EssenceFluidBlockEntity be) {
        if (be.specialType == SpecialType.NONE || !(level instanceof ServerLevel serverLevel)) {
            return;
        }
        // Special aura effects ONLY emit from source blocks (LEVEL == 0)
        if (!state.hasProperty(LiquidBlock.LEVEL) || state.getValue(LiquidBlock.LEVEL) != 0) {
            return;
        }

        if (be.specialType == SpecialType.BONE_MEAL) {
            if (ModConfigs.enableBoneMealEssenceEffect) {
                be.tickBoneMealAura(serverLevel, pos);
            }
        } else if (be.specialType == SpecialType.CLOCK) {
            if (ModConfigs.enableClockEssenceEffect) {
                be.tickClockAura(serverLevel, pos);
            }
        }
    }

    /**
     * Bone Meal Essence Source:
     * Hydrates farmland in a (2r+1)x(2r+1) square (default 9x9) like vanilla Water — so it can sit flush
     * in the center water hole without needing Water or washing away crops — and accelerates crops planted on farmland.
     */
    private void tickBoneMealAura(ServerLevel level, BlockPos sourcePos) {
        int interval = Math.max(1, ModConfigs.boneMealIntervalTicks);
        long now = level.getGameTime();
        if (Math.floorMod(now + sourcePos.asLong(), interval) != 0) {
            return;
        }

        int radius = ModConfigs.boneMealRadius;
        int extraRandomTicks = ModConfigs.boneMealGrowthTicksPerInterval;
        double bonemealChance = ModConfigs.boneMealDirectApplyChance;
        RandomSource random = level.random;
        BlockPos.MutableBlockPos farmCursor = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos cropCursor = new BlockPos.MutableBlockPos();

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                // Check farmland flush with source (y) and 1 block below (y - 1)
                for (int dy = 0; dy >= -1; dy--) {
                    farmCursor.set(sourcePos.getX() + dx, sourcePos.getY() + dy, sourcePos.getZ() + dz);
                    BlockState farmState = level.getBlockState(farmCursor);
                    if (!(farmState.getBlock() instanceof FarmBlock)) {
                        continue;
                    }

                    // Keep farmland hydrated at moisture 7 (works for vanilla & modded FarmBlock subclasses)
                    if (farmState.hasProperty(FarmBlock.MOISTURE) && farmState.getValue(FarmBlock.MOISTURE) < 7) {
                        level.setBlock(farmCursor, farmState.setValue(FarmBlock.MOISTURE, 7), Block.UPDATE_CLIENTS);
                    }

                    // Accelerate crop directly above this farmland
                    cropCursor.set(farmCursor.getX(), farmCursor.getY() + 1, farmCursor.getZ());
                    BlockState cropState = level.getBlockState(cropCursor);
                    if (cropState.isAir() || cropState.getBlock() instanceof LiquidBlock) {
                        continue;
                    }

                    boolean grew = false;
                    BlockPos cropPos = cropCursor.immutable();

                    if (cropState.getBlock() instanceof BonemealableBlock bonemealable) {
                        if (bonemealable.isValidBonemealTarget(level, cropPos, cropState)) {
                            if (bonemealChance > 0.0 && random.nextDouble() < bonemealChance
                                    && bonemealable.isBonemealSuccess(level, random, cropPos, cropState)) {
                                bonemealable.performBonemeal(level, random, cropPos, cropState);
                                grew = true;
                            } else if (extraRandomTicks > 0 && cropState.isRandomlyTicking()) {
                                for (int i = 0; i < extraRandomTicks; i++) {
                                    BlockState current = level.getBlockState(cropPos);
                                    if (!current.isRandomlyTicking()) break;
                                    current.randomTick(level, cropPos, random);
                                }
                                grew = true;
                            }
                        }
                    } else if (extraRandomTicks > 0 && cropState.isRandomlyTicking()) {
                        for (int i = 0; i < extraRandomTicks; i++) {
                            BlockState current = level.getBlockState(cropPos);
                            if (!current.isRandomlyTicking()) break;
                            current.randomTick(level, cropPos, random);
                        }
                        grew = true;
                    }

                    if (grew && random.nextInt(4) == 0) {
                        level.sendParticles(ParticleTypes.HAPPY_VILLAGER,
                                cropPos.getX() + 0.5, cropPos.getY() + 0.45, cropPos.getZ() + 0.5,
                                2, 0.25, 0.15, 0.25, 0.01);
                    }
                    break;
                }
            }
        }
    }

    /**
     * Clock Essence Source (inspired by Torcherino & ProjectE Watch of Flowing Time):
     * Accelerates BlockEntities and randomly-ticking blocks within a (2r+1)^3 cube (default 9x9x9)
     * centered on the source block, with periodic target caching, anti-recursion, blacklist, and error isolation.
     */
    private void tickClockAura(ServerLevel level, BlockPos sourcePos) {
        int extraBeTicks = ModConfigs.clockBlockEntityExtraTicks;
        int randomTickAttempts = ModConfigs.clockRandomTickExtraAttempts;
        if (extraBeTicks <= 0 && randomTickAttempts <= 0) {
            return;
        }

        long now = level.getGameTime();
        if (lastBudgetGameTime != now) {
            lastBudgetGameTime = now;
            CLOCK_TICK_BUDGET.clear();
        }

        int radius = ModConfigs.clockRadius;
        if (now >= nextClockScanTick || lastClockScanRadius != radius) {
            refreshClockTargetCache(level, sourcePos, radius);
            lastClockScanRadius = radius;
            nextClockScanTick = now + CLOCK_CACHE_REFRESH_INTERVAL;
        }

        // 1. Accelerate ticking BlockEntities (furnaces, brewing stands, spawners, modded machines, etc.)
        if (extraBeTicks > 0 && !cachedClockBEs.isEmpty()) {
            for (BlockPos targetPos : cachedClockBEs) {
                int granted = claimClockBudget(targetPos, extraBeTicks);
                if (granted <= 0) {
                    continue;
                }
                accelerateBlockEntity(level, targetPos, granted);
            }
        }

        // 2. Accelerate randomly-ticking blocks (crops, saplings, budding amethyst, copper oxidation, etc.)
        if (randomTickAttempts > 0 && !cachedClockRandomBlocks.isEmpty()) {
            RandomSource random = level.random;
            for (BlockPos targetPos : cachedClockRandomBlocks) {
                int granted = claimClockBudget(targetPos, randomTickAttempts);
                if (granted <= 0) {
                    continue;
                }
                for (int i = 0; i < granted; i++) {
                    if (random.nextFloat() < CLOCK_RANDOM_TICK_PROBABILITY) {
                        BlockState current = level.getBlockState(targetPos);
                        if (!current.isRandomlyTicking() || isClockSkippedBlock(current)) {
                            break;
                        }
                        try {
                            current.randomTick(level, targetPos, random);
                        } catch (Throwable t) {
                            InfinityEssenceMod.LOGGER.debug("Clock Essence skipped faulty randomTick at {}: {}", targetPos, t.toString());
                            break;
                        }
                    }
                }
            }
        }

        // Subtle ambient time-acceleration particles above the Clock Essence source
        if (Math.floorMod(now + sourcePos.asLong(), 10) == 0) {
            level.sendParticles(ParticleTypes.ENCHANT,
                    sourcePos.getX() + 0.5, sourcePos.getY() + 1.05, sourcePos.getZ() + 0.5,
                    2, 0.35, 0.15, 0.35, 0.15);
        }
    }

    private void refreshClockTargetCache(ServerLevel level, BlockPos center, int radius) {
        cachedClockBEs.clear();
        cachedClockRandomBlocks.clear();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) {
                        continue;
                    }
                    cursor.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
                    if (!level.isLoaded(cursor)) {
                        continue;
                    }
                    BlockState state = level.getBlockState(cursor);
                    if (state.isAir() || isClockSkippedBlock(state)) {
                        continue;
                    }

                    boolean addedAsBE = false;
                    if (state.hasBlockEntity()) {
                        BlockEntity targetBe = level.getBlockEntity(cursor);
                        if (targetBe != null && !targetBe.isRemoved()
                                && !(targetBe instanceof EssenceFluidBlockEntity)
                                && !(targetBe instanceof EssenceCrystalBlockEntity)) {
                            if (state.getTicker(level, targetBe.getType()) != null) {
                                cachedClockBEs.add(cursor.immutable());
                                addedAsBE = true;
                            }
                        }
                    }

                    if (!addedAsBE && state.isRandomlyTicking()) {
                        cachedClockRandomBlocks.add(cursor.immutable());
                    }
                }
            }
        }
    }

    private static int claimClockBudget(BlockPos pos, int requested) {
        long key = pos.asLong();
        int alreadyUsed = CLOCK_TICK_BUDGET.getOrDefault(key, 0);
        if (!ModConfigs.clockAllowStacking) {
            if (alreadyUsed > 0) {
                return 0;
            }
            CLOCK_TICK_BUDGET.put(key, requested);
            return requested;
        }
        int remaining = Math.max(0, CLOCK_MAX_STACKED_EXTRA_TICKS - alreadyUsed);
        int grant = Math.min(requested, remaining);
        if (grant > 0) {
            CLOCK_TICK_BUDGET.put(key, alreadyUsed + grant);
        }
        return grant;
    }

    @SuppressWarnings("unchecked")
    private static void accelerateBlockEntity(ServerLevel level, BlockPos targetPos, int extraTicks) {
        BlockEntity targetBe = level.getBlockEntity(targetPos);
        if (targetBe == null || targetBe.isRemoved()
                || targetBe instanceof EssenceFluidBlockEntity
                || targetBe instanceof EssenceCrystalBlockEntity) {
            return;
        }
        BlockState initialState = level.getBlockState(targetPos);
        if (isClockSkippedBlock(initialState)) {
            return;
        }
        BlockEntityTicker<BlockEntity> ticker =
                (BlockEntityTicker<BlockEntity>) initialState.getTicker(level, targetBe.getType());
        if (ticker == null) {
            return;
        }
        Block expectedBlock = initialState.getBlock();
        for (int i = 0; i < extraTicks; i++) {
            if (targetBe.isRemoved()) {
                break;
            }
            BlockState currentState = level.getBlockState(targetPos);
            if (currentState.getBlock() != expectedBlock) {
                break;
            }
            try {
                ticker.tick(level, targetPos, currentState, targetBe);
            } catch (Throwable t) {
                InfinityEssenceMod.LOGGER.debug("Clock Essence skipped faulty BE tick at {}: {}", targetPos, t.toString());
                break;
            }
        }
    }

    private static boolean isClockSkippedBlock(BlockState state) {
        Block block = state.getBlock();
        if (block instanceof EssenceLiquidBlock
                || block instanceof EssenceCrystalBlock
                || block instanceof LiquidBlock
                || block instanceof FarmBlock
                || block instanceof FireBlock) {
            return true;
        }
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        return ModConfigs.isClockBlacklisted(id);
    }

    // ==================== Serialization ====================

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (boundBlockId != null) {
            tag.putString(TAG_BOUND_BLOCK, boundBlockId.toString());
        }
        if (boundItemId != null) {
            tag.putString(TAG_BOUND_ITEM, boundItemId.toString());
        }
        if (boundExtraNbt != null && isNbtAllowedForCurrentTarget()) {
            tag.put(TAG_BOUND_EXTRA_NBT, boundExtraNbt.copy());
        }
        if (blankSource) {
            tag.putBoolean(TAG_BLANK_SOURCE, true);
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        this.boundBlockId = tag.contains(TAG_BOUND_BLOCK) ? ResourceLocation.tryParse(tag.getString(TAG_BOUND_BLOCK)) : null;
        this.boundItemId = tag.contains(TAG_BOUND_ITEM) ? ResourceLocation.tryParse(tag.getString(TAG_BOUND_ITEM)) : null;
        this.blankSource = tag.getBoolean(TAG_BLANK_SOURCE);
        if (tag.contains(TAG_BOUND_EXTRA_NBT) && isNbtAllowedForCurrentTarget()) {
            this.boundExtraNbt = tag.getCompound(TAG_BOUND_EXTRA_NBT).copy();
        } else {
            this.boundExtraNbt = null;
        }
        updateSpecialType();
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
