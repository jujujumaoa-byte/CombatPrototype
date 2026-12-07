package dev.combatprototype.visuals.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class WeaponClipTest {
    private static JsonObject emote(String name) throws IOException {
        Path resource=Path.of("visuals/sword-continuity/src/main/resources/assets/combatprototype_cspr/player_animations",
                "cspr_"+name+".json");
        try(var file=Files.newBufferedReader(resource)) {
            return JsonParser.parseReader(file).getAsJsonObject().getAsJsonObject("emote");
        }
    }
    private static JsonArray moves(String name) throws IOException {
        return emote(name).getAsJsonArray("moves");
    }
    private static JsonObject heldChannels(JsonArray moves, int tick, String bone) {
        var channels = new JsonObject();
        for (var move : moves) {
            var key = move.getAsJsonObject();
            if (key.get("tick").getAsInt() > tick) continue;
            var values = key.getAsJsonObject(bone);
            if (values != null) values.entrySet().forEach(channel -> channels.add(channel.getKey(), channel.getValue()));
        }
        return channels;
    }
    // Right shoulder pivot and child sockets in the canonical CSPR Steve rig (pixels).
    private static Vector3d socket(JsonObject angles, boolean degrees, double y, double z) {
        double units = degrees ? Math.PI / 180 : 1;
        return new Vector3d(0,y,z).rotateX(angles.get("pitch").getAsDouble() * units)
                .rotateY(angles.get("yaw").getAsDouble() * units)
                .rotateZ(angles.get("roll").getAsDouble() * units).add(-5,0,0);
    }
    private static double angle(JsonObject angles,String axis) {
        return Math.toRadians(angles.get(axis).getAsDouble());
    }
    @Test void guardKeepsTheSwordRaisedAndTheAxeOnTheWeaponSide() throws IOException {
        for (String clip:new String[]{"sword_guard","axe_ready","axe_guard","axe_parry"}) {
            var animation=emote(clip);
            var poses=animation.getAsJsonArray("moves");
            var lastKey=poses.get(poses.size()-1).getAsJsonObject();
            boolean sword=clip.equals("sword_guard");
            boolean degrees=animation.get("degrees").getAsBoolean();
            var arm=sword ? heldChannels(poses,animation.get("endTick").getAsInt(),"right_arm")
                    : lastKey.getAsJsonObject("right_arm");
            var hand=socket(arm,degrees,8.5,-1);
            assertTrue(hand.x<0,clip);
            if(sword) {
                var edge=socket(arm,degrees,2.5,-13);
                assertTrue(hand.z<0 && edge.y<hand.y && edge.z<0,clip);
                assertEquals(heldChannels(poses,animation.get("returnTick").getAsInt(),"right_arm"),arm,clip);
            } else {
                assertTrue(hand.x < -5 && hand.z < 0,clip);
                assertTrue(lastKey.getAsJsonObject("right_item").has("pitch"),clip);
                poses.forEach(frame->{
                    assertFalse(frame.getAsJsonObject().has("left_leg"));
                    assertFalse(frame.getAsJsonObject().has("right_leg"));
                });
            }
        }
    }
    private static JsonObject untimed(JsonArray moves, int tick) {
        var frame=moves.get(tick).getAsJsonObject().deepCopy();
        frame.remove("tick");
        frame.remove("easing");
        return frame;
    }

    @Test void prototypePunchClipsHaveMatchingSeamsAndAuthoredTicks() throws IOException {
        for (String family : new String[]{"jab", "jab_return", "heavy"}) {
            var set = emote(family + "_set");
            var strike = emote(family + "_strike");
            int strikeEnd = family.equals("heavy") ? 13 : 8;
            assertFalse(set.get("isLoop").getAsBoolean(), family);
            assertFalse(strike.get("isLoop").getAsBoolean(), family);
            assertEquals(4, set.get("endTick").getAsInt(), family);
            assertEquals(strikeEnd, strike.get("endTick").getAsInt(), family);

            var setKeys = set.getAsJsonArray("moves");
            var strikeKeys = strike.getAsJsonArray("moves");
            assertEquals(untimed(setKeys, 4), untimed(strikeKeys, 0), family);
            if (!family.equals("heavy")) assertEquals(untimed(setKeys, 3), untimed(setKeys, 4), family);
        }
    }

    @Test void ordinarySwordHoldsTheWholePoseThroughTheWaitAndJoins() throws IOException {
        for(String family:new String[]{"sword","sword_return"}){
            var setEmote=emote(family+"_set");
            var set=setEmote.getAsJsonArray("moves");
            var strike=moves(family+"_strike");
            assertFalse(setEmote.get("isLoop").getAsBoolean(),family);
            assertEquals(10,setEmote.get("endTick").getAsInt(),family);
            assertEquals(11,setEmote.get("stopTick").getAsInt(),family);
            assertEquals(11,set.size(),family);
            var contact=untimed(set,6);
            for(int tick=6;tick<=10;tick++)assertEquals(contact,untimed(set,tick),family+" hold T"+tick);
            assertEquals(contact,untimed(strike,0),family+" seam");
            for(var clip:new JsonArray[]{set,strike})for(int tick=0;tick<clip.size();tick++){
                var key=clip.get(tick).getAsJsonObject();
                assertEquals(tick,key.get("tick").getAsInt(),family);
                assertEquals("LINEAR",key.get("easing").getAsString(),family);
                for(String axis:new String[]{"pitch","yaw","roll"}){
                    assertTrue(key.getAsJsonObject("right_item").has(axis),family+" wrist T"+tick);
                    if(tick!=0){
                        var previous=clip.get(tick-1).getAsJsonObject().getAsJsonObject("right_arm");
                        assertTrue(Math.abs(angle(key.getAsJsonObject("right_arm"),axis)-angle(previous,axis))<Math.toRadians(55),family);
                    }
                }
            }
        }
        assertEquals(untimed(moves("sword_strike"),10),untimed(moves("sword_return_set"),0));
        assertEquals(untimed(moves("sword_return_strike"),10),untimed(moves("sword_set"),0));
    }

    private static double axis(JsonArray clip,double time,String bone,String field,double fallback) {
        int from=(int)Math.floor(time), to=Math.min(from+1,clip.size()-1);
        var a=clip.get(from).getAsJsonObject().getAsJsonObject(bone);
        var b=clip.get(to).getAsJsonObject().getAsJsonObject(bone);
        double start=a.has(field)?a.get(field).getAsDouble():fallback;
        double end=b.has(field)?b.get(field).getAsDouble():fallback;
        return start+(end-start)*(time-from);
    }
    private static Matrix4d rotation(Matrix4d matrix, JsonArray clip, double time, String bone) {
        return matrix.rotateZ(Math.toRadians(axis(clip,time,bone,"roll",0)))
            .rotateY(Math.toRadians(axis(clip,time,bone,"yaw",0)))
            .rotateX(Math.toRadians(axis(clip,time,bone,"pitch",0)));
    }
    private static Matrix4d heldSword(JsonArray set,JsonArray strike,double time) {
        JsonArray clip=time<6?set:strike;
        double at=time<6?time:time-6;
        var hand=new Matrix4d().translation(axis(clip,at,"right_arm","x",-5)/16,axis(clip,at,"right_arm","y",2)/16,axis(clip,at,"right_arm","z",0)/16);
        rotation(hand,clip,at,"right_arm").translate(0,.25,0).rotateX(axis(clip,at,"right_arm","bend",0)).translate(0,-.25,0);
        hand.translate(axis(clip,at,"right_item","x",0)/16,-axis(clip,at,"right_item","y",0)/16,axis(clip,at,"right_item","z",0)/16);
        hand.rotateX(-Math.PI/2).rotateY(Math.PI).translate(1./16,2./16,-10./16);
        // Minecraft 1.21.1 netherite_sword → handheld, thirdperson_righthand.
        return rotation(hand,clip,at,"right_item").translate(0,4./16,.5/16).rotateY(-Math.PI/2)
            .rotateZ(Math.toRadians(55)).scale(.85).translate(-.5,-.5,-.5);
    }
    private static Vector3d swordPixel(double u,double v) {
        return new Vector3d(u/16,1-v/16,.5);
    }
    @Test void ordinarySwordCrossesInFrontWithTheLeadingEdge() throws IOException {
        var tip=swordPixel(15.5,.5);
        var grip=swordPixel(4.79522,11.20478);
        for(String family:new String[]{"sword","sword_return"}){
            var set=moves(family+"_set");
            var strike=moves(family+"_strike");
            int side=family.equals("sword")?1:-1;
            var entering=heldSword(set,strike,4.65);
            var leaving=heldSword(set,strike,7.65);
            for(var point:new Vector3d[]{tip,grip}){
                assertTrue(entering.transformPosition(point,new Vector3d()).x*side<0,family);
                assertTrue(leaving.transformPosition(point,new Vector3d()).x*side>0,family);
            }
            assertTrue(Math.abs(heldSword(set,strike,6).transformPosition(tip,new Vector3d()).x)<=.05,family);
            double[] boundaries={4.65,5,6,7,7.65};
            for(int stage=0;stage<boundaries.length-1;stage++){
                double start=boundaries[stage],end=boundaries[stage+1];
                int count=(int)Math.ceil((end-start)*128);
                for(int segment=0;segment<count;segment++){
                    double t0=start+(end-start)*segment/count,t1=start+(end-start)*(segment+1)/count;
                    var a=heldSword(set,strike,t0);
                    var b=heldSword(set,strike,t1);
                    var mid=heldSword(set,strike,(t0+t1)/2);
                    for(var point:new Vector3d[]{tip,grip})assertTrue(a.transformPosition(point,new Vector3d()).z<0,family);
                    var edge=mid.transformDirection(new Vector3d(1,-1,0)).normalize();
                    for(var point:new Vector3d[]{tip,swordPixel(14.5,1.5),swordPixel(11.5,4.5)}){
                        var velocity=b.transformPosition(point,new Vector3d()).sub(a.transformPosition(point,new Vector3d())).normalize();
                        assertTrue(side*velocity.dot(edge)>0,family+" leading edge at T"+t0);
                        for(var frame:new Matrix4d[]{a,mid,b}){
                            var normal=frame.transformDirection(new Vector3d(0,0,1)).normalize();
                            assertTrue(Math.abs(velocity.dot(normal))<=.25,family+" flat-face dot at T"+t0);
                        }
                    }
                }
            }
        }
    }

    @Test void axeContinuesDownAfterContact() throws IOException {
        var chop=moves("axe_chop");
        double previousBend=1;
        for(int t=0;t<=7;t++){
            var key=chop.get(t).getAsJsonObject();
            var arm=key.getAsJsonObject("right_arm");
            double bend=Math.abs(arm.get("bend").getAsDouble());
            assertTrue(bend<=previousBend && arm.get("yaw").getAsDouble()>=0);
            if(t>=4)assertTrue(bend<.02);
            previousBend=bend;
            for(String axis:new String[]{"pitch","yaw","roll"})
                assertTrue(key.getAsJsonObject("right_item").has(axis));
            var torso=key.getAsJsonObject("torso");
            assertTrue(!torso.has("y") || Math.abs(torso.get("y").getAsDouble())<.15);
        }
        var end=chop.get(chop.size()-1).getAsJsonObject();
        for(String bone:new String[]{"right_arm","left_arm","torso","right_item"})
            for(String axis:new String[]{"pitch","yaw","roll"})
                assertEquals(0,end.getAsJsonObject(bone).get(axis).getAsDouble(),.001);
    }
}
