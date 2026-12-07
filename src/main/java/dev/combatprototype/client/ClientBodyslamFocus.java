package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.client.bodyslam.BodyslamRig;
import dev.combatprototype.network.BodyslamFocusPayload;
import dev.combatprototype.ultimate.BodyslamTimeline;
import dev.combatprototype.ultimate.BodyslamTimeline.Branch;
import dev.combatprototype.ultimate.BodyslamTimeline.Phase;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

/** Views a server-authorized scene without moving the viewer or touching the selected camera mode. */
@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class ClientBodyslamFocus {
    private static BodyslamFocusPayload scene;
    private static ClientLevel level;
    private static long received;
    public static java.util.function.BooleanSupplier enabled=()->true;
    public record Shot(Vec3 position, float yaw, float pitch, float roll) {}
    public record FaceSocket(java.util.UUID cast,Vec3 eyes,Vec3 front,Vec3 side,Vec3 actorPos,double clock){}
    public static java.util.function.Function<net.minecraft.client.player.AbstractClientPlayer,FaceSocket> faceSocket=actor->null;
    /** Angle is relative to the caster's initial forward, not to the spinning body. */
    private record Framing(double angle, double distance, double height, double focus, double pair, double roll) {
        Framing to(Framing b, double fraction) {
            double t = BodyslamTimeline.smooth(fraction);
            return new Framing(Mth.lerp(t, angle, b.angle), Mth.lerp(t, distance, b.distance),
                    Mth.lerp(t, height, b.height), Mth.lerp(t, focus, b.focus), Mth.lerp(t, pair, b.pair),
                    Mth.lerp(t, roll, b.roll));
        }
    }
    private static final Framing LOW_WIDE = new Framing(25, 2.61, .28, 1.20, 0, -8);
    private static final Framing LOW_CLOSE = new Framing(26, 1.62, .17, 1.31, 0, -5);
    private static final Framing LUNGE = new Framing(71, 2.70, .99, 1.13, .43, -6);
    private static final Framing HEAD = new Framing(73, 2.28, 1.24, 1.27, .44, 4);
    private static final Framing DOWN = new Framing(97, 2.30, 1.67, .78, .48, -5);
    private static final Framing GROUND = new Framing(83, 2.45, 1.46, .68, .48, -6);
    private static final Framing SHOULDER = new Framing(57, 2.38, .79, 1.44, .43, -9);
    private static final Framing TOSS = new Framing(64, 2.94, .82, 1.24, .46, -6);
    private static final Framing EMBRACE = new Framing(81, 2.74, .95, 1.16, .44, -8);
    private static final Framing SPIN = new Framing(103, 3.10, 1.12, 1.20, .43, -10);
    private static final Framing LANDING = new Framing(88, 2.90, 1.32, .78, .46, -4);

    public static void receive(BodyslamFocusPayload packet) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !mc.level.dimension().location().equals(packet.dimension())
                || !Double.isFinite(packet.origin().lengthSqr()) || !Float.isFinite(packet.yaw())) return;
        if (packet.active()) {
            scene = packet;
            level = mc.level;
            received = level.getGameTime();
        } else if (scene != null && scene.scene().equals(packet.scene())) clear();
    }

    private static BodyslamFocusPayload active(Minecraft mc) {
        if (scene == null || !enabled.getAsBoolean() || mc.player==null || mc.getCameraEntity()!=mc.player) return null;
        if (level != mc.level || mc.player == null || !mc.player.isAlive()
                || level.getGameTime() >= received + Math.max(BodyslamTimeline.A.end(Branch.SUPER),BodyslamTimeline.B.end(Branch.SUPER)) + 12) {
            clear();
            return null;
        }
        var caster=mc.level.getPlayerByUUID(scene.caster());
        if(caster==null)return null;
        var state=ClientBodyslamState.caster(caster);
        if(state==null||!state.cast().equals(scene.scene())||state.branch()==Branch.MISS||state.branch()==Branch.NONE
                ||state.target().equals(dev.combatprototype.network.BodyslamStatePayload.NONE))return null;
        return mc.player==caster||state.target().equals(mc.player.getUUID())?scene:null;
    }

    public static boolean locksTurn(Entity entity) {
        var mc = Minecraft.getInstance();
        if (entity != mc.player && entity != mc.getCameraEntity()) return false;
        return active(mc)!=null;
    }

    public static Shot shot(float partial) {
        var mc = Minecraft.getInstance();
        var shot = active(mc);
        if (shot == null || ClientDimensionCutState.cameraPose(partial) != null) return null;
        var actor = level.getPlayerByUUID(shot.caster());
        if (actor == null || !actor.isAlive()) return null;
        var current = ClientBodyslamState.caster(actor);
        if (current == null || !current.cast().equals(shot.scene()) || current.branch() == Branch.NONE
                || (!BodyslamTimeline.cinematic(current.phase()) && current.phase()!=Phase.RECOVERY)) return null;
        var played = ClientBodyslamState.poseState(current, partial);
        double clock = ClientBodyslamState.motionTime(partial);
        Phase phase = played.branch() == Branch.NONE ? Phase.STARTUP : played.phase();
        double t = (clock - (phase == Phase.STARTUP ? shot.started() : played.phaseStarted()))
                / played.timing().length(played.branch(), phase);
        double age=clock-current.started();
        Framing frame = current.timing()==BodyslamTimeline.B ? theatreFrame(age,current.branch()) : switch (phase) {
            case STARTUP -> LOW_WIDE.to(LOW_CLOSE, t);
            case GRAB -> LOW_CLOSE.to(LUNGE, t);
            case HEAD_STRIKE -> LUNGE.to(HEAD, t / .65);
            case TARGET_DOWN -> HEAD.to(DOWN, t);
            case NORMAL_GROUND_SLAM -> DOWN.to(GROUND, t);
            case SUPER_SHOULDER_CARRY -> DOWN.to(SHOULDER, t / .72);
            case SUPER_TOSS -> SHOULDER.to(TOSS, t / .68);
            case SUPER_ASCEND -> TOSS.to(EMBRACE, t / .65);
            case SUPER_ROTATE -> EMBRACE.to(SPIN, t);
            case SUPER_DIVE -> SPIN.to(LANDING, t);
            case IMPACT -> current.branch() == Branch.SUPER ? LANDING : GROUND;
            default -> null;
        };
        if (frame == null) return null;
        double scale = actor.getScale();
        Vec3 actorPos = phase == Phase.STARTUP ? shot.origin() : ClientBodyslamState.renderedPosition(current, false, partial);
        Vec3 aim = actorPos.add(0, frame.focus * scale, 0);
        Vec3 aimAtCameraHeight = actorPos.add(0, frame.height * scale, 0);
        double distance = frame.distance * scale;
        if (frame.pair > 0) {
            Vec3 partner = ClientBodyslamState.renderedPosition(current, true, partial)
                    .add(ClientBodyslamState.aerialGripOffset(current, partial)).subtract(actorPos);
            // Support a full-range initial pull and a toss above the shoulder without losing either actor.
            Vec3 across = new Vec3(partner.x, 0, partner.z).scale(frame.pair);
            double elevation = switch (phase) {
                case SUPER_SHOULDER_CARRY, SUPER_TOSS, SUPER_ASCEND, SUPER_ROTATE, SUPER_DIVE -> Math.max(0, partner.y) * .45;
                default -> 0;
            };
            aim = aim.add(across).add(0, elevation, 0);
            aimAtCameraHeight = aimAtCameraHeight.add(across).add(0, elevation * .5, 0);
            distance += Math.max(0, partner.horizontalDistance() - 1.4 * scale) * .43;
        }
        Vec3 position = clearShot(aim, desired(aimAtCameraHeight, shot.yaw(), frame.angle, distance), actor);
        if(current.timing()==BodyslamTimeline.B && current.branch()==Branch.SUPER && age>=53 && age<87){
            // Drop the optical axis slightly while preserving the 39-degree physical sightline to the pair.
            aim=aim.add(0,-.105*distance*BodyslamTimeline.smooth((age-55)/12),0);
        }
        if(current.timing()==BodyslamTimeline.B && current.branch()==Branch.SUPER && age>=87 && age<109){
            FaceSocket socket=actor instanceof net.minecraft.client.player.AbstractClientPlayer player?faceSocket.apply(player):null;
            if(socket!=null && socket.cast.equals(current.cast()) && Math.abs(clock-socket.clock)<2){
                Vec3 face=socket.eyes.add(actorPos.subtract(socket.actorPos));
                Vec3 other=ClientBodyslamState.renderedPosition(current,true,partial)
                        .add(ClientBodyslamState.aerialGripOffset(current,partial)).add(0,.90*scale,0);
                Vec3 chosen=null;
                double best=-1;
                // Shoot from the exposed temple. Score the entire line of sight past the partner's chest.
                for(double side:new double[]{1,-1}){
                    for(double wing:new double[]{1.05,1.48}){
                        Vec3 wanted=face.add(socket.front.scale(1.12*scale)).add(socket.side.scale(side*wing*scale));
                        if(clearShot(face,wanted,actor)==null || !safeOutside(wanted,actor,current,partial))continue;
                        Vec3 ray=wanted.subtract(face);
                        double u=Math.clamp(other.subtract(face).dot(ray)/ray.lengthSqr(),.22,1);
                        double separation=face.add(ray.scale(u)).distanceToSqr(other)-.15*(wing-1.05);
                        if(separation>best){best=separation;chosen=wanted;}
                    }
                }
                if(chosen!=null){position=chosen;aim=face.add(0,-.12*scale,0);}
            }
        }
        float roll = (float)frame.roll;
        if (position == null) {
            position = clearShot(aim, desired(aimAtCameraHeight, shot.yaw(), -frame.angle, distance), actor);
            roll = -roll;
        }
        if (position == null) {
            // Try a shorter flank shot before yielding to the ordinary camera in a cramped room.
            position = clearShot(aim, desired(aimAtCameraHeight, shot.yaw(), 87, distance * .59), actor);
            if (position == null) position = clearShot(aim, desired(aimAtCameraHeight, shot.yaw(), -87, distance * .59), actor);
            roll = 0;
        }
        if (position == null) return null;
        double blend=current.branch()==Branch.SUPER?BodyslamTimeline.smooth((age-147)/15):BodyslamTimeline.smooth((age-41)/7);
        if(blend>0 && current.timing()==BodyslamTimeline.B){
            Vec3 eyes=mc.player.getEyePosition(partial),gaze=mc.player.getViewVector(partial);
            boolean front=mc.options.getCameraType().isMirrored();
            Vec3 out=gaze.scale(front?1:-1);
            Vec3 center=actorPos.add(0,1.10*scale,0);
            Vec3 radius=position.subtract(center);
            double theta=Math.atan2(radius.z,radius.x);
            double turn=Math.IEEEremainder(Math.atan2(out.z,out.x)-theta,Math.PI*2);
            double targetRadius=mc.options.getCameraType().isFirstPerson()?1.25:Math.max(1.25,3.7*out.horizontalDistance());
            double length=Mth.lerp(blend,radius.horizontalDistance(),targetRadius);
            double height=Mth.lerp(blend,position.y,eyes.y+(mc.options.getCameraType().isFirstPerson()?0:out.y*3.7));
            Vec3 next=center.add(Math.cos(theta+turn*blend)*length,height-center.y,Math.sin(theta+turn*blend)*length);
            Vec3 anchor=aim.lerp(eyes,blend);
            Vec3 blended=clearShot(anchor,next,actor);
            if(blended!=null && safeOutside(blended,actor,current,partial))position=blended;
            aim=anchor;roll*=(float)(1-blend);
        }
        if(current.timing()==BodyslamTimeline.B && !safeOutside(position,actor,current,partial)){
            Vec3 backup=null;
            for(double flank:new double[]{90,-90,135,-135,45,-45,180,0}){
                Vec3 eye=desired(aim.add(0,.27,0),shot.yaw(),flank,2.3*scale);
                if(safeOutside(eye,actor,current,partial) && clearShot(aim,eye,actor)!=null){backup=eye;break;}
            }
            if(backup==null)return null;
            position=backup;roll=0;
        }
        Vec3 line = aim.subtract(position);
        return new Shot(position, (float)(Mth.atan2(-line.x, line.z) * Mth.RAD_TO_DEG),
                (float)(-Mth.atan2(line.y, line.horizontalDistance()) * Mth.RAD_TO_DEG), roll);
    }

    private static Framing theatreFrame(double t,Branch branch){
        Framing enter=new Framing(18,2.66,.20,1.25,0,-2),grab=new Framing(42,2.30,.55,1.22,.24,0);
        Framing floor=new Framing(75,3.05,.87,.69,.41,-2),flex=new Framing(57,3.00,.64,1.30,0,0);
        Framing low=new Framing(35,2.95,.36,.84,.20,0);
        if(t<16)return enter.to(grab,(t-7)/9);
        if(t<30)return grab.to(floor,(t-22)/8);
        if(branch==Branch.NORMAL)return floor.to(low,(t-31)/8);
        if(t<47)return floor.to(flex,(t-30)/3);
        if(t<53)return flex.to(grab,(t-47)/6);
        if(t<87){
            double rise=BodyslamTimeline.smooth((t-53)/34);
            double distance=1.83+rise*2.08;
            double focus=1.69;
            return new Framing(73,distance,focus-distance*Math.tan(Math.toRadians(39)),focus,.18,0);
        }
        Framing face=new Framing(31,2.32,.67,1.13,.15,0);
        if(t<103)return face;
        if(t<115)return face.to(new Framing(70,3.8,2.15,1.03,.35,1),(t-103)/8);
        return low;
    }

    @SubscribeEvent public static void fov(net.neoforged.neoforge.client.event.ViewportEvent.ComputeFov event){
        var mc=Minecraft.getInstance();var focus=active(mc);if(focus==null)return;
        var actor=level.getPlayerByUUID(focus.caster());var state=ClientBodyslamState.caster(actor);
        if(state==null||state.timing()!=BodyslamTimeline.B)return;
        double t=ClientBodyslamState.motionTime((float)event.getPartialTick())-state.started();
        double fov=t<17?58:t<53?62:t<87?104:t<109?57:67;
        double end=state.timing().end(state.branch()),blend=BodyslamTimeline.smooth((t-end+12)/12);
        double kick=t>=115&&t<122&&state.branch()==Branch.SUPER?7*Math.exp(-(t-115)/2.1)*Math.cos((t-115)*.96):0;
        event.setFOV(Mth.lerp(blend,fov+kick,event.getFOV()));
    }
    private static Vec3 desired(Vec3 center, float yaw, double angle, double distance) {
        double direction = Math.toRadians(yaw - angle);
        return center.add(-Math.sin(direction) * distance, 0, Math.cos(direction) * distance);
    }

    private static boolean safeOutside(Vec3 eye,Entity actor,dev.combatprototype.network.BodyslamStatePayload state,float partial){
        for(boolean target:new boolean[]{false,true}){
            Entity body=target?actor.level().getEntity(state.targetId()):actor;
            if(body==null)continue;
            Vec3 base=ClientBodyslamState.renderedPosition(state,target,partial);
            if(target)base=base.add(ClientBodyslamState.aerialGripOffset(state,partial));
            var volume=body.getBoundingBox().move(base.subtract(body.position())).inflate(.26);
            if(volume.contains(eye) || eye.distanceToSqr(base.add(0,body.getEyeHeight(),0))<.85*.85)return false;
        }
        return true;
    }
    private static Vec3 clearShot(Vec3 aim, Vec3 desired, Entity actor) {
        for (var offset : CAMERA_PROBES) {
            var hit = actor.level().clip(new ClipContext(aim.add(offset), desired.add(offset),
                    ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, actor));
            if (hit.getType() != HitResult.Type.MISS) return null;
        }
        return desired;
    }

    private static final Vec3[] CAMERA_PROBES = {Vec3.ZERO, new Vec3(.09, .08, .09), new Vec3(-.09, .08, -.09),
            new Vec3(.09, -.08, -.09), new Vec3(-.09, -.08, .09)};

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut ignored) { clear(); }
    @SubscribeEvent public static void clone(ClientPlayerNetworkEvent.Clone ignored) { clear(); }
    private static void clear() { scene = null; level = null; }
    private ClientBodyslamFocus() {}
}
