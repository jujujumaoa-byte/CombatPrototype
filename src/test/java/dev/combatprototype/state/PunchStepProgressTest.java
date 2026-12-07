package dev.combatprototype.state;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PunchStepProgressTest {
    @Test void pausePreservesEarnedChargeAndFullWindow(){
        for(int before:new int[]{40,59}){
            var progress=new ChargeProgress(60,0);
            assertEquals(before,progress.advance(before));
            progress.pause(before,4);
            for(int i=1;i<=4;i++)assertEquals(before,progress.advance(before+i));
            assertEquals(60,progress.advance(64));assertEquals(64,progress.fullAt());
            progress.advance(70);assertEquals(64,progress.fullAt());
        }
    }
}
