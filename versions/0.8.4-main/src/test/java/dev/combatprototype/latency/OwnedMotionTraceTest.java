package dev.combatprototype.latency;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class OwnedMotionTraceTest {
    private static OwnedMotionTrace.Vector v(double x,double y,double z){return new OwnedMotionTrace.Vector(x,y,z);}
    @Test void exactSourceRestoresOnlyItsCounterfactualVelocity(){
        var t=new OwnedMotionTrace();t.begin(1,2,v(.1,-.2,.3),v(3,.4,0));assertEquals(v(.1,-.2,.3),t.cancel(1,2,v(3,.4,0)));assertNull(t.cancel(1,2,v(3,.4,0)));
    }
    @Test void severalFramesPreserveInputAndGravityInsteadOfSubtractingTheOriginalImpulse(){
        var t=new OwnedMotionTrace();var actual=v(3,.4,0);var base=v(.1,0,.2);t.begin(7,1,base,actual);
        for(int i=0;i<20;i++){
            var input=v(.03,0,.02);var next=actual.add(input);t.affine(actual,next,v(1,1,1),input);actual=next;base=base.add(input);
            var scale=v(.546,.98,.546);var gravity=v(0,-.0784,0);next=actual.multiply(scale).add(gravity);t.affine(actual,next,scale,gravity);actual=next;base=base.multiply(scale).add(gravity);
        }
        assertTrue(OwnedMotionTrace.same(base,t.cancel(7,1,actual)));
    }
    @Test void jumpOverwritesOnlyVerticalOwnershipAndKeepsItsNewHeight(){
        var t=new OwnedMotionTrace();t.begin(1,1,v(.2,-.1,.1),v(3,.4,0));t.affine(v(3,.4,0),v(3,.42,0),v(1,0,1),v(0,.42,0));assertEquals(v(.2,.42,.1),t.cancel(1,1,v(3,.42,0)));
    }
    @Test void laterAdditivePushSurvives(){
        var t=new OwnedMotionTrace();t.begin(1,1,v(0,0,0),v(3,.4,0));t.affine(v(3,.4,0),v(3.6,.6,-.4),v(1,1,1),v(.6,.2,-.4));assertTrue(OwnedMotionTrace.same(v(.6,.2,-.4),t.cancel(1,1,v(3.6,.6,-.4))));
    }
    @Test void replacementPacketOwnsItsVelocityAndOldCancellationDoesNotTouchIt(){
        var t=new OwnedMotionTrace();t.begin(1,1,v(0,0,0),v(3,.4,0));t.begin(1,2,v(2,.1,0),v(-3,.4,0));assertNull(t.cancel(1,1,v(-3,.4,0)));assertTrue(t.active());assertEquals(v(2,.1,0),t.cancel(1,2,v(-3,.4,0)));
    }
    @Test void unknownSameValueWriteStillInvalidatesOwnership(){
        var t=new OwnedMotionTrace();t.begin(1,1,v(0,0,0),v(3,.4,0));t.foreignWrite();assertNull(t.cancel(1,1,v(3,.4,0)));
    }
    @Test void wrongEpochAndIdCannotConsumeCurrentProof(){
        var t=new OwnedMotionTrace();t.begin(5,6,v(1,2,3),v(4,5,6));assertNull(t.cancel(4,6,v(4,5,6)));assertNull(t.cancel(5,7,v(4,5,6)));assertTrue(t.active());assertEquals(v(1,2,3),t.cancel(5,6,v(4,5,6)));
    }
    @Test void unobservedDriftAndIncorrectTransformFailClosed(){
        var t=new OwnedMotionTrace();t.begin(1,1,v(0,0,0),v(3,0,0));assertNull(t.cancel(1,1,v(3.1,0,0)));assertFalse(t.active());
        t.begin(1,2,v(0,0,0),v(3,0,0));t.affine(v(3,0,0),v(2,0,0),v(.5,1,1),v(0,0,0));assertFalse(t.active());
    }
    @Test void nativeSmallVelocityThresholdIsAppliedToBothPathsIndependently(){
        var t=new OwnedMotionTrace();t.begin(1,1,v(.1,.001,0),v(.001,.004,0));t.threshold(v(.001,.004,0),v(0,.004,0));assertEquals(v(.1,0,0),t.cancel(1,1,v(0,.004,0)));
    }
    @Test void collisionsZeroOnlyTheBlockedAxes(){
        var t=new OwnedMotionTrace();t.begin(1,1,v(.1,.2,.3),v(3,.4,.6));t.affine(v(3,.4,.6),v(0,.4,.6),v(0,1,1),v(0,0,0));assertEquals(v(0,.2,.3),t.cancel(1,1,v(0,.4,.6)));
    }
    @Test void nonFiniteBeginningsAndArithmeticOverflowNeverCreateCorrections(){
        var t=new OwnedMotionTrace();t.begin(1,1,v(Double.NaN,0,0),v(3,0,0));assertFalse(t.active());
        t.begin(1,1,v(Double.MAX_VALUE,0,0),v(3,0,0));t.affine(v(3,0,0),v(6,0,0),v(2,1,1),v(0,0,0));assertFalse(t.active());
    }
}
