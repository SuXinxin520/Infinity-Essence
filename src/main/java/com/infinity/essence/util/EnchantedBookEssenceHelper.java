package com.infinity.essence.util;

import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.item.EssenceBucketItem;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Helper for Enchanted Book Essence mechanics (1.21.1 NeoForge):
 * - Auto-enchanting dropped Books, Enchanted Books, and enchantable gear in Enchanted Book Essence.
 * - Combining two identical-type, identical-level Enchanted Book Essence Buckets into the next level
 *   (in Crafting Table or Anvil).
 * - Rendering accurate enchantment names & tooltips on bound Enchanted Book Essence Buckets.
 */
public final class EnchantedBookEssenceHelper {

    public static final ResourceLocation ENCHANTED_BOOK_ID = ResourceLocation.withDefaultNamespace("enchanted_book");

    private static volatile Supplier<HolderLookup.Provider> clientRegistryAccessSupplier;

    public record UpgradeResult(ItemStack output, int highestNewLevel) {}

    private EnchantedBookEssenceHelper() {}

    public static void setClientRegistryAccessSupplier(Supplier<HolderLookup.Provider> supplier) {
        clientRegistryAccessSupplier = supplier;
    }

    @Nullable
    private static HolderLookup.Provider resolveRegistries(@Nullable HolderLookup.Provider explicit) {
        if (explicit != null) {
            return explicit;
        }
        Supplier<HolderLookup.Provider> sup = clientRegistryAccessSupplier;
        return sup != null ? sup.get() : null;
    }

    public static boolean isEnchantedBookBucket(ItemStack stack) {
        return stack.getItem() instanceof EssenceBucketItem
                && EssenceBucketItem.getBoundBlockId(stack) == null
                && ENCHANTED_BOOK_ID.equals(EssenceBucketItem.getBoundItemId(stack));
    }

    public static ItemEnchantments extractStoredEnchantments(@Nullable CompoundTag extraNbt,
                                                             @Nullable HolderLookup.Provider registries) {
        if (extraNbt == null || extraNbt.isEmpty()) {
            return ItemEnchantments.EMPTY;
        }
        HolderLookup.Provider resolved = resolveRegistries(registries);
        if (resolved == null) {
            return ItemEnchantments.EMPTY;
        }
        ItemStack parsed = ItemStack.parseOptional(resolved, extraNbt);
        if (parsed.isEmpty()) {
            return ItemEnchantments.EMPTY;
        }
        return parsed.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
    }

    public static boolean hasStoredEnchantments(@Nullable CompoundTag extraNbt) {
        if (extraNbt == null || extraNbt.isEmpty()) {
            return false;
        }
        if (extraNbt.contains("components", Tag.TAG_COMPOUND)) {
            CompoundTag comps = extraNbt.getCompound("components");
            if (comps.contains("minecraft:stored_enchantments", Tag.TAG_COMPOUND)) {
                CompoundTag stored = comps.getCompound("minecraft:stored_enchantments");
                if (stored.contains("levels", Tag.TAG_COMPOUND)) {
                    return !stored.getCompound("levels").isEmpty();
                }
                return !stored.isEmpty();
            }
        }
        ItemEnchantments enchs = extractStoredEnchantments(extraNbt, null);
        return !enchs.isEmpty();
    }

    @Nullable
    public static String formatEnchantmentSummary(@Nullable CompoundTag extraNbt,
                                                  @Nullable HolderLookup.Provider registries) {
        if (extraNbt == null || extraNbt.isEmpty()) {
            return null;
        }
        ItemEnchantments stored = extractStoredEnchantments(extraNbt, registries);
        if (!stored.isEmpty()) {
            String first = null;
            int count = 0;
            for (Object2IntMap.Entry<Holder<Enchantment>> entry : stored.entrySet()) {
                if (first == null) {
                    first = Enchantment.getFullname(entry.getKey(), entry.getIntValue()).getString();
                }
                count++;
            }
            if (first == null) {
                return null;
            }
            if (count == 1) {
                return first;
            }
            return first + " +" + (count - 1);
        }

        // Dedicated server fallback when no client RegistryAccess is present
        if (extraNbt.contains("components", Tag.TAG_COMPOUND)) {
            CompoundTag comps = extraNbt.getCompound("components");
            if (comps.contains("minecraft:stored_enchantments", Tag.TAG_COMPOUND)) {
                CompoundTag storedTag = comps.getCompound("minecraft:stored_enchantments");
                CompoundTag levelsTag = storedTag.contains("levels", Tag.TAG_COMPOUND)
                        ? storedTag.getCompound("levels")
                        : storedTag;
                if (!levelsTag.isEmpty()) {
                    String firstKey = levelsTag.getAllKeys().iterator().next();
                    int lvl = levelsTag.getInt(firstKey);
                    ResourceLocation rl = ResourceLocation.tryParse(firstKey);
                    String name = rl != null
                            ? Component.translatable("enchantment." + rl.getNamespace() + "." + rl.getPath()).getString()
                            : firstKey;
                    String lvlStr = Component.translatable("enchantment.level." + lvl).getString();
                    String base = name + " " + lvlStr;
                    int size = levelsTag.size();
                    return size == 1 ? base : base + " +" + (size - 1);
                }
            }
        }
        return null;
    }

