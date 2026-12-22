package com.infinity.essence.fluid;

import com.infinity.essence.block.EssenceFluidBlockEntity;
import com.infinity.essence.block.EssenceLiquidBlock;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.util.EssenceVisuals;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.neoforge.fluids.BaseFlowingFluid;
import org.jetbrains.annotations.Nullable;

public abstract class EssenceFluid extends BaseFlowingFluid {

    public enum SourceKind {
        BOUND,
        BLANK,
        PURIFIED
    }

    public record PendingBoundData(
            SourceKind kind,
            @Nullable ResourceLocation blockId,
            @Nullable ResourceLocation itemId,
            @Nullable CompoundTag extraNbt
    ) {
        public PendingBoundData(@Nullable ResourceLocation blockId,
                                @Nullable ResourceLocation itemId,
                                @Nullable CompoundTag extraNbt) {
            this(SourceKind.BOUND, blockId, itemId, extraNbt);
        }

        public static PendingBoundData bound(@Nullable ResourceLocation blockId,
                                             @Nullable ResourceLocation itemId,
                                             @Nullable CompoundTag extraNbt) {
            return new PendingBoundData(SourceKind.BOUND, blockId, itemId, extraNbt);
        }

        public static PendingBoundData blank() {
            return new PendingBoundData(SourceKind.BLANK, null, null, null);
        }

        public static PendingBoundData purified() {
            return new PendingBoundData(SourceKind.PURIFIED, null, null, null);
        }

        public boolean hasTarget() {
            return kind == SourceKind.BOUND && (blockId != null || itemId != null);
        }

        public boolean isBlank() {
            return kind == SourceKind.BLANK;
        }

        public boolean isPurified() {
            return kind == SourceKind.PURIFIED;
        }
    }

    public static final ThreadLocal<PendingBoundData> PENDING_BOUND_DATA = new ThreadLocal<>();

    protected EssenceFluid(Properties properties) {
        super(properties);
    }

    private static int getConfiguredRange(LevelReader level) {
        return level.dimensionType().ultraWarm()
                ? ModConfigs.netherSpreadRange
                : ModConfigs.overworldSpreadRange;
    }

    @Override
    public int getSlopeFindDistance(LevelReader level) {
        int range = getConfiguredRange(level);
        if (range <= 0) {
            return 1;
        }
        return level.dimensionType().ultraWarm()
                ? Math.min(4, range)
                : Math.min(2, range);
    }

    @Override
    public int getDropOff(LevelReader level) {
        int range = getConfiguredRange(level);
        return switch (range) {
            case 0 -> 8; // 0 blocks horizontal spread
            case 1 -> 7; // 8 -> 1 (1 block)
            case 2 -> 3; // 8 -> 5 -> 2 (2 blocks)
            case 3 -> 2; // 8 -> 6 -> 4 -> 2 (3 blocks, exact Overworld Lava)
            default -> 1; // 4, 5, 6, 7 use dropOff 1 (4..6 clamp initial flowing level in getNewLiquid)
        };
    }

    @Override
    protected FluidState getNewLiquid(Level level, BlockPos pos, BlockState state) {
        // Easter egg: ONLY purified (unbound & not from Blank Bucket, e.g. pumped by Create Mechanical Pump)
        // Essence behaves like infinite Water when >= 2 purified source blocks are horizontally adjacent!
        if (ModConfigs.unboundEssenceInfiniteSource && canFormPurifiedInfiniteSource(level, pos)) {
            return this.getSource(false);
        }

        FluidState result = super.getNewLiquid(level, pos, state);
        int range = getConfiguredRange(level);
        if (range >= 4 && range <= 6
                && result.getType().isSame(this)
                && !result.isSource()
                && !result.getValue(FALLING)
                && result.getAmount() > range) {
            return this.getFlowing(range, false);
        }
        return result;
    }

