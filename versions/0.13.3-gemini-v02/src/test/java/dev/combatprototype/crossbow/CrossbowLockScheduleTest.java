package dev.combatprototype.crossbow;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

class CrossbowLockScheduleTest {
    private final CrossbowLockSchedule schedule=new CrossbowLockSchedule(100,60,70,10);
    @ParameterizedTest @CsvSource({"-1,0","0,0","59,0","60,0","69,0","70,1","79,1","80,2","89,2","90,3","99,3","100,4","101,4","2147483647,4"})
    void inclusiveThresholdsAndHoldSaturation(int elapsed,int expected) {assertEquals(expected,schedule.opportunities(elapsed));}
    @ParameterizedTest @CsvSource({"-2147483648,1","-1,1","0,1","1,2","2,3","3,4","255,4","2147483647,4"})
    void multishotBoundedWithoutOverflow(int level,int expected){assertEquals(expected,CrossbowLockSchedule.targetLimit(level));}
    @Test void rejectsInvalidSchedules(){
        assertThrows(IllegalArgumentException.class,()->new CrossbowLockSchedule(0,60,70,10));
        assertThrows(IllegalArgumentException.class,()->new CrossbowLockSchedule(100,-1,70,10));
        assertThrows(IllegalArgumentException.class,()->new CrossbowLockSchedule(100,71,70,10));
        assertThrows(IllegalArgumentException.class,()->new CrossbowLockSchedule(100,60,70,0));
    }
    @Test void customIntervalAndFirstLockRespectFullChargeCap(){
        var custom=new CrossbowLockSchedule(95,40,50,15);
        assertEquals(0,custom.opportunities(49));assertEquals(1,custom.opportunities(50));
        assertEquals(3,custom.opportunities(94));assertEquals(4,custom.opportunities(95));
    }
}
