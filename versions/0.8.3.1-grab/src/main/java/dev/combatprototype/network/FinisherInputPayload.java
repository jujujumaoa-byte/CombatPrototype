package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** One independent actual back-key press, never client-chosen damage/coordinates/target. */
public record FinisherInputPayload(long sequence,byte action,long clockEpoch,long clientTick) implements CustomPacketPayload {
    public static final byte PRESS=0,CANCEL=1;
    public static final Type<FinisherInputPayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID,"finisher_input"));
    public static final StreamCodec<RegistryFriendlyByteBuf,FinisherInputPayload> CODEC=StreamCodec.of(
            (b,v)->{b.writeLong(v.sequence);b.writeByte(v.action);b.writeLong(v.clockEpoch);b.writeLong(v.clientTick);},
            b->new FinisherInputPayload(b.readLong(),b.readByte(),b.readLong(),b.readLong()));
    @Override public Type<FinisherInputPayload> type(){return TYPE;}
}
