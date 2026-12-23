package com.infinity.essence.util;

import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.item.EssenceBucketItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.EnchantedBookItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Helper for Enchanted Book Essence mechanics (1.20.1 Forge):
 * - Auto-enchanting dropped Books, Enchanted Books, and enchantable gear in Enchanted Book Essence.
 * - Combining two identical-type, identical-level Enchanted Book Essence Buckets into the next level
 *   (in Crafting Table or Anvil).
 * - Rendering accurate enchantment names & tooltips on bound Enchanted Book Essence Buckets.
 */
public final class EnchantedBookEssenceHelper {

    public static final ResourceLocation ENCHANTED_BOOK_ID = new ResourceLocation("minecraft", "enchanted_book");

    public record UpgradeResult(ItemStack output, int highestNewLevel) {}

    private EnchantedBookEssenceHelper() {}

    public static boolean isEnchantedBookBucket(ItemStack stack) {
        return stack.getItem() instanceof EssenceBucketItem
                && EssenceBucketItem.getBoundBlockId(stack) == null
                && ENCHANTED_BOOK_ID.equals(EssenceBucketItem.getBoundItemId(stack));
    }

    public static Map<Enchantment, Integer> extractStoredEnchantments(@Nullable CompoundTag extraNbt) {
        if (extraNbt == null || extraNbt.isEmpty()) {
            return Map.of();
        }
        ItemStack parsed = ItemStack.of(extraNbt);
        if (parsed.isEmpty()) {
            return Map.of();
        }
        return EnchantmentHelper.getEnchantments(parsed);
    }

    public static boolean hasStoredEnchantments(@Nullable CompoundTag extraNbt) {
        return !extractStoredEnchantments(extraNbt).isEmpty();
    }

    @Nullable
    public static String formatEnchantmentSummary(@Nullable CompoundTag extraNbt) {
        Map<Enchantment, Integer> stored = extractStoredEnchantments(extraNbt);
        if (stored.isEmpty()) {
            return null;
        }
        String first = null;
        int count = 0;
        for (Map.Entry<Enchantment, Integer> entry : stored.entrySet()) {
            if (first == null) {
                first = entry.getKey().getFullname(entry.getValue()).getString();
            }
            count++;
        }
        if (first == null) {
            return null;
        }
        return count == 1 ? first : first + " +" + (count - 1);
    }

    public static void appendEnchantmentTooltips(@Nullable CompoundTag extraNbt, List<Component> tooltip) {
        Map<Enchantment, Integer> stored = extractStoredEnchantments(extraNbt);
        if (stored.isEmpty()) {
            return;
        }
        for (Map.Entry<Enchantment, Integer> entry : stored.entrySet()) {
            tooltip.add(entry.getKey().getFullname(entry.getValue()));
        }
    }

    /**
     * Auto-enchants a dropped Book, Enchanted Book, or enchantable item touching Enchanted Book Essence.
     */
    public static boolean tryEnchantDroppedItem(ServerLevel level, BlockPos pos,
                                                @Nullable CompoundTag extraNbt,
                                                ItemEntity itemEntity) {
        return tryEnchantDroppedItem(level, pos, extraNbt, itemEntity, true);
    }

