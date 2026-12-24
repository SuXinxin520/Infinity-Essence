package com.infinity.essence.config;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.data.EssenceCatalog;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.config.IConfigSpec;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 模组配置（全汉化注释 + 游戏内配置界面翻译键 + 全量热加载支持）。
 * 修改 config/infinity_essence-common.toml 保存后自动热加载，也可通过 /essence reload 手动立即重载。
 */
@EventBusSubscriber(modid = InfinityEssenceMod.MODID, bus = EventBusSubscriber.Bus.MOD)
public class ModConfigs {

    public enum ColorTheme {
        SHIMMER,
        CREATE_PURPLE
    }

    public enum NonBlockMode {
        CRYSTAL_BLOCK,
        DROP_ITEM
    }

    /**
     * 经验消耗递增机制：
     * - MULTIPLY: 倍率递增（初始值 × 倍率^次数，默认翻倍 7->14->28->56...）
     * - LINEAR:   线性固定递增（初始值 + 步长 × 次数，例如 7->14->21->28...）
     * - FIXED:    每次固定消耗（恒定消耗初始值，不涨价）
     * - FREE:     免费（恒定消耗 0）
     */
    public enum CostMode {
        MULTIPLY,
        LINEAR,
        FIXED,
        FREE
    }

    /**
     * 经验消耗单位：
     * - LEVELS: 经验等级（默认）
     * - POINTS: 经验点数
     */
    public enum CostUnit {
        LEVELS,
        POINTS
    }

    /**
     * 融合/终极融合原液桶倒出原液后的行为：
     * - EMPTY_VESSEL: 变为「空融合原液桶」（保留清单，右键任意原液源头即可重新装满，默认）
     * - AUTO_NEXT:    不变成空桶，自动切换到清单中的下一个原液并提示动作栏
     */
    public enum FusedPourMode {
        EMPTY_VESSEL,
        AUTO_NEXT
    }

    /**
     * 机械动力水车数值模式：
     * - MULTIPLY: 按原版机械动力水车的倍率计算（默认 4.0 倍）
     * - FIXED:    使用下方指定的固定数值（小水车 / 大型水车可分别设置）
     */
    public enum CreateValueMode {
        MULTIPLY,
        FIXED
    }

    /**
     * 末影珍珠原液传送界面打开方式：
     * - SNEAK_RIGHT_CLICK: 蹲下 + 右键空气打开（在末影珍珠原液中或手持末影珍珠-原液桶时生效，默认）
     * - AUTO_ON_CONTACT:   玩家接触末影珍珠原液时自动弹出传送界面
     */
    public enum EnderWarpOpenMode {
        SNEAK_RIGHT_CLICK,
        AUTO_ON_CONTACT
    }

    /**
     * 对已放置的原液源头（含含原液方块）再次使用原液桶时的处理方式：
     * - NONE:    禁止放置，不做任何反应，防止之前的原液被误吞（默认）
     * - SWAP:    与原源头双向交换原液（普通桶直接互换手中原液桶；融合桶替换源头并将旧原液桶返还到背包，零损耗）
     * - REPLACE: 直接用新原液覆盖旧源头（不返还旧原液，手里正常变空桶）
     */
    public enum SourcePlacementMode {
        NONE,
        SWAP,
        REPLACE
    }

    private static volatile ModConfig loadedModConfig;
    private static volatile Runnable clientVisualRefreshCallback;

    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    // ==================== 1. 指令与独立经验机制设置 ====================
    private static final ModConfigSpec.BooleanValue CREATIVE_MODE_FREE;
    private static final ModConfigSpec.BooleanValue CONSUME_LAVA_BUCKET;

    private static final ModConfigSpec.BooleanValue ENABLE_BUY_COMMAND;
    private static final ModConfigSpec.EnumValue<CostMode> BUY_COST_MODE;
    private static final ModConfigSpec.EnumValue<CostUnit> BUY_COST_UNIT;
    private static final ModConfigSpec.IntValue BUY_BASE_COST;
    private static final ModConfigSpec.DoubleValue BUY_COST_MULTIPLIER;
    private static final ModConfigSpec.IntValue BUY_COST_STEP;

    private static final ModConfigSpec.BooleanValue ENABLE_COPY_COMMAND;
    private static final ModConfigSpec.EnumValue<CostMode> COPY_COST_MODE;
    private static final ModConfigSpec.EnumValue<CostUnit> COPY_COST_UNIT;
    private static final ModConfigSpec.IntValue COPY_BASE_COST;
    private static final ModConfigSpec.DoubleValue COPY_COST_MULTIPLIER;
    private static final ModConfigSpec.IntValue COPY_COST_STEP;

    private static final ModConfigSpec.BooleanValue ENABLE_UNBIND_COMMAND;
    private static final ModConfigSpec.EnumValue<CostMode> UNBIND_COST_MODE;
    private static final ModConfigSpec.EnumValue<CostUnit> UNBIND_COST_UNIT;
    private static final ModConfigSpec.IntValue UNBIND_BASE_COST;
    private static final ModConfigSpec.DoubleValue UNBIND_COST_MULTIPLIER;
    private static final ModConfigSpec.IntValue UNBIND_COST_STEP;

    // ==================== 2. 合成、安全边界与数据延续设置 ====================
    private static final ModConfigSpec.IntValue REQUIRED_ITEM_COUNT;
    private static final ModConfigSpec.BooleanValue PREVENT_ESSENCE_RECURSION;
    private static final ModConfigSpec.BooleanValue PRESERVE_BLOCK_NBT;
    private static final ModConfigSpec.BooleanValue PRESERVE_NON_BLOCK_NBT;
    private static final ModConfigSpec.ConfigValue<List<? extends String>> PRESERVE_NBT_WHITELIST;
    private static final ModConfigSpec.BooleanValue ENABLE_BLACKLIST;
    private static final ModConfigSpec.ConfigValue<List<? extends String>> BLACKLISTED_IDS;
    private static final ModConfigSpec.ConfigValue<List<? extends String>> SURVIVAL_ULTIMATE_WHITELIST;

    // ==================== 3. 原液流体与生成机制 ====================
    private static final ModConfigSpec.BooleanValue PROTECT_SOURCE_FROM_WATER;
    private static final ModConfigSpec.EnumValue<SourcePlacementMode> SOURCE_PLACEMENT_MODE;
    private static final ModConfigSpec.BooleanValue ENABLE_VANILLA_WATERLOGGABLE_SUPPORT;
    private static final ModConfigSpec.IntValue OVERWORLD_FLOW_TICK_DELAY;
    private static final ModConfigSpec.IntValue NETHER_FLOW_TICK_DELAY;
    private static final ModConfigSpec.IntValue OVERWORLD_SPREAD_RANGE;
    private static final ModConfigSpec.IntValue NETHER_SPREAD_RANGE;
    private static final ModConfigSpec.EnumValue<NonBlockMode> NON_BLOCK_MODE;
    private static final ModConfigSpec.IntValue NON_BLOCK_OUTPUT_MULTIPLIER;
    private static final ModConfigSpec.IntValue DROP_ITEM_MAX_NEARBY_ENTITIES;

    // ==================== 4. 玩家接触恢复设置（总开关 + 独立开关 + 按游戏刻） ====================
    private static final ModConfigSpec.BooleanValue ENABLE_PLAYER_RECOVERY;
    private static final ModConfigSpec.IntValue PLAYER_EFFECT_INTERVAL_TICKS;
    private static final ModConfigSpec.BooleanValue ENABLE_XP_GAIN;
    private static final ModConfigSpec.IntValue XP_PER_INTERVAL_MIN;
    private static final ModConfigSpec.IntValue XP_PER_INTERVAL_MAX;
    private static final ModConfigSpec.BooleanValue ENABLE_HEALTH_RECOVERY;
    private static final ModConfigSpec.DoubleValue HEAL_PERCENT_PER_INTERVAL;
    private static final ModConfigSpec.DoubleValue HEAL_FLAT_PER_INTERVAL;
    private static final ModConfigSpec.BooleanValue ENABLE_FOOD_RECOVERY;
    private static final ModConfigSpec.DoubleValue FOOD_PERCENT_PER_INTERVAL;
    private static final ModConfigSpec.DoubleValue FOOD_FLAT_PER_INTERVAL;
    private static final ModConfigSpec.BooleanValue ENABLE_SATURATION_RECOVERY;
    private static final ModConfigSpec.DoubleValue SATURATION_PERCENT_PER_INTERVAL;
    private static final ModConfigSpec.DoubleValue SATURATION_FLAT_PER_INTERVAL;
    private static final ModConfigSpec.BooleanValue ENABLE_DURABILITY_RECOVERY;
    private static final ModConfigSpec.DoubleValue DURABILITY_PERCENT_PER_INTERVAL;
    private static final ModConfigSpec.DoubleValue DURABILITY_FLAT_PER_INTERVAL;

    // ==================== 5. 敌对生物处死与掉落设置（按游戏刻） ====================
    private static final ModConfigSpec.BooleanValue ENABLE_HOSTILE_EXECUTION;
    private static final ModConfigSpec.BooleanValue HOSTILE_INSTANT_KILL;
    private static final ModConfigSpec.IntValue HOSTILE_DAMAGE_INTERVAL_TICKS;
    private static final ModConfigSpec.DoubleValue HOSTILE_DAMAGE_PERCENT_PER_INTERVAL;
    private static final ModConfigSpec.DoubleValue HOSTILE_DAMAGE_FLAT_PER_INTERVAL;
    private static final ModConfigSpec.IntValue HOSTILE_DROP_MULTIPLIER;

    // ==================== 6. 融合原液桶设置 ====================
    private static final ModConfigSpec.EnumValue<FusedPourMode> FUSED_POUR_MODE;
    private static final ModConfigSpec.IntValue ULTIMATE_MIN_ENTRIES_PER_BUCKET;
    private static final ModConfigSpec.ConfigValue<String> ULTIMATE_CENTER_ITEM;

    // ==================== 7. 视觉与配色主题设置 ====================
    private static final ModConfigSpec.EnumValue<ColorTheme> COLOR_THEME;

    // ==================== 8. 机械动力联动设置 ====================
    private static final ModConfigSpec.BooleanValue ENABLE_CREATE_DRILL_COMPAT;
    private static final ModConfigSpec.BooleanValue DRILL_OPTIMIZE_WITHOUT_COLLECTOR;
    private static final ModConfigSpec.BooleanValue ENABLE_CREATE_WATER_WHEEL_COMPAT;
    private static final ModConfigSpec.EnumValue<CreateValueMode> WATER_WHEEL_SPEED_MODE;
    private static final ModConfigSpec.DoubleValue WATER_WHEEL_SPEED_MULTIPLIER;
    private static final ModConfigSpec.DoubleValue SMALL_WATER_WHEEL_FIXED_SPEED;
    private static final ModConfigSpec.DoubleValue LARGE_WATER_WHEEL_FIXED_SPEED;
    private static final ModConfigSpec.EnumValue<CreateValueMode> WATER_WHEEL_STRESS_MODE;
    private static final ModConfigSpec.DoubleValue WATER_WHEEL_STRESS_MULTIPLIER;
    private static final ModConfigSpec.DoubleValue SMALL_WATER_WHEEL_FIXED_STRESS;
    private static final ModConfigSpec.DoubleValue LARGE_WATER_WHEEL_FIXED_STRESS;
    private static final ModConfigSpec.BooleanValue ENABLE_CREATE_BACKTANK_REFILL;
    private static final ModConfigSpec.BooleanValue REFILL_BACKTANKS_IN_CONTAINERS;
    private static final ModConfigSpec.DoubleValue BACKTANK_AIR_PERCENT_PER_INTERVAL;
    private static final ModConfigSpec.DoubleValue BACKTANK_AIR_FLAT_PER_INTERVAL;