    public static void appendEnchantmentTooltips(@Nullable CompoundTag extraNbt,
                                                 @Nullable HolderLookup.Provider registries,
                                                 List<Component> tooltip) {
        ItemEnchantments stored = extractStoredEnchantments(extraNbt, registries);
        if (stored.isEmpty()) {
            return;
        }
        for (Object2IntMap.Entry<Holder<Enchantment>> entry : stored.entrySet()) {
            tooltip.add(Enchantment.getFullname(entry.getKey(), entry.getIntValue()));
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
        // Lightweight cadence: process at most once every 5 ticks per ItemEntity
        if (throttleByTick && itemEntity.tickCount % 5 != 0) {
            return false;
        }

        ItemStack target = itemEntity.getItem();
        if (target.isEmpty()) {
            return false;
        }

        ItemEnchantments essenceEnchants = extractStoredEnchantments(extraNbt, level.registryAccess());
        if (essenceEnchants.isEmpty()) {
            return false;
        }

        // Case 1: Plain vanilla Book -> Enchanted Book with exact stored enchantments
        if (target.is(Items.BOOK)) {
            ItemStack enchantedBook = new ItemStack(Items.ENCHANTED_BOOK, 1);
            enchantedBook.set(DataComponents.STORED_ENCHANTMENTS, essenceEnchants);
            applySingleEnchantedResult(level, itemEntity, target, enchantedBook);
            return true;
        }

        // Case 2: Enchanted Book -> merge any non-conflicting enchantment whose level is higher than existing
        if (target.is(Items.ENCHANTED_BOOK)) {
            ItemEnchantments existing = target.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
            ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(existing);
            boolean changed = mergeEnchantments(existing, essenceEnchants, mutable, null);
            if (!changed) {
                return false;
            }
            ItemStack updated = target.copyWithCount(1);
            updated.set(DataComponents.STORED_ENCHANTMENTS, mutable.toImmutable());
            applySingleEnchantedResult(level, itemEntity, target, updated);
            return true;
        }

        // Case 3: Any enchantable gear / tool / weapon / armor / etc.
        ItemEnchantments existing = EnchantmentHelper.getEnchantmentsForCrafting(target);
        ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(existing);
        boolean changed = mergeEnchantments(existing, essenceEnchants, mutable, target);
        if (!changed) {
            return false;
        }

        ItemStack updated = target.copyWithCount(1);
        EnchantmentHelper.setEnchantments(updated, mutable.toImmutable());
        applySingleEnchantedResult(level, itemEntity, target, updated);
        return true;
    }

    private static boolean mergeEnchantments(ItemEnchantments existing,
                                             ItemEnchantments incoming,
                                             ItemEnchantments.Mutable mutable,
                                             @Nullable ItemStack gearTarget) {
        boolean changed = false;
        for (Object2IntMap.Entry<Holder<Enchantment>> entry : incoming.entrySet()) {
            Holder<Enchantment> holder = entry.getKey();
            int bookLevel = entry.getIntValue();
            if (bookLevel <= 0) {
                continue;
            }
            if (gearTarget != null && !gearTarget.supportsEnchantment(holder) && !holder.value().canEnchant(gearTarget)) {
                continue;
            }

            // Check compatibility against all existing enchantments (and any newly added ones in mutable)
            boolean compatible = true;
            for (Holder<Enchantment> present : mutable.keySet()) {
                if (!present.equals(holder) && !Enchantment.areCompatible(present, holder)) {
                    compatible = false;
                    break;
                }
            }
            if (!compatible) {
                continue;
            }

            int currentLevel = mutable.getLevel(holder);
            if (currentLevel < bookLevel) {
                mutable.set(holder, bookLevel);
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
    public static UpgradeResult tryUpgradeBuckets(ItemStack first, ItemStack second,
                                                  HolderLookup.Provider registries) {
        if (!ModConfigs.enableEnchantedBookBucketUpgrade) {
            return null;
        }
        if (!isEnchantedBookBucket(first) || !isEnchantedBookBucket(second)) {
            return null;
        }
        CompoundTag nbtA = EssenceBucketItem.getBoundExtraNbt(first);
        CompoundTag nbtB = EssenceBucketItem.getBoundExtraNbt(second);
        ItemEnchantments enchsA = extractStoredEnchantments(nbtA, registries);
        ItemEnchantments enchsB = extractStoredEnchantments(nbtB, registries);
        if (enchsA.isEmpty() || enchsB.isEmpty() || !sameEnchantments(enchsA, enchsB)) {
            return null;
        }

        ItemEnchantments.Mutable upgraded = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
        boolean anyUpgraded = false;
        int highestNewLevel = 1;

        for (Object2IntMap.Entry<Holder<Enchantment>> entry : enchsA.entrySet()) {
            Holder<Enchantment> holder = entry.getKey();
            int curLevel = entry.getIntValue();
            int vanillaMax = holder.value().getMaxLevel();
            int effectiveMax = (ModConfigs.allowExceedMaxEnchantmentLevel && vanillaMax > 1)
                    ? Math.min(255, Math.max(vanillaMax, ModConfigs.enchantedBookUpgradeMaxLevel))
                    : vanillaMax;
            int newLevel = curLevel;
            if (curLevel < effectiveMax) {
                newLevel = curLevel + 1;
                anyUpgraded = true;
            }
            upgraded.set(holder, newLevel);
            if (newLevel > highestNewLevel) {
                highestNewLevel = newLevel;
            }
        }

        if (!anyUpgraded) {
            return null;
        }

        ItemStack upgradedBook = new ItemStack(Items.ENCHANTED_BOOK, 1);
        upgradedBook.set(DataComponents.STORED_ENCHANTMENTS, upgraded.toImmutable());
        Tag saved = upgradedBook.saveOptional(registries);
        if (!(saved instanceof CompoundTag compound)) {
            return null;
        }

        ItemStack outBucket = EssenceBucketItem.createBoundItemBucket(ENCHANTED_BOOK_ID, compound);
        return new UpgradeResult(outBucket, highestNewLevel);
    }

    private static boolean sameEnchantments(ItemEnchantments a, ItemEnchantments b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (Object2IntMap.Entry<Holder<Enchantment>> entry : a.entrySet()) {
            if (b.getLevel(entry.getKey()) != entry.getIntValue()) {
                return false;
            }
        }
        return true;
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
            ItemEnchantments stored = target.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
            if (stored.size() < 2) {
                return false;
            }

            List<Object2IntMap.Entry<Holder<Enchantment>>> nonCurses = new ArrayList<>();
            ItemEnchantments.Mutable curses = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
            boolean hasCurses = false;

            for (Object2IntMap.Entry<Holder<Enchantment>> entry : stored.entrySet()) {
                if (entry.getKey().is(EnchantmentTags.CURSE)) {
                    curses.set(entry.getKey(), entry.getIntValue());
                    hasCurses = true;
                } else {
                    nonCurses.add(entry);
                }
            }

            if (nonCurses.isEmpty() || (!hasCurses && nonCurses.size() < 2)) {
                return false;
            }

            if (hasCurses) {
                ItemStack cursedRemainder = new ItemStack(Items.ENCHANTED_BOOK, 1);
                cursedRemainder.set(DataComponents.STORED_ENCHANTMENTS, curses.toImmutable());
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
        ItemEnchantments existing = EnchantmentHelper.getEnchantmentsForCrafting(target);
        if (existing.isEmpty()) {
            return false;
        }

        List<Object2IntMap.Entry<Holder<Enchantment>>> nonCurses = new ArrayList<>();
        ItemEnchantments.Mutable curses = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);

        for (Object2IntMap.Entry<Holder<Enchantment>> entry : existing.entrySet()) {
            if (entry.getKey().is(EnchantmentTags.CURSE)) {
                curses.set(entry.getKey(), entry.getIntValue());
            } else {
                nonCurses.add(entry);
            }
        }

        if (nonCurses.isEmpty()) {
            return false;
        }

        ItemStack disenchanted = target.copyWithCount(1);
        EnchantmentHelper.setEnchantments(disenchanted, curses.toImmutable());
        disenchanted.remove(DataComponents.REPAIR_COST);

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
                                                 List<Object2IntMap.Entry<Holder<Enchantment>>> enchants) {
        int total = enchants.size();
        for (int i = 0; i < total; i++) {
            Object2IntMap.Entry<Holder<Enchantment>> entry = enchants.get(i);
            ItemEnchantments.Mutable single = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
            single.set(entry.getKey(), entry.getIntValue());

            ItemStack book = new ItemStack(Items.ENCHANTED_BOOK, 1);
            book.set(DataComponents.STORED_ENCHANTMENTS, single.toImmutable());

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