    public static boolean tryEnchantDroppedItem(ServerLevel level, BlockPos pos,
                                                @Nullable CompoundTag extraNbt,
                                                ItemEntity itemEntity,
                                                boolean throttleByTick) {
        if (!ModConfigs.enableEnchantedBookEssenceEffect || extraNbt == null || !itemEntity.isAlive()) {
            return false;
        }
        if (throttleByTick && itemEntity.tickCount % 5 != 0) {
            return false;
        }

        ItemStack target = itemEntity.getItem();
        if (target.isEmpty()) {
            return false;
        }

        Map<Enchantment, Integer> essenceEnchants = extractStoredEnchantments(extraNbt);
        if (essenceEnchants.isEmpty()) {
            return false;
        }

        // Case 1: Plain vanilla Book -> Enchanted Book with exact stored enchantments
        if (target.is(Items.BOOK)) {
            ItemStack enchantedBook = new ItemStack(Items.ENCHANTED_BOOK, 1);
            for (Map.Entry<Enchantment, Integer> entry : essenceEnchants.entrySet()) {
                EnchantedBookItem.addEnchantment(enchantedBook, new EnchantmentInstance(entry.getKey(), entry.getValue()));
            }
            applySingleEnchantedResult(level, itemEntity, target, enchantedBook);
            return true;
        }

        // Case 2: Enchanted Book -> merge any non-conflicting enchantment whose level is higher than existing
        if (target.is(Items.ENCHANTED_BOOK)) {
            Map<Enchantment, Integer> merged = new LinkedHashMap<>(EnchantmentHelper.getEnchantments(target));
            boolean changed = mergeEnchantments(merged, essenceEnchants, null);
            if (!changed) {
                return false;
            }
            ItemStack updated = new ItemStack(Items.ENCHANTED_BOOK, 1);
            for (Map.Entry<Enchantment, Integer> entry : merged.entrySet()) {
                EnchantedBookItem.addEnchantment(updated, new EnchantmentInstance(entry.getKey(), entry.getValue()));
            }
            applySingleEnchantedResult(level, itemEntity, target, updated);
            return true;
        }

        // Case 3: Any enchantable gear / tool / weapon / armor / etc.
        Map<Enchantment, Integer> merged = new LinkedHashMap<>(EnchantmentHelper.getEnchantments(target));
        boolean changed = mergeEnchantments(merged, essenceEnchants, target);
        if (!changed) {
            return false;
        }

        ItemStack updated = target.copyWithCount(1);
        EnchantmentHelper.setEnchantments(merged, updated);
        applySingleEnchantedResult(level, itemEntity, target, updated);
        return true;
    }

    private static boolean mergeEnchantments(Map<Enchantment, Integer> merged,
                                             Map<Enchantment, Integer> incoming,
                                             @Nullable ItemStack gearTarget) {
        boolean changed = false;
        for (Map.Entry<Enchantment, Integer> entry : incoming.entrySet()) {
            Enchantment ench = entry.getKey();
            int bookLevel = entry.getValue();
            if (ench == null || bookLevel <= 0) {
                continue;
            }
            if (gearTarget != null && !ench.canEnchant(gearTarget)) {
                continue;
            }

            boolean compatible = true;
            for (Enchantment present : merged.keySet()) {
                if (present != ench && !present.isCompatibleWith(ench)) {
                    compatible = false;
                    break;
                }
            }
            if (!compatible) {
                continue;
            }

            int currentLevel = merged.getOrDefault(ench, 0);
            if (currentLevel < bookLevel) {
                merged.put(ench, bookLevel);
                changed = true;
            }
        }
        return changed;
    }

    private static void applySingleEnchantedResult(ServerLevel level, ItemEntity sourceEntity,
                                                   ItemStack originalStack, ItemStack enchantedSingle) {
        if (originalStack.getCount() <= 1) {
            sourceEntity.setItem(enchantedSingle);
            Vec3 motion = sourceEntity.getDeltaMovement();
            sourceEntity.setDeltaMovement(motion.x, Math.max(motion.y, 0.14), motion.z);
            sourceEntity.hasImpulse = true;
        } else {
            ItemStack remainder = originalStack.copy();
            remainder.shrink(1);
            sourceEntity.setItem(remainder);

            ItemEntity spawned = new ItemEntity(level, sourceEntity.getX(), sourceEntity.getY() + 0.15, sourceEntity.getZ(), enchantedSingle);
            spawned.setDeltaMovement(
                    (level.random.nextDouble() - 0.5) * 0.08,
                    0.18,
                    (level.random.nextDouble() - 0.5) * 0.08
            );
            spawned.setPickUpDelay(10);
            level.addFreshEntity(spawned);
        }

        level.playSound(null, sourceEntity.blockPosition(), SoundEvents.ENCHANTMENT_TABLE_USE,
                SoundSource.BLOCKS, 0.65f, 1.15f + (level.random.nextFloat() - 0.5f) * 0.15f);
        level.sendParticles(ParticleTypes.ENCHANT,
                sourceEntity.getX(), sourceEntity.getY() + 0.35, sourceEntity.getZ(),
                12, 0.3, 0.25, 0.3, 0.2);
        level.sendParticles(ParticleTypes.END_ROD,
                sourceEntity.getX(), sourceEntity.getY() + 0.25, sourceEntity.getZ(),
                3, 0.2, 0.15, 0.2, 0.02);
    }

