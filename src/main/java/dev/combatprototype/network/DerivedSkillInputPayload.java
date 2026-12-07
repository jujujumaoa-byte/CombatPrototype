package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record DerivedSkillInputPayload(long sequence, byte binding, byte action) implements CustomPacketPayload {
    public static final byte ATTACK = 0, BACK = 1, SNEAK = 2, DIRECT_ATTACK = 3, DIRECT_BACK = 4,
            MODIFIER = 5, ULTIMATE_SNEAK = 6;
    public static final byte PRESS = 0, RELEASE = 1, CANCEL = 2, COMPLETE = 3;
    public static final Type<DerivedSkillInputPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "derived_skill_input"));
    public static final StreamCodec<RegistryFriendlyByteBuf, DerivedSkillInputPayload> CODEC = StreamCodec.of(
            (b, p) -> { b.writeVarLong(p.sequence); b.writeByte(p.binding); b.writeByte(p.action); },
            b -> new DerivedSkillInputPayload(b.readVarLong(), b.readByte(), b.readByte()));
    @Override public Type<DerivedSkillInputPayload> type() { return TYPE; }
}
