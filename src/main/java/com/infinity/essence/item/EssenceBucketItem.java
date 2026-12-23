package com.infinity.essence.item;

import com.infinity.essence.block.EssenceFluidBlockEntity;
import com.infinity.essence.block.EssenceLiquidBlock;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.fluid.EssenceFluid;
import com.infinity.essence.registry.ModItemTags;
import com.infinity.essence.registry.ModItems;
import com.infinity.essence.util.EnchantedBookEssenceHelper;
import com.infinity.essence.util.EssenceVisuals;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.Supplier;

public class EssenceBucketItem extends BucketItem {

    public EssenceBucketItem(Supplier<? extends Fluid> fluid, Properties properties) {
        super(fluid, properties);
    }

    public static ItemStack createBoundBlockBucket(ResourceLocation blockId, @Nullable CompoundTag extraNbt) {
        ItemStack stack = new ItemStack(ModItems.ESSENCE_BUCKET.get());
        ModItemTags.setResourceLocation(stack, ModItemTags.TAG_BOUND_BLOCK, blockId);
        if (ModConfigs.shouldPreserveBlockNbt(blockId) && extraNbt != null) {
            ModItemTags.setCompound(stack, ModItemTags.TAG_BOUND_EXTRA_NBT, extraNbt);
        }
        return stack;
    }

    public static ItemStack createBoundItemBucket(ResourceLocation itemId, @Nullable CompoundTag extraNbt) {
        ItemStack stack = new ItemStack(ModItems.ESSENCE_BUCKET.get());
        ModItemTags.setResourceLocation(stack, ModItemTags.TAG_BOUND_ITEM, itemId);
        if (ModConfigs.shouldPreserveItemNbt(itemId) && extraNbt != null) {
            ModItemTags.setCompound(stack, ModItemTags.TAG_BOUND_EXTRA_NBT, extraNbt);
        }
        return stack;
    }

