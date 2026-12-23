package com.infinity.essence.item;

import com.infinity.essence.block.EssenceFluidBlockEntity;
import com.infinity.essence.block.EssenceLiquidBlock;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.fluid.EssenceFluid;
import com.infinity.essence.util.EssenceVisuals;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import net.minecraftforge.fluids.capability.wrappers.FluidBucketWrapper;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.Supplier;

public class BlankEssenceBucketItem extends BucketItem {

    public BlankEssenceBucketItem(Supplier<? extends Fluid> fluid, Properties properties) {
        super(fluid, properties);
    }

    @Override
    public ICapabilityProvider initCapabilities(ItemStack stack, @Nullable CompoundTag nbt) {
        return new FluidBucketWrapper(stack);
    }

    @Override
    public Component getName(ItemStack stack) {
        String raw = Component.translatable(getDescriptionId(stack)).getString();
        return EssenceVisuals.styledName(raw);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        EssenceLiquidBlock.SWAPPED_OUT_BUCKET.remove();
        try {
            InteractionResultHolder<ItemStack> result = super.use(level, player, hand);
            if (result.getResult().consumesAction()) {
                ItemStack swappedOut = EssenceLiquidBlock.SWAPPED_OUT_BUCKET.get();
                if (swappedOut != null && !swappedOut.isEmpty() && !player.getAbilities().instabuild
                        && result.getObject().is(Items.BUCKET)) {
                    return InteractionResultHolder.sidedSuccess(swappedOut, level.isClientSide);
                }
            }
            return result;
        } finally {
            EssenceLiquidBlock.SWAPPED_OUT_BUCKET.remove();
        }
    }

    @Override
    public boolean emptyContents(@Nullable Player player, Level level, BlockPos pos,
                                 @Nullable BlockHitResult hitResult, @Nullable ItemStack container) {
        EssenceFluid.PendingBoundData prev = EssenceFluid.PENDING_BOUND_DATA.get();
        try {
            EssenceFluid.PENDING_BOUND_DATA.set(EssenceFluid.PendingBoundData.blank());
            boolean placed = super.emptyContents(player, level, pos, hitResult, container);
            if (placed && level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be) {
                be.clearBoundData();
            }
            return placed;
        } finally {
            if (prev != null) {
                EssenceFluid.PENDING_BOUND_DATA.set(prev);
            } else {
                EssenceFluid.PENDING_BOUND_DATA.remove();
            }
        }
    }

    @Override
    public void checkExtraContent(@Nullable Player player, Level level, ItemStack containerStack, BlockPos pos) {
        super.checkExtraContent(player, level, containerStack, pos);
        if (level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be && !be.hasBoundTarget()) {
            be.clearBoundData();
        }
    }

    @Override
    protected void playEmptySound(@Nullable Player player, LevelAccessor level, BlockPos pos) {
        level.playSound(player, pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 1.0F, 1.15F);
        level.playSound(player, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.7F, 1.25F);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.infinity_essence.blank_bucket.line1")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.infinity_essence.blank_bucket.line2", ModConfigs.requiredItemCount)
                .withStyle(ChatFormatting.LIGHT_PURPLE));
        tooltip.add(Component.translatable("tooltip.infinity_essence.blank_bucket.line3")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}
