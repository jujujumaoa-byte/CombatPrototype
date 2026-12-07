package dev.combatprototype.network;
import dev.combatprototype.CombatMod;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
/** Server-to-owner only. BEGIN is immediately followed by the exact native velocity packet. */
public record MotionSourcePayload(UUID player,ResourceLocation dimension,long epoch,long source,boolean cancel,double x,double y,double z) implements CustomPacketPayload {
    public static final Type<MotionSourcePayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID,"motion_source"));
    public static final StreamCodec<RegistryFriendlyByteBuf,MotionSourcePayload> CODEC=StreamCodec.of(
        (b,v)->{b.writeUUID(v.player);b.writeResourceLocation(v.dimension);b.writeLong(v.epoch);b.writeLong(v.source);b.writeBoolean(v.cancel);b.writeDouble(v.x);b.writeDouble(v.y);b.writeDouble(v.z);},
        b->new MotionSourcePayload(b.readUUID(),b.readResourceLocation(),b.readLong(),b.readLong(),b.readBoolean(),b.readDouble(),b.readDouble(),b.readDouble()));
    @Override public Type<MotionSourcePayload> type(){return TYPE;}
}
