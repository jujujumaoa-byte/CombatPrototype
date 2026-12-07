package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import java.util.function.Consumer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Optional owner-only full and precision-closed milestones. The original required charge packet stays unchanged. */
public record ChargeHudCue(long token,ResourceLocation dimension,long fullAt,int preciseTicks,int holdTicks,long sampledTick) implements CustomPacketPayload {
    public static final Type<ChargeHudCue> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID,"charge_hud_full_v1"));
    public static Consumer<ChargeHudCue> receiver=ignored->{};
    public static final StreamCodec<RegistryFriendlyByteBuf,ChargeHudCue> CODEC=StreamCodec.of((b,p)->{
        b.writeVarLong(p.token);b.writeResourceLocation(p.dimension);b.writeVarLong(p.fullAt);b.writeVarInt(p.preciseTicks);b.writeVarInt(p.holdTicks);b.writeVarLong(p.sampledTick);
    },b->new ChargeHudCue(b.readVarLong(),b.readResourceLocation(),b.readVarLong(),b.readVarInt(),b.readVarInt(),b.readVarLong()));
    @Override public Type<ChargeHudCue> type(){return TYPE;}
}