    /**
     * Combines two identical-type, identical-level Enchanted Book Essence Buckets into an upgraded bucket
     * whose enchantment level(s) are incremented by +1 (capped at each enchantment's max level).
     * Returns null if incompatible, different, empty, or already at max level.
     */
    @Nullable
    public static UpgradeResult tryUpgradeBuckets(ItemStack first, ItemStack second) {
        if (!ModConfigs.enableEnchantedBookBucketUpgrade) {
            return null;
        }
        if (!isEnchantedBookBucket(first) || !isEnchantedBookBucket(second)) {
            return null;
        }
        Map<Enchantment, Integer> enchsA = extractStoredEnchantments(EssenceBucketItem.getBoundExtraNbt(first));
        Map<Enchantment, Integer> enchsB = extractStoredEnchantments(EssenceBucketItem.getBoundExtraNbt(second));
        if (enchsA.isEmpty() || enchsB.isEmpty() || !enchsA.equals(enchsB)) {
            return null;
        }

        ItemStack upgradedBook = new ItemStack(Items.ENCHANTED_BOOK, 1);
        boolean anyUpgraded = false;
        int highestNewLevel = 1;

        for (Map.Entry<Enchantment, Integer> entry : enchsA.entrySet()) {
            Enchantment ench = entry.getKey();
            int curLevel = entry.getValue();
            int vanillaMax = ench.getMaxLevel();
            int effectiveMax = (ModConfigs.allowExceedMaxEnchantmentLevel && vanillaMax > 1)
                    ? Math.min(255, Math.max(vanillaMax, ModConfigs.enchantedBookUpgradeMaxLevel))
                    : vanillaMax;
            int newLevel = curLevel;
            if (curLevel < effectiveMax) {
                newLevel = curLevel + 1;
                anyUpgraded = true;
            }
            EnchantedBookItem.addEnchantment(upgradedBook, new EnchantmentInstance(ench, newLevel));
            if (newLevel > highestNewLevel) {
                highestNewLevel = newLevel;
            }
        }

        if (!anyUpgraded) {
            return null;
        }

        CompoundTag saved = upgradedBook.save(new CompoundTag());
        ItemStack outBucket = EssenceBucketItem.createBoundItemBucket(ENCHANTED_BOOK_ID, saved);
        return new UpgradeResult(outBucket, highestNewLevel);
    }

    /**
     * Grindstone Essence disenchanting / splitting:
     * - Multi-enchanted Book: splits every non-curse enchantment into individual single-enchantment books
     *   (curses remain on the book; already single-enchantment books are untouched).
     * - Enchanted Item / Gear: strips all non-curse enchantments into individual single-enchantment books,
     *   preserves the original item (durability, custom name, trim, curses) and resets its anvil repair cost.
     */
    public static boolean tryGrindstoneDisenchant(ServerLevel level, BlockPos pos,
                                                  ItemEntity itemEntity, boolean throttleByTick) {
        if (!ModConfigs.enableGrindstoneEssenceEffect || !itemEntity.isAlive()) {
            return false;
        }
        if (throttleByTick && itemEntity.tickCount % 5 != 0) {
            return false;
        }

        ItemStack target = itemEntity.getItem();
        if (target.isEmpty()) {
            return false;
        }

        // Case 1: Enchanted Book -> split multi-enchantment books into single-enchantment books
        if (target.is(Items.ENCHANTED_BOOK)) {
            Map<Enchantment, Integer> stored = EnchantmentHelper.getEnchantments(target);
            if (stored.size() < 2) {
                return false;
            }

            List<Map.Entry<Enchantment, Integer>> nonCurses = new ArrayList<>();
            Map<Enchantment, Integer> curses = new LinkedHashMap<>();

            for (Map.Entry<Enchantment, Integer> entry : stored.entrySet()) {
                if (entry.getKey().isCurse()) {
                    curses.put(entry.getKey(), entry.getValue());
                } else {
                    nonCurses.add(entry);
                }
            }

            if (nonCurses.isEmpty() || (curses.isEmpty() && nonCurses.size() < 2)) {
                return false;
            }

            if (!curses.isEmpty()) {
                ItemStack cursedRemainder = new ItemStack(Items.ENCHANTED_BOOK, 1);
                for (Map.Entry<Enchantment, Integer> entry : curses.entrySet()) {
                    EnchantedBookItem.addEnchantment(cursedRemainder, new EnchantmentInstance(entry.getKey(), entry.getValue()));
                }
                replaceOrSpawnRemainder(level, itemEntity, target, cursedRemainder);
            } else {
                if (target.getCount() <= 1) {
                    itemEntity.discard();
                } else {
                    ItemStack remainder = target.copy();
                    remainder.shrink(1);
                    itemEntity.setItem(remainder);
                }
            }

            spawnSplitEnchantedBooks(level, itemEntity.position(), nonCurses);
            playGrindstoneEffects(level, itemEntity.position(), itemEntity.blockPosition());
            return true;
        }

        // Case 2: Enchanted Gear / Tool / Weapon / Armor -> strip non-curse enchantments into individual books
        Map<Enchantment, Integer> existing = EnchantmentHelper.getEnchantments(target);
        if (existing.isEmpty()) {
            return false;
        }

        List<Map.Entry<Enchantment, Integer>> nonCurses = new ArrayList<>();
        Map<Enchantment, Integer> curses = new LinkedHashMap<>();

        for (Map.Entry<Enchantment, Integer> entry : existing.entrySet()) {
            if (entry.getKey().isCurse()) {
                curses.put(entry.getKey(), entry.getValue());
            } else {
                nonCurses.add(entry);
            }
        }

        if (nonCurses.isEmpty()) {
            return false;
        }

        ItemStack disenchanted = target.copyWithCount(1);
        EnchantmentHelper.setEnchantments(curses, disenchanted);
        disenchanted.setRepairCost(0);
        disenchanted.removeTagKey("RepairCost");

        replaceOrSpawnRemainder(level, itemEntity, target, disenchanted);
        spawnSplitEnchantedBooks(level, itemEntity.position(), nonCurses);
        playGrindstoneEffects(level, itemEntity.position(), itemEntity.blockPosition());
        return true;
    }

