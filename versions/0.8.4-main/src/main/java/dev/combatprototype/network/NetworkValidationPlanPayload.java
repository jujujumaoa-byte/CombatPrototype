package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Optional test coordination; carries no combat authority. */
public record NetworkValidationPlanPayload(long run,int step,int action,int target,int holdTicks,float yaw,float pitch) implements CustomPacketPayload {
    public static final int PUNCH=1,SLASH=2,CROSSBOW=3,USE=4,MOVE=5,SNAPSHOT=6,QUIT=7;
    public static final int LATE_MOVE=8,LATE_ADD=9,LATE_JUMP=10,LATE_FOREIGN=11;
    public static final Type<NetworkValidationPlanPayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID,"network_validation_plan"));
    public static final StreamCodec<RegistryFriendlyByteBuf,NetworkValidationPlanPayload> CODEC=StreamCodec.of(
        (b,v)->{b.writeLong(v.run);b.writeInt(v.step);b.writeInt(v.action);b.writeInt(v.target);b.writeInt(v.holdTicks);b.writeFloat(v.yaw);b.writeFloat(v.pitch);},
        b->new NetworkValidationPlanPayload(b.readLong(),b.readInt(),b.readInt(),b.readInt(),b.readInt(),b.readFloat(),b.readFloat()));
    @Override public Type<NetworkValidationPlanPayload> type(){return TYPE;}
}