    // ==================== 8. 专属原液效果设置 ====================
    private static final ModConfigSpec.BooleanValue ENABLE_BONE_MEAL_ESSENCE_EFFECT;
    private static final ModConfigSpec.IntValue BONE_MEAL_RADIUS;
    private static final ModConfigSpec.IntValue BONE_MEAL_INTERVAL_TICKS;
    private static final ModConfigSpec.IntValue BONE_MEAL_GROWTH_TICKS_PER_INTERVAL;
    private static final ModConfigSpec.DoubleValue BONE_MEAL_DIRECT_APPLY_CHANCE;
    private static final ModConfigSpec.BooleanValue ENABLE_CLOCK_ESSENCE_EFFECT;
    private static final ModConfigSpec.IntValue CLOCK_RADIUS;
    private static final ModConfigSpec.IntValue CLOCK_BLOCK_ENTITY_EXTRA_TICKS;
    private static final ModConfigSpec.IntValue CLOCK_RANDOM_TICK_EXTRA_ATTEMPTS;
    private static final ModConfigSpec.BooleanValue CLOCK_ALLOW_STACKING;
    private static final ModConfigSpec.ConfigValue<List<? extends String>> CLOCK_BLACKLISTED_BLOCKS;
    private static final ModConfigSpec.BooleanValue ENABLE_MILK_ESSENCE_EFFECT;
    private static final ModConfigSpec.BooleanValue ENABLE_LODESTONE_ESSENCE_EFFECT;
    private static final ModConfigSpec.IntValue LODESTONE_RADIUS;
    private static final ModConfigSpec.DoubleValue LODESTONE_PULL_SPEED;
    private static final ModConfigSpec.BooleanValue ENABLE_ENDER_PEARL_ESSENCE_EFFECT;
    private static final ModConfigSpec.EnumValue<EnderWarpOpenMode> ENDER_PEARL_OPEN_MODE;
    private static final ModConfigSpec.BooleanValue ENDER_PEARL_CROSS_DIMENSION;
    private static final ModConfigSpec.IntValue ENDER_PEARL_TELEPORT_XP_LEVELS;
    private static final ModConfigSpec.BooleanValue ENABLE_GOLDEN_APPLE_ESSENCE_EFFECT;
    private static final ModConfigSpec.BooleanValue ENABLE_ENCHANTED_GOLDEN_APPLE_ESSENCE_EFFECT;
    private static final ModConfigSpec.BooleanValue ENABLE_ENCHANTED_BOOK_ESSENCE_EFFECT;
    private static final ModConfigSpec.BooleanValue ENABLE_ENCHANTED_BOOK_BUCKET_UPGRADE;
    private static final ModConfigSpec.BooleanValue ALLOW_EXCEED_MAX_ENCHANTMENT_LEVEL;
    private static final ModConfigSpec.IntValue ENCHANTED_BOOK_UPGRADE_MAX_LEVEL;
    private static final ModConfigSpec.BooleanValue ENABLE_GRINDSTONE_ESSENCE_EFFECT;

    private static final ResourceLocation ENCHANTED_BOOK_ID = ResourceLocation.withDefaultNamespace("enchanted_book");

