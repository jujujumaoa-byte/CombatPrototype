package dev.combatprototype.crossbow;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class HomingSteeringTest {
    @Test void turnIsBoundedAndSpeedDoesNotAcceleratePastTheCeiling(){
        var next=HomingSteering.turn(0,0,5,10,0,0,3,20);
        assertEquals(3,Math.sqrt(next.x()*next.x()+next.y()*next.y()+next.z()*next.z()),1e-10);
        assertEquals(20,Math.toDegrees(Math.atan2(next.x(),next.z())),1e-10);
        var slow=HomingSteering.turn(0,0,.2,10,0,0,3,20);
        assertEquals(.2,Math.sqrt(slow.x()*slow.x()+slow.z()*slow.z()),1e-10);
    }
    @Test void closeAndOppositeTargetsHaveFiniteUnitDirections(){
        var near=HomingSteering.turn(0,0,3,.1,0,1,3,20);
        assertEquals(.1,near.x()/near.z(),1e-10);
        var opposite=HomingSteering.turn(0,0,3,0,0,-1,3,20);
        assertEquals(Math.cos(Math.toRadians(20)),opposite.z()/3,1e-10);
        assertTrue(Double.isFinite(opposite.x()));
    }
    @Test void invalidAndDegenerateInputsStopGuidance(){
        assertNull(HomingSteering.turn(0,0,0,1,0,0,3,20));
        assertNull(HomingSteering.turn(0,0,1,0,0,0,3,20));
        assertNull(HomingSteering.turn(0,0,1,1,0,0,Double.NaN,20));
        assertNull(HomingSteering.turn(0,0,1,1,0,0,3,181));
        assertNull(HomingSteering.turn(0,0,Double.POSITIVE_INFINITY,1,0,0,3,20));
    }
    @ParameterizedTest @ValueSource(floats={.01f,.1f,.4f,1,1.2345f,2.99f,3,3.15f,20})
    void vanillaFloatSpeedDamageIsTwentyOneRatherThanTwentyOneTimesSpeed(float speed){
        double base=HomingSteering.damageCoefficient(21,speed);
        assertEquals(21,Math.ceil((double)speed*(float)base));
    }
    @Test void arbitraryImpactSpeedsIncludeTheWeaponEnchantmentFloatRoundTrip(){
        var random=new java.util.Random(821);
        for(int i=0;i<10000;i++){
            float speed=.01f+random.nextFloat()*20;
            assertEquals(21,Math.ceil((double)speed*(float)HomingSteering.damageCoefficient(21,speed)),"speed="+speed);
        }
    }
    @Test void badDamageInputsNeverCreateInfiniteDamage(){
        assertEquals(0,HomingSteering.damageCoefficient(21,0));
        assertEquals(0,HomingSteering.damageCoefficient(Double.NaN,3));
        assertEquals(0,HomingSteering.damageCoefficient(21,Float.NaN));
    }
}
