package com.infinity.essence.network;

import com.infinity.essence.block.EssenceLiquidBlock;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.data.EssenceWaypointData;
import com.infinity.essence.data.EssenceWaypointData.WaypointEntry;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

public record EnderWarpActionPacket(
        byte action,
        UUID targetId,
        String newName,
        int delta
) {
    public static final byte ACTION_TELEPORT = 0;
    public static final byte ACTION_RENAME = 1;
    public static final byte ACTION_MOVE = 2;
    public static final byte ACTION_OPEN = 3;

    private static final UUID NIL_UUID = new UUID(0L, 0L);

    public static EnderWarpActionPacket teleport(UUID targetId) {
        return new EnderWarpActionPacket(ACTION_TELEPORT, targetId, "", 0);
    }

    public static EnderWarpActionPacket rename(UUID targetId, String newName) {
        return new EnderWarpActionPacket(ACTION_RENAME, targetId, newName == null ? "" : newName, 0);
    }

    public static EnderWarpActionPacket move(UUID targetId, int delta) {
        return new EnderWarpActionPacket(ACTION_MOVE, targetId, "", delta);
    }

    public static EnderWarpActionPacket requestOpen() {
        return new EnderWarpActionPacket(ACTION_OPEN, NIL_UUID, "", 0);
    }

    public static void encode(EnderWarpActionPacket pkt, FriendlyByteBuf buf) {
        buf.writeByte(pkt.action);
        buf.writeUUID(pkt.targetId);
        buf.writeUtf(pkt.newName, 64);
        buf.writeVarInt(pkt.delta);
    }

    public static EnderWarpActionPacket decode(FriendlyByteBuf buf) {
        return new EnderWarpActionPacket(
                buf.readByte(),
                buf.readUUID(),
                buf.readUtf(64),
                buf.readVarInt()
        );
    }

    public static void handle(EnderWarpActionPacket pkt, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null || !ModConfigs.enableEnderPearlEssenceEffect) return;

            ServerLevel currentLevel = player.serverLevel();
            EssenceWaypointData data = EssenceWaypointData.get(player.server);

            if (pkt.action == ACTION_RENAME) {
                if (data.rename(pkt.targetId, pkt.newName)) {
                    player.displayClientMessage(
                            Component.translatable("message.infinity_essence.warp_renamed", pkt.newName.trim())
                                    .withStyle(ChatFormatting.AQUA),
                            true);
                }
                return;
            }

            if (pkt.action == ACTION_MOVE) {
                data.move(pkt.targetId, pkt.delta);
                return;
            }

            if (pkt.action == ACTION_OPEN) {
                EssenceLiquidBlock.openEnderWarpForPlayer(player, false);
                return;
            }

            if (pkt.action != ACTION_TELEPORT) return;

            WaypointEntry target = data.getById(pkt.targetId);
            if (target == null) {
                player.displayClientMessage(
                        Component.translatable("message.infinity_essence.warp_missing").withStyle(ChatFormatting.RED),
                        true);
                return;
            }

            boolean crossDim = !currentLevel.dimension().location().equals(target.dimension());
            if (crossDim && !ModConfigs.enderPearlCrossDimension) {
                player.displayClientMessage(
                        Component.translatable("message.infinity_essence.warp_cross_dim_disabled").withStyle(ChatFormatting.RED),
                        true);
                return;
            }

            ResourceKey<Level> targetKey = ResourceKey.create(Registries.DIMENSION, target.dimension());
            ServerLevel targetLevel = player.server.getLevel(targetKey);
            if (targetLevel == null || !EssenceWaypointData.isValidEnderPearlSource(targetLevel, target.pos())) {
                data.removeById(target.id());
                player.displayClientMessage(
                        Component.translatable("message.infinity_essence.warp_missing").withStyle(ChatFormatting.RED),
                        true);
                return;
            }

            int xpCost = ModConfigs.enderPearlTeleportXpLevels;
            boolean freeCreative = player.isCreative() && ModConfigs.creativeModeFree;
            if (!freeCreative && xpCost > 0) {
                if (player.experienceLevel < xpCost) {
                    player.displayClientMessage(
                            Component.translatable("message.infinity_essence.warp_not_enough_xp", xpCost)
                                    .withStyle(ChatFormatting.RED),
                            true);
                    return;
                }
                player.giveExperienceLevels(-xpCost);
            }

            currentLevel.sendParticles(ParticleTypes.PORTAL,
                    player.getX(), player.getY() + 1.0, player.getZ(),
                    28, 0.4, 0.7, 0.4, 0.15);
            currentLevel.playSound(null, player.blockPosition(), SoundEvents.ENDERMAN_TELEPORT,
                    SoundSource.PLAYERS, 0.9f, 1.05f);

            EssenceLiquidBlock.markEnderWarpCooldown(player.getUUID(), targetLevel.getGameTime());

            Vec3 dest = findSafeLandingSpot(targetLevel, target.pos());
            player.fallDistance = 0.0f;
            player.teleportTo(targetLevel, dest.x, dest.y, dest.z, player.getYRot(), player.getXRot());

            targetLevel.sendParticles(ParticleTypes.PORTAL,
                    dest.x, dest.y + 1.0, dest.z,
                    32, 0.4, 0.7, 0.4, 0.15);
            targetLevel.playSound(null, BlockPos.containing(dest), SoundEvents.ENDERMAN_TELEPORT,
                    SoundSource.PLAYERS, 0.9f, 1.15f);

            player.displayClientMessage(
                    Component.translatable("message.infinity_essence.warp_success", target.name())
                            .withStyle(ChatFormatting.LIGHT_PURPLE),
                    true);
        });
        ctx.setPacketHandled(true);
    }

    private static Vec3 findSafeLandingSpot(ServerLevel level, BlockPos sourcePos) {
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            BlockPos foot = sourcePos.relative(dir);
            if (isSafeFootPos(level, foot)) {
                return new Vec3(foot.getX() + 0.5, foot.getY(), foot.getZ() + 0.5);
            }
            BlockPos footUp = foot.above();
            if (isSafeFootPos(level, footUp)) {
                return new Vec3(footUp.getX() + 0.5, footUp.getY(), footUp.getZ() + 0.5);
            }
        }
        return new Vec3(sourcePos.getX() + 0.5, sourcePos.getY() + 1.05, sourcePos.getZ() + 0.5);
    }

    private static boolean isSafeFootPos(ServerLevel level, BlockPos footPos) {
        BlockPos below = footPos.below();
        if (!level.getBlockState(below).blocksMotion()) {
            return false;
        }
        return !level.getBlockState(footPos).blocksMotion()
                && !level.getBlockState(footPos.above()).blocksMotion()
                && level.getFluidState(footPos).isEmpty();
    }
}
