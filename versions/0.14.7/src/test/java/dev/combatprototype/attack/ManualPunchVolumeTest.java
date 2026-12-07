package dev.combatprototype.attack;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class ManualPunchVolumeTest {
    @ParameterizedTest @ValueSource(doubles={0,45,90,135,180,225,270,315})
    void frontVolumeRotatesWithYawWithoutHittingBehindOrAbove(double yaw) {
        var v=new SlashVolume(0,0,0,yaw,3,3,3);
        double a=Math.toRadians(yaw),fx=-Math.sin(a),fz=Math.cos(a),rx=Math.cos(a),rz=Math.sin(a);
        assertTrue(v.intersects(box(fx*2+rx*1.4,1.5,fz*2+rz*1.4,.05)));
        assertFalse(v.intersects(box(-fx,1.5,-fz,.05)));
        assertFalse(v.intersects(box(fx*2,3.2,fz*2,.05)));
        assertFalse(v.intersects(box(fx*4,1.5,fz*4,.05)));
        assertTrue(v.intersects(box(fx*2,1.5,fz*2,.5)));
    }
    private static SlashVolume.Bounds box(double x,double y,double z,double half){return new SlashVolume.Bounds(x-half,y-half,z-half,x+half,y+half,z+half);}
}