    private static void replaceOrSpawnRemainder(ServerLevel level, ItemEntity sourceEntity,
                                                ItemStack originalStack, ItemStack singleResult) {
        if (originalStack.getCount() <= 1) {
            sourceEntity.setItem(singleResult);
            Vec3 motion = sourceEntity.getDeltaMovement();
            sourceEntity.setDeltaMovement(motion.x, Math.max(motion.y, 0.14), motion.z);
            sourceEntity.hasImpulse = true;
        } else {
            ItemStack remainder = originalStack.copy();
            remainder.shrink(1);
            sourceEntity.setItem(remainder);

            ItemEntity spawned = new ItemEntity(level, sourceEntity.getX(), sourceEntity.getY() + 0.12, sourceEntity.getZ(), singleResult);
            spawned.setDeltaMovement(0.0, 0.16, 0.0);
            spawned.setPickUpDelay(10);
            level.addFreshEntity(spawned);
        }
    }

    private static void spawnSplitEnchantedBooks(ServerLevel level, Vec3 origin,
                                                 List<Map.Entry<Enchantment, Integer>> enchants) {
        int total = enchants.size();
        for (int i = 0; i < total; i++) {
            Map.Entry<Enchantment, Integer> entry = enchants.get(i);
            ItemStack book = new ItemStack(Items.ENCHANTED_BOOK, 1);
            EnchantedBookItem.addEnchantment(book, new EnchantmentInstance(entry.getKey(), entry.getValue()));

            double angle = (2.0 * Math.PI * i) / Math.max(1, total);
            double spread = total > 1 ? 0.09 : 0.04;
            ItemEntity spawned = new ItemEntity(level, origin.x, origin.y + 0.18, origin.z, book);
            spawned.setDeltaMovement(Math.cos(angle) * spread, 0.20, Math.sin(angle) * spread);
            spawned.setPickUpDelay(10);
            level.addFreshEntity(spawned);
        }
    }

    private static void playGrindstoneEffects(ServerLevel level, Vec3 pos, BlockPos blockPos) {
        level.playSound(null, blockPos, SoundEvents.GRINDSTONE_USE,
                SoundSource.BLOCKS, 0.8f, 1.05f + (level.random.nextFloat() - 0.5f) * 0.12f);
        level.playSound(null, blockPos, SoundEvents.AMETHYST_BLOCK_CHIME,
                SoundSource.BLOCKS, 0.55f, 1.3f);
        level.sendParticles(ParticleTypes.ENCHANT,
                pos.x, pos.y + 0.35, pos.z,
                14, 0.32, 0.25, 0.32, 0.25);
        level.sendParticles(ParticleTypes.CRIT,
                pos.x, pos.y + 0.25, pos.z,
                6, 0.25, 0.15, 0.25, 0.04);
    }
}