    private boolean canFormPurifiedInfiniteSource(Level level, BlockPos pos) {
        int purifiedSources = 0;
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            BlockPos adjPos = pos.relative(dir);
            FluidState adjFluid = level.getFluidState(adjPos);
            if (adjFluid.getType().isSame(this) && adjFluid.isSource()) {
                BlockEntity adjBe = level.getBlockEntity(adjPos);
                if (adjBe instanceof EssenceFluidBlockEntity essenceBe && essenceBe.isPurifiedInfiniteSource()) {
                    purifiedSources++;
                }
            }
        }
        if (purifiedSources < 2) {
            return false;
        }
        BlockPos belowPos = pos.below();
        BlockState belowState = level.getBlockState(belowPos);
        if (belowState.isSolid()) {
            return true;
        }
        FluidState belowFluid = level.getFluidState(belowPos);
        if (belowFluid.getType().isSame(this) && belowFluid.isSource()) {
            BlockEntity belowBe = level.getBlockEntity(belowPos);
            return belowBe instanceof EssenceFluidBlockEntity essenceBe && essenceBe.isPurifiedInfiniteSource();
        }
        return false;
    }

    @Override
    public int getTickDelay(LevelReader level) {
        return level.dimensionType().ultraWarm()
                ? ModConfigs.netherFlowTickDelay
                : ModConfigs.overworldFlowTickDelay;
    }

    @Override
    protected boolean canConvertToSource(Level level) {
        return false;
    }

    @Override
    public boolean canBeReplacedWith(FluidState state, BlockGetter level, BlockPos pos, Fluid fluid, Direction direction) {
        if (fluid.is(FluidTags.WATER)) {
            return false;
        }
        return super.canBeReplacedWith(state, level, pos, fluid, direction);
    }

    @Override
    protected void spreadTo(LevelAccessor level, BlockPos pos, BlockState blockState, Direction direction, FluidState fluidState) {
        PendingBoundData inherited = findBoundDataNear(level, pos, direction);

        if (direction == Direction.DOWN && level.getFluidState(pos).is(FluidTags.WATER)) {
            if (inherited != null && inherited.hasTarget() && level instanceof Level realLevel) {
                if (EssenceLiquidBlock.produceBoundOutputAt(realLevel, pos, inherited.blockId(), inherited.itemId(), inherited.extraNbt())) {
                    return;
                }
            }
        }

        PendingBoundData previous = PENDING_BOUND_DATA.get();
        try {
            if (inherited != null) {
                PENDING_BOUND_DATA.set(inherited);
            }
            super.spreadTo(level, pos, blockState, direction, fluidState);
            if (inherited != null && level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be) {
                if (inherited.hasTarget() && !be.hasBoundTarget()) {
                    be.setBoundData(inherited.blockId(), inherited.itemId(), inherited.extraNbt());
                } else if (inherited.isBlank() && !be.hasBoundTarget()) {
                    be.setBlankSource();
                }
            }
        } finally {
            if (previous != null) {
                PENDING_BOUND_DATA.set(previous);
            } else {
                PENDING_BOUND_DATA.remove();
            }
        }
    }

    @Nullable
    public static PendingBoundData findBoundDataNear(LevelAccessor level, BlockPos targetPos, @Nullable Direction spreadDir) {
        if (spreadDir != null) {
            BlockPos originPos = targetPos.relative(spreadDir.getOpposite());
            PendingBoundData fromOrigin = readFromBlockEntity(level.getBlockEntity(originPos));
            if (fromOrigin != null) {
                return fromOrigin;
            }
        }
        PendingBoundData fromAbove = readFromBlockEntity(level.getBlockEntity(targetPos.above()));
        if (fromAbove != null) {
            return fromAbove;
        }
        for (Direction d : Direction.Plane.HORIZONTAL) {
            PendingBoundData fromNeighbor = readFromBlockEntity(level.getBlockEntity(targetPos.relative(d)));
            if (fromNeighbor != null) {
                return fromNeighbor;
            }
        }
        return null;
    }

    @Nullable
    private static PendingBoundData readFromBlockEntity(@Nullable BlockEntity be) {
        if (be instanceof EssenceFluidBlockEntity essenceBe) {
            if (essenceBe.hasBoundTarget()) {
                return PendingBoundData.bound(essenceBe.getBoundBlockId(), essenceBe.getBoundItemId(), essenceBe.getBoundExtraNbt());
            }
            if (essenceBe.isBlankSource()) {
                return PendingBoundData.blank();
            }
        }
        return null;
    }

    @Override
    public void animateTick(Level level, BlockPos pos, FluidState state, RandomSource random) {
        BlockPos above = pos.above();
        if (level.getBlockState(above).isAir() && !level.getBlockState(above).isSolidRender(level, above)) {
            if (random.nextInt(12) == 0) {
                double x = pos.getX() + random.nextDouble();
                double y = pos.getY() + state.getHeight(level, pos) + 0.05;
                double z = pos.getZ() + random.nextDouble();
                if (random.nextInt(3) == 0) {
                    level.addParticle(ParticleTypes.END_ROD, x, y, z, 0.0, 0.015 + random.nextDouble() * 0.02, 0.0);
                } else {
                    DustParticleOptions dust = new DustParticleOptions(EssenceVisuals.getParticleColor(random.nextFloat()), 0.9f);
                    level.addParticle(dust, x, y, z, 0.0, 0.02, 0.0);
                }
            }
        }
    }

    public static class Source extends EssenceFluid {
        public Source(Properties properties) {
            super(properties);
        }

        @Override
        public int getAmount(FluidState state) {
            return 8;
        }

        @Override
        public boolean isSource(FluidState state) {
            return true;
        }
    }

    public static class Flowing extends EssenceFluid {
        public Flowing(Properties properties) {
            super(properties);
            registerDefaultState(getStateDefinition().any().setValue(LEVEL, 7));
        }

        @Override
        protected void createFluidStateDefinition(StateDefinition.Builder<Fluid, FluidState> builder) {
            super.createFluidStateDefinition(builder);
            builder.add(LEVEL);
        }

        @Override
        public int getAmount(FluidState state) {
            return state.getValue(LEVEL);
        }

        @Override
        public boolean isSource(FluidState state) {
            return false;
        }
    }
}
