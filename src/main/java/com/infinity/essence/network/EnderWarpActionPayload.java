package com.infinity.essence.network;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.block.EssenceLiquidBlock;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.data.EssenceWaypointData;
import com.infinity.essence.data.EssenceWaypointData.WaypointEntry;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.UUID;

/**
 * Client -> Server payload for Ender Pearl Essence warp actions (teleport to waypoint or rename waypoint).
 */
public record EnderWarpActionPayload(
        byte action,
        UUID targetId,
        String newName,
        int delta
) implements CustomPacketPayload {

    public static final byte ACTION_TELEPORT = 0;
    public static final byte ACTION_RENAME = 1;
    public static final byte ACTION_MOVE = 2;
    public static final byte ACTION_OPEN = 3;

    private static final UUID NIL_UUID = new UUID(0L, 0L);

    public static final Type<EnderWarpActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(InfinityEssenceMod.MODID, "ender_warp_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, EnderWarpActionPayload> STREAM_CODEC =
            StreamCodec.of(EnderWarpActionPayload::encode, EnderWarpActionPayload::decode);

    public static EnderWarpActionPayload teleport(UUID targetId) {
        return new EnderWarpActionPayload(ACTION_TELEPORT, targetId, "", 0);
    }

    public static EnderWarpActionPayload rename(UUID targetId, String newName) {
        return new EnderWarpActionPayload(ACTION_RENAME, targetId, newName == null ? "" : newName, 0);
    }

    public static EnderWarpActionPayload move(UUID targetId, int delta) {
        return new EnderWarpActionPayload(ACTION_MOVE, targetId, "", delta);
    }

    public static EnderWarpActionPayload requestOpen() {
        return new EnderWarpActionPayload(ACTION_OPEN, NIL_UUID, "", 0);
    }

    private static void encode(RegistryFriendlyByteBuf buf, EnderWarpActionPayload payload) {
        buf.writeByte(payload.action);
        UUIDUtil.STREAM_CODEC.encode(buf, payload.targetId);
        buf.writeUtf(payload.newName, 64);
        buf.writeVarInt(payload.delta);
    }

    private static EnderWarpActionPayload decode(RegistryFriendlyByteBuf buf) {
        byte action = buf.readByte();
        UUID targetId = UUIDUtil.STREAM_CODEC.decode(buf);
        String newName = buf.readUtf(64);
        int delta = buf.readVarInt();
        return new EnderWarpActionPayload(action, targetId, newName, delta);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleOnServer(EnderWarpActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            if (!ModConfigs.enableEnderPearlEssenceEffect) {
                return;
            }
            ServerLevel currentLevel = player.serverLevel();
            EssenceWaypointData data = EssenceWaypointData.get(player.server);

            if (payload.action == ACTION_RENAME) {
                if (data.rename(payload.targetId, payload.newName)) {
                    player.displayClientMessage(
                            Component.translatable("message.infinity_essence.warp_renamed", payload.newName.trim())
                                    .withStyle(ChatFormatting.AQUA),
                            true);
                }
                return;
            }

            if (payload.action == ACTION_MOVE) {
                data.move(payload.targetId, payload.delta);
                return;
            }

            if (payload.action == ACTION_OPEN) {
                EssenceLiquidBlock.openEnderWarpForPlayer(player, false);
                return;
            }

            if (payload.action != ACTION_TELEPORT) {
                return;
            }

            WaypointEntry target = data.getById(payload.targetId);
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
            if (targetLevel == null) {
                data.removeById(target.id());
                player.displayClientMessage(
                        Component.translatable("message.infinity_essence.warp_missing").withStyle(ChatFormatting.RED),
                        true);
                return;
            }

            // Force-load destination chunk briefly to verify the Ender Pearl Essence source still exists
            if (!EssenceWaypointData.isValidEnderPearlSource(targetLevel, target.pos())) {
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

            // Departure particles & sound
            currentLevel.sendParticles(ParticleTypes.PORTAL,
                    player.getX(), player.getY() + 1.0, player.getZ(),
                    28, 0.4, 0.7, 0.4, 0.15);
            currentLevel.playSound(null, player.blockPosition(), SoundEvents.ENDERMAN_TELEPORT,
                    SoundSource.PLAYERS, 0.9f, 1.05f);

            // Prevent immediate re-open at destination!
            EssenceLiquidBlock.markEnderWarpCooldown(player.getUUID(), targetLevel.getGameTime());

            Vec3 dest = findSafeLandingSpot(targetLevel, target.pos());
            player.fallDistance = 0.0f;
            player.teleportTo(targetLevel, dest.x, dest.y, dest.z, player.getYRot(), player.getXRot());

            // Arrival particles & sound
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
    }

    private static Vec3 findSafeLandingSpot(ServerLevel level, BlockPos sourcePos) {
        // Prefer an adjacent dry safe 2-block-tall standing spot beside the Ender Pearl Essence source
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
        // Fallback: directly above the source block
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
