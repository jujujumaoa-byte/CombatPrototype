package dev.combatprototype.visuals.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class WeaponClipTest {
    private static JsonArray moves(String name) throws IOException {
        Path resource=Path.of("visuals/sword-continuity/src/main/resources/assets/combatprototype_cspr/player_animations",
                "cspr_"+name+".json");
        try(var file=Files.newBufferedReader(resource)) {
            return JsonParser.parseReader(file).getAsJsonObject().getAsJsonObject("emote").getAsJsonArray("moves");
        }
    }
    // Right shoulder pivot and child sockets in the canonical CSPR Steve rig (pixels).
    private static Vector3d socket(JsonArray moves, int tick, double y, double z) {
        var angles=moves.get(tick).getAsJsonObject().getAsJsonObject("right_arm");
        return new Vector3d(0,y,z).rotateX(angle(angles,"pitch")).rotateY(angle(angles,"yaw"))
                .rotateZ(angle(angles,"roll")).add(-5,0,0);
    }
    private static double angle(JsonObject angles,String axis) {
        return Math.toRadians(angles.get(axis).getAsDouble());
    }
    @Test void raisedGuardKeepsHiltOnWeaponSideAndEdgeAcrossChest() throws IOException {
        for (String clip:new String[]{"sword_guard","axe_ready","axe_guard","axe_parry"}) {
            var poses=moves(clip);
            int hold=poses.size()-1;
            boolean sword=clip.equals("sword_guard");
            var hand=socket(poses,hold,8.5,-1);
            var edge=socket(poses,hold,sword?2.5:4.5,sword?-13:-9);
            assertTrue(hand.x<0 && edge.x>0 && edge.y<hand.y && edge.z<0,clip);
            poses.forEach(frame->{
                assertFalse(frame.getAsJsonObject().has("left_leg"));
                assertFalse(frame.getAsJsonObject().has("right_leg"));
            });
        }
    }
    @Test void fastCutCrossesOnceAndAxeContinuesDownAfterContact() throws IOException {
        var set=moves("sword_set");
        var strike=moves("sword_strike");
        assertEquals(socket(set,6,2.5,-13),socket(strike,0,2.5,-13));
        assertTrue(socket(set,5,2.5,-13).x < socket(strike,0,2.5,-13).x);
        assertTrue(socket(strike,1,2.5,-13).x > 0);
        var chop=moves("axe_chop");
        var raised=socket(chop,0,4.5,-9);
        var contact=socket(chop,1,4.5,-9);
        var dropped=socket(chop,5,4.5,-9);
        assertTrue(raised.x<contact.x && contact.x<dropped.x);
        assertTrue(raised.y<contact.y && contact.y<dropped.y);
    }
}