    public static ItemStack createBoundBucket(Block block) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        if (block == Blocks.AIR) {
            return createUnboundFallback();
        }
        return createBoundBlockBucket(id, null);
    }

    public static ItemStack createBoundBucket(Item item) {
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
        if (item == Items.AIR) {
            return createUnboundFallback();
        }
        return createBoundItemBucket(id, null);
    }

    public static ItemStack createUnboundFallback() {
        return new ItemStack(ModItems.BLANK_ESSENCE_BUCKET.get());
    }

    @Nullable
    public static ResourceLocation getBoundBlockId(ItemStack stack) {
        return ModItemTags.getResourceLocation(stack, ModItemTags.TAG_BOUND_BLOCK);
    }

    @Nullable
    public static ResourceLocation getBoundItemId(ItemStack stack) {
        return ModItemTags.getResourceLocation(stack, ModItemTags.TAG_BOUND_ITEM);
    }

    public static boolean hasBoundTarget(ItemStack stack) {
        return getBoundBlockId(stack) != null || getBoundItemId(stack) != null;
    }

    @Nullable
    public static CompoundTag getBoundExtraNbt(ItemStack stack) {
        ResourceLocation blockId = getBoundBlockId(stack);
        ResourceLocation itemId = getBoundItemId(stack);
        boolean allowed = (blockId != null && ModConfigs.shouldPreserveBlockNbt(blockId))
                || (itemId != null && ModConfigs.shouldPreserveItemNbt(itemId));
        if (!allowed) {
            return null;
        }
        return ModItemTags.getCompound(stack, ModItemTags.TAG_BOUND_EXTRA_NBT);
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        if (EnchantedBookEssenceHelper.isEnchantedBookBucket(stack)
                && EnchantedBookEssenceHelper.hasStoredEnchantments(getBoundExtraNbt(stack))) {
            return true;
        }
        return super.isFoil(stack);
    }

    @Override
    public Component getName(ItemStack stack) {
        String suffix = Component.translatable("item.infinity_essence.essence_bucket.suffix").getString();
        ResourceLocation boundBlockId = getBoundBlockId(stack);
        if (boundBlockId != null) {
            Block block = BuiltInRegistries.BLOCK.getOptional(boundBlockId).orElse(Blocks.AIR);
            if (block != Blocks.AIR) {
                return EssenceVisuals.styledName(block.getName().getString() + "-" + suffix);
            }
        }
        ResourceLocation boundItemId = getBoundItemId(stack);
        if (boundItemId != null) {
            Item item = BuiltInRegistries.ITEM.getOptional(boundItemId).orElse(Items.AIR);
            if (item != Items.AIR) {
                String base = item.getDescription().getString();
                if (EssenceFluidBlockEntity.ENCHANTED_BOOK_ID.equals(boundItemId)) {
                    String summary = EnchantedBookEssenceHelper.formatEnchantmentSummary(getBoundExtraNbt(stack));
                    if (summary != null) {
                        base = base + " (" + summary + ")";
                    }
                }
                return EssenceVisuals.styledName(base + "-" + suffix);
            }
        }
        String fallback = Component.translatable(getDescriptionId(stack)).getString();
        return EssenceVisuals.styledName(fallback);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        ResourceLocation checkBlockId = getBoundBlockId(stack);
        ResourceLocation checkItemId = getBoundItemId(stack);
        if ((checkBlockId != null && ModConfigs.isBlacklisted(checkBlockId))
                || (checkItemId != null && ModConfigs.isBlacklisted(checkItemId))) {
            return InteractionResultHolder.fail(stack);
        }
        if (ModConfigs.enableEnderPearlEssenceEffect
                && player.isShiftKeyDown()
                && EssenceFluidBlockEntity.ENDER_PEARL_ID.equals(getBoundItemId(stack))) {
            BlockHitResult hit = getPlayerPOVHitResult(level, player, ClipContext.Fluid.NONE);
            if (hit.getType() == HitResult.Type.MISS) {
                if (!level.isClientSide && player instanceof ServerPlayer sp) {
                    EssenceLiquidBlock.openEnderWarpForPlayer(sp, true);
                }
                return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
            }
        }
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
        ResourceLocation boundBlockId = container != null ? getBoundBlockId(container) : null;
        ResourceLocation boundItemId = container != null ? getBoundItemId(container) : null;
        CompoundTag extraNbt = container != null ? getBoundExtraNbt(container) : null;

        EssenceFluid.PendingBoundData prev = EssenceFluid.PENDING_BOUND_DATA.get();
        try {
            if (boundBlockId != null || boundItemId != null) {
                EssenceFluid.PENDING_BOUND_DATA.set(EssenceFluid.PendingBoundData.bound(boundBlockId, boundItemId, extraNbt));
            } else {
                EssenceFluid.PENDING_BOUND_DATA.set(EssenceFluid.PendingBoundData.blank());
            }
            boolean placed = super.emptyContents(player, level, pos, hitResult, container);
            if (placed && level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be) {
                if (boundBlockId != null || boundItemId != null) {
                    if (!be.matchesBoundData(boundBlockId, boundItemId, extraNbt)) {
                        be.setBoundData(boundBlockId, boundItemId, extraNbt);
                    }
                } else {
                    be.clearBoundData();
                }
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
        ResourceLocation boundBlockId = getBoundBlockId(containerStack);
        ResourceLocation boundItemId = getBoundItemId(containerStack);
        if (level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be) {
            if (boundBlockId != null || boundItemId != null) {
                CompoundTag extraNbt = getBoundExtraNbt(containerStack);
                if (!be.matchesBoundData(boundBlockId, boundItemId, extraNbt)) {
                    be.setBoundData(boundBlockId, boundItemId, extraNbt);
                }
            } else {
                be.clearBoundData();
            }
        }
    }

    @Override
    protected void playEmptySound(@Nullable Player player, LevelAccessor level, BlockPos pos) {
        level.playSound(player, pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 1.0F, 1.15F);
        level.playSound(player, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.7F, 1.25F);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        ResourceLocation boundBlockId = getBoundBlockId(stack);
        ResourceLocation boundItemId = getBoundItemId(stack);

        if (boundBlockId != null) {
            Block block = BuiltInRegistries.BLOCK.getOptional(boundBlockId).orElse(Blocks.AIR);
            if (block != Blocks.AIR) {
                tooltip.add(Component.translatable("tooltip.infinity_essence.bound_bucket.target_block", block.getName())
                        .withStyle(ChatFormatting.AQUA));
            } else {
                tooltip.add(Component.translatable("tooltip.infinity_essence.bound_bucket.unknown", boundBlockId.toString())
                        .withStyle(ChatFormatting.RED));
            }
            tooltip.add(Component.translatable("tooltip.infinity_essence.bound_bucket.water_block")
                    .withStyle(ChatFormatting.GRAY));

            if (EssenceFluidBlockEntity.LODESTONE_ID.equals(boundBlockId) && ModConfigs.enableLodestoneEssenceEffect) {
                int size = ModConfigs.lodestoneRadius * 2 + 1;
                tooltip.add(Component.translatable("tooltip.infinity_essence.special.lodestone", size, size, size)
                        .withStyle(ChatFormatting.AQUA));
            } else if (EssenceFluidBlockEntity.GRINDSTONE_ID.equals(boundBlockId) && ModConfigs.enableGrindstoneEssenceEffect) {
                tooltip.add(Component.translatable("tooltip.infinity_essence.special.grindstone")
                        .withStyle(ChatFormatting.GOLD));
            }
        } else if (boundItemId != null) {
            Item item = BuiltInRegistries.ITEM.getOptional(boundItemId).orElse(Items.AIR);
            if (item != Items.AIR) {
                tooltip.add(Component.translatable("tooltip.infinity_essence.bound_bucket.target_item", item.getDescription())
                        .withStyle(ChatFormatting.AQUA));
            } else {
                tooltip.add(Component.translatable("tooltip.infinity_essence.bound_bucket.unknown", boundItemId.toString())
                        .withStyle(ChatFormatting.RED));
            }
            String modeKey = (ModConfigs.nonBlockMode == ModConfigs.NonBlockMode.CRYSTAL_BLOCK)
                    ? "tooltip.infinity_essence.bound_bucket.water_crystal"
                    : "tooltip.infinity_essence.bound_bucket.water_drop";
            tooltip.add(Component.translatable(modeKey, ModConfigs.nonBlockOutputMultiplier).withStyle(ChatFormatting.GRAY));

            if (EssenceFluidBlockEntity.BONE_MEAL_ID.equals(boundItemId) && ModConfigs.enableBoneMealEssenceEffect) {
                int size = ModConfigs.boneMealRadius * 2 + 1;
                tooltip.add(Component.translatable("tooltip.infinity_essence.special.bone_meal", size, size)
                        .withStyle(ChatFormatting.GREEN));
            } else if (EssenceFluidBlockEntity.CLOCK_ID.equals(boundItemId) && ModConfigs.enableClockEssenceEffect) {
                int size = ModConfigs.clockRadius * 2 + 1;
                tooltip.add(Component.translatable("tooltip.infinity_essence.special.clock",
                                size, size, size, ModConfigs.clockBlockEntityExtraTicks + 1)
                        .withStyle(ChatFormatting.GOLD));
            } else if (EssenceFluidBlockEntity.MILK_BUCKET_ID.equals(boundItemId) && ModConfigs.enableMilkEssenceEffect) {
                tooltip.add(Component.translatable("tooltip.infinity_essence.special.milk_bucket")
                        .withStyle(ChatFormatting.WHITE));
            } else if (EssenceFluidBlockEntity.ENDER_PEARL_ID.equals(boundItemId) && ModConfigs.enableEnderPearlEssenceEffect) {
                tooltip.add(Component.translatable("tooltip.infinity_essence.special.ender_pearl")
                        .withStyle(ChatFormatting.DARK_AQUA));
            } else if (EssenceFluidBlockEntity.GOLDEN_APPLE_ID.equals(boundItemId) && ModConfigs.enableGoldenAppleEssenceEffect) {
                tooltip.add(Component.translatable("tooltip.infinity_essence.special.golden_apple")
                        .withStyle(ChatFormatting.GOLD));
            } else if (EssenceFluidBlockEntity.ENCHANTED_GOLDEN_APPLE_ID.equals(boundItemId) && ModConfigs.enableEnchantedGoldenAppleEssenceEffect) {
                tooltip.add(Component.translatable("tooltip.infinity_essence.special.enchanted_golden_apple")
                        .withStyle(ChatFormatting.LIGHT_PURPLE));
            } else if (EssenceFluidBlockEntity.ENCHANTED_BOOK_ID.equals(boundItemId)) {
                EnchantedBookEssenceHelper.appendEnchantmentTooltips(getBoundExtraNbt(stack), tooltip);
                if (ModConfigs.enableEnchantedBookEssenceEffect || ModConfigs.enableEnchantedBookBucketUpgrade) {
                    tooltip.add(Component.translatable("tooltip.infinity_essence.special.enchanted_book")
                            .withStyle(ChatFormatting.LIGHT_PURPLE));
                }
            }
        }

        if (ModConfigs.enablePlayerRecovery) {
            int healPct = (int) Math.round(ModConfigs.healPercentPerInterval * 100.0);
            int foodPct = (int) Math.round(ModConfigs.foodPercentPerInterval * 100.0);
            int durPct = (int) Math.round(ModConfigs.durabilityPercentPerInterval * 100.0);
            tooltip.add(Component.translatable("tooltip.infinity_essence.bound_bucket.contact",
                            ModConfigs.playerEffectIntervalTicks, healPct, foodPct, durPct,
                            ModConfigs.xpPerIntervalMin, ModConfigs.xpPerIntervalMax)
                    .withStyle(ChatFormatting.GRAY));
        }

        if (ModConfigs.enableHostileExecution) {
            if (ModConfigs.hostileInstantKill) {
                tooltip.add(Component.translatable("tooltip.infinity_essence.bound_bucket.hostile_instant",
                                ModConfigs.hostileDropMultiplier)
                        .withStyle(ChatFormatting.LIGHT_PURPLE));
            } else {
                int dmgPct = (int) Math.round(ModConfigs.hostileDamagePercentPerInterval * 100.0);
                tooltip.add(Component.translatable("tooltip.infinity_essence.bound_bucket.hostile",
                                ModConfigs.hostileDamageIntervalTicks, dmgPct, ModConfigs.hostileDropMultiplier)
                        .withStyle(ChatFormatting.LIGHT_PURPLE));
            }
        }

        tooltip.add(Component.translatable("tooltip.infinity_essence.bound_bucket.commands_hint")
                .withStyle(ChatFormatting.DARK_GRAY));
        tooltip.add(Component.translatable("tooltip.infinity_essence.bound_bucket.pickup")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}