    static {
        // 1. 指令与独立经验机制（顺序：购买 -> 解绑 -> 复制 -> 通用）
        BUILDER.comment(
                "==========================================",
                "1. 指令与三套独立经验消耗机制（全部支持热加载）",
                "购买(/essence 或 /essence buy)、解绑(/essence 或 /essence unbind)、复制(必须输全 /essence copy) 三套次数完全独立，各自可单独选经验机制：",
                "  MULTIPLY = 倍率递增（初始值 × 倍率^次数，默认翻倍）",
                "  LINEAR   = 线性递增（初始值 + 步长 × 次数）",
                "  FIXED    = 每次固定消耗（恒定消耗初始值）",
                "  FREE     = 免费（不消耗经验）",
                "单位支持：LEVELS = 经验等级（默认），POINTS = 经验点数",
                "=========================================="
        ).translation("infinity_essence.configuration.commands").push("commands");

        // --- 1. 购买 ---
        BUILDER.comment("购买空白原液桶（/essence 或 /essence buy）")
                .translation("infinity_essence.configuration.commands_buy")
                .push("buy");

        ENABLE_BUY_COMMAND = BUILDER
                .comment("开关：是否启用 /essence buy（或主手拿岩浆桶输入 /essence）购买空白原液桶（默认 true）")
                .translation("infinity_essence.configuration.enableBuyCommand")
                .define("enableBuyCommand", true);

        CONSUME_LAVA_BUCKET = BUILDER
                .comment("购买空白原液桶时是否消耗主手的岩浆桶（默认 true；改为 false 后仍需主手拿着岩浆桶参与，但不消耗）")
                .translation("infinity_essence.configuration.consumeLavaBucket")
                .define("consumeLavaBucket", true);

        BUY_COST_MODE = BUILDER
                .comment("经验递增机制：MULTIPLY(倍率递增)/LINEAR(线性递增)/FIXED(固定消耗)/FREE(免费)，默认 MULTIPLY")
                .translation("infinity_essence.configuration.buyCostMode")
                .defineEnum("buyCostMode", CostMode.MULTIPLY);

        BUY_COST_UNIT = BUILDER
                .comment("经验消耗单位：LEVELS(经验等级)/POINTS(经验点数)，默认 LEVELS")
                .translation("infinity_essence.configuration.buyCostUnit")
                .defineEnum("buyCostUnit", CostUnit.LEVELS);

        BUY_BASE_COST = BUILDER
                .comment("初始值（或 FIXED 模式的固定消耗值，默认 7）")
                .translation("infinity_essence.configuration.buyBaseCost")
                .defineInRange("buyBaseCost", 7, 0, 1000000);

        BUY_COST_MULTIPLIER = BUILDER
                .comment("MULTIPLY 模式的每次倍率（默认 2.0，即翻倍）")
                .translation("infinity_essence.configuration.buyCostMultiplier")
                .defineInRange("buyCostMultiplier", 2.0, 1.0, 100.0);

        BUY_COST_STEP = BUILDER
                .comment("LINEAR 模式的每次固定增量步长（默认 7）")
                .translation("infinity_essence.configuration.buyCostStep")
                .defineInRange("buyCostStep", 7, 0, 1000000);

        BUILDER.pop();

        // --- 2. 解绑 ---
        BUILDER.comment("取消绑定（/essence 或 /essence unbind）")
                .translation("infinity_essence.configuration.commands_unbind")
                .push("unbind");

        ENABLE_UNBIND_COMMAND = BUILDER
                .comment("开关：是否启用 /essence unbind（或主手拿已绑定/融合原液桶输入 /essence）取消绑定（默认 true）")
                .translation("infinity_essence.configuration.enableUnbindCommand")
                .define("enableUnbindCommand", true);

        UNBIND_COST_MODE = BUILDER
                .comment("经验递增机制：MULTIPLY(倍率递增)/LINEAR(线性递增)/FIXED(固定消耗)/FREE(免费)，默认 MULTIPLY")
                .translation("infinity_essence.configuration.unbindCostMode")
                .defineEnum("unbindCostMode", CostMode.MULTIPLY);

        UNBIND_COST_UNIT = BUILDER
                .comment("经验消耗单位：LEVELS(经验等级)/POINTS(经验点数)，默认 LEVELS")
                .translation("infinity_essence.configuration.unbindCostUnit")
                .defineEnum("unbindCostUnit", CostUnit.LEVELS);

        UNBIND_BASE_COST = BUILDER
                .comment("初始值（或 FIXED 模式的固定消耗值，默认 7）")
                .translation("infinity_essence.configuration.unbindBaseCost")
                .defineInRange("unbindBaseCost", 7, 0, 1000000);

        UNBIND_COST_MULTIPLIER = BUILDER
                .comment("MULTIPLY 模式的每次倍率（默认 2.0，即翻倍）")
                .translation("infinity_essence.configuration.unbindCostMultiplier")
                .defineInRange("unbindCostMultiplier", 2.0, 1.0, 100.0);

        UNBIND_COST_STEP = BUILDER
                .comment("LINEAR 模式的每次固定增量步长（默认 7）")
                .translation("infinity_essence.configuration.unbindCostStep")
                .defineInRange("unbindCostStep", 7, 0, 1000000);

        BUILDER.pop();

        // --- 3. 复制 ---
        BUILDER.comment("复制空白原液桶（必须输全 /essence copy）")
                .translation("infinity_essence.configuration.commands_copy")
                .push("copy");

        ENABLE_COPY_COMMAND = BUILDER
                .comment("开关：是否启用 /essence copy（必须输全指令；主手拿未绑定/已绑定/融合原液桶均可复制空白原液桶，默认 true）")
                .translation("infinity_essence.configuration.enableCopyCommand")
                .define("enableCopyCommand", true);

        COPY_COST_MODE = BUILDER
                .comment("经验递增机制：MULTIPLY(倍率递增)/LINEAR(线性递增)/FIXED(固定消耗)/FREE(免费)，默认 MULTIPLY")
                .translation("infinity_essence.configuration.copyCostMode")
                .defineEnum("copyCostMode", CostMode.MULTIPLY);

        COPY_COST_UNIT = BUILDER
                .comment("经验消耗单位：LEVELS(经验等级)/POINTS(经验点数)，默认 LEVELS")
                .translation("infinity_essence.configuration.copyCostUnit")
                .defineEnum("copyCostUnit", CostUnit.LEVELS);

        COPY_BASE_COST = BUILDER
                .comment("初始值（或 FIXED 模式的固定消耗值，默认 15；因无需岩浆桶故默认高于购买）")
                .translation("infinity_essence.configuration.copyBaseCost")
                .defineInRange("copyBaseCost", 15, 0, 1000000);

        COPY_COST_MULTIPLIER = BUILDER
                .comment("MULTIPLY 模式的每次倍率（默认 2.0，即翻倍）")
                .translation("infinity_essence.configuration.copyCostMultiplier")
                .defineInRange("copyCostMultiplier", 2.0, 1.0, 100.0);

        COPY_COST_STEP = BUILDER
                .comment("LINEAR 模式的每次固定增量步长（默认 15）")
                .translation("infinity_essence.configuration.copyCostStep")
                .defineInRange("copyCostStep", 15, 0, 1000000);

        BUILDER.pop();

        // --- 通用 ---
        CREATIVE_MODE_FREE = BUILDER
                .comment("创造模式下使用 /essence 指令是否免消耗经验（默认 true）")
                .translation("infinity_essence.configuration.creativeModeFree")
                .define("creativeModeFree", true);

        BUILDER.pop();

        // 2. 合成、安全边界与数据延续
        BUILDER.comment(
                "==========================================",
                "2. 合成、数据延续与黑白名单设置（支持方块与非方块任意物品，全部支持热加载）",
                "=========================================="
        ).translation("infinity_essence.configuration.crafting").push("crafting");

        BUILDER.comment("绑定合成设置")
                .translation("infinity_essence.configuration.crafting_binding")
                .push("binding");

        REQUIRED_ITEM_COUNT = BUILDER
                .comment("工作台无序合成绑定原液桶所需的相同方块/物品数量（默认 1，可改为 9 等；不可堆叠物品上限自动适配为 8）")
                .translation("infinity_essence.configuration.requiredItemCount")
                .defineInRange("requiredItemCount", 1, 1, 64);

        PREVENT_ESSENCE_RECURSION = BUILDER
                .comment("禁止套娃（默认开启 true）：禁止将空白原液桶、已绑定原液桶、原液结晶块再次绑定进原液桶")
                .translation("infinity_essence.configuration.preventEssenceRecursion")
                .define("preventEssenceRecursion", true);

        BUILDER.pop();

        BUILDER.comment("数据延续（NBT 保留）设置")
                .translation("infinity_essence.configuration.crafting_nbt")
                .push("nbt_preservation");

        PRESERVE_BLOCK_NBT = BUILDER
                .comment("【方块类】全局开关（默认关闭 false）：关闭时生成的方块为白板默认状态（防刷箱子/潜影盒）；开启后所有方块保留容器与方块实体 NBT")
                .translation("infinity_essence.configuration.preserveBlockNbt")
                .define("preserveBlockNbt", false);

        PRESERVE_NON_BLOCK_NBT = BUILDER
                .comment("【非方块类】全局开关（默认关闭 false）：关闭时生成的非方块物品为白板默认物品（防刷附魔/收纳袋）；开启后所有非方块物品保留完整附魔与 NBT 数据")
                .translation("infinity_essence.configuration.preserveNonBlockNbt")
                .define("preserveNonBlockNbt", false);

        PRESERVE_NBT_WHITELIST = BUILDER
                .comment("【指定白名单】单独允许保留 NBT/附魔/容器数据的方块或物品 ID 列表（即使全局数据延续开关关闭，名单内的物品/方块也会保留数据！例如 \"minecraft:enchanted_book\"）")
                .translation("infinity_essence.configuration.preserveNbtWhitelist")
                .defineListAllowEmpty(
                        "preserveNbtWhitelist",
                        List.of(),
                        () -> "",
                        obj -> obj instanceof String s && ResourceLocation.tryParse(s) != null
                );

        BUILDER.pop();

        BUILDER.comment("黑名单设置")
                .translation("infinity_essence.configuration.crafting_blacklist")
                .push("blacklist");

        ENABLE_BLACKLIST = BUILDER
                .comment("启用额外自定义黑名单（默认开启 true）：自定义黑名单仅对「终极融合原液桶（创造）」之外的途径生效；内置 14 项与关键词禁用（creative / infinity / Ω / ∞，不区分大小写与语言）属于永久黑名单，无法关闭或移除")
                .translation("infinity_essence.configuration.enableBlacklist")
                .define("enableBlacklist", true);

        BLACKLISTED_IDS = BUILDER
                .comment("自定义黑名单方块或物品 ID 列表（对「终极融合原液桶（创造）」不生效；内置 14 项及含 creative / infinity / Ω / ∞（不区分大小写与语言）的永久黑名单无法移除，此处可继续追加额外黑名单）")
                .translation("infinity_essence.configuration.blacklistedIds")
                .defineListAllowEmpty(
                        "blacklistedIds",
                        List.of(
                                "minecraft:bedrock",
                                "minecraft:command_block",
                                "minecraft:repeating_command_block",
                                "minecraft:chain_command_block",
                                "minecraft:barrier",
                                "minecraft:structure_block",
                                "minecraft:structure_void",
                                "minecraft:jigsaw",
                                "minecraft:spawner",
                                "minecraft:trial_spawner",
                                "minecraft:vault",
                                "minecraft:end_portal_frame",
                                "minecraft:reinforced_deepslate",
                                "minecraft:light"
                        ),
                        () -> "",
                        obj -> obj instanceof String s && ResourceLocation.tryParse(s) != null
                );

        BUILDER.pop();

        BUILDER.comment("终极融合原液桶（生存）白名单设置")
                .translation("infinity_essence.configuration.crafting_whitelist")
                .push("whitelist");

        SURVIVAL_ULTIMATE_WHITELIST = BUILDER
                .comment("终极融合原液桶（生存）默认仅包含原版生存可获取物品；可在此添加额外的模组物品/方块 ID 加入其中（黑名单优先级永远高于白名单，任何命中永久黑名单或自定义黑名单的物品均无法加入）")
                .translation("infinity_essence.configuration.survivalUltimateWhitelist")
                .defineListAllowEmpty(
                        "survivalUltimateWhitelist",
                        List.of(),
                        () -> "",
                        obj -> obj instanceof String s && ResourceLocation.tryParse(s) != null
                );

        BUILDER.pop();

        BUILDER.pop();

        // 3. 原液流体与生成机制
        BUILDER.comment(
                "==========================================",
                "3. 原液流体流速、范围与遇水生成机制（全部支持热加载）",
                "=========================================="
        ).translation("infinity_essence.configuration.fluid").push("fluid");

        BUILDER.comment("源头保护与放置行为")
                .translation("infinity_essence.configuration.fluid_placement")
                .push("placement");

        PROTECT_SOURCE_FROM_WATER = BUILDER
                .comment("源头保护（默认开启 true）：开启后原液源头接触水不会被消耗；流动原液遇水或流动水遇原液均可正常生成目标方块/结晶")
                .translation("infinity_essence.configuration.protectSourceFromWater")
                .define("protectSourceFromWater", true);

        SOURCE_PLACEMENT_MODE = BUILDER
                .comment("对已放置的原液源头（含含原液方块）再次倒出原液时的处理方式：NONE = 不做任何反应，防误吞（默认）；SWAP = 双向交换原液（普通桶直接互换，融合桶替换源头并将旧原液桶返还背包，零损耗）；REPLACE = 直接覆盖旧源头（不返还旧原液）")
                .translation("infinity_essence.configuration.sourcePlacementMode")
                .defineEnum("sourcePlacementMode", SourcePlacementMode.NONE);

        ENABLE_VANILLA_WATERLOGGABLE_SUPPORT = BUILDER
                .comment("原版含水方块支持（默认开启 true）：允许手持原液桶将原液直接倒入原版可含水方块内部（如台阶、楼梯、活板门、栅栏、树叶、箱子等），保留发光、流动、灌溉/加速/磁吸/传送/恢复等全部效果，并可随时用空桶或空融合桶盛回")
                .translation("infinity_essence.configuration.enableVanillaWaterloggableSupport")
                .define("enableVanillaWaterloggableSupport", true);

        BUILDER.pop();

        BUILDER.comment("流速与蔓延范围")
                .translation("infinity_essence.configuration.fluid_flow")
                .push("flow");

        OVERWORLD_FLOW_TICK_DELAY = BUILDER
                .comment("普通维度（主世界等）原液流动速度（单位：游戏刻，数值越小流得越快；默认 30 与主世界岩浆一致，原版水为 5）")
                .translation("infinity_essence.configuration.overworldFlowTickDelay")
                .defineInRange("overworldFlowTickDelay", 30, 1, 200);

        NETHER_FLOW_TICK_DELAY = BUILDER
                .comment("炎热维度（下界等）原液流动速度（单位：游戏刻，数值越小流得越快；默认 10 与下界岩浆一致）")
                .translation("infinity_essence.configuration.netherFlowTickDelay")
                .defineInRange("netherFlowTickDelay", 10, 1, 200);

        OVERWORLD_SPREAD_RANGE = BUILDER
                .comment("普通维度（主世界等）原液从源头向外最多蔓延的格数（范围 0~7 格；默认 3 格与主世界岩浆一致，0 表示不向外蔓延）")
                .translation("infinity_essence.configuration.overworldSpreadRange")
                .defineInRange("overworldSpreadRange", 3, 0, 7);

        NETHER_SPREAD_RANGE = BUILDER
                .comment("炎热维度（下界等）原液从源头向外最多蔓延的格数（范围 0~7 格；默认 7 格与下界岩浆/水一致）")
                .translation("infinity_essence.configuration.netherSpreadRange")
                .defineInRange("netherSpreadRange", 7, 0, 7);

        BUILDER.pop();

        BUILDER.comment("非方块物品生成机制")
                .translation("infinity_essence.configuration.fluid_non_block")
                .push("non_block");

        NON_BLOCK_MODE = BUILDER
                .comment("非方块物品原液接触水时的生成方式：CRYSTAL_BLOCK = 生成可挖掘的「原液结晶块」（默认）；DROP_ITEM = 直接弹出对应物品掉落物")
                .translation("infinity_essence.configuration.nonBlockMode")
                .defineEnum("nonBlockMode", NonBlockMode.CRYSTAL_BLOCK);

        NON_BLOCK_OUTPUT_MULTIPLIER = BUILDER
                .comment("非方块物品每次生成/挖掘原液结晶块产出的物品数量倍率（输入数值，范围 0~256，默认 1；0 表示不产出）")
                .translation("infinity_essence.configuration.nonBlockOutputMultiplier")
                .defineInRange("nonBlockOutputMultiplier", 1, 0, 256);

        DROP_ITEM_MAX_NEARBY_ENTITIES = BUILDER
                .comment("【防卡顿保护 · 仅 DROP_ITEM 模式生效】若该格附近 3 格内未捡起的掉落物实体数达到此上限，暂停吐出防止挂机卡顿（默认 32）")
                .translation("infinity_essence.configuration.dropItemMaxNearbyEntities")
                .defineInRange("dropItemMaxNearbyEntities", 32, 1, 512);

        BUILDER.pop();

        BUILDER.pop();

        // 4. 玩家接触恢复设置（总开关 + 独立开关 + 按游戏刻）
        BUILDER.comment(
                "==========================================",
                "4. 玩家接触恢复设置（含总开关与各分项独立开关，按游戏刻触发，默认每 20 刻；支持热加载）",
                "所有恢复量均按「当前上限 × 百分比 + 固定值」动态计算，可单独使用或叠加！",
                "=========================================="
        ).translation("infinity_essence.configuration.player_recovery").push("player_recovery");

        ENABLE_PLAYER_RECOVERY = BUILDER
                .comment("【总开关】是否启用玩家接触原液的全部恢复与经验效果（默认 true；关闭后所有玩家恢复项一并暂停）")
                .translation("infinity_essence.configuration.enablePlayerRecovery")
                .define("enablePlayerRecovery", true);

        PLAYER_EFFECT_INTERVAL_TICKS = BUILDER
                .comment("玩家接触原液触发恢复与经验的间隔游戏刻数（默认 20 刻）")
                .translation("infinity_essence.configuration.playerEffectIntervalTicks")
                .defineInRange("playerEffectIntervalTicks", 20, 1, 12000);

        BUILDER.comment("经验获取")
                .translation("infinity_essence.configuration.recovery_xp")
                .push("xp");

        ENABLE_XP_GAIN = BUILDER
                .comment("【独立开关】是否启用经验获取（默认 true）")
                .translation("infinity_essence.configuration.enableXpGain")
                .define("enableXpGain", true);

        XP_PER_INTERVAL_MIN = BUILDER
                .comment("每周期最少给予玩家的经验点数（默认 1）")
                .translation("infinity_essence.configuration.xpPerIntervalMin")
                .defineInRange("xpPerIntervalMin", 1, 0, 10000);

        XP_PER_INTERVAL_MAX = BUILDER
                .comment("每周期最多给予玩家的经验点数（默认 3）")
                .translation("infinity_essence.configuration.xpPerIntervalMax")
                .defineInRange("xpPerIntervalMax", 3, 0, 10000);

        BUILDER.pop();

        BUILDER.comment("生命值回复")
                .translation("infinity_essence.configuration.recovery_health")
                .push("health");

        ENABLE_HEALTH_RECOVERY = BUILDER
                .comment("【独立开关】是否启用生命值回复（默认 true）")
                .translation("infinity_essence.configuration.enableHealthRecovery")
                .define("enableHealthRecovery", true);

        HEAL_PERCENT_PER_INTERVAL = BUILDER
                .comment("每周期回复玩家最大生命值的比例（默认 0.10 即 10%，按当前血量上限动态计算）")
                .translation("infinity_essence.configuration.healPercentPerInterval")
                .defineInRange("healPercentPerInterval", 0.10, 0.0, 1.0);

        HEAL_FLAT_PER_INTERVAL = BUILDER
                .comment("每周期额外固定回复的生命值（默认 0.0）")
                .translation("infinity_essence.configuration.healFlatPerInterval")
                .defineInRange("healFlatPerInterval", 0.0, 0.0, 10000.0);

        BUILDER.pop();

        BUILDER.comment("饱食度回复")
                .translation("infinity_essence.configuration.recovery_food")
                .push("food");

        ENABLE_FOOD_RECOVERY = BUILDER
                .comment("【独立开关】是否启用饱食度回复（默认 true）")
                .translation("infinity_essence.configuration.enableFoodRecovery")
                .define("enableFoodRecovery", true);

        FOOD_PERCENT_PER_INTERVAL = BUILDER
                .comment("每周期回复饱食度上限(20)的比例（默认 0.10 即 10% = 2点）")
                .translation("infinity_essence.configuration.foodPercentPerInterval")
                .defineInRange("foodPercentPerInterval", 0.10, 0.0, 1.0);

        FOOD_FLAT_PER_INTERVAL = BUILDER
                .comment("每周期额外固定回复的饱食度点数（默认 0.0）")
                .translation("infinity_essence.configuration.foodFlatPerInterval")
                .defineInRange("foodFlatPerInterval", 0.0, 0.0, 20.0);

        BUILDER.pop();

        BUILDER.comment("隐藏饱和度回复")
                .translation("infinity_essence.configuration.recovery_saturation")
                .push("saturation");

        ENABLE_SATURATION_RECOVERY = BUILDER
                .comment("【独立开关】是否启用隐藏饱和度回复（默认 true）")
                .translation("infinity_essence.configuration.enableSaturationRecovery")
                .define("enableSaturationRecovery", true);

        SATURATION_PERCENT_PER_INTERVAL = BUILDER
                .comment("每周期回复隐藏饱和度上限(20)的比例（默认 0.10 即 10% = 2.0）")
                .translation("infinity_essence.configuration.saturationPercentPerInterval")
                .defineInRange("saturationPercentPerInterval", 0.10, 0.0, 1.0);

        SATURATION_FLAT_PER_INTERVAL = BUILDER
                .comment("每周期额外固定回复的隐藏饱和度（默认 0.0）")
                .translation("infinity_essence.configuration.saturationFlatPerInterval")
                .defineInRange("saturationFlatPerInterval", 0.0, 0.0, 20.0);

        BUILDER.pop();

        BUILDER.comment("全身耐久度回复")
                .translation("infinity_essence.configuration.recovery_durability")
                .push("durability");

        ENABLE_DURABILITY_RECOVERY = BUILDER
                .comment("【独立开关】是否启用全身物品耐久度回复（默认 true）")
                .translation("infinity_essence.configuration.enableDurabilityRecovery")
                .define("enableDurabilityRecovery", true);

        DURABILITY_PERCENT_PER_INTERVAL = BUILDER
                .comment("每周期回复全身装备/物品最大耐久度的比例（默认 0.10 即 10%，含物品栏/背包/副手/盔甲栏/饰品栏/鼠标）")
                .translation("infinity_essence.configuration.durabilityPercentPerInterval")
                .defineInRange("durabilityPercentPerInterval", 0.10, 0.0, 1.0);

        DURABILITY_FLAT_PER_INTERVAL = BUILDER
                .comment("每周期额外固定回复的物品耐久点数（默认 0.0）")
                .translation("infinity_essence.configuration.durabilityFlatPerInterval")
                .defineInRange("durabilityFlatPerInterval", 0.0, 0.0, 100000.0);

        BUILDER.pop();

        BUILDER.pop();

        // 5. 敌对生物处死与掉落设置（按游戏刻）
        BUILDER.comment(
                "==========================================",
                "5. 敌对生物处死与掉落设置（按游戏刻触发，默认每 20 刻；支持热加载）",
                "仅针对敌对生物生效，绝不伤害友好生物与掉落物。",
                "=========================================="
        ).translation("infinity_essence.configuration.hostile").push("hostile");

        ENABLE_HOSTILE_EXECUTION = BUILDER
                .comment("启用原液伤害/处死敌对生物（默认 true）")
                .translation("infinity_essence.configuration.enableHostileExecution")
                .define("enableHostileExecution", true);

        HOSTILE_INSTANT_KILL = BUILDER
                .comment("敌对生物接触原液时是否直接秒杀处死（默认 false）")
                .translation("infinity_essence.configuration.hostileInstantKill")
                .define("hostileInstantKill", false);

        HOSTILE_DAMAGE_INTERVAL_TICKS = BUILDER
                .comment("对敌对生物造成伤害的间隔游戏刻数（默认 20 刻）")
                .translation("infinity_essence.configuration.hostileDamageIntervalTicks")
                .defineInRange("hostileDamageIntervalTicks", 20, 1, 12000);

        HOSTILE_DAMAGE_PERCENT_PER_INTERVAL = BUILDER
                .comment("每周期对敌对生物造成其最大生命值的比例伤害（默认 0.10 即 10%，动态上限）")
                .translation("infinity_essence.configuration.hostileDamagePercentPerInterval")
                .defineInRange("hostileDamagePercentPerInterval", 0.10, 0.0, 1.0);

        HOSTILE_DAMAGE_FLAT_PER_INTERVAL = BUILDER
                .comment("每周期对敌对生物造成的额外固定伤害（默认 0.0）")
                .translation("infinity_essence.configuration.hostileDamageFlatPerInterval")
                .defineInRange("hostileDamageFlatPerInterval", 0.0, 0.0, 100000.0);

        HOSTILE_DROP_MULTIPLIER = BUILDER
                .comment("被原液伤害/处死的敌对生物掉落物倍率（输入数值，范围 0~256，默认 2 即双倍掉落；0=不掉落，1=正常单倍）")
                .translation("infinity_essence.configuration.hostileDropMultiplier")
                .defineInRange("hostileDropMultiplier", 2, 0, 256);

        BUILDER.pop();

        // 6. 融合原液桶设置
        BUILDER.comment(
                "==========================================",
                "6. 融合原液桶与终极融合原液桶设置（支持热加载）",
                "=========================================="
        ).translation("infinity_essence.configuration.fused").push("fused");

        FUSED_POUR_MODE = BUILDER
                .comment("融合/终极融合原液桶倒出原液后的处理方式：EMPTY_VESSEL = 变为空融合原液桶，保留全部清单，右键任意原液源头即可重新装满（默认）；AUTO_NEXT = 不变空，自动切换到下一个原液")
                .translation("infinity_essence.configuration.fusedPourMode")
                .defineEnum("fusedPourMode", FusedPourMode.EMPTY_VESSEL);

        ULTIMATE_MIN_ENTRIES_PER_BUCKET = BUILDER
                .comment("合成「终极融合原液桶」时，四周 8 个桶中每个桶至少需要包含的物品种类数（默认 9，范围 1~1024；设为 1 时无需融合桶，直接放 8 个不相同的已绑定原液桶即可合成）")
                .translation("infinity_essence.configuration.ultimateMinEntriesPerBucket")
                .defineInRange("ultimateMinEntriesPerBucket", 9, 1, 1024);

        ULTIMATE_CENTER_ITEM = BUILDER
                .comment("合成「终极融合原液桶」时工作台正中心所需的催化物品 ID（默认 \"minecraft:nether_star\"，支持任意模组物品 ID 或以 # 开头的物品标签如 \"#c:nether_stars\"）")
                .translation("infinity_essence.configuration.ultimateCenterItem")
                .define("ultimateCenterItem", "minecraft:nether_star", obj -> obj instanceof String s && isValidItemOrTagSpec(s));

        BUILDER.pop();

        // 7. 视觉与配色主题
        BUILDER.comment(
                "==========================================",
                "7. 视觉与配色主题设置（支持热加载实时刷新画面颜色）",
                "=========================================="
        ).translation("infinity_essence.configuration.visual").push("visual");

        COLOR_THEME = BUILDER
                .comment("液体、结晶与物品字体配色主题：SHIMMER = 泰拉瑞亚微光风格（默认）；CREATE_PURPLE = 机械动力创造紫色风格")
                .translation("infinity_essence.configuration.colorTheme")
                .defineEnum("colorTheme", ColorTheme.SHIMMER);

        BUILDER.pop();

        // 8. 专属原液效果
        BUILDER.comment(
                "==========================================",
                "8. 专属原液效果设置（全部支持热加载）",
                "含：骨粉原液 9×9 灌溉催熟、时钟原液 9×9×9 时间加速、末影珍珠传送、附魔书附魔升级、磁石吸物、牛奶净化、金苹果增益与砂轮拆解。",
                "=========================================="
        ).translation("infinity_essence.configuration.special_essence").push("special_essence");

        BUILDER.comment("骨粉原液（灌溉与催熟）")
                .translation("infinity_essence.configuration.special_bone_meal")
                .push("bone_meal");

        ENABLE_BONE_MEAL_ESSENCE_EFFECT = BUILDER
                .comment("启用「骨粉-原液桶」源头专属效果（默认 true）：像原版水一样灌溉周围耕地，并加速耕地上作物生长")
                .translation("infinity_essence.configuration.enableBoneMealEssenceEffect")
                .define("enableBoneMealEssenceEffect", true);

        BONE_MEAL_RADIUS = BUILDER
                .comment("骨粉原液源头影响正方形半径（默认 4，即以源头为中心的 9×9 正方形，与原版水灌溉范围一致）")
                .translation("infinity_essence.configuration.boneMealRadius")
                .defineInRange("boneMealRadius", 4, 1, 8);

        BONE_MEAL_INTERVAL_TICKS = BUILDER
                .comment("骨粉原液源头触发加速生长的间隔游戏刻数（默认 240 刻即 12 秒，上限 72000 刻；耕地湿润由流体原生机制随时维持，不受此间隔影响）")
                .translation("infinity_essence.configuration.boneMealIntervalTicks")
                .defineInRange("boneMealIntervalTicks", 240, 1, 72000);

        BONE_MEAL_GROWTH_TICKS_PER_INTERVAL = BUILDER
                .comment("骨粉原液每周期对范围内作物额外触发的随机刻生长次数（默认 2）")
                .translation("infinity_essence.configuration.boneMealGrowthTicksPerInterval")
                .defineInRange("boneMealGrowthTicksPerInterval", 2, 0, 32);

        BONE_MEAL_DIRECT_APPLY_CHANCE = BUILDER
                .comment("骨粉原液每周期对每株未成熟作物直接施加一次骨粉催熟的概率（默认 0.25 即 25%）")
                .translation("infinity_essence.configuration.boneMealDirectApplyChance")
                .defineInRange("boneMealDirectApplyChance", 0.25, 0.0, 1.0);

        BUILDER.pop();

        BUILDER.comment("时钟原液（时间加速）")
                .translation("infinity_essence.configuration.special_clock")
                .push("clock");

        ENABLE_CLOCK_ESSENCE_EFFECT = BUILDER
                .comment("启用「时钟-原液桶」源头专属效果（默认 true）：以源头为中心对 9×9×9 正方体空间内机器与方块进行时间加速（参考加速火把与时间洪流怀表）")
                .translation("infinity_essence.configuration.enableClockEssenceEffect")
                .define("enableClockEssenceEffect", true);

        CLOCK_RADIUS = BUILDER
                .comment("时钟原液源头影响正方体半径（默认 4，即以源头为中心的 9×9×9 正方体）")
                .translation("infinity_essence.configuration.clockRadius")
                .defineInRange("clockRadius", 4, 1, 8);

        CLOCK_BLOCK_ENTITY_EXTRA_TICKS = BUILDER
                .comment("时钟原液每游戏刻对范围内方块实体（熔炉/机器/模组设备等）额外执行的刻数（默认 1，即总计 2 倍速；填 N = 总计 N+1 倍速，0=不加速方块实体）")
                .translation("infinity_essence.configuration.clockBlockEntityExtraTicks")
                .defineInRange("clockBlockEntityExtraTicks", 1, 0, 64);

        CLOCK_RANDOM_TICK_EXTRA_ATTEMPTS = BUILDER
                .comment("时钟原液每游戏刻对范围内随机刻方块（作物/树苗/紫水晶/铜氧化等）的额外加速倍率（默认 1，即按当前 randomTickSpeed 额外补 1 倍 = 总计 2 倍速；填 N = 总计 N+1 倍速，0=不加速随机刻）")
                .translation("infinity_essence.configuration.clockRandomTickExtraAttempts")
                .defineInRange("clockRandomTickExtraAttempts", 1, 0, 64);

        CLOCK_ALLOW_STACKING = BUILDER
                .comment("多个时钟原液源头范围重叠时是否允许叠加加速（默认 false 防卡顿；开启后单格最高叠加至 64 额外刻）")
                .translation("infinity_essence.configuration.clockAllowStacking")
                .define("clockAllowStacking", false);

        CLOCK_BLACKLISTED_BLOCKS = BUILDER
                .comment("时钟原液时间加速黑名单方块 ID 列表（内置已自动排除原液自身与流体；可在此补充不想被加速的模组方块）")
                .translation("infinity_essence.configuration.clockBlacklistedBlocks")
                .defineListAllowEmpty(
                        "clockBlacklistedBlocks",
                        List.of(),
                        () -> "",
                        obj -> obj instanceof String s && ResourceLocation.tryParse(s) != null
                );

        BUILDER.pop();

        BUILDER.comment("末影珍珠原液（传送网络）")
                .translation("infinity_essence.configuration.special_ender_pearl")
                .push("ender_pearl");

        ENABLE_ENDER_PEARL_ESSENCE_EFFECT = BUILDER
                .comment("启用「末影珍珠-原液桶」传送点网络效果（默认 true）：放置后自动记录为传送点，支持传送与重命名界面")
                .translation("infinity_essence.configuration.enableEnderPearlEssenceEffect")
                .define("enableEnderPearlEssenceEffect", true);

        ENDER_PEARL_OPEN_MODE = BUILDER
                .comment("末影珍珠原液传送界面打开方式：SNEAK_RIGHT_CLICK = 蹲下 + 右键空气打开（默认，在末影珍珠原液中或手持末影珍珠-原液桶均可打开）；AUTO_ON_CONTACT = 接触末影珍珠原液自动弹出")
                .translation("infinity_essence.configuration.enderPearlOpenMode")
                .defineEnum("enderPearlOpenMode", EnderWarpOpenMode.SNEAK_RIGHT_CLICK);

        ENDER_PEARL_CROSS_DIMENSION = BUILDER
                .comment("末影珍珠原液传送是否允许跨维度传送（默认 true）")
                .translation("infinity_essence.configuration.enderPearlCrossDimension")
                .define("enderPearlCrossDimension", true);

        ENDER_PEARL_TELEPORT_XP_LEVELS = BUILDER
                .comment("每次使用末影珍珠原液传送消耗的经验等级（默认 0 即免费）")
                .translation("infinity_essence.configuration.enderPearlTeleportXpLevels")
                .defineInRange("enderPearlTeleportXpLevels", 0, 0, 100);

        BUILDER.pop();

        BUILDER.comment("附魔书原液（附魔与升级）")
                .translation("infinity_essence.configuration.special_enchanted_book")
                .push("enchanted_book");

        ENABLE_ENCHANTED_BOOK_ESSENCE_EFFECT = BUILDER
                .comment("启用「附魔书-原液桶」自动附魔效果（默认 true）：自动保留绑定附魔书的附魔数据，丢入原液中的书或可附魔装备会自动附加对应附魔（遵守冲突与等级规则）")
                .translation("infinity_essence.configuration.enableEnchantedBookEssenceEffect")
                .define("enableEnchantedBookEssenceEffect", true);

        ENABLE_ENCHANTED_BOOK_BUCKET_UPGRADE = BUILDER
                .comment("启用「附魔书-原液桶」工作台升级合成（默认 true）：两个同类型同等级的附魔书原液桶在工作台合成时，升级为更高一级附魔的原液桶")
                .translation("infinity_essence.configuration.enableEnchantedBookBucketUpgrade")
                .define("enableEnchantedBookBucketUpgrade", true);

        ALLOW_EXCEED_MAX_ENCHANTMENT_LEVEL = BUILDER
                .comment("允许突破原版附魔上限（默认 false）：关闭时严格遵循各附魔自身的原版生存上限；开启后多级附魔原液桶可在工作台升级至自定义最高等级（超限附魔通过丢入对应原液池赋予物品；单级附魔如经验修补仍保持 1 级）")
                .translation("infinity_essence.configuration.allowExceedMaxEnchantmentLevel")
                .define("allowExceedMaxEnchantmentLevel", false);

        ENCHANTED_BOOK_UPGRADE_MAX_LEVEL = BUILDER
                .comment("突破原版附魔上限后的自定义最高等级（仅当 allowExceedMaxEnchantmentLevel = true 时生效，范围 1~255，默认 10）")
                .translation("infinity_essence.configuration.enchantedBookUpgradeMaxLevel")
                .defineInRange("enchantedBookUpgradeMaxLevel", 10, 1, 255);

        BUILDER.pop();

        BUILDER.comment("磁石原液（范围吸物）")
                .translation("infinity_essence.configuration.special_lodestone")
                .push("lodestone");

        ENABLE_LODESTONE_ESSENCE_EFFECT = BUILDER
                .comment("启用「磁石-原液桶」源头磁铁吸物效果（默认 true）：以源头为中心缓慢牵引周围掉落物与经验球汇聚到源头处")
                .translation("infinity_essence.configuration.enableLodestoneEssenceEffect")
                .define("enableLodestoneEssenceEffect", true);

        LODESTONE_RADIUS = BUILDER
                .comment("磁石原液源头吸物正方体半径（默认 4，即 9×9×9 范围，上限 16）")
                .translation("infinity_essence.configuration.lodestoneRadius")
                .defineInRange("lodestoneRadius", 4, 1, 16);

        LODESTONE_PULL_SPEED = BUILDER
                .comment("磁石原液源头牵引掉落物与经验球的速度系数（默认 0.18，范围 0.02~1.0）")
                .translation("infinity_essence.configuration.lodestonePullSpeed")
                .defineInRange("lodestonePullSpeed", 0.18, 0.02, 1.0);

        BUILDER.pop();

        BUILDER.comment("其他专属效果（牛奶/金苹果/砂轮）")
                .translation("infinity_essence.configuration.special_misc")
                .push("misc_effects");

        ENABLE_MILK_ESSENCE_EFFECT = BUILDER
                .comment("启用「牛奶桶-原液桶」接触净化效果（默认 true）：接触时自动清除玩家所有负面药水效果，不清除正面增益")
                .translation("infinity_essence.configuration.enableMilkEssenceEffect")
                .define("enableMilkEssenceEffect", true);

        ENABLE_GOLDEN_APPLE_ESSENCE_EFFECT = BUILDER
                .comment("启用「金苹果-原液桶」接触增益效果（默认 true）：接触即获得原版金苹果效果（生命恢复 II 5秒 + 伤害吸收 I 2分钟），离开后保留完整持续时间")
                .translation("infinity_essence.configuration.enableGoldenAppleEssenceEffect")
                .define("enableGoldenAppleEssenceEffect", true);

        ENABLE_ENCHANTED_GOLDEN_APPLE_ESSENCE_EFFECT = BUILDER
                .comment("启用「附魔金苹果-原液桶」接触增益效果（默认 true）：接触即获得原版附魔金苹果效果（生命恢复 II 20秒 + 伤害吸收 IV 2分钟 + 抗性提升 I 5分钟 + 防火 I 5分钟），离开后保留完整持续时间")
                .translation("infinity_essence.configuration.enableEnchantedGoldenAppleEssenceEffect")
                .define("enableEnchantedGoldenAppleEssenceEffect", true);

        ENABLE_GRINDSTONE_ESSENCE_EFFECT = BUILDER
                .comment("启用「砂轮-原液桶」附魔拆解效果（默认 true）：将多附魔书或已附魔物品丢入砂轮原液中，自动将非诅咒附魔逐条拆分为单个种类的附魔书（保留原物品、重置铁砧惩罚，诅咒附魔保留在原物品/书上）")
                .translation("infinity_essence.configuration.enableGrindstoneEssenceEffect")
                .define("enableGrindstoneEssenceEffect", true);

        BUILDER.pop();

        BUILDER.pop();

        // 9. 模组联动（置于最后）
        BUILDER.comment(
                "==========================================",
                "9. 机械动力（Create）联动设置（未安装机械动力时自动跳过，全部支持热加载）",
                "=========================================="
        ).translation("infinity_essence.configuration.create_compat").push("create_compat");

        BUILDER.comment("动力钻头优化")
                .translation("infinity_essence.configuration.create_drill")
                .push("drill");

        ENABLE_CREATE_DRILL_COMPAT = BUILDER
                .comment("启用机械动力动力钻头优化（默认 true）：挖掘原液与水之间的生成物时，像原版圆石机一样不摧毁方块、仅重置进度并直接产出物品，大幅降低方块更新与流体计算开销")
                .translation("infinity_essence.configuration.enableCreateDrillCompat")
                .define("enableCreateDrillCompat", true);

        DRILL_OPTIMIZE_WITHOUT_COLLECTOR = BUILDER
                .comment("钻头无收集器时是否仍启用不摧毁优化（默认 false）：关闭时与原版机械动力一致（需下方传送带/漏斗/置物台/溜槽或上方上吸溜槽）；开启后即使无收集器也直接不摧毁方块并原地弹出物品")
                .translation("infinity_essence.configuration.drillOptimizeWithoutCollector")
                .define("drillOptimizeWithoutCollector", false);

        BUILDER.pop();

        BUILDER.comment("水车驱动加成")
                .translation("infinity_essence.configuration.create_water_wheel")
                .push("water_wheel");

        ENABLE_CREATE_WATER_WHEEL_COMPAT = BUILDER
                .comment("启用原液驱动机械动力水车与大型水车加成（默认 true）")
                .translation("infinity_essence.configuration.enableCreateWaterWheelCompat")
                .define("enableCreateWaterWheelCompat", true);

        WATER_WHEEL_SPEED_MODE = BUILDER
                .comment("原液驱动水车转速模式：MULTIPLY = 按原版水车倍率（默认）；FIXED = 使用固定 RPM 数值")
                .translation("infinity_essence.configuration.waterWheelSpeedMode")
                .defineEnum("waterWheelSpeedMode", CreateValueMode.MULTIPLY);

        WATER_WHEEL_SPEED_MULTIPLIER = BUILDER
                .comment("【MULTIPLY 模式】原液驱动水车转速倍率（默认 4.0：小水车 8×4=32 RPM，大水车 4×4=16 RPM；最终不超过 256 RPM）")
                .translation("infinity_essence.configuration.waterWheelSpeedMultiplier")
                .defineInRange("waterWheelSpeedMultiplier", 4.0, 0.125, 64.0);

        SMALL_WATER_WHEEL_FIXED_SPEED = BUILDER
                .comment("【FIXED 模式】原液驱动小水车固定转速（单位 RPM，范围 1~256，默认 32）")
                .translation("infinity_essence.configuration.smallWaterWheelFixedSpeed")
                .defineInRange("smallWaterWheelFixedSpeed", 32.0, 1.0, 256.0);

        LARGE_WATER_WHEEL_FIXED_SPEED = BUILDER
                .comment("【FIXED 模式】原液驱动大型水车固定转速（单位 RPM，范围 1~256，默认 16）")
                .translation("infinity_essence.configuration.largeWaterWheelFixedSpeed")
                .defineInRange("largeWaterWheelFixedSpeed", 16.0, 1.0, 256.0);

        WATER_WHEEL_STRESS_MODE = BUILDER
                .comment("原液驱动水车总应力模式：MULTIPLY = 按原版水车总应力倍率（默认）；FIXED = 使用固定总应力 SU 数值")
                .translation("infinity_essence.configuration.waterWheelStressMode")
                .defineEnum("waterWheelStressMode", CreateValueMode.MULTIPLY);

        WATER_WHEEL_STRESS_MULTIPLIER = BUILDER
                .comment("【MULTIPLY 模式】原液驱动水车总应力倍率（默认 4.0：小水车 256×4=1024 SU，大水车 512×4=2048 SU）")
                .translation("infinity_essence.configuration.waterWheelStressMultiplier")
                .defineInRange("waterWheelStressMultiplier", 4.0, 0.0, 10000.0);

        SMALL_WATER_WHEEL_FIXED_STRESS = BUILDER
                .comment("【FIXED 模式】原液驱动小水车固定总应力（单位 SU，默认 1024）")
                .translation("infinity_essence.configuration.smallWaterWheelFixedStress")
                .defineInRange("smallWaterWheelFixedStress", 1024.0, 0.0, 16777216.0);

        LARGE_WATER_WHEEL_FIXED_STRESS = BUILDER
                .comment("【FIXED 模式】原液驱动大型水车固定总应力（单位 SU，默认 2048）")
                .translation("infinity_essence.configuration.largeWaterWheelFixedStress")
                .defineInRange("largeWaterWheelFixedStress", 2048.0, 0.0, 16777216.0);

        BUILDER.pop();

        BUILDER.comment("背罐自动充气")
                .translation("infinity_essence.configuration.create_backtank")
                .push("backtank");

        ENABLE_CREATE_BACKTANK_REFILL = BUILDER
                .comment("启用接触原液时补充机械动力背罐压缩空气（默认 true；覆盖盔甲栏、物品栏、背包、副手、鼠标与饰品栏的铜背罐/下界合金背罐及附属背罐，与玩家恢复周期同步）")
                .translation("infinity_essence.configuration.enableCreateBacktankRefill")
                .define("enableCreateBacktankRefill", true);

        REFILL_BACKTANKS_IN_CONTAINERS = BUILDER
                .comment("同时为背包与容器内的背罐充气（默认 true；支持机械动力储物 FXNT 背包含穿戴/打开状态、精妙背包、机械动力可穿戴工具箱、潜影盒、收纳袋及所有 NeoForge 容器背包）")
                .translation("infinity_essence.configuration.refillBacktanksInContainers")
                .define("refillBacktanksInContainers", true);

        BACKTANK_AIR_PERCENT_PER_INTERVAL = BUILDER
                .comment("每周期回复背罐最大气量上限的比例（默认 0.10 即 10%，含扩容附魔动态计算上限）")
                .translation("infinity_essence.configuration.backtankAirPercentPerInterval")
                .defineInRange("backtankAirPercentPerInterval", 0.10, 0.0, 1.0);

        BACKTANK_AIR_FLAT_PER_INTERVAL = BUILDER
                .comment("每周期额外固定回复的背罐压缩空气量（默认 0.0）")
                .translation("infinity_essence.configuration.backtankAirFlatPerInterval")
                .defineInRange("backtankAirFlatPerInterval", 0.0, 0.0, 100000.0);

        BUILDER.pop();

        BUILDER.pop();
    }

