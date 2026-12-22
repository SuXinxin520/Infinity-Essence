package com.infinity.essence.fluidlog;

import com.infinity.essence.config.ModConfigs;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.BarrierBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import org.jetbrains.annotations.Nullable;

public final class EssenceLogHelper {

    private EssenceLogHelper() {}

    public static boolean canStayEssenceLogged(BlockState state) {
        Block block = state.getBlock();
        if (!(block instanceof SimpleWaterloggedBlock)) {
            return false;
        }
        if (!state.hasProperty(BlockStateProperties.WATERLOGGED)) {
            return false;
        }
        if (state.getValue(BlockStateProperties.WATERLOGGED)) {
            return false;
        }
        if (block instanceof SlabBlock && state.hasProperty(SlabBlock.TYPE) && state.getValue(SlabBlock.TYPE) == SlabType.DOUBLE) {
            return false;
        }
        return true;
    }

    public static boolean canBeEssenceLogged(@Nullable Player player, BlockGetter level, BlockPos pos, BlockState state) {
        if (!ModConfigs.enableVanillaWaterloggableSupport) {
            return false;
        }
        if (!canStayEssenceLogged(state)) {
            return false;
        }
        if (state.getBlock() instanceof BarrierBlock && (player == null || !player.isCreative())) {
            return false;
        }
        return !EssenceLogManager.isEssenceLogged(level, pos);
    }
}
