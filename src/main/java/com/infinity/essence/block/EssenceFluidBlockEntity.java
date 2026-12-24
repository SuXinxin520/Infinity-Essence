package com.infinity.essence.block;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.data.EssenceEntry;
import com.infinity.essence.data.EssenceWaypointData;
import com.infinity.essence.data.EssenceWorldState;
import com.infinity.essence.fluid.EssenceFluid;
import com.infinity.essence.fluidlog.EssenceLogEntry;
import com.infinity.essence.fluidlog.EssenceLogManager;
import com.infinity.essence.item.FusedEssenceBucketItem;
import com.infinity.essence.registry.ModBlockEntities;
import com.infinity.essence.registry.ModItems;
import com.infinity.essence.util.EssenceVisuals;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.FireBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public class EssenceFluidBlockEntity extends BlockEntity {

    public static final ResourceLocation BONE_MEAL_ID = ResourceLocation.withDefaultNamespace("bone_meal");
    public static final ResourceLocation CLOCK_ID = ResourceLocation.withDefaultNamespace("clock");
    public static final ResourceLocation MILK_BUCKET_ID = ResourceLocation.withDefaultNamespace("milk_bucket");
    public static final ResourceLocation LODESTONE_ID = ResourceLocation.withDefaultNamespace("lodestone");
    public static final ResourceLocation GRINDSTONE_ID = ResourceLocation.withDefaultNamespace("grindstone");
    public static final ResourceLocation ENDER_PEARL_ID = ResourceLocation.withDefaultNamespace("ender_pearl");
    public static final ResourceLocation GOLDEN_APPLE_ID = ResourceLocation.withDefaultNamespace("golden_apple");
    public static final ResourceLocation ENCHANTED_GOLDEN_APPLE_ID = ResourceLocation.withDefaultNamespace("enchanted_golden_apple");
    public static final ResourceLocation ENCHANTED_BOOK_ID = ResourceLocation.withDefaultNamespace("enchanted_book");
    public static final ResourceLocation GRASS_BLOCK_ID = ResourceLocation.withDefaultNamespace("grass_block");
    private static final ResourceLocation NETHER_STAR_ID = ResourceLocation.withDefaultNamespace("nether_star");

    private static final String TAG_BOUND_BLOCK = "BoundBlock";
    private static final String TAG_BOUND_ITEM = "BoundItem";
    private static final String TAG_BOUND_EXTRA_NBT = "BoundExtraNbt";

    private static final int CLOCK_CACHE_REFRESH_INTERVAL = 20;
    private static final int CLOCK_MAX_STACKED_EXTRA_TICKS = 64;

    /**
     * Per-server-tick acceleration budget tracker so overlapping Clock Essence sources
     * respect clockAllowStacking and never cause runaway lag.
     */
    private static long lastBudgetGameTime = Long.MIN_VALUE;
    private static final Map<Long, Integer> CLOCK_TICK_BUDGET = new HashMap<>();

    public enum SpecialType {
        NONE,
        BONE_MEAL,
        CLOCK,
        MILK_BUCKET,
        LODESTONE,
        ENDER_PEARL,
        GOLDEN_APPLE,
        ENCHANTED_GOLDEN_APPLE,
        ENCHANTED_BOOK,
        GRINDSTONE
    }

    @Nullable
    private ResourceLocation boundBlockId;

    @Nullable
    private ResourceLocation boundItemId;

    @Nullable
    private CompoundTag boundExtraNbt;

    private SpecialType specialType = SpecialType.NONE;

    public static final class ClockTargetCache {
        final List<BlockPos> cachedClockBEs = new ArrayList<>();
        final List<BlockPos> cachedClockRandomBlocks = new ArrayList<>();
        long nextClockScanTick = Long.MIN_VALUE;
        int lastClockScanRadius = -1;

        public void invalidate() {
            this.nextClockScanTick = Long.MIN_VALUE;
        }
    }

    private final ClockTargetCache clockCache = new ClockTargetCache();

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

    public SpecialType getSpecialType() {
        return specialType;
    }

    public boolean isBoneMealEssence() {
        return specialType == SpecialType.BONE_MEAL;
    }

    public boolean isClockEssence() {
        return specialType == SpecialType.CLOCK;
    }

    public boolean isEnderPearlEssence() {
        return specialType == SpecialType.ENDER_PEARL;
    }

    public static SpecialType resolveSpecialType(@Nullable ResourceLocation boundBlockId,
                                                 @Nullable ResourceLocation boundItemId) {
        if (LODESTONE_ID.equals(boundBlockId)) {
            return SpecialType.LODESTONE;
        } else if (GRINDSTONE_ID.equals(boundBlockId)) {
            return SpecialType.GRINDSTONE;
        } else if (boundBlockId == null && BONE_MEAL_ID.equals(boundItemId)) {
            return SpecialType.BONE_MEAL;
        } else if (boundBlockId == null && CLOCK_ID.equals(boundItemId)) {
            return SpecialType.CLOCK;
        } else if (boundBlockId == null && MILK_BUCKET_ID.equals(boundItemId)) {
            return SpecialType.MILK_BUCKET;
        } else if (boundBlockId == null && ENDER_PEARL_ID.equals(boundItemId)) {
            return SpecialType.ENDER_PEARL;
        } else if (boundBlockId == null && GOLDEN_APPLE_ID.equals(boundItemId)) {
            return SpecialType.GOLDEN_APPLE;
        } else if (boundBlockId == null && ENCHANTED_GOLDEN_APPLE_ID.equals(boundItemId)) {
            return SpecialType.ENCHANTED_GOLDEN_APPLE;
        } else if (boundBlockId == null && ENCHANTED_BOOK_ID.equals(boundItemId)) {
            return SpecialType.ENCHANTED_BOOK;
        }
        return SpecialType.NONE;
    }

    private void updateSpecialType() {
        this.specialType = resolveSpecialType(boundBlockId, boundItemId);
        this.clockCache.invalidate();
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

    public boolean matchesBoundData(@Nullable ResourceLocation blockId,
                                    @Nullable ResourceLocation itemId,
                                    @Nullable CompoundTag extraNbt) {
        if (!Objects.equals(this.boundBlockId, blockId) || !Objects.equals(this.boundItemId, itemId)) {
            return false;
        }
        boolean allowNbt = (blockId != null && ModConfigs.shouldPreserveBlockNbt(blockId))
                || (itemId != null && ModConfigs.shouldPreserveItemNbt(itemId));
        if (!allowNbt) {
            return true;
        }
        return Objects.equals(this.boundExtraNbt, extraNbt);
    }

    public void setBoundData(@Nullable ResourceLocation blockId,
                             @Nullable ResourceLocation itemId,
                             @Nullable CompoundTag extraNbt) {
        this.boundBlockId = blockId;
        this.boundItemId = itemId;
        boolean allowNbt = (blockId != null && ModConfigs.shouldPreserveBlockNbt(blockId))
                || (itemId != null && ModConfigs.shouldPreserveItemNbt(itemId));
        this.boundExtraNbt = (allowNbt && extraNbt != null) ? extraNbt.copy() : null;
        updateSpecialType();
        setChanged();
        if (level instanceof ServerLevel sl) {
            BlockState state = getBlockState();
            boolean isSource = state.hasProperty(LiquidBlock.LEVEL) && state.getValue(LiquidBlock.LEVEL) == 0;
            if (this.specialType == SpecialType.ENDER_PEARL && isSource) {
                EssenceWaypointData.get(sl.getServer()).ensureWaypoint(sl, worldPosition);
            }
            if (isSource) {
                EssenceFluid.propagateBoundDataFromSource(sl, worldPosition, this.boundBlockId, this.boundItemId, this.boundExtraNbt);
            }
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
        }
    }

    public void clearBoundData() {
        this.boundBlockId = null;
        this.boundItemId = null;
        this.boundExtraNbt = null;
        updateSpecialType();
        setChanged();
        if (level instanceof ServerLevel sl) {
            BlockState state = getBlockState();
            boolean isSource = state.hasProperty(LiquidBlock.LEVEL) && state.getValue(LiquidBlock.LEVEL) == 0;
            if (isSource) {
                EssenceFluid.propagateBoundDataFromSource(sl, worldPosition, null, null, null);
            }
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
        }
    }

    public boolean hasBoundTarget() {
        return boundBlockId != null || boundItemId != null;
    }

    // ==================== Special Source Block Ticking (Bone Meal & Clock) ====================

    public static void serverTick(Level level, BlockPos pos, BlockState state, EssenceFluidBlockEntity be) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        // Special aura effects ONLY emit from source blocks (LEVEL == 0)
        if (!state.hasProperty(LiquidBlock.LEVEL) || state.getValue(LiquidBlock.LEVEL) != 0) {
            return;
        }

        if (GRASS_BLOCK_ID.equals(be.boundBlockId)) {
            tickGrassCornerCheck(serverLevel, pos);
        }

        if (be.specialType == SpecialType.NONE) {
            return;
        }

        if (be.specialType == SpecialType.BONE_MEAL) {
            if (ModConfigs.enableBoneMealEssenceEffect) {
                tickBoneMealAuraAt(serverLevel, pos);
            }
        } else if (be.specialType == SpecialType.CLOCK) {
            if (ModConfigs.enableClockEssenceEffect) {
                tickClockAuraAt(serverLevel, pos, be.clockCache);
            }
        } else if (be.specialType == SpecialType.LODESTONE) {
            if (ModConfigs.enableLodestoneEssenceEffect) {
                tickLodestoneAuraAt(serverLevel, pos);
            }
        }
    }

    /**
     * Lodestone Essence Source:
     * Smoothly pulls dropped items and XP orbs within a (2r+1)^3 cube (default 9x9x9) toward the source center.
     */
    public static void tickLodestoneAuraAt(ServerLevel level, BlockPos sourcePos) {
        int radius = ModConfigs.lodestoneRadius;
        double pullSpeed = ModConfigs.lodestonePullSpeed;
        if (radius <= 0 || pullSpeed <= 0.0) {
            return;
        }

        Vec3 target = new Vec3(sourcePos.getX() + 0.5, sourcePos.getY() + 0.85, sourcePos.getZ() + 0.5);
        AABB box = new AABB(sourcePos).inflate(radius + 0.5);
        List<Entity> attractables = level.getEntities((Entity) null, box,
                e -> e.isAlive() && (e instanceof ItemEntity || e instanceof ExperienceOrb));

        for (Entity entity : attractables) {
            Vec3 delta = target.subtract(entity.position());
            double dist = delta.length();
            if (dist < 0.35 || dist > radius + 1.5) {
                continue;
            }
            Vec3 desired = delta.normalize().scale(Math.min(pullSpeed, dist * 0.35));
            Vec3 current = entity.getDeltaMovement();
            entity.setDeltaMovement(
                    current.x * 0.65 + desired.x * 0.55,
                    current.y * 0.65 + desired.y * 0.55 + 0.02,
                    current.z * 0.65 + desired.z * 0.55
            );
            entity.hasImpulse = true;
        }

        if (Math.floorMod(level.getGameTime() + sourcePos.asLong(), 14) == 0) {
            level.sendParticles(ParticleTypes.REVERSE_PORTAL,
                    sourcePos.getX() + 0.5, sourcePos.getY() + 0.95, sourcePos.getZ() + 0.5,
                    2, 0.35, 0.15, 0.35, 0.02);
        }
    }

    public static void tickGrassCornerCheck(ServerLevel level, BlockPos nwPos) {
        if (Math.floorMod(level.getGameTime() + nwPos.asLong(), 10) != 0) {
            return;
        }

        EssenceWorldState worldState = EssenceWorldState.get(level.getServer());
        if (worldState.isGlobalCompleted()) {
            return;
        }

        BlockPos nePos = nwPos.offset(2, 0, 0);
        BlockPos swPos = nwPos.offset(0, 0, 2);
        BlockPos sePos = nwPos.offset(2, 0, 2);

        if (!isGrassBlockEssenceSource(level, nwPos)
                || !isGrassBlockEssenceSource(level, nePos)
                || !isGrassBlockEssenceSource(level, swPos)
                || !isGrassBlockEssenceSource(level, sePos)) {
            return;
        }

        AABB basin = new AABB(
                nwPos.getX(), nwPos.getY() - 1.0, nwPos.getZ(),
                nwPos.getX() + 3.0, nwPos.getY() + 3.0, nwPos.getZ() + 3.0
        );
        List<ItemEntity> items = level.getEntitiesOfClass(ItemEntity.class, basin,
                e -> e.isAlive() && e.getAge() >= 15);
        if (items.size() < 2) {
            return;
        }

        List<ItemEntity> grassEntities = new ArrayList<>();
        List<ItemEntity> ultimateEntities = new ArrayList<>();

        for (ItemEntity entity : items) {
            ItemStack stack = entity.getItem();
            if (stack.isEmpty()) continue;

            if (stack.is(Items.GRASS_BLOCK)) {
                grassEntities.add(entity);
            } else if (stack.is(ModItems.ULTIMATE_ESSENCE_BUCKET.get())
                    && stack.getItem() instanceof FusedEssenceBucketItem fused
                    && !FusedEssenceBucketItem.isEmptyVessel(stack)
                    && FusedEssenceBucketItem.getPouredIds(stack).isEmpty()) {
                EssenceEntry selected = fused.getSelectedEntry(stack, level.registryAccess());
                if (selected != null && !selected.isBlock() && NETHER_STAR_ID.equals(selected.id())) {
                    ultimateEntities.add(entity);
                }
            }
        }

        if (grassEntities.isEmpty() || ultimateEntities.isEmpty()) {
            return;
        }

        ItemEntity grassEntity = null;
        ItemEntity ultimateEntity = null;
        UUID matchedPlayerId = null;

        outer:
        for (ItemEntity ue : ultimateEntities) {
            Entity ueOwner = ue.getOwner();
            if (!(ueOwner instanceof net.minecraft.world.entity.player.Player uePlayer)) {
                continue;
            }
            UUID ownerId = uePlayer.getUUID();
            for (ItemEntity ge : grassEntities) {
                Entity geOwner = ge.getOwner();
                if (geOwner instanceof net.minecraft.world.entity.player.Player gePlayer
                        && ownerId.equals(gePlayer.getUUID())) {
                    grassEntity = ge;
                    ultimateEntity = ue;
                    matchedPlayerId = ownerId;
                    break outer;
                }
            }
        }

        if (grassEntity == null || ultimateEntity == null || matchedPlayerId == null
                || worldState.hasUsedSurvivalUltimate(matchedPlayerId)) {
            return;
        }

        if (!worldState.recordAttemptAndCheckComplete(
                matchedPlayerId, level.getGameTime(), grassEntity.getUUID(), ultimateEntity.getUUID())) {
            return;
        }

        // Consume all 4 corner Grass Block Essence sources
        BlockPos[] corners = { nwPos, nePos, swPos, sePos };
        for (BlockPos corner : corners) {
            clearEssenceSourceAt(level, corner);
        }

        // Consume 1 Grass Block and the unused Survival Ultimate Fused Essence Bucket
        ItemStack grassStack = grassEntity.getItem();
        if (grassStack.getCount() <= 1) {
            grassEntity.discard();
        } else {
            ItemStack remaining = grassStack.copy();
            remaining.shrink(1);
            grassEntity.setItem(remaining);
        }
        ultimateEntity.discard();

        double cx = nwPos.getX() + 1.5;
        double cy = nwPos.getY() + 0.5;
        double cz = nwPos.getZ() + 1.5;
        BlockPos centerBlock = nwPos.offset(1, 0, 1);

        // Visual-only sky lightning bolt (full strike + thunder without burning items or blocks)
        LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(level);
        if (bolt != null) {
            bolt.moveTo(cx, nwPos.getY(), cz);
            bolt.setVisualOnly(true);
            level.addFreshEntity(bolt);
        }

        // Converging energy beams from all 4 corners to the center
        for (BlockPos corner : corners) {
            double sx = corner.getX() + 0.5;
            double sy = corner.getY() + 0.65;
            double sz = corner.getZ() + 0.5;
            for (int step = 0; step <= 14; step++) {
                double t = step / 14.0;
                double px = sx + (cx - sx) * t;
                double py = sy + (cy + 0.55 - sy) * t + Math.sin(t * Math.PI) * 0.75;
                double pz = sz + (cz - sz) * t;
                DustParticleOptions beamDust = new DustParticleOptions(EssenceVisuals.getParticleColor((float) t), 1.35f);
                level.sendParticles(beamDust, px, py, pz, 2, 0.04, 0.04, 0.04, 0.01);
                if (step % 2 == 0) {
                    level.sendParticles(ParticleTypes.END_ROD, px, py, pz, 1, 0.03, 0.03, 0.03, 0.01);
                }
            }
        }

        // Soaring central sky pillar
        for (int h = 0; h < 16; h++) {
            double py = cy + h * 0.85;
            DustParticleOptions pillarDust = new DustParticleOptions(EssenceVisuals.getParticleColor(h / 16.0f), 1.5f);
            level.sendParticles(pillarDust, cx, py, cz, 4, 0.22, 0.15, 0.22, 0.02);
            level.sendParticles(ParticleTypes.END_ROD, cx, py, cz, 2, 0.18, 0.12, 0.18, 0.03);
        }
        level.sendParticles(ParticleTypes.FLASH, cx, cy + 0.8, cz, 1, 0.0, 0.0, 0.0, 0.0);
        level.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, cx, cy + 0.9, cz, 48, 0.6, 0.8, 0.6, 0.45);
        level.sendParticles(ParticleTypes.FIREWORK, cx, cy + 0.7, cz, 32, 0.5, 0.5, 0.5, 0.22);
        level.sendParticles(ParticleTypes.REVERSE_PORTAL, cx, cy + 0.7, cz, 36, 0.7, 0.6, 0.7, 0.12);

        // Dual expanding ground shockwave rings
        for (int i = 0; i < 36; i++) {
            double angle = (2.0 * Math.PI * i) / 36.0;
            double cos = Math.cos(angle);
            double sin = Math.sin(angle);
            DustParticleOptions ringDust = new DustParticleOptions(EssenceVisuals.getParticleColor(i / 36.0f), 1.3f);
            level.sendParticles(ringDust, cx + cos * 1.6, cy + 0.25, cz + sin * 1.6, 2, 0.05, 0.05, 0.05, 0.02);
            level.sendParticles(ParticleTypes.END_ROD, cx + cos * 2.8, cy + 0.35, cz + sin * 2.8, 1, 0.05, 0.05, 0.05, 0.04);
            if (i % 2 == 0) {
                level.sendParticles(ParticleTypes.ELECTRIC_SPARK, cx + cos * 2.2, cy + 0.3, cz + sin * 2.2, 2, 0.08, 0.1, 0.08, 0.08);
            }
        }

        level.playSound(null, centerBlock, SoundEvents.BEACON_ACTIVATE, SoundSource.BLOCKS, 1.2f, 1.15f);
        level.playSound(null, centerBlock, SoundEvents.TOTEM_USE, SoundSource.BLOCKS, 0.9f, 1.2f);
        level.playSound(null, centerBlock, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 1.2f, 0.9f);

        ItemEntity reward = new ItemEntity(level, cx, cy + 0.65, cz,
                FusedEssenceBucketItem.createSoulBoundCreativeUltimate());
        reward.setDeltaMovement(0.0, 0.28, 0.0);
        reward.setPickUpDelay(20);
        reward.setGlowingTag(true);
        reward.setInvulnerable(true);
        reward.setUnlimitedLifetime();
        level.addFreshEntity(reward);
    }

    private static boolean isGrassBlockEssenceSource(ServerLevel level, BlockPos pos) {
        if (!level.isLoaded(pos)) {
            return false;
        }
        if (level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be
                && GRASS_BLOCK_ID.equals(be.boundBlockId)) {
            BlockState st = level.getBlockState(pos);
            if (st.hasProperty(LiquidBlock.LEVEL) && st.getValue(LiquidBlock.LEVEL) == 0) {
                return true;
            }
        }
        EssenceLogEntry logged = EssenceLogManager.getEntry(level, pos);
        return logged != null && GRASS_BLOCK_ID.equals(logged.boundBlockId());
    }

    private static void clearEssenceSourceAt(ServerLevel level, BlockPos pos) {
        if (EssenceLogManager.isEssenceLogged(level, pos)) {
            EssenceLogManager.removeEssenceLogged(level, pos, true, true);
        } else if (level.getBlockState(pos).getBlock() instanceof EssenceLiquidBlock) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL_IMMEDIATE);
        }
    }

    /**
     * Bone Meal Essence Source:
     * Hydrates farmland in a (2r+1)x(2r+1) square (default 9x9) like vanilla Water — so it can sit flush
     * in the center water hole without needing Water or washing away crops — and accelerates crops planted on farmland.
     */
    public static void tickBoneMealAuraAt(ServerLevel level, BlockPos sourcePos) {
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
    public static void tickClockAuraAt(ServerLevel level, BlockPos sourcePos, ClockTargetCache cache) {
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
        if (now >= cache.nextClockScanTick || cache.lastClockScanRadius != radius) {
            refreshClockTargetCache(level, sourcePos, radius, cache);
            cache.lastClockScanRadius = radius;
            cache.nextClockScanTick = now + CLOCK_CACHE_REFRESH_INTERVAL;
        }

        // 1. Accelerate ticking BlockEntities (furnaces, brewing stands, spawners, modded machines, etc.)
        if (extraBeTicks > 0 && !cache.cachedClockBEs.isEmpty()) {
            for (BlockPos targetPos : cache.cachedClockBEs) {
                int granted = claimClockBudget(targetPos, extraBeTicks);
                if (granted <= 0) {
                    continue;
                }
                accelerateBlockEntity(level, targetPos, granted);
            }
        }

        // 2. Accelerate randomly-ticking blocks (crops, saplings, budding amethyst, copper oxidation, etc.)
        // Calibrated directly to vanilla GameRules.RULE_RANDOMTICKING / 4096.0 so extraAttempts = N
        // means a true (N + 1)x vanilla random-tick rate (e.g., default 1 = true 2x speed).
        if (randomTickAttempts > 0 && !cache.cachedClockRandomBlocks.isEmpty()) {
            int ruleSpeed = Math.max(0, level.getGameRules().getInt(GameRules.RULE_RANDOMTICKING));
            if (ruleSpeed > 0) {
                float baseRandomTickProb = ruleSpeed / 4096.0f;
                RandomSource random = level.random;
                for (BlockPos targetPos : cache.cachedClockRandomBlocks) {
                    int granted = claimClockBudget(targetPos, randomTickAttempts);
                    if (granted <= 0) {
                        continue;
                    }
                    for (int i = 0; i < granted; i++) {
                        if (random.nextFloat() < baseRandomTickProb) {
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
        }

        // Subtle ambient time-acceleration particles above the Clock Essence source
        if (Math.floorMod(now + sourcePos.asLong(), 10) == 0) {
            level.sendParticles(ParticleTypes.ENCHANT,
                    sourcePos.getX() + 0.5, sourcePos.getY() + 1.05, sourcePos.getZ() + 0.5,
                    2, 0.35, 0.15, 0.35, 0.15);
        }
    }

    private static void refreshClockTargetCache(ServerLevel level, BlockPos center, int radius, ClockTargetCache cache) {
        cache.cachedClockBEs.clear();
        cache.cachedClockRandomBlocks.clear();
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
                                cache.cachedClockBEs.add(cursor.immutable());
                                addedAsBE = true;
                            }
                        }
                    }

                    if (!addedAsBE && state.isRandomlyTicking()) {
                        cache.cachedClockRandomBlocks.add(cursor.immutable());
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
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        this.boundBlockId = tag.contains(TAG_BOUND_BLOCK) ? ResourceLocation.tryParse(tag.getString(TAG_BOUND_BLOCK)) : null;
        this.boundItemId = tag.contains(TAG_BOUND_ITEM) ? ResourceLocation.tryParse(tag.getString(TAG_BOUND_ITEM)) : null;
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