    public static final ModConfigSpec SPEC = BUILDER.build();

    // ==================== 运行时缓存值（热加载自动同步） ====================
    public static boolean creativeModeFree = true;
    public static boolean consumeLavaBucket = true;

    public static boolean enableBuyCommand = true;
    public static CostMode buyCostMode = CostMode.MULTIPLY;
    public static CostUnit buyCostUnit = CostUnit.LEVELS;
    public static int buyBaseCost = 7;
    public static double buyCostMultiplier = 2.0;
    public static int buyCostStep = 7;

    public static boolean enableCopyCommand = true;
    public static CostMode copyCostMode = CostMode.MULTIPLY;
    public static CostUnit copyCostUnit = CostUnit.LEVELS;
    public static int copyBaseCost = 15;
    public static double copyCostMultiplier = 2.0;
    public static int copyCostStep = 15;

    public static boolean enableUnbindCommand = true;
    public static CostMode unbindCostMode = CostMode.MULTIPLY;
    public static CostUnit unbindCostUnit = CostUnit.LEVELS;
    public static int unbindBaseCost = 7;
    public static double unbindCostMultiplier = 2.0;
    public static int unbindCostStep = 7;

    public static int requiredItemCount = 1;
    public static boolean preventEssenceRecursion = true;
    public static boolean preserveBlockNbt = false;
    public static boolean preserveNonBlockNbt = false;
    public static Set<ResourceLocation> preserveNbtWhitelist = new HashSet<>();
    public static boolean enableBlacklist = true;
    public static Set<ResourceLocation> blacklistedIds = new HashSet<>();
    public static Set<ResourceLocation> survivalUltimateWhitelist = new HashSet<>();

