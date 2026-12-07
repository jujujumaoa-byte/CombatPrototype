package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.zigythebird.playeranim.api.PlayerAnimationAccess;
import com.zigythebird.playeranimcore.bones.PlayerAnimBone;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.WeakHashMap;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.HumanoidArm;

public final class WeaponElbow {
    private static final float JOINT=4f/16;
    public record Scope(PlayerModel<?> model,IdentityHashMap<ModelPart,Float> parts,boolean slim){}
    private static Scope active;
    private static final WeakHashMap<ModelPart.Cube,List<Point>> meshes=new WeakHashMap<>();
    private static final WeakHashMap<PlayerModel<?>,PlayerModel<AbstractClientPlayer>> players=new WeakHashMap<>();
    private static final WeakHashMap<HumanoidModel<?>,HumanoidModel<?>> armorModels=new WeakHashMap<>();
    public static HumanoidModel<?> armorModel(HumanoidModel<?> original,net.minecraft.world.entity.EquipmentSlot slot){
        if(active==null || !original.getClass().getName().equals("com.huaxiaosheng.spapacks.client.RigArmorModel"))return original;
        return armorModels.computeIfAbsent(original,key->{
            boolean inner=slot==net.minecraft.world.entity.EquipmentSlot.LEGS;
            var location=active.slim?(inner?net.minecraft.client.model.geom.ModelLayers.PLAYER_SLIM_INNER_ARMOR:net.minecraft.client.model.geom.ModelLayers.PLAYER_SLIM_OUTER_ARMOR):
                    (inner?net.minecraft.client.model.geom.ModelLayers.PLAYER_INNER_ARMOR:net.minecraft.client.model.geom.ModelLayers.PLAYER_OUTER_ARMOR);
            return new net.minecraft.client.model.HumanoidArmorModel<>(net.minecraft.client.Minecraft.getInstance().getEntityModels().bakeLayer(location));
        });
    }
    private static boolean authored(AbstractClientPlayer actor){
        var axe=CsprAxe.posePhase(actor);
        return CsprMelee.authoredSword(actor) || axe!=null && (VisualConfig.AXE_SWING.get()==VisualConfig.Swing.V2 || axe!=dev.combatprototype.network.AxeVisualPayload.Phase.CHOP) || SwordGuardPose.owns(actor);
    }
    public static PlayerModel<AbstractClientPlayer> renderModel(AbstractClientPlayer actor,PlayerModel<AbstractClientPlayer> original){
        if(!original.getClass().getName().equals("com.huaxiaosheng.spapacks.client.RigPlayerModel")||!authored(actor))return original;
        return players.computeIfAbsent(original,key->{boolean slim=actor.getSkin().model()==net.minecraft.client.resources.PlayerSkin.Model.SLIM;
            return new PlayerModel<>(net.minecraft.client.Minecraft.getInstance().getEntityModels().bakeLayer(slim?net.minecraft.client.model.geom.ModelLayers.PLAYER_SLIM:net.minecraft.client.model.geom.ModelLayers.PLAYER),slim);});
    }
    public static Scope begin(AbstractClientPlayer actor,PlayerModel<?> model){
        var previous=active;
        active=null;
        if(authored(actor)){
            var manager=PlayerAnimationAccess.getPlayerAnimManager(actor);
            var right=manager.get3DTransform(new PlayerAnimBone("right_arm")).bend;
            var left=-manager.get3DTransform(new PlayerAnimBone("left_arm")).bend;
                var parts=new IdentityHashMap<ModelPart,Float>();
                parts.put(model.rightArm,right);parts.put(model.rightSleeve,right);
                parts.put(model.leftArm,left);parts.put(model.leftSleeve,left);
                active=new Scope(model,parts,actor.getSkin().model()==net.minecraft.client.resources.PlayerSkin.Model.SLIM);
        }
        return previous;
    }
    public static void restore(Scope previous){active=previous;}
    public static void armor(HumanoidModel<?> source,HumanoidModel<?> target){
        if(active!=null && source==active.model){active.parts.put(target.rightArm,active.parts.get(source.rightArm));active.parts.put(target.leftArm,active.parts.get(source.leftArm));}
    }
    public static void hand(HumanoidModel<?> model,HumanoidArm arm,PoseStack stack){
        if(active==null || active.model!=model)return;
        float angle=active.parts.get(arm==HumanoidArm.RIGHT?model.rightArm:model.leftArm);
        stack.translate(0,JOINT,0);stack.mulPose(Axis.XP.rotation(angle));stack.translate(0,-JOINT,0);
    }
    private record Point(float x,float y,float z,float u,float v,float nx,float ny,float nz){
        Point lerp(Point other,float fraction){return new Point(x+(other.x-x)*fraction,JOINT,z+(other.z-z)*fraction,u+(other.u-u)*fraction,v+(other.v-v)*fraction,nx,ny,nz);}
    }
    private static List<Point> half(List<Point> face,boolean upper){
        var result=new ArrayList<Point>();
        var prev=face.getLast();
        for(var point:face){
            boolean inside=upper?point.y<=JOINT:point.y>=JOINT, wasInside=upper?prev.y<=JOINT:prev.y>=JOINT;
            if(inside!=wasInside && point.y!=JOINT && prev.y!=JOINT)result.add(prev.lerp(point,(JOINT-prev.y)/(point.y-prev.y)));
            if(inside)result.add(point);
            prev=point;
        }
        return result;
    }
    private static List<Point> mesh(ModelPart.Cube cube){
        var points=new ArrayList<Point>();
        cube.compile(new PoseStack().last(),new VertexConsumer(){
            public void addVertex(float x,float y,float z,int color,float u,float v,int overlay,int light,float nx,float ny,float nz){points.add(new Point(x,y,z,u,v,nx,ny,nz));}
            public VertexConsumer addVertex(float x,float y,float z){throw new IllegalStateException();}
            public VertexConsumer setUv(float u,float v){return this;}
            public VertexConsumer setColor(int red,int green,int blue,int alpha){return this;}
            public VertexConsumer setUv1(int u,int v){return this;}
            public VertexConsumer setUv2(int u,int v){return this;}
            public VertexConsumer setNormal(float x,float y,float z){return this;}
        },0,0,-1);
        var result=new ArrayList<Point>();
        for(int index=0;index<points.size();index+=4){
            var face=points.subList(index,index+4);
            if(face.stream().noneMatch(p->p.y<JOINT)||face.stream().noneMatch(p->p.y>JOINT)){result.addAll(face);continue;}
            for(boolean upper:new boolean[]{true,false}){
                var split=half(face,upper);if(split.size()==4){result.addAll(split);continue;}
                for(int corner=1;corner+1<split.size();corner++)result.addAll(List.of(split.getFirst(),split.get(corner),split.get(corner+1),split.get(corner+1)));
            }
        }
        return result;
    }
    public static boolean draw(ModelPart part,ModelPart.Cube cube,PoseStack.Pose pose,VertexConsumer out,int light,int overlay,int color){
        if(active==null)return false;
        Float angle=active.parts.get(part);if(angle==null || Math.abs(angle)<.001)return false;
        float sin=(float)Math.sin(angle),cos=(float)Math.cos(angle),midSin=(float)Math.sin(angle*.5),midCos=(float)Math.cos(angle*.5);
        for(var p:meshes.computeIfAbsent(cube,WeaponElbow::mesh)){
            float s=p.y<JOINT?0:p.y==JOINT?midSin:sin,c=p.y<JOINT?1:p.y==JOINT?midCos:cos,y=p.y-JOINT;
            out.addVertex(pose,p.x,JOINT+y*c-p.z*s,y*s+p.z*c).setColor(color).setUv(p.u,p.v).setOverlay(overlay).setLight(light).setNormal(pose,p.nx,p.ny*c-p.nz*s,p.ny*s+p.nz*c);
        }
        return true;
    }
    private WeaponElbow(){}
}
