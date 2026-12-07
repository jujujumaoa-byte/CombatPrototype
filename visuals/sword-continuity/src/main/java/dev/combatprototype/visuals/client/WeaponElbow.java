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
    private static final float JOINT=4.3f/16, KNEE=6f/16;
    public record Scope(AbstractClientPlayer actor,PlayerModel<?> model,IdentityHashMap<ModelPart,Float> parts,java.util.Set<ModelPart> legs,java.util.Set<ModelPart> fingers,boolean slim){}
    private static Scope active;
    private static final WeakHashMap<ModelPart.Cube,List<Panel>> meshes=new WeakHashMap<>();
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
        var pose = visibleLegacyPose(actor, net.minecraft.client.Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false));
        boolean articulated = pose != null && VisualConfig.ANIMATIONS.get() && VisualAssets.clips.get(pose.animation()) != null
                && VisualAssets.clips.get(pose.animation()).bones.containsKey("body");
        return articulated || RepresentativePose.usesModel(actor) || dev.combatprototype.visuals.domain.DomainPresentation.sign(actor,0)!=null || CsprMelee.authoredSword(actor) || axe!=null && (VisualConfig.AXE_SWING.get()==VisualConfig.Swing.V2 || axe!=dev.combatprototype.network.AxeVisualPayload.Phase.CHOP) || SwordGuardPose.owns(actor);
    }
    private static ClientEffects.Pose visibleLegacyPose(AbstractClientPlayer actor, float partial) {
        if (!VisualAssets.ready) return null;
        var id = actor.getUUID();
        var sword = ClientEffects.swordPose(id, partial);
        if (sword != null && RepresentativePose.suppressesSword(actor, ClientEffects.STATES.get(id).sword.token())) return null;
        var pose = ClientEffects.pose(id, partial);
        return RepresentativePose.suppressesLegacyPose(actor, pose) ? null : pose;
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
            active=new Scope(actor,model,new IdentityHashMap<>(),java.util.Collections.newSetFromMap(new IdentityHashMap<>()),java.util.Collections.newSetFromMap(new IdentityHashMap<>()),actor.getSkin().model()==net.minecraft.client.resources.PlayerSkin.Model.SLIM);
        }
        return previous;
    }
    public static void restore(Scope previous){active=previous;}
    // PAL sets the render fraction during setupAnim, after the renderer scope opens.
    // Sample once on first use so the sleeve, held item and armor share this frame's elbow.
    private static void sampleElbows(){
        if(!active.parts.isEmpty())return;
        var manager=PlayerAnimationAccess.getPlayerAnimManager(active.actor);
        float right=manager.get3DTransform(new PlayerAnimBone("right_arm")).bend;
        float left=-manager.get3DTransform(new PlayerAnimBone("left_arm")).bend;
        float partial=net.minecraft.client.Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        var pose=visibleLegacyPose(active.actor,partial);
        var clip=pose==null?null:VisualAssets.clips.get(pose.animation());
        if(clip!=null && clip.bones.containsKey("body")){
            boolean mirror=!BoundPlayerAnimation.anatomical(pose.animation()) && active.actor.getMainArm()==HumanoidArm.LEFT;
            var r=clip.bone(mirror?"left_arm":"right_arm",pose.seconds());
            var l=clip.bone(mirror?"right_arm":"left_arm",pose.seconds());
            if(r!=null && r.length>6)right=-r[6];
            if(l!=null && l.length>6)left=-l[6];
        }
        var seal=dev.combatprototype.visuals.domain.DomainPresentation.sign(active.actor,partial);
        if(seal!=null && active.actor.getMainHandItem().isEmpty()){
            float flex=-(float)Math.toRadians(seal.garden()?78:90);
            if(!seal.garden() && seal.weight()>.50f){
                active.fingers.add(active.model.rightArm);active.fingers.add(active.model.rightSleeve);
            }
            boolean mainRight=active.actor.getMainArm()==HumanoidArm.RIGHT;
            if(!seal.garden() || mainRight || active.actor.getOffhandItem().isEmpty())right=net.minecraft.util.Mth.lerp(seal.weight(),right,flex);
            if(seal.garden() && (!mainRight || active.actor.getOffhandItem().isEmpty()))left=net.minecraft.util.Mth.lerp(seal.weight(),left,flex);
        }
        float[] locked=ImpactFeel.elbows(active.actor.getUUID(),right,left);
        if(locked!=null){right=locked[0];left=locked[1];}
        float rightKnee=manager.get3DTransform(new PlayerAnimBone("right_leg")).bend;
        float leftKnee=-manager.get3DTransform(new PlayerAnimBone("left_leg")).bend;
        float[] bends = RepresentativePose.blendBends(active.actor, right, left, rightKnee, leftKnee);
        active.parts.put(active.model.rightArm,bends[0]);
        active.parts.put(active.model.rightSleeve,bends[0]);
        active.parts.put(active.model.leftArm,bends[1]);
        active.parts.put(active.model.leftSleeve,bends[1]);
        leg(active.model.rightLeg,bends[2]); leg(active.model.rightPants,bends[2]);
        leg(active.model.leftLeg,bends[3]); leg(active.model.leftPants,bends[3]);
    }
    private static void leg(ModelPart part,float angle) {
        active.parts.put(part,angle);
        active.legs.add(part);
    }

    /** Solve the offhand against the face landmark, using the same elbow hinge as sleeve and item geometry. */
    public static void coverEye(AbstractClientPlayer player,PlayerModel<?> model,float partial){
        if(active==null || active.actor!=player || !VisualConfig.ANIMATIONS.get())return;
        var motion=dev.combatprototype.client.TrialPoseView.motion(player,partial);
        if(motion==null)return;
        double weight=switch(motion.clip()){
            case "amaterasu_cover" -> Math.clamp(motion.seconds()/.125,0,1);
            case "amaterasu_release" -> Math.clamp((.30-motion.seconds())/.16,0,1);
            default -> 0;
        };
        if(weight<=0)return;
        var arm=model.leftArm;
        var sleeve=model.leftSleeve;
        var head=model.head;
        arm.x-=3.15f*weight;arm.z-=1.78f*weight;arm.y-=.70f*weight;
        if(weight>.55){active.fingers.add(arm);active.fingers.add(sleeve);}
        // This point is just outside the lower eye and in front of the face, measured in model pixels.
        var goal=new org.joml.Vector3f(-4.58f,-3.72f,-5.36f)
                .rotate(new org.joml.Quaternionf().rotationZYX(head.zRot,head.yRot,head.xRot))
                .add(head.x-arm.x,head.y-arm.y,head.z-arm.z);
        float upper=4.3f,lower=5.7f,length=net.minecraft.util.Mth.clamp(goal.length(),2f,upper+lower-.01f);
        var heading=new org.joml.Vector3f(goal).normalize();
        var outside=new org.joml.Vector3f(1,.62f,.05f);
        outside.fma(-outside.dot(heading),heading).normalize();
        float along=(upper*upper+length*length-lower*lower)/(2*length);
        var joint=new org.joml.Vector3f(heading).mul(along).fma((float)Math.sqrt(Math.max(0,upper*upper-along*along)),outside);
        var y=new org.joml.Vector3f(joint).normalize();
        var distal=new org.joml.Vector3f(heading).mul(length).sub(joint).normalize();
        float cos=net.minecraft.util.Mth.clamp(y.dot(distal),-1,1);
        var z=new org.joml.Vector3f(y).mul(cos).sub(distal).normalize();
        var x=new org.joml.Vector3f(y).cross(z).normalize();
        var matrix=new org.joml.Matrix3f().setColumn(0,x).setColumn(1,y).setColumn(2,z);
        var rot=new org.joml.Quaternionf().rotationZYX(arm.zRot,arm.yRot,arm.xRot)
                .slerp(new org.joml.Quaternionf().setFromNormalized(matrix),(float)weight).getEulerAnglesZYX(new org.joml.Vector3f());
        arm.setRotation(rot.x,rot.y,rot.z);sleeve.copyFrom(arm);
        sampleElbows();
        float angle=net.minecraft.util.Mth.lerp((float)weight,active.parts.getOrDefault(arm,0f),-(float)Math.acos(cos));
        active.parts.put(arm,angle);active.parts.put(sleeve,angle);
    }
    public static void armor(HumanoidModel<?> source,HumanoidModel<?> target){
        if(active!=null && source==active.model){sampleElbows();active.parts.put(target.rightArm,active.parts.get(source.rightArm));active.parts.put(target.leftArm,active.parts.get(source.leftArm));leg(target.rightLeg,active.parts.get(source.rightLeg));leg(target.leftLeg,active.parts.get(source.leftLeg));}
    }
    public static void hand(HumanoidModel<?> model,HumanoidArm arm,PoseStack stack){
        if(active==null || active.model!=model)return;
        sampleElbows();
        float angle=active.parts.get(arm==HumanoidArm.RIGHT?model.rightArm:model.leftArm);
        stack.translate(0,JOINT,0);stack.mulPose(Axis.XP.rotation(angle));stack.translate(0,-JOINT,0);
    }
    private record Point(float x,float y,float z,float u,float v,float nx,float ny,float nz){
        Point lerp(Point other,float fraction,float joint){return new Point(x+(other.x-x)*fraction,joint,z+(other.z-z)*fraction,u+(other.u-u)*fraction,v+(other.v-v)*fraction,nx,ny,nz);}
    }
    private static List<Point> half(List<Point> face,boolean upper,float joint){
        var result=new ArrayList<Point>();
        var prev=face.getLast();
        for(var point:face){
            boolean inside=upper?point.y<=joint:point.y>=joint, wasInside=upper?prev.y<=joint:prev.y>=joint;
            if(inside!=wasInside && point.y!=joint && prev.y!=joint)result.add(prev.lerp(point,(joint-prev.y)/(point.y-prev.y),joint));
            if(inside)result.add(point);
            prev=point;
        }
        return result;
    }
    private record Panel(List<Point> points,boolean distal){}
    private static List<Panel> mesh(ModelPart.Cube cube,float joint){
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
        var result=new ArrayList<Panel>();
        boolean crosses=points.stream().anyMatch(v->v.y<joint) && points.stream().anyMatch(v->v.y>joint);
        for(int i=0;i+3<points.size();i+=4){
            var face=points.subList(i,i+4);
            if(face.stream().allMatch(v->v.y<joint) || face.stream().allMatch(v->v.y>joint)){
                boolean distal=face.getFirst().y>joint;
                result.add(new Panel(List.copyOf(face),distal));
                if(crosses && Math.abs(face.getFirst().ny)>.95f) {
                    // Copy the end-cap UVs onto the new articulating faces, reversing the face normal.
                    var cap=new ArrayList<Point>();
                    for(var v:face.reversed())cap.add(new Point(v.x,joint,v.z,v.u,v.v,0,-v.ny,0));
                    result.add(new Panel(cap,distal));
                }
            } else {
                for(boolean upper:new boolean[]{true,false}){
                    var panel=half(face,upper,joint);
                    if(panel.size()==4)result.add(new Panel(panel,!upper));
                }
            }
        }
        return result;
    }
    private static final WeakHashMap<ModelPart.Cube,List<Panel>> fingerMeshes=new WeakHashMap<>();
    private static final WeakHashMap<ModelPart.Cube,List<Panel>> signMeshes=new WeakHashMap<>();
    private static List<Panel> fingers(List<Panel> source,float pivot,boolean sign){
        var vertices=source.stream().filter(Panel::distal).flatMap(p->p.points.stream()).toList();
        if(vertices.isEmpty() || source.stream().noneMatch(p->!p.distal))return source;
        float xmin=vertices.getFirst().x,xmax=xmin,ymax=pivot;
        for(var v:vertices){xmin=Math.min(xmin,v.x);xmax=Math.max(xmax,v.x);ymax=Math.max(ymax,v.y);}
        if(xmax-xmin<.00001f || ymax-pivot<.00001f)return source;
        var result=new ArrayList<Panel>();
        for(var panel:source){
            if(!panel.distal){result.add(panel);continue;}
            // A short palm followed by three separated block fingers, with a real opening to the eye behind them.
            for(int group=-1;group<3;group++){
                float cut=pivot+(ymax-pivot)*.57f;
                float x0=group<0?xmin:xmin+(xmax-xmin)*(group/3f+(group==0?0:.043f));
                float x1=group<0?xmax:xmin+(xmax-xmin)*((group+1)/3f-(group==2?0:.043f));
                float y0=group<0?pivot:cut,y1=group<0?cut:ymax-(group==1?0:.027f);
                if(sign && group==0)y1=cut+(ymax-cut)*.25f;
                var poly=new ArrayList<Point>(4);
                for(var v:panel.points)poly.add(new Point(x0+(x1-x0)*(v.x-xmin)/(xmax-xmin),
                        y0+(y1-y0)*(v.y-pivot)/(ymax-pivot),v.z,v.u,v.v,v.nx,v.ny,v.nz));
                result.add(new Panel(poly,true));
            }
        }
        return result;
    }
    public static boolean renderPart(ModelPart part,PoseStack stack,VertexConsumer out,int light,int overlay,
                                     int color,List<ModelPart.Cube> cubes,java.util.Map<String,ModelPart> children){
        if(active==null)return false;
        sampleElbows();
        Float flex=active.parts.get(part);
        if(flex==null || Math.abs(flex)<.001f)return false;
        if(!part.visible)return true;
        float joint=active.legs.contains(part)?KNEE:JOINT;
        stack.pushPose();
        try{
            part.translateAndRotate(stack);
            if(!part.skipDraw){
                for(boolean distal:new boolean[]{false,true}){
                    stack.pushPose();
                    if(distal){stack.translate(0,joint,0);stack.mulPose(Axis.XP.rotation(flex));stack.translate(0,-joint,0);}
                    var pose=stack.last();
                    for(var cube:cubes) {
                        var skin=meshes.computeIfAbsent(cube,key->mesh(key,joint));
                        if(active.fingers.contains(part)){
                            boolean sign=part==active.model.rightArm || part==active.model.rightSleeve;
                            skin=(sign?signMeshes:fingerMeshes).computeIfAbsent(cube,key->fingers(meshes.get(key),joint,sign));
                        }
                        for(var panel:skin){
                        if(panel.distal!=distal)continue;
                        for(var v:panel.points)out.addVertex(pose,v.x,v.y,v.z).setColor(color).setUv(v.u,v.v)
                                .setOverlay(overlay).setLight(light).setNormal(pose,v.nx,v.ny,v.nz);
                    }
                    }
                    stack.popPose();
                }
            }
            for(var child:children.values())child.render(stack,out,light,overlay,color);
        }finally{stack.popPose();}
        return true;
    }
    private WeaponElbow(){}
}