    /**
     * Built-in permanent blacklist IDs (cannot be removed by editing config).
     */
    private static final Set<ResourceLocation> IMMUTABLE_BLACKLIST_IDS = Set.of(
            ResourceLocation.withDefaultNamespace("bedrock"),
            ResourceLocation.withDefaultNamespace("command_block"),
            ResourceLocation.withDefaultNamespace("repeating_command_block"),
            ResourceLocation.withDefaultNamespace("chain_command_block"),
            ResourceLocation.withDefaultNamespace("barrier"),
            ResourceLocation.withDefaultNamespace("structure_block"),
            ResourceLocation.withDefaultNamespace("structure_void"),
            ResourceLocation.withDefaultNamespace("jigsaw"),
            ResourceLocation.withDefaultNamespace("spawner"),
            ResourceLocation.withDefaultNamespace("trial_spawner"),
            ResourceLocation.withDefaultNamespace("vault"),
            ResourceLocation.withDefaultNamespace("end_portal_frame"),
            ResourceLocation.withDefaultNamespace("reinforced_deepslate"),
            ResourceLocation.withDefaultNamespace("light")
    );

    public static boolean protectSourceFromWater = true;
    public static SourcePlacementMode sourcePlacementMode = SourcePlacementMode.NONE;
    public static boolean enableVanillaWaterloggableSupport = true;
    public static int overworldFlowTickDelay = 30;
    public static int netherFlowTickDelay = 10;
    public static int overworldSpreadRange = 3;
    public static int netherSpreadRange = 7;
    public static NonBlockMode nonBlockMode = NonBlockMode.CRYSTAL_BLOCK;
    public static int nonBlockOutputMultiplier = 1;
    public static int dropItemMaxNearbyEntities = 32;

