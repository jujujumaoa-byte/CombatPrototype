package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/** Presentation of one accepted windup; STRIKE means an attack was issued, never evidence of a hit. */
public record MeleeVisualPayload(UUID actor,int entityId,ResourceLocation dimension,long token,Move move,Phase phase,
                                 int phaseTicks) implements CustomPacketPayload {
    public enum Move { JAB, SWORD, HEAVY }
    public enum Phase { SET, STRIKE, CANCEL }
    public static final Type<MeleeVisualPayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID,"melee_pose_v2"));
    public static Consumer<MeleeVisualPayload> clientReceiver=ignored->{};
    public static final StreamCodec<RegistryFriendlyByteBuf,MeleeVisualPayload> CODEC=StreamCodec.of((b,p)->{
        b.writeUUID(p.actor);b.writeVarInt(p.entityId);b.writeResourceLocation(p.dimension);b.writeVarLong(p.token);b.writeEnum(p.move);b.writeEnum(p.phase);b.writeVarInt(p.phaseTicks);
    },b->new MeleeVisualPayload(b.readUUID(),b.readVarInt(),b.readResourceLocation(),b.readVarLong(),b.readEnum(Move.class),b.readEnum(Phase.class),b.readVarInt()));
    public static void emit(ServerPlayer p,long token,Move move,Phase phase){
        emit(p, token, move, phase, 0);
    }
    public static void emit(ServerPlayer p,long token,Move move,Phase phase,int phaseTicks){
        var cue=new MeleeVisualPayload(p.getUUID(),p.getId(),p.level().dimension().location(),token,move,phase,phaseTicks);
        send(p,cue);
        for(var viewer:p.serverLevel().getChunkSource().chunkMap.getPlayers(p.chunkPosition(),false))
            if(viewer!=p && viewer.distanceToSqr(p)<=64*64)send(viewer,cue);
    }
    private static void send(ServerPlayer p,MeleeVisualPayload cue){
        if(p.connection!=null && p.connection.getConnection().channel()!=null && p.connection.hasChannel(TYPE))PacketDistributor.sendToPlayer(p,cue);
    }
    @Override public Type<MeleeVisualPayload> type(){return TYPE;}
}
