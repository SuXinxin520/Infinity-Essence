package com.infinity.essence.command;

import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.config.ModConfigs.CostUnit;
import com.infinity.essence.data.EssenceEntry;
import com.infinity.essence.data.EssencePurchaseData;
import com.infinity.essence.data.EssencePurchaseData.CounterType;
import com.infinity.essence.item.BlankEssenceBucketItem;
import com.infinity.essence.item.EssenceBucketItem;
import com.infinity.essence.item.FusedEssenceBucketItem;
import com.infinity.essence.registry.ModItems;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public final class EssenceCommand {

    private EssenceCommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(buildCommand("essence"));
        dispatcher.register(buildCommand("eb"));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildCommand(String rootName) {
        return Commands.literal(rootName)
                .executes(ctx -> executeSmart(ctx.getSource()))
                .then(Commands.literal("buy")
                        .executes(ctx -> executeBuy(ctx.getSource())))
                .then(Commands.literal("unbind")
                        .executes(ctx -> executeUnbind(ctx.getSource())))
                .then(Commands.literal("copy")
                        .executes(ctx -> executeCopy(ctx.getSource())))
                .then(Commands.literal("info")
                        .executes(ctx -> executeInfo(ctx.getSource())))
                .then(Commands.literal("reload")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> executeReload(ctx.getSource())))
                .then(Commands.literal("give_creative")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> executeGiveCreativeSelf(ctx.getSource()))
                        .then(Commands.argument("targets", EntityArgument.players())
                                .executes(ctx -> executeGiveCreativeTargets(ctx.getSource(), EntityArgument.getPlayers(ctx, "targets")))))
                .then(Commands.literal("reset")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> executeResetSelf(ctx.getSource(), null))
                        .then(Commands.literal("all")
                                .executes(ctx -> executeResetSelf(ctx.getSource(), null))
                                .then(Commands.argument("targets", EntityArgument.players())
                                        .executes(ctx -> executeResetTargets(ctx.getSource(), EntityArgument.getPlayers(ctx, "targets"), null))))
                        .then(Commands.literal("buy")
                                .executes(ctx -> executeResetSelf(ctx.getSource(), CounterType.BUY))
                                .then(Commands.argument("targets", EntityArgument.players())
                                        .executes(ctx -> executeResetTargets(ctx.getSource(), EntityArgument.getPlayers(ctx, "targets"), CounterType.BUY))))
                        .then(Commands.literal("copy")
                                .executes(ctx -> executeResetSelf(ctx.getSource(), CounterType.COPY))
                                .then(Commands.argument("targets", EntityArgument.players())
                                        .executes(ctx -> executeResetTargets(ctx.getSource(), EntityArgument.getPlayers(ctx, "targets"), CounterType.COPY))))
                        .then(Commands.literal("unbind")
                                .executes(ctx -> executeResetSelf(ctx.getSource(), CounterType.UNBIND))
                                .then(Commands.argument("targets", EntityArgument.players())
                                        .executes(ctx -> executeResetTargets(ctx.getSource(), EntityArgument.getPlayers(ctx, "targets"), CounterType.UNBIND))))
                        .then(Commands.argument("targets", EntityArgument.players())
                                .executes(ctx -> executeResetTargets(ctx.getSource(), EntityArgument.getPlayers(ctx, "targets"), null))));
    }

    private static int executeSmart(CommandSourceStack source) {
        ServerPlayer player = requirePlayer(source);
        if (player == null) return 0;

        ItemStack held = player.getMainHandItem();
        if (held.is(Items.LAVA_BUCKET)) {
            return executeBuy(source);
        }
        if (isUnbindTarget(held)) {
            return executeUnbind(source);
        }
        source.sendFailure(Component.translatable("command.infinity_essence.smart_usage")
                .withStyle(ChatFormatting.RED));
        return 0;
    }

    private static int executeBuy(CommandSourceStack source) {
        ServerPlayer player = requirePlayer(source);
        if (player == null) return 0;

        if (!ModConfigs.enableBuyCommand) {
            source.sendFailure(Component.translatable("command.infinity_essence.buy_disabled")
                    .withStyle(ChatFormatting.RED));
            return 0;
        }

        ItemStack held = player.getMainHandItem();
        if (!held.is(Items.LAVA_BUCKET)) {
            source.sendFailure(Component.translatable("command.infinity_essence.need_lava_bucket")
                    .withStyle(ChatFormatting.RED));
            return 0;
        }

        EssencePurchaseData data = EssencePurchaseData.get(player.server);
        int count = data.getCount(player.getUUID(), CounterType.BUY);
        int required = ModConfigs.calculateBuyCost(count);
        CostUnit unit = ModConfigs.buyCostUnit;
        boolean freeCreative = player.isCreative() && ModConfigs.creativeModeFree;

        if (!freeCreative && required > 0 && !hasEnoughXp(player, required, unit)) {
            source.sendFailure(Component.translatable("command.infinity_essence.not_enough_xp_buy",
                            formatCost(required, unit), formatCurrentXp(player, unit))
                    .withStyle(ChatFormatting.RED));
            return 0;
        }

        if (!freeCreative && required > 0) {
            deductXp(player, required, unit);
        }

        ItemStack blankBucket = new ItemStack(ModItems.BLANK_ESSENCE_BUCKET.get());
        boolean keepLava = !ModConfigs.consumeLavaBucket;
        if (keepLava) {
            giveOrDrop(player, blankBucket);
        } else if (held.getCount() == 1) {
            player.setItemInHand(InteractionHand.MAIN_HAND, blankBucket);
        } else {
            held.shrink(1);
            giveOrDrop(player, blankBucket);
        }

        int newCount = data.incrementCount(player.getUUID(), CounterType.BUY);
        Component nextCostText = formatCost(ModConfigs.calculateBuyCost(newCount), unit);
        playSuccessSounds(player);

        if (freeCreative) {
            source.sendSuccess(() -> Component.translatable(
                    keepLava ? "command.infinity_essence.buy_success_creative_keep_lava"
                             : "command.infinity_essence.buy_success_creative",
                    newCount, nextCostText).withStyle(ChatFormatting.LIGHT_PURPLE), false);
        } else {
            Component spentText = formatCost(required, unit);
            source.sendSuccess(() -> Component.translatable(
                    keepLava ? "command.infinity_essence.buy_success_keep_lava"
                             : "command.infinity_essence.buy_success",
                    spentText, newCount, nextCostText).withStyle(ChatFormatting.LIGHT_PURPLE), false);
        }
        return 1;
    }

    private static int executeCopy(CommandSourceStack source) {
        ServerPlayer player = requirePlayer(source);
        if (player == null) return 0;

        if (!ModConfigs.enableCopyCommand) {
            source.sendFailure(Component.translatable("command.infinity_essence.copy_disabled")
                    .withStyle(ChatFormatting.RED));
            return 0;
        }

        ItemStack held = player.getMainHandItem();
        if (!isCopyCatalyst(held)) {
            source.sendFailure(Component.translatable("command.infinity_essence.need_bound_bucket_copy")
                    .withStyle(ChatFormatting.RED));
            return 0;
        }

        EssencePurchaseData data = EssencePurchaseData.get(player.server);
        int count = data.getCount(player.getUUID(), CounterType.COPY);
        int required = ModConfigs.calculateCopyCost(count);
        CostUnit unit = ModConfigs.copyCostUnit;
        boolean freeCreative = player.isCreative() && ModConfigs.creativeModeFree;

        if (!freeCreative && required > 0 && !hasEnoughXp(player, required, unit)) {
            source.sendFailure(Component.translatable("command.infinity_essence.not_enough_xp_copy",
                            formatCost(required, unit), formatCurrentXp(player, unit))
                    .withStyle(ChatFormatting.RED));
            return 0;
        }

        if (!freeCreative && required > 0) {
            deductXp(player, required, unit);
        }

        giveOrDrop(player, new ItemStack(ModItems.BLANK_ESSENCE_BUCKET.get()));

        int newCount = data.incrementCount(player.getUUID(), CounterType.COPY);
        Component nextCostText = formatCost(ModConfigs.calculateCopyCost(newCount), unit);
        playSuccessSounds(player);

        if (freeCreative) {
            source.sendSuccess(() -> Component.translatable("command.infinity_essence.copy_success_creative",
                    newCount, nextCostText).withStyle(ChatFormatting.LIGHT_PURPLE), false);
        } else {
            Component spentText = formatCost(required, unit);
            source.sendSuccess(() -> Component.translatable("command.infinity_essence.copy_success",
                    spentText, newCount, nextCostText).withStyle(ChatFormatting.LIGHT_PURPLE), false);
        }
        return 1;
    }

    private static int executeUnbind(CommandSourceStack source) {
        ServerPlayer player = requirePlayer(source);
        if (player == null) return 0;

        if (!ModConfigs.enableUnbindCommand) {
            source.sendFailure(Component.translatable("command.infinity_essence.unbind_disabled")
                    .withStyle(ChatFormatting.RED));
            return 0;
        }

        ItemStack held = player.getMainHandItem();
        boolean isSingleBound = held.getItem() instanceof EssenceBucketItem && EssenceBucketItem.hasBoundTarget(held);
        boolean isFused = held.getItem() instanceof FusedEssenceBucketItem;
        if (!isSingleBound && !isFused) {
            source.sendFailure(Component.translatable("command.infinity_essence.need_bound_bucket_unbind")
                    .withStyle(ChatFormatting.RED));
            return 0;
        }

        if (isFused) {
            FusedEssenceBucketItem fusedItem = (FusedEssenceBucketItem) held.getItem();
            if (fusedItem.getTier() != FusedEssenceBucketItem.Tier.FUSED) {
                source.sendFailure(Component.translatable("command.infinity_essence.unbind_ultimate_unsupported")
                        .withStyle(ChatFormatting.RED));
                return 0;
            }
            if (FusedEssenceBucketItem.isEmptyVessel(held)) {
                source.sendFailure(Component.translatable("command.infinity_essence.unbind_fused_empty")
                        .withStyle(ChatFormatting.RED));
                return 0;
            }
            List<EssenceEntry> rawEntries = FusedEssenceBucketItem.getRawStoredEntries(held);
            EssenceEntry selected = fusedItem.getSelectedEntry(held, player.registryAccess());
            if (rawEntries.isEmpty() || selected == null) {
                source.sendFailure(Component.translatable("command.infinity_essence.need_bound_bucket_unbind")
                        .withStyle(ChatFormatting.RED));
                return 0;
            }

            EssencePurchaseData data = EssencePurchaseData.get(player.server);
            int count = data.getCount(player.getUUID(), CounterType.UNBIND);
            int required = ModConfigs.calculateUnbindCost(count);
            CostUnit unit = ModConfigs.unbindCostUnit;
            boolean freeCreative = player.isCreative() && ModConfigs.creativeModeFree;

            if (!freeCreative && required > 0 && !hasEnoughXp(player, required, unit)) {
                source.sendFailure(Component.translatable("command.infinity_essence.not_enough_xp_unbind",
                                formatCost(required, unit), formatCurrentXp(player, unit))
                        .withStyle(ChatFormatting.RED));
                return 0;
            }

            if (!freeCreative && required > 0) {
                deductXp(player, required, unit);
            }

            List<EssenceEntry> remaining = new ArrayList<>(rawEntries.size());
            boolean removed = false;
            for (EssenceEntry entry : rawEntries) {
                if (!removed && entry.sameTarget(selected)) {
                    removed = true;
                    continue;
                }
                remaining.add(entry);
            }

            ItemStack blankBucket = new ItemStack(ModItems.BLANK_ESSENCE_BUCKET.get());
            Component unboundName = selected.getDisplayName();

            if (remaining.isEmpty()) {
                player.setItemInHand(InteractionHand.MAIN_HAND, blankBucket);
            } else if (remaining.size() == 1) {
                // Only 2 essences originally -> remaining 1 reverts to a single bound Essence Bucket + 1 Blank Essence Bucket in inventory
                EssenceEntry sole = remaining.get(0);
                player.setItemInHand(InteractionHand.MAIN_HAND, sole.toBoundBucketStack());
                giveOrDrop(player, blankBucket);

                int newCount = data.incrementCount(player.getUUID(), CounterType.UNBIND);
                Component nextCostText = formatCost(ModConfigs.calculateUnbindCost(newCount), unit);
                playUnbindSounds(player);

                if (freeCreative) {
                    source.sendSuccess(() -> Component.translatable("command.infinity_essence.unbind_fused_split_success_creative",
                            newCount, unboundName, sole.getDisplayName(), nextCostText).withStyle(ChatFormatting.AQUA), false);
                } else {
                    Component spentText = formatCost(required, unit);
                    source.sendSuccess(() -> Component.translatable("command.infinity_essence.unbind_fused_split_success",
                            spentText, newCount, unboundName, sole.getDisplayName(), nextCostText).withStyle(ChatFormatting.AQUA), false);
                }
                return 1;
            } else {
                // 3+ essences originally -> remove selected from Fused Bucket + give 1 Blank Essence Bucket to inventory
                FusedEssenceBucketItem.setStoredEntries(held, remaining, player.registryAccess());
                giveOrDrop(player, blankBucket);

                int newCount = data.incrementCount(player.getUUID(), CounterType.UNBIND);
                Component nextCostText = formatCost(ModConfigs.calculateUnbindCost(newCount), unit);
                playUnbindSounds(player);

                int leftCount = remaining.size();
                if (freeCreative) {
                    source.sendSuccess(() -> Component.translatable("command.infinity_essence.unbind_fused_success_creative",
                            newCount, unboundName, leftCount, nextCostText).withStyle(ChatFormatting.AQUA), false);
                } else {
                    Component spentText = formatCost(required, unit);
                    source.sendSuccess(() -> Component.translatable("command.infinity_essence.unbind_fused_success",
                            spentText, newCount, unboundName, leftCount, nextCostText).withStyle(ChatFormatting.AQUA), false);
                }
                return 1;
            }

            int newCount = data.incrementCount(player.getUUID(), CounterType.UNBIND);
            Component nextCostText = formatCost(ModConfigs.calculateUnbindCost(newCount), unit);
            playUnbindSounds(player);
            if (freeCreative) {
                source.sendSuccess(() -> Component.translatable("command.infinity_essence.unbind_success_creative",
                        newCount, nextCostText).withStyle(ChatFormatting.AQUA), false);
            } else {
                Component spentText = formatCost(required, unit);
                source.sendSuccess(() -> Component.translatable("command.infinity_essence.unbind_success",
                        spentText, newCount, nextCostText).withStyle(ChatFormatting.AQUA), false);
            }
            return 1;
        }

        EssencePurchaseData data = EssencePurchaseData.get(player.server);
        int count = data.getCount(player.getUUID(), CounterType.UNBIND);
        int required = ModConfigs.calculateUnbindCost(count);
        CostUnit unit = ModConfigs.unbindCostUnit;
        boolean freeCreative = player.isCreative() && ModConfigs.creativeModeFree;

        if (!freeCreative && required > 0 && !hasEnoughXp(player, required, unit)) {
            source.sendFailure(Component.translatable("command.infinity_essence.not_enough_xp_unbind",
                            formatCost(required, unit), formatCurrentXp(player, unit))
                    .withStyle(ChatFormatting.RED));
            return 0;
        }

        if (!freeCreative && required > 0) {
            deductXp(player, required, unit);
        }

        ItemStack blankBucket = new ItemStack(ModItems.BLANK_ESSENCE_BUCKET.get());
        if (held.getCount() == 1) {
            player.setItemInHand(InteractionHand.MAIN_HAND, blankBucket);
        } else {
            held.shrink(1);
            giveOrDrop(player, blankBucket);
        }

        int newCount = data.incrementCount(player.getUUID(), CounterType.UNBIND);
        Component nextCostText = formatCost(ModConfigs.calculateUnbindCost(newCount), unit);
        playUnbindSounds(player);

        if (freeCreative) {
            source.sendSuccess(() -> Component.translatable("command.infinity_essence.unbind_success_creative",
                    newCount, nextCostText).withStyle(ChatFormatting.AQUA), false);
        } else {
            Component spentText = formatCost(required, unit);
            source.sendSuccess(() -> Component.translatable("command.infinity_essence.unbind_success",
                    spentText, newCount, nextCostText).withStyle(ChatFormatting.AQUA), false);
        }
        return 1;
    }

    private static void playUnbindSounds(ServerPlayer player) {
        player.level().playSound(null, player.blockPosition(), SoundEvents.GRINDSTONE_USE,
                SoundSource.PLAYERS, 0.8f, 1.25f);
        player.level().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME,
                SoundSource.PLAYERS, 0.9f, 0.95f);
    }

    private static int executeInfo(CommandSourceStack source) {
        ServerPlayer player = requirePlayer(source);
        if (player == null) return 0;

        EssencePurchaseData data = EssencePurchaseData.get(player.server);
        int buyCount = data.getCount(player.getUUID(), CounterType.BUY);
        int copyCount = data.getCount(player.getUUID(), CounterType.COPY);
        int unbindCount = data.getCount(player.getUUID(), CounterType.UNBIND);

        source.sendSuccess(() -> Component.translatable("command.infinity_essence.info_header",
                player.experienceLevel, getPlayerTotalXp(player)).withStyle(ChatFormatting.LIGHT_PURPLE), false);
        source.sendSuccess(() -> Component.translatable("command.infinity_essence.info_buy",
                buyCount, formatCost(ModConfigs.calculateBuyCost(buyCount), ModConfigs.buyCostUnit),
                ModConfigs.enableBuyCommand ? modeLabel(ModConfigs.buyCostMode) : Component.translatable("command.infinity_essence.state_disabled"))
                .withStyle(ModConfigs.enableBuyCommand ? ChatFormatting.AQUA : ChatFormatting.DARK_GRAY), false);
        source.sendSuccess(() -> Component.translatable("command.infinity_essence.info_unbind",
                unbindCount, formatCost(ModConfigs.calculateUnbindCost(unbindCount), ModConfigs.unbindCostUnit),
                ModConfigs.enableUnbindCommand ? modeLabel(ModConfigs.unbindCostMode) : Component.translatable("command.infinity_essence.state_disabled"))
                .withStyle(ModConfigs.enableUnbindCommand ? ChatFormatting.AQUA : ChatFormatting.DARK_GRAY), false);
        source.sendSuccess(() -> Component.translatable("command.infinity_essence.info_copy",
                copyCount, formatCost(ModConfigs.calculateCopyCost(copyCount), ModConfigs.copyCostUnit),
                ModConfigs.enableCopyCommand ? modeLabel(ModConfigs.copyCostMode) : Component.translatable("command.infinity_essence.state_disabled"))
                .withStyle(ModConfigs.enableCopyCommand ? ChatFormatting.AQUA : ChatFormatting.DARK_GRAY), false);
        return 1;
    }

    private static int executeReload(CommandSourceStack source) {
        if (ModConfigs.reloadFromDisk()) {
            source.sendSuccess(() -> Component.translatable("command.infinity_essence.reload_success")
                    .withStyle(ChatFormatting.GREEN), true);
            return 1;
        }
        source.sendFailure(Component.translatable("command.infinity_essence.reload_failed")
                .withStyle(ChatFormatting.RED));
        return 0;
    }

    private static int executeGiveCreativeSelf(CommandSourceStack source) {
        ServerPlayer player = requirePlayer(source);
        if (player == null) return 0;

        giveOrDrop(player, new ItemStack(ModItems.CREATIVE_ULTIMATE_ESSENCE_BUCKET.get()));
        playSuccessSounds(player);
        source.sendSuccess(() -> Component.translatable("command.infinity_essence.give_creative_single",
                player.getDisplayName()).withStyle(ChatFormatting.LIGHT_PURPLE), true);
        return 1;
    }

    private static int executeGiveCreativeTargets(CommandSourceStack source, Collection<ServerPlayer> targets) {
        for (ServerPlayer target : targets) {
            giveOrDrop(target, new ItemStack(ModItems.CREATIVE_ULTIMATE_ESSENCE_BUCKET.get()));
            playSuccessSounds(target);
        }
        source.sendSuccess(() -> Component.translatable("command.infinity_essence.give_creative_multi",
                targets.size()).withStyle(ChatFormatting.LIGHT_PURPLE), true);
        return targets.size();
    }

    private static boolean isUnbindTarget(ItemStack stack) {
        if (stack.getItem() instanceof EssenceBucketItem && EssenceBucketItem.hasBoundTarget(stack)) {
            return true;
        }
        return stack.getItem() instanceof FusedEssenceBucketItem fused
                && fused.getTier() == FusedEssenceBucketItem.Tier.FUSED;
    }

    private static boolean isCopyCatalyst(ItemStack stack) {
        if (stack.getItem() instanceof BlankEssenceBucketItem) {
            return true;
        }
        if (stack.getItem() instanceof EssenceBucketItem && EssenceBucketItem.hasBoundTarget(stack)) {
            return true;
        }
        return stack.getItem() instanceof FusedEssenceBucketItem;
    }

    private static int executeResetSelf(CommandSourceStack source, @Nullable CounterType type) {
        ServerPlayer player = requirePlayer(source);
        if (player == null) return 0;

        EssencePurchaseData data = EssencePurchaseData.get(player.server);
        if (type == null) {
            data.resetAllCounts(player.getUUID());
            source.sendSuccess(() -> Component.translatable("command.infinity_essence.reset_all_single",
                    player.getDisplayName()).withStyle(ChatFormatting.GREEN), true);
        } else {
            data.resetCount(player.getUUID(), type);
            source.sendSuccess(() -> Component.translatable("command.infinity_essence.reset_type_single",
                    player.getDisplayName(), typeLabel(type)).withStyle(ChatFormatting.GREEN), true);
        }
        return 1;
    }

    private static int executeResetTargets(CommandSourceStack source, Collection<ServerPlayer> targets, @Nullable CounterType type) {
        EssencePurchaseData data = EssencePurchaseData.get(source.getServer());
        for (ServerPlayer target : targets) {
            if (type == null) {
                data.resetAllCounts(target.getUUID());
            } else {
                data.resetCount(target.getUUID(), type);
            }
        }
        if (type == null) {
            source.sendSuccess(() -> Component.translatable("command.infinity_essence.reset_all_multi",
                    targets.size()).withStyle(ChatFormatting.GREEN), true);
        } else {
            source.sendSuccess(() -> Component.translatable("command.infinity_essence.reset_type_multi",
                    targets.size(), typeLabel(type)).withStyle(ChatFormatting.GREEN), true);
        }
        return targets.size();
    }

    // ==================== XP Helpers (Levels & Points) ====================

    private static boolean hasEnoughXp(ServerPlayer player, int amount, CostUnit unit) {
        if (unit == CostUnit.POINTS) {
            return getPlayerTotalXp(player) >= amount;
        }
        return player.experienceLevel >= amount;
    }

    private static void deductXp(ServerPlayer player, int amount, CostUnit unit) {
        if (amount <= 0) return;
        if (unit == CostUnit.POINTS) {
            player.giveExperiencePoints(-amount);
        } else {
            player.giveExperienceLevels(-amount);
        }
    }

    public static int getPlayerTotalXp(ServerPlayer player) {
        int lvl = Math.max(0, player.experienceLevel);
        long total = 0;
        for (int i = 0; i < lvl; i++) {
            total += xpNeededForLevel(i);
        }
        total += Math.round(player.experienceProgress * xpNeededForLevel(lvl));
        return (int) Math.min(total, Integer.MAX_VALUE);
    }

    private static int xpNeededForLevel(int level) {
        if (level >= 30) {
            return 112 + (level - 30) * 9;
        } else if (level >= 15) {
            return 37 + (level - 15) * 5;
        } else {
            return 7 + level * 2;
        }
    }

    private static Component formatCost(int amount, CostUnit unit) {
        if (amount <= 0) {
            return Component.translatable("command.infinity_essence.cost_free");
        }
        return unit == CostUnit.POINTS
                ? Component.translatable("command.infinity_essence.cost_points", amount)
                : Component.translatable("command.infinity_essence.cost_levels", amount);
    }

    private static Component formatCurrentXp(ServerPlayer player, CostUnit unit) {
        return unit == CostUnit.POINTS
                ? Component.translatable("command.infinity_essence.cost_points", getPlayerTotalXp(player))
                : Component.translatable("command.infinity_essence.cost_levels", player.experienceLevel);
    }

    private static Component modeLabel(ModConfigs.CostMode mode) {
        return switch (mode) {
            case MULTIPLY -> Component.translatable("command.infinity_essence.mode.multiply");
            case LINEAR -> Component.translatable("command.infinity_essence.mode.linear");
            case FIXED -> Component.translatable("command.infinity_essence.mode.fixed");
            case FREE -> Component.translatable("command.infinity_essence.mode.free");
        };
    }

    private static Component typeLabel(CounterType type) {
        return switch (type) {
            case BUY -> Component.translatable("command.infinity_essence.type.buy");
            case COPY -> Component.translatable("command.infinity_essence.type.copy");
            case UNBIND -> Component.translatable("command.infinity_essence.type.unbind");
        };
    }

    @Nullable
    private static ServerPlayer requirePlayer(CommandSourceStack source) {
        try {
            return source.getPlayerOrException();
        } catch (Exception e) {
            source.sendFailure(Component.translatable("command.infinity_essence.player_only"));
            return null;
        }
    }

    private static void giveOrDrop(ServerPlayer player, ItemStack stack) {
        if (!player.getInventory().add(stack)) {
            player.drop(stack, false);
        }
    }

    private static void playSuccessSounds(ServerPlayer player) {
        player.level().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME,
                SoundSource.PLAYERS, 1.0f, 1.15f);
        player.level().playSound(null, player.blockPosition(), SoundEvents.PLAYER_LEVELUP,
                SoundSource.PLAYERS, 0.5f, 1.3f);
    }
}
