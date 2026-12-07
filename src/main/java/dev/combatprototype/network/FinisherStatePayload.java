package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/** Milestones only; item and path occur once at BEGIN. No renderer or four sword entities are supplied. */
public record FinisherStatePayload(int actorId,UUID actorUuid,int targetId,UUID targetUuid,UUID coreUuid,ResourceLocation dimension,
        long token,long started,int duration,int sequence,byte stage,int swordIndex,boolean timeStop,UUID source,
        float panelDamage,float requestedDamage,float healthLoss,ItemStack sword,List<Vec3> path,String reason) implements CustomPacketPayload {
    public static final byte BEGIN=0,PASS_THROUGH=1,SWORDS_APPEAR=2,THRUST=3,SLASH=4,DAMAGE=5,END=6,CANCEL=7,REJECT=8;
    public FinisherStatePayload { sword=sword.copy();path=List.copyOf(path); }
    @Override public ItemStack sword(){return sword.copy();}
    public static final Type<FinisherStatePayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID,"finisher_state"));
    public static final StreamCodec<RegistryFriendlyByteBuf,FinisherStatePayload> CODEC=StreamCodec.of((b,v)->{
        b.writeInt(v.actorId);b.writeUUID(v.actorUuid);b.writeInt(v.targetId);b.writeUUID(v.targetUuid);b.writeUUID(v.coreUuid);b.writeResourceLocation(v.dimension);
        b.writeLong(v.token);b.writeLong(v.started);b.writeVarInt(v.duration);b.writeVarInt(v.sequence);b.writeByte(v.stage);b.writeInt(v.swordIndex);b.writeBoolean(v.timeStop);b.writeUUID(v.source);
        b.writeFloat(v.panelDamage);b.writeFloat(v.requestedDamage);b.writeFloat(v.healthLoss);ItemStack.OPTIONAL_STREAM_CODEC.encode(b,v.sword);
        b.writeVarInt(v.path.size());for(Vec3 p:v.path){b.writeDouble(p.x);b.writeDouble(p.y);b.writeDouble(p.z);}b.writeUtf(v.reason,64);
    },b->{
        int actor=b.readInt();UUID actorUuid=b.readUUID();int target=b.readInt();UUID targetUuid=b.readUUID(),core=b.readUUID();var dim=b.readResourceLocation();
        long token=b.readLong(),started=b.readLong();int duration=b.readVarInt(),sequence=b.readVarInt();byte stage=b.readByte();int swordIndex=b.readInt();boolean stop=b.readBoolean();UUID source=b.readUUID();
        float panel=b.readFloat(),requested=b.readFloat(),loss=b.readFloat();ItemStack sword=ItemStack.OPTIONAL_STREAM_CODEC.decode(b);
        int size=b.readVarInt();if(size<0||size>6)throw new IllegalArgumentException("Finisher path limit");var path=new ArrayList<Vec3>();for(int i=0;i<size;i++)path.add(new Vec3(b.readDouble(),b.readDouble(),b.readDouble()));
        return new FinisherStatePayload(actor,actorUuid,target,targetUuid,core,dim,token,started,duration,sequence,stage,swordIndex,stop,source,panel,requested,loss,sword,path,b.readUtf(64));
    });
    @Override public Type<FinisherStatePayload> type(){return TYPE;}
}
