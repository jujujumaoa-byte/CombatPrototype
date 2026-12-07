package dev.combatprototype.network;
import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.network.PacketDistributor;
public record TrialPose(java.util.UUID actor,ResourceLocation dimension,long start,int kind) implements CustomPacketPayload {
    public static final int RIB_REACH=4, EYE_WINDUP=5, FIRE_WINDUP=6, FIRE_RELEASE=7, EYE_RELEASE=8;
    public static final Type<TrialPose> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID,"trial_pose"));
    public static final StreamCodec<RegistryFriendlyByteBuf,TrialPose> CODEC=StreamCodec.of((buf,p)->{buf.writeUUID(p.actor);buf.writeResourceLocation(p.dimension);buf.writeLong(p.start);buf.writeByte(p.kind);},buf->new TrialPose(buf.readUUID(),buf.readResourceLocation(),buf.readLong(),buf.readByte()));
    public static java.util.function.Consumer<TrialPose> receiver=ignored->{};
    public static void send(LivingEntity actor,int kind){
        var packet=new TrialPose(actor.getUUID(),actor.level().dimension().location(),actor.level().getGameTime(),kind);
        for(var viewer:((net.minecraft.server.level.ServerLevel)actor.level()).players())
            if(viewer.distanceToSqr(actor)<128*128 && viewer.connection!=null && viewer.connection.getConnection().channel()!=null && viewer.connection.hasChannel(TYPE)) PacketDistributor.sendToPlayer(viewer,packet);
    }
    public Type<TrialPose> type(){return TYPE;}
}
