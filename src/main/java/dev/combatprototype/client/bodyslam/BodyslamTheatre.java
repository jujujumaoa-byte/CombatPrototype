package dev.combatprototype.client.bodyslam;

import dev.combatprototype.network.BodyslamStatePayload;
import dev.combatprototype.ultimate.BodyslamTimeline;
import net.minecraft.util.Mth;

/** The 20 native rig channels are six XYZ rotations followed by the signed forearm bends. */
final class BodyslamTheatre {
    private record Pose(double tick,float[] bones) {}
    private static float[] bones(float chest,float twist,float head,float right,float rLift,float left,float lLift,
                                  float rLeg,float lLeg,float spread,float rElbow,float lElbow){
        return new float[]{chest,twist,0,head,-twist*.4f,0,right,-10,rLift,left,10,lLift,
                rLeg,-3,spread,lLeg,3,-spread,-rElbow,lElbow};
    }
    private static final float[] READY=bones(8,2,-5,-20,8,-18,-8,-12,-8,7,18,20);
    private static final float[] SALUTE=bones(-13,0,-23,-58,108,-56,-108,-27,-21,15,-35,-35);
    private static final float[] WRAP=bones(30,9,8,-82,14,-88,-12,-52,1,11,66,72);
    private static final float[] RECOIL=bones(-17,-5,-30,-87,10,-86,-9,-23,-18,9,65,70);
    private static final float[] BUTT=bones(39,4,29,-77,9,-76,-8,-37,-29,9,75,76);
    private static final float[] THROW=bones(52,37,12,-72,41,-104,-20,-64,-37,12,69,37);
    private static final float[] FLEX=bones(-17,0,-36,-13,92,-13,-92,-20,-20,18,-105,-105);
    private static final float[] PICK=bones(55,-25,19,-91,13,-23,-31,-73,-30,14,24,50);
    private static final float[] TUCK=bones(24,4,-13,-102,14,-105,-12,-79,-75,13,85,88);
    private static final float[] TIGHT=bones(33,-2,-22,-119,8,-119,-8,-93,-90,12,101,100);
    private static final float[] PRESS=bones(37,9,-18,-79,27,-92,-19,-109,-86,28,75,39);
    private static final float[] PALM=bones(56,-31,20,-120,8,-36,-37,-99,-51,18,12,54);
    private static final float[] RISE=bones(-12,14,-8,-29,44,-44,-32,-47,-21,12,52,59);
    private static final float[] LIMP=bones(0,0,1,0,24,0,-22,0,0,8,3,4);
    private static final Pose[] OPEN={new Pose(0,READY),new Pose(4,SALUTE),new Pose(10,SALUTE),new Pose(16,WRAP),
            new Pose(20,RECOIL),new Pose(23,BUTT),new Pose(26,WRAP),new Pose(30,THROW)};
    private static final Pose[] EXTRA={new Pose(30,THROW),new Pose(34,FLEX),new Pose(43,FLEX),new Pose(46,FLEX),
            new Pose(49,PICK),new Pose(53,TUCK),new Pose(87,TUCK),new Pose(93,TUCK),new Pose(97,TIGHT),
            new Pose(115,TIGHT),new Pose(121,PRESS),new Pose(144,PRESS),new Pose(148,PALM),new Pose(154,RISE),new Pose(162,READY)};
    private static final Pose[] SHORT={new Pose(30,THROW),new Pose(33,PRESS),new Pose(40,PRESS),new Pose(44,RISE),new Pose(48,READY)};
    private static final Pose[] VICTIM={new Pose(0,READY),new Pose(16,WRAP),new Pose(23,RECOIL),new Pose(28,LIMP),new Pose(46,LIMP),
            new Pose(52,TUCK),new Pose(92,TUCK),new Pose(98,TIGHT),new Pose(115,TIGHT),new Pose(120,LIMP),new Pose(162,LIMP)};
    private static final Pose[] VICTIM_SHORT={new Pose(0,READY),new Pose(16,WRAP),new Pose(23,RECOIL),new Pose(28,LIMP),new Pose(48,LIMP)};

    static BodyslamRig.Frame actor(BodyslamStatePayload p,double t){
        boolean superThrow=p.branch()==BodyslamTimeline.Branch.SUPER;
        float[] angles=sample(t<=30?OPEN:superThrow?EXTRA:SHORT,t);
        double turn=superThrow?p.timing().spin(t):0;
        float pitch=superThrow?(float)(155*BodyslamTimeline.smooth((t-93)/20)*(1-BodyslamTimeline.smooth((t-115)/5))):0;
        double floor=superThrow?1-BodyslamTimeline.smooth((t-52)/4)+BodyslamTimeline.smooth((t-114)/5):1;
        float weight=(float)(1-BodyslamTimeline.smooth((t-(superThrow?157:44))/(superThrow?5:4)));
        return new BodyslamRig.Frame(p.phase(),angles,weight,(float)turn,pitch,(float)Math.clamp(floor,0,1));
    }
    static BodyslamRig.Frame partner(BodyslamStatePayload p,double t){
        boolean superThrow=p.branch()==BodyslamTimeline.Branch.SUPER;
        return new BodyslamRig.Frame(p.phase(),sample(superThrow?VICTIM:VICTIM_SHORT,t),1,0,0,0);
    }
    static float partnerPitch(boolean superThrow,double t){
        float flat=(float)(90*BodyslamTimeline.smooth((t-23)/5));
        if(!superThrow||t<=46)return flat;
        return (float)(90+88*BodyslamTimeline.smooth((t-46)/6)-88*BodyslamTimeline.smooth((t-115)/5));
    }
    private static float[] sample(Pose[] keys,double t){
        int i=1;while(i<keys.length-1 && t>keys[i].tick)i++;
        Pose a=keys[i-1],b=keys[i];float[] out=new float[20];
        float f=(float)BodyslamTimeline.smooth((t-a.tick)/(b.tick-a.tick));
        for(int j=0;j<out.length;j++)out[j]=Mth.lerp(f,a.bones[j],b.bones[j]);
        return out;
    }
    private BodyslamTheatre(){}
}
