package com.infinity.essence.mixin.core;

import com.infinity.essence.block.EssenceLiquidBlock;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.fluidlog.EssenceLogHelper;
import com.infinity.essence.fluidlog.EssenceLogManager;
import com.infinity.essence.registry.ModBlocks;
import com.infinity.essence.registry.ModFluids;
import net.minecraft.advancements.CriteriaTriggers;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUtils;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Integrates Essence-logging directly into vanilla BucketItem:
 * 1. Empty Bucket (Fluids.EMPTY) can scoop Essence right back out of any Essence-logged vanilla block.
 * 2. Essence buckets (EssenceBucketItem, BlankEssenceBucketItem, FusedEssenceBucketItem, Dispensers)
 *    recognize vanilla waterloggable blocks as valid fluid containers and pour directly into them.
 * 3. Water buckets won't overwrite an already Essence-logged block (they pour adjacent so Water reacts cleanly).
 */
@Mixin(BucketItem.class)
public abstract class BucketItemMixin extends Item {

    @Shadow
    @Final
    public Fluid content;

    protected BucketItemMixin(Properties properties) {
        super(properties);
    }

    @Inject(method = "use", at = @At("HEAD"), cancellable = true)
    private void infinity_essence$pickupEssenceLoggedWithEmptyBucket(Level level, Player player, InteractionHand hand,
                                                                   CallbackInfoReturnable<InteractionResultHolder<ItemStack>> cir) {
        if (this.content != Fluids.EMPTY) {
            return;
        }
        ItemStack stack = player.getItemInHand(hand);
        BlockHitResult hit = getPlayerPOVHitResult(level, player, ClipContext.Fluid.SOURCE_ONLY);
        if (hit.getType() != HitResult.Type.BLOCK) {
            return;
        }
        BlockPos pos = hit.getBlockPos();
        if (!level.mayInteract(player, pos) || !player.mayUseItemAt(pos.relative(hit.getDirection()), hit.getDirection(), stack)) {
            return;
        }
        if (!EssenceLogManager.isEssenceLogged(level, pos)) {
            return;
        }

        ItemStack scooped = EssenceLogManager.pickupFromBlock(player, level, pos);
        if (!scooped.isEmpty()) {
            player.awardStat(Stats.ITEM_USED.get(this));
            player.playSound(SoundEvents.BUCKET_FILL, 1.0F, 1.0F);
            level.gameEvent(player, GameEvent.FLUID_PICKUP, pos);
            ItemStack result = ItemUtils.createFilledResult(stack, player, scooped);
            if (!level.isClientSide && player instanceof ServerPlayer sp) {
                CriteriaTriggers.FILLED_BUCKET.trigger(sp, scooped);
            }
            cir.setReturnValue(InteractionResultHolder.sidedSuccess(result, level.isClientSide()));
        }
    }

    @Inject(method = "canBlockContainFluid", at = @At("HEAD"), cancellable = true)
    private void infinity_essence$canBlockContainEssence(@Nullable Player player, Level level, BlockPos pos,
                                                         BlockState state, CallbackInfoReturnable<Boolean> cir) {
        if (this.content == ModFluids.ESSENCE_SOURCE.get()) {
            if (EssenceLogHelper.canBeEssenceLogged(player, level, pos, state)) {
                cir.setReturnValue(true);
            } else if (ModConfigs.sourcePlacementMode != ModConfigs.SourcePlacementMode.NONE
                    && EssenceLogManager.isEssenceLogged(level, pos)) {
                cir.setReturnValue(true);
            }
        } else if (this.content == Fluids.WATER && EssenceLogManager.isEssenceLogged(level, pos)) {
            // Prevent Water bucket from overwriting an Essence-logged block; pour adjacent so it reacts cleanly
            cir.setReturnValue(false);
        }
    }

    @Inject(
            method = "emptyContents(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/BlockHitResult;Lnet/minecraft/world/item/ItemStack;)Z",
            at = @At("HEAD"),
            cancellable = true
    )
    private void infinity_essence$emptyEssenceIntoWaterloggable(@Nullable Player player, Level level, BlockPos pos,
                                                              @Nullable BlockHitResult hitResult,
                                                              @Nullable ItemStack container,
                                                              CallbackInfoReturnable<Boolean> cir) {
        if (this.content != ModFluids.ESSENCE_SOURCE.get()) {
            return;
        }
        BlockState state = level.getBlockState(pos);
        ModConfigs.SourcePlacementMode mode = ModConfigs.sourcePlacementMode;
        // 1. Existing Essence source block (LEVEL == 0): NONE / SWAP / REPLACE
        if (state.is(ModBlocks.ESSENCE_FLUID_BLOCK.get())
                && state.hasProperty(LiquidBlock.LEVEL)
                && state.getValue(LiquidBlock.LEVEL) == 0) {
            if (mode == ModConfigs.SourcePlacementMode.NONE) {
                cir.setReturnValue(false);
            } else {
                cir.setReturnValue(EssenceLiquidBlock.replaceSourceAt(player, level, pos, mode == ModConfigs.SourcePlacementMode.SWAP));
            }
            return;
        }
        // 2. Existing Essence-logged vanilla block: NONE / SWAP / REPLACE
        if (EssenceLogManager.isEssenceLogged(level, pos)) {
            if (mode == ModConfigs.SourcePlacementMode.NONE) {
                cir.setReturnValue(false);
            } else {
                cir.setReturnValue(EssenceLogManager.replaceFromBucket(player, level, pos, state, mode == ModConfigs.SourcePlacementMode.SWAP));
            }
            return;
        }
        // 3. Pour into an empty vanilla waterloggable block
        if (EssenceLogHelper.canBeEssenceLogged(player, level, pos, state)) {
            if (EssenceLogManager.placeFromBucket(player, level, pos, state)) {
                cir.setReturnValue(true);
            }
        }
    }
}
