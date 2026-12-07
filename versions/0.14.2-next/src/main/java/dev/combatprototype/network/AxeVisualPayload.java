package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/** Only reports outcomes from the existing native attack and axe defence paths. */
public record AxeVisualPayload(UUID actor, int entityId, ResourceLocation dimension, long token,
        Phase phase, int ticks, float side) implements CustomPacketPayload {
    public enum Phase { READY, PERFECT, BLOCK, HOLD_CONTACT, POWER, END, CHOP }
    public static final Type<AxeVisualPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID,"axe_visual_v1"));
    public static Consumer<AxeVisualPayload> clientReceiver = ignored -> {};
    public static final StreamCodec<RegistryFriendlyByteBuf,AxeVisualPayload> CODEC = StreamCodec.of((b,p) -> {
        b.writeUUID(p.actor); b.writeVarInt(p.entityId); b.writeResourceLocation(p.dimension); b.writeVarLong(p.token);
        b.writeEnum(p.phase); b.writeVarInt(p.ticks); b.writeFloat(p.side);
    }, b -> new AxeVisualPayload(b.readUUID(),b.readVarInt(),b.readResourceLocation(),b.readVarLong(),b.readEnum(Phase.class),b.readVarInt(),b.readFloat()));
    public static void emit(ServerPlayer p,long token,Phase phase,int ticks,Vec3 from) {
        float side=0;
        if(from!=null) { var offset=from.subtract(p.position()).multiply(1,0,1).normalize(); double yaw=Math.toRadians(p.getYRot());
            side=(float)(-Math.cos(yaw)*offset.x-Math.sin(yaw)*offset.z); }
        var packet=new AxeVisualPayload(p.getUUID(),p.getId(),p.level().dimension().location(),token,phase,ticks,side);
        send(p,packet);
        for(var viewer:p.serverLevel().getChunkSource().chunkMap.getPlayers(p.chunkPosition(),false))
            if(viewer!=p && viewer.distanceToSqr(p)<=64*64) send(viewer,packet);
    }
    private static void send(ServerPlayer viewer,AxeVisualPayload packet) {
        if(viewer.connection!=null && viewer.connection.getConnection().channel()!=null && viewer.connection.hasChannel(TYPE))
            PacketDistributor.sendToPlayer(viewer,packet);
    }
    @Override public Type<AxeVisualPayload> type(){return TYPE;}
}
