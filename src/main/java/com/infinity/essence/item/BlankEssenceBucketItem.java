package com.infinity.essence.item;

import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.util.EssenceVisuals;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

public class BlankEssenceBucketItem extends Item {

    public BlankEssenceBucketItem(Properties properties) {
        super(properties);
    }

    @Override
    public Component getName(ItemStack stack) {
        String raw = Component.translatable(getDescriptionId(stack)).getString();
        return EssenceVisuals.styledName(raw);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.infinity_essence.blank_bucket.line1")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.infinity_essence.blank_bucket.line2", ModConfigs.requiredItemCount)
                .withStyle(ChatFormatting.LIGHT_PURPLE));
        tooltip.add(Component.translatable("tooltip.infinity_essence.blank_bucket.line3")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}