    public static boolean enablePlayerRecovery = true;
    public static int playerEffectIntervalTicks = 20;
    public static boolean enableXpGain = true;
    public static int xpPerIntervalMin = 1;
    public static int xpPerIntervalMax = 3;
    public static boolean enableHealthRecovery = true;
    public static double healPercentPerInterval = 0.10;
    public static double healFlatPerInterval = 0.0;
    public static boolean enableFoodRecovery = true;
    public static double foodPercentPerInterval = 0.10;
    public static double foodFlatPerInterval = 0.0;
    public static boolean enableSaturationRecovery = true;
    public static double saturationPercentPerInterval = 0.10;
    public static double saturationFlatPerInterval = 0.0;
    public static boolean enableDurabilityRecovery = true;
    public static double durabilityPercentPerInterval = 0.10;
    public static double durabilityFlatPerInterval = 0.0;

    public static boolean enableHostileExecution = true;
    public static boolean hostileInstantKill = false;
    public static int hostileDamageIntervalTicks = 20;
    public static double hostileDamagePercentPerInterval = 0.10;
    public static double hostileDamageFlatPerInterval = 0.0;
    public static int hostileDropMultiplier = 2;

    public static FusedPourMode fusedPourMode = FusedPourMode.EMPTY_VESSEL;
    public static int ultimateMinEntriesPerBucket = 9;
    public static String ultimateCenterItemSpec = "minecraft:nether_star";
    @Nullable
    public static ResourceLocation ultimateCenterItemId = ResourceLocation.withDefaultNamespace("nether_star");
    @Nullable
    public static TagKey<Item> ultimateCenterItemTag = null;

