package dev.combatprototype.finisher;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FinisherTimelineTest {
    @Test void allEightActionsPrecedeTheUniqueFinalDamagePoint(){
        for(int duration:new int[]{36,40,80,200}){
            int previous=0;
            for(int action=0;action<8;action++){int at=FinisherTimeline.at(action,duration);assertTrue(at>previous&&at<duration);previous=at;}
        }
    }
    @Test void badActionCannotCreateANinthSwordHit(){
        assertThrows(IllegalArgumentException.class,()->FinisherTimeline.at(8,36));
        assertThrows(IllegalArgumentException.class,()->FinisherTimeline.at(-1,36));
        assertThrows(IllegalArgumentException.class,()->FinisherTimeline.at(0,35));
    }
}
