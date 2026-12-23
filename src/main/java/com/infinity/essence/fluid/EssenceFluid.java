package com.infinity.essence.fluid;

import com.infinity.essence.block.EssenceFluidBlockEntity;
import com.infinity.essence.block.EssenceLiquidBlock;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.fluidlog.EssenceLogEntry;
import com.infinity.essence.fluidlog.EssenceLogManager;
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
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.neoforge.fluids.BaseFlowingFluid;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Objects;

public abstract class EssenceFluid extends BaseFlowingFluid {

    public record PendingBoundData(
            @Nullable ResourceLocation blockId,
            @Nullable ResourceLocation itemId,
            @Nullable CompoundTag extraNbt
    ) {
        public static PendingBoundData bound(@Nullable ResourceLocation blockId,
                                             @Nullable ResourceLocation itemId,
                                             @Nullable CompoundTag extraNbt) {
            return new PendingBoundData(blockId, itemId, extraNbt);
        }

        public static PendingBoundData blank() {
            return new PendingBoundData(null, null, null);
        }

        public boolean hasTarget() {
            return blockId != null || itemId != null;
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

        if (direction == Direction.DOWN
                && level.getFluidState(pos).is(FluidTags.WATER)
                && !(blockState.getBlock() instanceof SimpleWaterloggedBlock)) {
            if (inherited != null && inherited.hasTarget() && level instanceof Level realLevel) {
                if (EssenceLiquidBlock.produceBoundOutputAt(realLevel, pos, inherited.blockId(), inherited.itemId(), inherited.extraNbt())) {
                    return;
                }
            }
        }

        PendingBoundData previous = PENDING_BOUND_DATA.get();
        try {
            if (inherited != null && inherited.hasTarget()) {
                PENDING_BOUND_DATA.set(inherited);
            }
            super.spreadTo(level, pos, blockState, direction, fluidState);
            if (inherited != null && inherited.hasTarget()
                    && !fluidState.isSource()
                    && level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be
                    && !be.matchesBoundData(inherited.blockId(), inherited.itemId(), inherited.extraNbt())) {
                be.setBoundData(inherited.blockId(), inherited.itemId(), inherited.extraNbt());
            }
        } finally {
            if (previous != null) {
                PENDING_BOUND_DATA.set(previous);
            } else {
                PENDING_BOUND_DATA.remove();
            }
        }
    }

    @Override
    public void tick(Level level, BlockPos pos, FluidState state) {
        super.tick(level, pos, state);
        if (level.isClientSide || state.isSource()) {
            return;
        }
        BlockState currentBlockState = level.getBlockState(pos);
        if (!(currentBlockState.getBlock() instanceof EssenceLiquidBlock)
                || !currentBlockState.hasProperty(LiquidBlock.LEVEL)
                || currentBlockState.getValue(LiquidBlock.LEVEL) == 0) {
            return;
        }
        if (level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be) {
            PendingBoundData upstream = findUpstreamBoundData(level, pos, state.getAmount());
            if (upstream != null && upstream.hasTarget()
                    && !be.matchesBoundData(upstream.blockId(), upstream.itemId(), upstream.extraNbt())) {
                be.setBoundData(upstream.blockId(), upstream.itemId(), upstream.extraNbt());
            }
        }
    }

    @Nullable
    private static PendingBoundData findUpstreamBoundData(Level level, BlockPos pos, int myAmount) {
        PendingBoundData fromAbove = readBoundAt(level, pos.above());
        if (fromAbove != null && fromAbove.hasTarget()) {
            return fromAbove;
        }
        int bestAmount = myAmount;
        PendingBoundData best = null;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos adj = pos.relative(d);
            FluidState adjFluid = level.getFluidState(adj);
            if (!adjFluid.isEmpty() && adjFluid.getType().isSame(level.getFluidState(pos).getType())) {
                int amt = adjFluid.isSource() ? 9 : adjFluid.getAmount();
                if (amt > bestAmount) {
                    PendingBoundData data = readBoundAt(level, adj);
                    if (data != null && data.hasTarget()) {
                        bestAmount = amt;
                        best = data;
                    }
                }
            }
        }
        return best;
    }

    /**
     * Immediately propagates a source block's updated bound target to all connected flowing Essence cells
     * (LEVEL > 0) so swapping/replacing a source never leaves stale flowing cells behind.
     */
    public static void propagateBoundDataFromSource(Level level, BlockPos sourcePos,
                                                    @Nullable ResourceLocation blockId,
                                                    @Nullable ResourceLocation itemId,
                                                    @Nullable CompoundTag extraNbt) {
        if (level.isClientSide) {
            return;
        }
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        HashSet<BlockPos> visited = new HashSet<>();
        visited.add(sourcePos);
        queue.add(sourcePos);
        int updated = 0;
        while (!queue.isEmpty() && updated < 64) {
            BlockPos cur = queue.poll();
            int curAmount = cur.equals(sourcePos) ? 9 : level.getFluidState(cur).getAmount();
            for (Direction dir : Direction.values()) {
                if (dir == Direction.UP) {
                    continue;
                }
                BlockPos adj = cur.relative(dir);
                if (!visited.add(adj)) {
                    continue;
                }
                BlockState adjState = level.getBlockState(adj);
                if (adjState.getBlock() instanceof EssenceLiquidBlock
                        && adjState.hasProperty(LiquidBlock.LEVEL)
                        && adjState.getValue(LiquidBlock.LEVEL) > 0
                        && level.getBlockEntity(adj) instanceof EssenceFluidBlockEntity adjBe) {
                    int adjAmount = level.getFluidState(adj).getAmount();
                    if (dir == Direction.DOWN || adjAmount < curAmount) {
                        if (!adjBe.matchesBoundData(blockId, itemId, extraNbt)) {
                            if (blockId != null || itemId != null) {
                                adjBe.setBoundData(blockId, itemId, extraNbt);
                            } else {
                                adjBe.clearBoundData();
                            }
                        }
                        queue.add(adj);
                        updated++;
                    }
                }
            }
        }
    }

    @Nullable
    public static PendingBoundData findBoundDataNear(LevelAccessor level, BlockPos targetPos, @Nullable Direction spreadDir) {
        if (spreadDir != null) {
            BlockPos originPos = targetPos.relative(spreadDir.getOpposite());
            PendingBoundData fromOrigin = readBoundAt(level, originPos);
            if (fromOrigin != null) {
                return fromOrigin;
            }
        }
        PendingBoundData fromAbove = readBoundAt(level, targetPos.above());
        if (fromAbove != null) {
            return fromAbove;
        }
        for (Direction d : Direction.Plane.HORIZONTAL) {
            PendingBoundData fromNeighbor = readBoundAt(level, targetPos.relative(d));
            if (fromNeighbor != null) {
                return fromNeighbor;
            }
        }
        return null;
    }

    @Nullable
    private static PendingBoundData readBoundAt(LevelAccessor level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity essenceBe && essenceBe.hasBoundTarget()) {
            return PendingBoundData.bound(essenceBe.getBoundBlockId(), essenceBe.getBoundItemId(), essenceBe.getBoundExtraNbt());
        }
        EssenceLogEntry logged = EssenceLogManager.getEntry(level, pos);
        if (logged != null && logged.hasBoundTarget()) {
            return PendingBoundData.bound(logged.boundBlockId(), logged.boundItemId(), logged.boundExtraNbt());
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
