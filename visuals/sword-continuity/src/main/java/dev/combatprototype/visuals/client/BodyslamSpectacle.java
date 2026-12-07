package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.combatprototype.client.ClientBodyslamState;
import dev.combatprototype.network.BodyslamStatePayload;
import dev.combatprototype.ultimate.BodyslamTimeline;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import static dev.combatprototype.ultimate.BodyslamTimeline.Branch;
import static dev.combatprototype.ultimate.BodyslamTimeline.Phase;

/** Presentation is keyed by the authoritative cast UUID. Rocks never enter the world entity list. */
@EventBusSubscriber(modid="combatprototype_visuals",value=Dist.CLIENT)
public final class BodyslamSpectacle {
    private static final Map<UUID,Scene> ACTIVE=new HashMap<>();
    private static final RenderType VORTEX=effect("fx_bodyslam_vortex_ribbon"),CRATER=effect("fx_bodyslam_lava_crater"),DUST=effect("fx_slam_dust");
    private static final RenderType BLOCK=RenderType.entityCutout(TextureAtlas.LOCATION_BLOCKS);
    private static MultiBufferSource.BufferSource buffers;
    private static final double TAU=2*Math.PI;
    private static RenderType effect(String n){return RenderType.entityTranslucent(VisualAssets.id("textures/effect/"+n+".png"));}
    static final class Scene {
        final ClientLevel level;
        final UUID actor,target;
        final boolean superThrow;
        double origin,lastAge;
        long seen,landed=-1;
        boolean entranceSound, liveImpact;
        long screenTick=-1;
        Vec3 anchor,actorPos,roof;
        float yaw;
        BlockState floorRock,roofRock;
        long roofAt=-1;
        final java.util.List<Tile> pavement=new java.util.ArrayList<>();
        Scene(ClientLevel level,BodyslamStatePayload p,double age){
            this.level=level;actor=p.caster();target=p.target();superThrow=p.branch()==Branch.SUPER;
            origin=ClientEffects.tick-age;lastAge=age-1;anchor=p.impact();actorPos=p.actorPos();yaw=p.yaw();
        }
        double age(double now){return now-origin;}
        boolean crosses(double next,int beat){return lastAge<beat&&next>=beat;}
        void play(String name,Vec3 at,float gain,float pitch){
            if(!VisualConfig.SOUNDS.get())return;
            var sound=SoundEvent.createVariableRangeEvent(VisualAssets.id("sfx_slam_"+name));
            level.playLocalSound(at.x,at.y,at.z,sound,SoundSource.PLAYERS,gain*VisualConfig.VOLUME.get().floatValue(),pitch,false);
        }
    }
    static Collection<Scene> scenes(){return ACTIVE.values();}
    @SubscribeEvent public static void tick(ClientTickEvent.Post ignored){
        var mc=Minecraft.getInstance();if(mc.level==null){ACTIVE.clear();return;}
        long now=ClientEffects.tick;
        ACTIVE.values().removeIf(s->s.level!=mc.level||now-s.seen>56);
        for(var actor:mc.level.players()){
            var p=ClientBodyslamState.caster(actor);
            if(p==null||p.timing()!=BodyslamTimeline.B||p.branch()==Branch.NONE||p.branch()==Branch.MISS)continue;
            if(p.phase()==Phase.END){
                Scene old=ACTIVE.get(p.cast());if(old!=null&&old.landed<0)ACTIVE.remove(p.cast());
                continue;
            }
            double age=ClientBodyslamState.now()-p.started();
            Scene s=ACTIVE.get(p.cast());
            if(s==null){
                if(p.target().equals(BodyslamStatePayload.NONE))continue;
                s=new Scene(mc.level,p,age);ACTIVE.put(p.cast(),s);
            }
            s.seen=now;s.actorPos=p.actorPos();s.yaw=p.yaw();
            if(s.landed<0)s.anchor=p.impact();
            if((s.crosses(age,0)||s.lastAge==age-1 && now-s.origin<2) && age<2 && !s.entranceSound){s.entranceSound=true;s.play("spots",s.actorPos,.68f,1);}
            if(s.superThrow){
                if(s.crosses(age,30)){
                    s.play("first",p.targetPos(),.80f,1);
                    ImpactFeel.pair(s.actor,s.target,2);
                }
                if(s.crosses(age,33))s.play("roar",s.actorPos,.90f,1);
                if(s.crosses(age,53)){
                    s.play("vortex",s.actorPos,.73f,1);
                    Vec3 from=actor.getEyePosition();
                    var hit=s.level.clip(new ClipContext(from,from.add(0,12,0),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,actor));
                    if(hit.getType()==HitResult.Type.BLOCK){s.roof=hit.getLocation().add(0,-.13,0);s.roofRock=s.level.getBlockState(hit.getBlockPos());s.roofAt=now;}
                }
                if(s.crosses(age,92))s.play("eye",s.actorPos.add(0,actor.getEyeHeight(),0),.82f,1);
                if(s.crosses(age,147))s.play("palm",s.anchor,.70f,1);
            }
            int impact=s.superThrow?115:30;
            if(s.landed<0 && age>=impact && (p.phase()==Phase.IMPACT||p.postureEnds()>0)){
                s.landed=now-Math.max(0,(long)age-impact);
                s.liveImpact=age<=impact+3;
                var hit=s.level.clip(new ClipContext(s.anchor.add(0,.35,0),s.anchor.add(0,-2,0),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,actor));
                if(hit.getType()==HitResult.Type.BLOCK){s.anchor=hit.getLocation();s.floorRock=s.level.getBlockState(hit.getBlockPos());if(s.superThrow)samplePavement(s,actor);}
                if(age<=impact+1)ImpactFeel.pair(s.actor,s.target,s.superThrow?5:2);
            }
            if(s.superThrow && s.landed>=0 && now-s.landed>7 && now-s.landed<50 && (now-s.landed)%3==0){
                double a=(now-s.landed)*2.4;
                s.level.addParticle(ParticleTypes.SMOKE,s.anchor.x+Math.cos(a)*.96,s.anchor.y+.15,s.anchor.z+Math.sin(a)*.96,0,.037,0);
            }
            s.lastAge=Math.max(age,s.lastAge);
        }
    }

