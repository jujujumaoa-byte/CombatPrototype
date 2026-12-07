package dev.combatprototype.network;
import dev.combatprototype.CombatMod;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
/** Vanilla does not guarantee that the owner's complete attack attribute is mirrored on the client. */
public record GuideAttributePayload(UUID player,ResourceLocation dimension,double attack,double unarmed,double armor) implements CustomPacketPayload {
 public static final Type<GuideAttributePayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID,"guide_attribute_v2"));
 public static Consumer<GuideAttributePayload> receiver=p->{};
 public static final StreamCodec<RegistryFriendlyByteBuf,GuideAttributePayload> CODEC=StreamCodec.of((b,p)->{b.writeUUID(p.player);b.writeResourceLocation(p.dimension);b.writeDouble(p.attack);b.writeDouble(p.unarmed);b.writeDouble(p.armor);},b->new GuideAttributePayload(b.readUUID(),b.readResourceLocation(),b.readDouble(),b.readDouble(),b.readDouble()));
 @Override public Type<GuideAttributePayload> type(){return TYPE;}
}
