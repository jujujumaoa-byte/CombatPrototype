package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record NetworkValidationReplyPayload(long run,int step,boolean passed,int flags,float health,double x,double y,double z,String reason) implements CustomPacketPayload {
    public static final Type<NetworkValidationReplyPayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID,"network_validation_reply"));
    public static final StreamCodec<RegistryFriendlyByteBuf,NetworkValidationReplyPayload> CODEC=StreamCodec.of(
        (b,v)->{b.writeLong(v.run);b.writeInt(v.step);b.writeBoolean(v.passed);b.writeInt(v.flags);b.writeFloat(v.health);b.writeDouble(v.x);b.writeDouble(v.y);b.writeDouble(v.z);b.writeUtf(v.reason,256);},
        b->new NetworkValidationReplyPayload(b.readLong(),b.readInt(),b.readBoolean(),b.readInt(),b.readFloat(),b.readDouble(),b.readDouble(),b.readDouble(),b.readUtf(256)));
    @Override public Type<NetworkValidationReplyPayload> type(){return TYPE;}
}