    public static ColorTheme colorTheme = ColorTheme.SHIMMER;

    public static boolean enableCreateDrillCompat = true;
    public static boolean drillOptimizeWithoutCollector = false;
    public static boolean enableCreateWaterWheelCompat = true;
    public static CreateValueMode waterWheelSpeedMode = CreateValueMode.MULTIPLY;
    public static double waterWheelSpeedMultiplier = 4.0;
    public static double smallWaterWheelFixedSpeed = 32.0;
    public static double largeWaterWheelFixedSpeed = 16.0;
    public static CreateValueMode waterWheelStressMode = CreateValueMode.MULTIPLY;
    public static double waterWheelStressMultiplier = 4.0;
    public static double smallWaterWheelFixedStress = 1024.0;
    public static double largeWaterWheelFixedStress = 2048.0;
    public static boolean enableCreateBacktankRefill = true;
    public static boolean refillBacktanksInContainers = true;
    public static double backtankAirPercentPerInterval = 0.10;
    public static double backtankAirFlatPerInterval = 0.0;

    public static boolean enableBoneMealEssenceEffect = true;
    public static int boneMealRadius = 4;
    public static int boneMealIntervalTicks = 240;
    public static int boneMealGrowthTicksPerInterval = 2;
    public static double boneMealDirectApplyChance = 0.25;
    public static boolean enableClockEssenceEffect = true;
    public static int clockRadius = 4;
    public static int clockBlockEntityExtraTicks = 1;
    public static int clockRandomTickExtraAttempts = 1;
    public static boolean clockAllowStacking = false;
    public static Set<ResourceLocation> clockBlacklistedBlocks = new HashSet<>();
    public static boolean enableMilkEssenceEffect = true;
    public static boolean enableLodestoneEssenceEffect = true;
    public static int lodestoneRadius = 4;
    public static double lodestonePullSpeed = 0.18;
    public static boolean enableEnderPearlEssenceEffect = true;
    public static EnderWarpOpenMode enderPearlOpenMode = EnderWarpOpenMode.SNEAK_RIGHT_CLICK;
    public static boolean enderPearlCrossDimension = true;
    public static int enderPearlTeleportXpLevels = 0;
    public static boolean enableGoldenAppleEssenceEffect = true;
    public static boolean enableEnchantedGoldenAppleEssenceEffect = true;
    public static boolean enableEnchantedBookEssenceEffect = true;
    public static boolean enableEnchantedBookBucketUpgrade = true;
    public static boolean allowExceedMaxEnchantmentLevel = false;
    public static int enchantedBookUpgradeMaxLevel = 10;
    public static boolean enableGrindstoneEssenceEffect = true;

    public static void setClientVisualRefreshCallback(Runnable callback) {
        clientVisualRefreshCallback = callback;
    }

    public static void bake() {
        ColorTheme previousTheme = colorTheme;

        creativeModeFree = CREATIVE_MODE_FREE.get();
        consumeLavaBucket = CONSUME_LAVA_BUCKET.get();

        enableBuyCommand = ENABLE_BUY_COMMAND.get();
        buyCostMode = BUY_COST_MODE.get();
        buyCostUnit = BUY_COST_UNIT.get();
        buyBaseCost = BUY_BASE_COST.get();
        buyCostMultiplier = BUY_COST_MULTIPLIER.get();
        buyCostStep = BUY_COST_STEP.get();

        enableCopyCommand = ENABLE_COPY_COMMAND.get();
        copyCostMode = COPY_COST_MODE.get();
        copyCostUnit = COPY_COST_UNIT.get();
        copyBaseCost = COPY_BASE_COST.get();
        copyCostMultiplier = COPY_COST_MULTIPLIER.get();
        copyCostStep = COPY_COST_STEP.get();

        enableUnbindCommand = ENABLE_UNBIND_COMMAND.get();
        unbindCostMode = UNBIND_COST_MODE.get();
        unbindCostUnit = UNBIND_COST_UNIT.get();
        unbindBaseCost = UNBIND_BASE_COST.get();
        unbindCostMultiplier = UNBIND_COST_MULTIPLIER.get();
        unbindCostStep = UNBIND_COST_STEP.get();

        requiredItemCount = REQUIRED_ITEM_COUNT.get();
        preventEssenceRecursion = PREVENT_ESSENCE_RECURSION.get();
        preserveBlockNbt = PRESERVE_BLOCK_NBT.get();
        preserveNonBlockNbt = PRESERVE_NON_BLOCK_NBT.get();
        preserveNbtWhitelist = parseIdList(PRESERVE_NBT_WHITELIST.get());
        enableBlacklist = ENABLE_BLACKLIST.get();
        blacklistedIds = parseIdList(BLACKLISTED_IDS.get());
        survivalUltimateWhitelist = parseIdList(SURVIVAL_ULTIMATE_WHITELIST.get());

        protectSourceFromWater = PROTECT_SOURCE_FROM_WATER.get();
        sourcePlacementMode = SOURCE_PLACEMENT_MODE.get();
        enableVanillaWaterloggableSupport = ENABLE_VANILLA_WATERLOGGABLE_SUPPORT.get();
        overworldFlowTickDelay = Math.max(1, OVERWORLD_FLOW_TICK_DELAY.get());
        netherFlowTickDelay = Math.max(1, NETHER_FLOW_TICK_DELAY.get());
        overworldSpreadRange = Math.max(0, Math.min(7, OVERWORLD_SPREAD_RANGE.get()));
        netherSpreadRange = Math.max(0, Math.min(7, NETHER_SPREAD_RANGE.get()));
        nonBlockMode = NON_BLOCK_MODE.get();
        nonBlockOutputMultiplier = Math.max(0, Math.min(256, NON_BLOCK_OUTPUT_MULTIPLIER.get()));
        dropItemMaxNearbyEntities = Math.max(1, DROP_ITEM_MAX_NEARBY_ENTITIES.get());

        enablePlayerRecovery = ENABLE_PLAYER_RECOVERY.get();
        playerEffectIntervalTicks = Math.max(1, PLAYER_EFFECT_INTERVAL_TICKS.get());
        enableXpGain = ENABLE_XP_GAIN.get();
        int minXp = XP_PER_INTERVAL_MIN.get();
        int maxXp = XP_PER_INTERVAL_MAX.get();
        xpPerIntervalMin = Math.min(minXp, maxXp);
        xpPerIntervalMax = Math.max(minXp, maxXp);
        enableHealthRecovery = ENABLE_HEALTH_RECOVERY.get();
        healPercentPerInterval = HEAL_PERCENT_PER_INTERVAL.get();
        healFlatPerInterval = HEAL_FLAT_PER_INTERVAL.get();
        enableFoodRecovery = ENABLE_FOOD_RECOVERY.get();
        foodPercentPerInterval = FOOD_PERCENT_PER_INTERVAL.get();
        foodFlatPerInterval = FOOD_FLAT_PER_INTERVAL.get();
        enableSaturationRecovery = ENABLE_SATURATION_RECOVERY.get();
        saturationPercentPerInterval = SATURATION_PERCENT_PER_INTERVAL.get();
        saturationFlatPerInterval = SATURATION_FLAT_PER_INTERVAL.get();
        enableDurabilityRecovery = ENABLE_DURABILITY_RECOVERY.get();
        durabilityPercentPerInterval = DURABILITY_PERCENT_PER_INTERVAL.get();
        durabilityFlatPerInterval = DURABILITY_FLAT_PER_INTERVAL.get();

        enableHostileExecution = ENABLE_HOSTILE_EXECUTION.get();
        hostileInstantKill = HOSTILE_INSTANT_KILL.get();
        hostileDamageIntervalTicks = Math.max(1, HOSTILE_DAMAGE_INTERVAL_TICKS.get());
        hostileDamagePercentPerInterval = HOSTILE_DAMAGE_PERCENT_PER_INTERVAL.get();
        hostileDamageFlatPerInterval = HOSTILE_DAMAGE_FLAT_PER_INTERVAL.get();
        hostileDropMultiplier = Math.max(0, Math.min(256, HOSTILE_DROP_MULTIPLIER.get()));

        fusedPourMode = FUSED_POUR_MODE.get();
        ultimateMinEntriesPerBucket = Math.max(1, Math.min(1024, ULTIMATE_MIN_ENTRIES_PER_BUCKET.get()));
        parseUltimateCenterItem(ULTIMATE_CENTER_ITEM.get());

        colorTheme = COLOR_THEME.get();

        enableCreateDrillCompat = ENABLE_CREATE_DRILL_COMPAT.get();
        drillOptimizeWithoutCollector = DRILL_OPTIMIZE_WITHOUT_COLLECTOR.get();
        enableCreateWaterWheelCompat = ENABLE_CREATE_WATER_WHEEL_COMPAT.get();
        waterWheelSpeedMode = WATER_WHEEL_SPEED_MODE.get();
        waterWheelSpeedMultiplier = Math.max(0.125, WATER_WHEEL_SPEED_MULTIPLIER.get());
        smallWaterWheelFixedSpeed = Math.max(1.0, Math.min(256.0, SMALL_WATER_WHEEL_FIXED_SPEED.get()));
        largeWaterWheelFixedSpeed = Math.max(1.0, Math.min(256.0, LARGE_WATER_WHEEL_FIXED_SPEED.get()));
        waterWheelStressMode = WATER_WHEEL_STRESS_MODE.get();
        waterWheelStressMultiplier = Math.max(0.0, WATER_WHEEL_STRESS_MULTIPLIER.get());
        smallWaterWheelFixedStress = Math.max(0.0, SMALL_WATER_WHEEL_FIXED_STRESS.get());
        largeWaterWheelFixedStress = Math.max(0.0, LARGE_WATER_WHEEL_FIXED_STRESS.get());
        enableCreateBacktankRefill = ENABLE_CREATE_BACKTANK_REFILL.get();
        refillBacktanksInContainers = REFILL_BACKTANKS_IN_CONTAINERS.get();
        backtankAirPercentPerInterval = BACKTANK_AIR_PERCENT_PER_INTERVAL.get();
        backtankAirFlatPerInterval = BACKTANK_AIR_FLAT_PER_INTERVAL.get();

        enableBoneMealEssenceEffect = ENABLE_BONE_MEAL_ESSENCE_EFFECT.get();
        boneMealRadius = Math.max(1, Math.min(8, BONE_MEAL_RADIUS.get()));
        boneMealIntervalTicks = Math.max(1, BONE_MEAL_INTERVAL_TICKS.get());
        boneMealGrowthTicksPerInterval = Math.max(0, BONE_MEAL_GROWTH_TICKS_PER_INTERVAL.get());
        boneMealDirectApplyChance = Math.max(0.0, Math.min(1.0, BONE_MEAL_DIRECT_APPLY_CHANCE.get()));
        enableClockEssenceEffect = ENABLE_CLOCK_ESSENCE_EFFECT.get();
        clockRadius = Math.max(1, Math.min(8, CLOCK_RADIUS.get()));
        clockBlockEntityExtraTicks = Math.max(0, Math.min(64, CLOCK_BLOCK_ENTITY_EXTRA_TICKS.get()));
        clockRandomTickExtraAttempts = Math.max(0, Math.min(64, CLOCK_RANDOM_TICK_EXTRA_ATTEMPTS.get()));
        clockAllowStacking = CLOCK_ALLOW_STACKING.get();
        clockBlacklistedBlocks = parseIdList(CLOCK_BLACKLISTED_BLOCKS.get());
        enableMilkEssenceEffect = ENABLE_MILK_ESSENCE_EFFECT.get();
        enableLodestoneEssenceEffect = ENABLE_LODESTONE_ESSENCE_EFFECT.get();
        lodestoneRadius = Math.max(1, Math.min(16, LODESTONE_RADIUS.get()));
        lodestonePullSpeed = Math.max(0.02, Math.min(1.0, LODESTONE_PULL_SPEED.get()));
        enableEnderPearlEssenceEffect = ENABLE_ENDER_PEARL_ESSENCE_EFFECT.get();
        enderPearlOpenMode = ENDER_PEARL_OPEN_MODE.get();
        enderPearlCrossDimension = ENDER_PEARL_CROSS_DIMENSION.get();
        enderPearlTeleportXpLevels = Math.max(0, ENDER_PEARL_TELEPORT_XP_LEVELS.get());
        enableGoldenAppleEssenceEffect = ENABLE_GOLDEN_APPLE_ESSENCE_EFFECT.get();
        enableEnchantedGoldenAppleEssenceEffect = ENABLE_ENCHANTED_GOLDEN_APPLE_ESSENCE_EFFECT.get();
        enableEnchantedBookEssenceEffect = ENABLE_ENCHANTED_BOOK_ESSENCE_EFFECT.get();
        enableEnchantedBookBucketUpgrade = ENABLE_ENCHANTED_BOOK_BUCKET_UPGRADE.get();
        allowExceedMaxEnchantmentLevel = ALLOW_EXCEED_MAX_ENCHANTMENT_LEVEL.get();
        enchantedBookUpgradeMaxLevel = Math.max(1, Math.min(255, ENCHANTED_BOOK_UPGRADE_MAX_LEVEL.get()));
        enableGrindstoneEssenceEffect = ENABLE_GRINDSTONE_ESSENCE_EFFECT.get();

        EssenceCatalog.invalidateCache();

        if (previousTheme != colorTheme && clientVisualRefreshCallback != null) {
            clientVisualRefreshCallback.run();
        }
    }