    @SubscribeEvent public static void draw(RenderLevelStageEvent e){
        if(e.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES||ACTIVE.isEmpty())return;
        var mc=Minecraft.getInstance();if(mc.level==null)return;
        if(buffers==null)buffers=MultiBufferSource.immediate(new ByteBufferBuilder(196608));
        var pose=e.getPoseStack();Vec3 eye=e.getCamera().getPosition();
        float partial=e.getPartialTick().getGameTimeDeltaPartialTick(false);double now=ClientEffects.tick+partial;
        pose.pushPose();
        try{
            pose.translate(-eye.x,-eye.y,-eye.z);
            for(var s:ACTIVE.values()){
                if(s.level!=mc.level||eye.distanceToSqr(s.anchor)>75*75)continue;
                double t=s.age(now);var actor=s.level.getPlayerByUUID(s.actor);
                Vec3 body=s.actorPos;
                if(actor!=null){
                    var p=ClientBodyslamState.caster(actor);
                    if(p!=null)body=ClientBodyslamState.renderedPosition(p,false,partial);
                }
                if(s.superThrow && t>=53&&t<90)vortex(pose,body,t);
                if(s.roofAt>=0 && now-s.roofAt<14&&s.roofRock!=null)rocks(pose,s.roof,s.roofRock,now-s.roofAt,6,true);
                if(s.landed<0)continue;
                double d=now-s.landed;if(d<0||d>=50)continue;
                if(s.superThrow)crater(pose,s,d);
                if(d<23)dustWave(pose,s.anchor,eye,d,s.superThrow);
                if(s.floorRock!=null&&d<26)rocks(pose,s.anchor,s.floorRock,d,s.superThrow?20:6,false);
            }
            buffers.endBatch();
        }finally{pose.popPose();}
    }
    private static Vec3 radial(Vec3 origin,double a,double r,double h){return origin.add(Math.cos(a)*r,h,Math.sin(a)*r);}
    private static void vortex(PoseStack p,Vec3 base,double t){
        double age=t-53,fade=BodyslamTimeline.smooth(age/3)*(1-BodyslamTimeline.smooth((t-85)/5));
        for(int band=0;band<3;band++){
            boolean inner=band==2;
            int tint=inner?0xFF6849:band==0?0xEBF8FF:0xC69357;
            for(int j=0;j<48;j++){
                double u=j/48.,v=(j+1)/48.;
                Vec3 a=windPoint(base,band,age,u,0),b=windPoint(base,band,age,v,0);
                Vec3 c=windPoint(base,band,age,v,1),d=windPoint(base,band,age,u,1);
                quad(p,VORTEX,a,b,c,d,tint,(int)((inner?208:band==0?192:163)*fade),u,v);
            }
        }
    }
    private static Vec3 windPoint(Vec3 base,int band,double age,double u,double edge){
        boolean inner=band==2;
        double twist=band*2.35+age*.245+u*TAU*(inner?1.32:1.13)+.10*Math.sin(8*u+band);
        double spread=.64+.52*Math.sin(Math.PI*u)+.37*u;
        double width=(inner?1.08:1.38)*(.51+.49*Math.sin(Math.PI*u));
        double r=(inner?.89:1.18)*spread+(edge-.5)*.24;
        double h=-1.30+3.30*u+(edge-.5)*width;
        return radial(base,twist+(edge-.5)*.25,r,h);
    }
    private record Tile(int x,int z,double top){}
    private static void samplePavement(Scene s,net.minecraft.world.entity.Entity actor){
        int cx=(int)Math.floor(s.anchor.x),cz=(int)Math.floor(s.anchor.z);
        for(int x=cx-3;x<=cx+3;x++)for(int z=cz-3;z<=cz+3;z++){
            Vec3 from=new Vec3(x+.5,s.anchor.y+.38,z+.5);
            var hit=s.level.clip(new ClipContext(from,from.add(0,-.92,0),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,actor));
            if(hit.getType()==HitResult.Type.BLOCK)s.pavement.add(new Tile(x,z,hit.getLocation().y));
        }
    }
    private static void crater(PoseStack p,Scene s,double age){
        double size=2.64*(.5+.5*BodyslamTimeline.smooth(age/3));
        int alpha=(int)(248*(1-BodyslamTimeline.smooth((age-31)/19)));
        var out=buffers.getBuffer(CRATER);
        for(var tile:s.pavement){
            double x0=Math.max(tile.x,s.anchor.x-size),x1=Math.min(tile.x+1,s.anchor.x+size);
            double z0=Math.max(tile.z,s.anchor.z-size),z1=Math.min(tile.z+1,s.anchor.z+size);
            if(x1<=x0||z1<=z0)continue;
            for(int i=0;i<4;i++){
                double x=i==1||i==2?x1:x0,z=i>=2?z1:z0;
                vertex(p,out,new Vec3(x,tile.top+.015,z),.5+(x-s.anchor.x)/(2*size),.5+(z-s.anchor.z)/(2*size),0xFFFFFF,alpha);
            }
        }
    }
    private static void dustWave(PoseStack p,Vec3 origin,Vec3 eye,double age,boolean extra){
        var out=buffers.getBuffer(DUST);
        int count=extra?30:12;
        for(int i=0;i<count;i++){
            double delay=(i%4)*.54+(i>=18?2.65:0),t=age-delay;
            if(t<0||t>19)continue;
            double angle=i*2.399963+.052*Math.sin(i*7.);
            double radius=(extra?.44:.24)+(extra?.25:.12)*t*(.88+.18*Math.sin(i))-.0032*t*t;
            double size=(extra?.41:.22)+Math.sqrt(t+.01)*.13;
            Vec3 foot=radial(origin,angle,radius,.035);
            Vec3 facing=eye.subtract(foot);
            Vec3 side=new Vec3(-facing.z,0,facing.x).normalize().scale(size*(1.08+.16*Math.cos(i)));
            Vec3 height=new Vec3(0,size*(.72+.34*Math.sin(i*1.9))+.014*t,0);
            Vec3 base=foot.subtract(height.scale(.12)); // bottom of painted cloud has a soft transparent margin
            int cell=i%4,alpha=(int)((extra?219:153)*Math.min(1,(t+.3)/2.1)*(1-BodyslamTimeline.smooth((t-8)/11)));
            int color=i%3==0?0xCBC9C7:i%3==1?0xF3EFEB:0xDADBDD;
            double u=cell*.25,v=u+.25;
            vertex(p,out,base.subtract(side),u,1,color,alpha);vertex(p,out,base.add(side),v,1,color,alpha);
            vertex(p,out,base.add(side).add(height),v,0,color,alpha);vertex(p,out,base.subtract(side).add(height),u,0,color,alpha);
        }
    }
    private static final int[][] FACES={{0,1,3,2},{5,4,6,7},{4,0,2,6},{1,5,7,3},{2,3,7,6},{4,5,1,0}};
    private static void rocks(PoseStack p,Vec3 at,BlockState state,double t,int count,boolean falling){
        if(state.isAir())return;
        TextureAtlasSprite sprite=Minecraft.getInstance().getBlockRenderer().getBlockModelShaper().getParticleIcon(state);
        VertexConsumer out=buffers.getBuffer(BLOCK);
        for(int i=0;i<count;i++){
            double a=i*2.3999632,r=falling?.12+(i%3)*.09*t:.30+t*(.07+(i%7)*.018);
            double y=falling?-.009*t*t:Math.max(.06,(.17+.025*(i%8))*t-.011*t*t);
            double scale=(falling?.10:.15)+.034*(i%5);
            if(!falling&&t>17)scale*=Math.clamp((26-t)/9,0,1);
            p.pushPose();
            try{
                p.translate(at.x+Math.cos(a)*r,at.y+y+scale*.5,at.z+Math.sin(a)*r);
                p.mulPose(Axis.XP.rotationDegrees((float)(i*25+t*(6+i%7))));
                p.mulPose(Axis.YP.rotationDegrees((float)(i*41+t*(11-i%5))));
                p.scale((float)scale,(float)(scale*(.70+.12*(i%3))),(float)(scale*(.78+.12*(i%4))));
                float u=sprite.getU0(),v=sprite.getV0(),du=(sprite.getU1()-u)*.53f,dv=(sprite.getV1()-v)*.53f;
                u+=du*(i%3)*.35f;v+=dv*(i%4)*.24f;
                for(int face=0;face<6;face++)for(int k=0;k<4;k++){
                    int n=FACES[face][k];Vec3 pos=new Vec3((n&1)-.5,((n>>1)&1)-.5,((n>>2)&1)-.5);
                    int shade=face==4?245:face==5?126:170+face*12;
                    vertex(p,out,pos,u+((k==1||k==2)?du:0),v+(k>=2?dv:0),shade*0x010101,255);
                }
            }finally{p.popPose();}
        }
    }
    private static void quad(PoseStack p,RenderType type,Vec3 a,Vec3 b,Vec3 c,Vec3 d,int rgb,int alpha,double u,double v){
        var out=buffers.getBuffer(type);
        vertex(p,out,a,u,1,rgb,alpha);vertex(p,out,b,v,1,rgb,alpha);vertex(p,out,c,v,0,rgb,alpha);vertex(p,out,d,u,0,rgb,alpha);
    }
    private static void vertex(PoseStack p,VertexConsumer out,Vec3 at,double u,double v,int rgb,int alpha){
        out.addVertex(p.last().pose(),(float)at.x,(float)at.y,(float)at.z).setColor((rgb>>16)&255,(rgb>>8)&255,rgb&255,alpha)
                .setUv((float)u,(float)v).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(0,1,0);
    }
    private BodyslamSpectacle(){}
}
