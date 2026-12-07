package dev.combatprototype.visuals;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Server observations only; there is intentionally no client-to-server combat message. */
public record FxPayload(long sequence,long token,int action,int entityId,UUID uuid,ResourceLocation dimension,
                        double x,double y,double z,float yaw,float pitch,int a,int b,int c,float scale,int targetId,UUID targetUuid) implements CustomPacketPayload {
    public static final int CHARGE=0,SLASH=1,PARRY=2,PUNCH_RELEASE=3,HIT=4,WALL=5,BLOCK=6,FREEZE=7,STUN=8;
    public static final int GRAB=9,BREAK_RANKS=10,LOCK=11,MICRO=12,REWARD=13,ARROW=14,
            DIMENSION_CUT_EASTER_EGG=15,PERFECT_STEP=16,SUSANOO_WALL=17,SUSANOO_FIRE=18,FOLLOWUP_SPENT=19,PHASE_JAB=20,CONTACT=21,MAX_ACTION=CONTACT;
    private static final UUID NONE=new UUID(0,0);
    public FxPayload(long sequence,long token,int action,int entityId,UUID uuid,ResourceLocation dimension,double x,double y,double z,float yaw,float pitch,int a,int b,int c,float scale){this(sequence,token,action,entityId,uuid,dimension,x,y,z,yaw,pitch,a,b,c,scale,-1,NONE);}
    public FxPayload withTarget(int id,UUID uuid){return new FxPayload(sequence,token,action,entityId,this.uuid,dimension,x,y,z,yaw,pitch,a,b,c,scale,id,uuid);}
    public static final Type<FxPayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(VisualsMod.ID,"effect"));
    public static final StreamCodec<RegistryFriendlyByteBuf,FxPayload> CODEC=StreamCodec.of(
        (b,v)->{b.writeLong(v.sequence);b.writeLong(v.token);b.writeVarInt(v.action);b.writeVarInt(v.entityId);b.writeUUID(v.uuid);b.writeResourceLocation(v.dimension);b.writeDouble(v.x);b.writeDouble(v.y);b.writeDouble(v.z);b.writeFloat(v.yaw);b.writeFloat(v.pitch);b.writeVarInt(v.a);b.writeVarInt(v.b);b.writeVarInt(v.c);b.writeFloat(v.scale);b.writeVarInt(v.targetId);if(v.targetId>=0)b.writeUUID(v.targetUuid);},
        b->{var p=new FxPayload(b.readLong(),b.readLong(),b.readVarInt(),b.readVarInt(),b.readUUID(),b.readResourceLocation(),b.readDouble(),b.readDouble(),b.readDouble(),b.readFloat(),b.readFloat(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readFloat());int id=b.readVarInt();return p.withTarget(id,id>=0?b.readUUID():NONE);});
    public boolean valid(){return sequence>0&&entityId>=0&&action>=0&&action<=MAX_ACTION&&targetId>=-1&&targetUuid!=null&&Double.isFinite(x)&&Double.isFinite(y)&&Double.isFinite(z)&&Float.isFinite(yaw)&&Float.isFinite(pitch)&&Float.isFinite(scale)&&scale>=0&&scale<=256;}
    @Override public Type<FxPayload> type(){return TYPE;}
}