    private static Set<ResourceLocation> parseIdList(List<? extends String> list) {
        Set<ResourceLocation> parsed = new HashSet<>();
        for (String entry : list) {
            ResourceLocation rl = ResourceLocation.tryParse(entry);
            if (rl != null) {
                parsed.add(rl);
            }
        }
        return parsed;
    }

    public static boolean reloadFromDisk() {
        ModConfig cfg = loadedModConfig;
        if (cfg == null) {
            return false;
        }
        try {
            IConfigSpec.ILoadedConfig loaded = cfg.getLoadedConfig();
            Path path = cfg.getFullPath();
            if (loaded != null && path != null && Files.exists(path)) {
                try (CommentedFileConfig disk = CommentedFileConfig.builder(path).sync().build()) {
                    disk.load();
                    loaded.config().putAll(disk);
                }
                SPEC.correct(loaded.config());
            }
            bake();
            if (clientVisualRefreshCallback != null) {
                clientVisualRefreshCallback.run();
            }
            InfinityEssenceMod.LOGGER.info("Infinity Essence config hot-reloaded from disk.");
            return true;
        } catch (Throwable t) {
            InfinityEssenceMod.LOGGER.warn("Failed to manually reload config: {}", t.toString());
            return false;
        }
    }

    @SubscribeEvent
    static void onLoad(final ModConfigEvent.Loading event) {
        if (event.getConfig().getSpec() == SPEC) {
            loadedModConfig = event.getConfig();
            bake();
        }
    }

    @SubscribeEvent
    static void onReload(final ModConfigEvent.Reloading event) {
        if (event.getConfig().getSpec() == SPEC) {
            bake();
            InfinityEssenceMod.LOGGER.info("Infinity Essence config automatically hot-reloaded.");
        }
    }

    public static int calculateBuyCost(int previousCount) {
        return calculateCost(buyCostMode, buyBaseCost, buyCostMultiplier, buyCostStep, previousCount);
    }

    public static int calculateCopyCost(int previousCount) {
        return calculateCost(copyCostMode, copyBaseCost, copyCostMultiplier, copyCostStep, previousCount);
    }

    public static int calculateUnbindCost(int previousCount) {
        return calculateCost(unbindCostMode, unbindBaseCost, unbindCostMultiplier, unbindCostStep, previousCount);
    }

    private static int calculateCost(CostMode mode, int base, double multiplier, int step, int previousCount) {
        int count = Math.max(0, previousCount);
        return switch (mode) {
            case FREE -> 0;
            case FIXED -> Math.max(0, base);
            case LINEAR -> {
                long raw = (long) Math.max(0, base) + (long) Math.max(0, step) * (long) count;
                yield (int) Math.min(raw, Integer.MAX_VALUE / 2L);
            }
            case MULTIPLY -> {
                if (base <= 0) yield 0;
                double raw = base * Math.pow(multiplier, count);
                if (Double.isInfinite(raw) || Double.isNaN(raw) || raw >= Integer.MAX_VALUE / 2.0) {
                    yield Integer.MAX_VALUE / 2;
                }
                yield Math.max(1, (int) Math.round(raw));
            }
        };
    }

    public static boolean isPermanentlyBlacklisted(@Nullable ResourceLocation id) {
        if (id == null) {
            return false;
        }
        return IMMUTABLE_BLACKLIST_IDS.contains(id) || matchesImmutableBlacklistKeyword(id);
    }

    public static boolean isBlacklisted(@Nullable ResourceLocation id) {
        if (id == null) {
            return false;
        }
        if (isPermanentlyBlacklisted(id)) {
            return true;
        }
        return enableBlacklist && blacklistedIds.contains(id);
    }

    private static final String[] IMMUTABLE_BLACKLIST_KEYWORDS = {
            // Symbols (Omega / Ohm / Infinity)
            "ω", "\u2126", "∞",
            // English / Latin
            "creative", "infinity", "infinite",
            // Simplified & Traditional Chinese
            "创造", "創造", "无尽", "無盡", "无限", "無限",
            // Japanese
            "クリエイティブ", "インフィニティ",
            // Korean
            "크리에이티브", "인피니티", "무한",
            // Russian
            "креатив", "творческ", "бесконечн",
            // German / French / Spanish / Portuguese
            "kreativ", "unendlich", "créatif", "infini", "creativo", "infinito"
    };

    private static boolean containsBannedKeyword(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) {
            return false;
        }
        if (raw.indexOf('Ω') >= 0 || raw.indexOf('ω') >= 0 || raw.indexOf('\u2126') >= 0 || raw.indexOf('∞') >= 0) {
            return true;
        }
        String lower = raw.toLowerCase(java.util.Locale.ROOT);
        for (String kw : IMMUTABLE_BLACKLIST_KEYWORDS) {
            if (lower.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesImmutableBlacklistKeyword(ResourceLocation id) {
        boolean ownMod = InfinityEssenceMod.MODID.equals(id.getNamespace());
        // Avoid false-positiving on our own modid ("infinity_essence") so preventEssenceRecursion = false works properly;
        // still check our own items' path & display name (e.g. creative_ultimate_essence_bucket remains banned).
        if (containsBannedKeyword(ownMod ? id.getPath() : id.toString())) {
            return true;
        }
        Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(Items.AIR);
        if (item != Items.AIR) {
            if (!ownMod && containsBannedKeyword(item.getDescriptionId())) {
                return true;
            }
            try {
                if (containsBannedKeyword(item.getDescription().getString())) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        net.minecraft.world.level.block.Block block = BuiltInRegistries.BLOCK.getOptional(id).orElse(net.minecraft.world.level.block.Blocks.AIR);
        if (block != net.minecraft.world.level.block.Blocks.AIR) {
            if (!ownMod && containsBannedKeyword(block.getDescriptionId())) {
                return true;
            }
            try {
                if (containsBannedKeyword(block.getName().getString())) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    public static boolean isClockBlacklisted(@Nullable ResourceLocation id) {
        return id != null && clockBlacklistedBlocks.contains(id);
    }

    public static boolean shouldPreserveBlockNbt(@Nullable ResourceLocation blockId) {
        return preserveBlockNbt || (blockId != null && preserveNbtWhitelist.contains(blockId));
    }

    private static boolean isValidItemOrTagSpec(String raw) {
        if (raw == null) return false;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return false;
        if (trimmed.startsWith("#")) {
            return ResourceLocation.tryParse(trimmed.substring(1)) != null;
        }
        return ResourceLocation.tryParse(trimmed) != null;
    }

    private static void parseUltimateCenterItem(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.startsWith("#")) {
            ResourceLocation tagId = ResourceLocation.tryParse(trimmed.substring(1));
            if (tagId != null) {
                ultimateCenterItemSpec = "#" + tagId;
                ultimateCenterItemId = null;
                ultimateCenterItemTag = TagKey.create(Registries.ITEM, tagId);
                return;
            }
        } else {
            ResourceLocation itemId = ResourceLocation.tryParse(trimmed);
            if (itemId != null) {
                ultimateCenterItemSpec = itemId.toString();
                ultimateCenterItemId = itemId;
                ultimateCenterItemTag = null;
                return;
            }
        }
        ultimateCenterItemSpec = "minecraft:nether_star";
        ultimateCenterItemId = ResourceLocation.withDefaultNamespace("nether_star");
        ultimateCenterItemTag = null;
    }

    public static boolean matchesUltimateCenterItem(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        if (ultimateCenterItemTag != null) {
            return stack.is(ultimateCenterItemTag);
        }
        if (ultimateCenterItemId != null) {
            Item configured = BuiltInRegistries.ITEM.getOptional(ultimateCenterItemId).orElse(Items.AIR);
            if (configured != Items.AIR) {
                return stack.is(configured);
            }
        }
        return stack.is(Items.NETHER_STAR);
    }

    public static Component getUltimateCenterItemDisplayName() {
        if (ultimateCenterItemTag != null) {
            return Component.literal("#" + ultimateCenterItemTag.location());
        }
        if (ultimateCenterItemId != null) {
            Item configured = BuiltInRegistries.ITEM.getOptional(ultimateCenterItemId).orElse(Items.AIR);
            if (configured != Items.AIR) {
                return configured.getDescription();
            }
        }
        return Items.NETHER_STAR.getDescription();
    }

    public static boolean shouldPreserveItemNbt(@Nullable ResourceLocation itemId) {
        if (itemId != null && ENCHANTED_BOOK_ID.equals(itemId)
                && (enableEnchantedBookEssenceEffect || enableEnchantedBookBucketUpgrade)) {
            return true;
        }
        return preserveNonBlockNbt || (itemId != null && preserveNbtWhitelist.contains(itemId));
    }
}
