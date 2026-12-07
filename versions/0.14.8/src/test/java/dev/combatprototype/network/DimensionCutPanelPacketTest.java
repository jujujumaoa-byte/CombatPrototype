package dev.combatprototype.network;
import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class DimensionCutPanelPacketTest {
    private boolean accepted(byte branch, float panelDamage) {
        var id=new UUID(0,1);
        var packet=new DimensionCutStatePayload(id,1,id,null,id,1,1,DimensionCutStatePayload.CUT_START,branch,
            0,0,0,100,Vec3.ZERO,0,0,6,panelDamage,true,"","test");
        return packet.finite();
    }
    @Test void currentDamageTablesAndHigherEquipmentPanelsReachTheClient() {
        for (float value:new float[]{46,69,92,152}) assertTrue(accepted(DimensionCutStatePayload.NORMAL,value));
        for (float value:new float[]{77,115.5f,154,268}) assertTrue(accepted(DimensionCutStatePayload.PERFECT,value));
        assertTrue(accepted(DimensionCutStatePayload.NONE,0));
        assertFalse(accepted(DimensionCutStatePayload.NONE,92));
        assertFalse(accepted((byte)3,25));
        assertFalse(accepted(DimensionCutStatePayload.NORMAL,Float.NaN));
        assertFalse(accepted(DimensionCutStatePayload.PERFECT,-1));
    }
}
