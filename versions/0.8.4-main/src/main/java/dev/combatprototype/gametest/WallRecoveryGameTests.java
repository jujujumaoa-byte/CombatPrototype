package dev.combatprototype.gametest;
import dev.combatprototype.CombatMod;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.ParryDamageHistory;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryTimeline;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
@GameTestHolder(CombatMod.ID) @PrefixGameTestTemplate(false)
public final class WallRecoveryGameTests {
    private static void impact(GameTestHelper h,StageSixPunchCompensationGameTests.Fixture f){
        for(int x=7;x<=10;x++)for(int y=1;y<=4;y++)h.setBlock(new BlockPos(x,y,6),Blocks.STONE);
        f.punch(f.source);f.victim.move(MoverType.SELF,f.victim.getDeltaMovement());
        h.assertTrue(f.victim.getHealth()==85&&StunManager.isStunned(f.victim),"Actual punch/wall damage or control missing: "+f.victim.getHealth());
    }
    @GameTest(template="stage_two_arena",timeoutTicks=20)
    public static void lateParryRemovesOnlyOwnedWallStunAndBothActualHealthLosses(GameTestHelper h){
        try(var f=new StageSixPunchCompensationGameTests.Fixture(h)){
            try{
                impact(h,f);
                var context=ParryDamageHistory.ledger(f.victim).hits().getFirst().context();
                var lease=ParryDamageHistory.recoveryLease(f.victim,context);
                h.assertTrue(lease!=null,"Own recovery lease not linked");
                h.assertTrue(dev.combatprototype.defense.ParryEligibilityHistory.eligibleForRecovery(f.victim,f.probe.serverTick(),context),"Historical eligibility missing for own wall source");
                h.assertTrue(context.qualifiedAtDamage()&&StunManager.recovering(lease,()->ParryManager.eligibleForParry(f.victim)),"Recovery qualification still blocked");
                f.compensate();
                h.assertTrue(f.victim.getHealth()==100,"Owned wall loss not refunded: "+f.victim.getHealth());
                h.assertTrue(!StunManager.isStunned(f.victim)&&ParryManager.timeline(f.victim).state()==ParryTimeline.State.ACTIVE,"Owned wall stun still blocks real recovery");
                h.assertTrue(ParryDamageHistory.ledger(f.victim).hits().stream().allMatch(hit->ParryDamageHistory.ledger(f.victim).isCommitted(hit)),"Wall loss could be claimed twice");
                f.compensate();h.assertTrue(f.victim.getHealth()==100,"Replay changed health");h.succeed();
            }finally{StunManager.cancel(f.victim);}
        }
    }
    @GameTest(template="stage_two_arena",timeoutTicks=20)
    public static void unrelatedOrdinaryStunPreventsBypassAndRemainsIntact(GameTestHelper h){
        try(var f=new StageSixPunchCompensationGameTests.Fixture(h)){
            try{impact(h,f);StunManager.stun(f.victim,80);f.compensate();
                h.assertTrue(f.victim.getHealth()==85&&StunManager.remainingTicks(f.victim)>=80,"Other stun was bypassed/removed");h.succeed();
            }finally{StunManager.cancel(f.victim);}
        }
    }
    @GameTest(template="stage_two_arena",timeoutTicks=20)
    public static void failingProviderLeavesBothLossesAndOwnedControl(GameTestHelper h){
        try(var f=new StageSixPunchCompensationGameTests.Fixture(h)){
            try{impact(h,f);f.parry.provider.failToStart=true;f.compensate();
                h.assertTrue(f.victim.getHealth()==85&&StunManager.isStunned(f.victim),"Failed provider cleared damage or control");h.succeed();
            }finally{StunManager.cancel(f.victim);}
        }
    }
    private WallRecoveryGameTests(){}
    @GameTest(template="stage_two_arena",timeoutTicks=20)
    public static void unrelatedLeaseAlsoBlocksRecoveryAndIsNotCleared(GameTestHelper h){
        try(var f=new StageSixPunchCompensationGameTests.Fixture(h)){
            try{impact(h,f);try(var other=StunManager.holdFor(f.victim,80)){
                f.compensate();h.assertTrue(f.victim.getHealth()==85&&StunManager.remainingTicks(f.victim)>=80,"Other owned control was bypassed");
            }h.succeed();}finally{StunManager.cancel(f.victim);}
        }
    }
    @GameTest(template="stage_two_arena",timeoutTicks=20)
    public static void recoveringScopeDoesNotHideNewSourcesOrLeakAfterException(GameTestHelper h){
        try(var f=new StageSixPunchCompensationGameTests.Fixture(h)){
            try(var own=StunManager.holdFor(f.victim,40)){
                try{
                    StunManager.recovering(own,()->{
                        h.assertTrue(!StunManager.isStunned(f.victim),"Sole owned source not scoped");
                        try(var other=StunManager.holdFor(f.victim,80)){h.assertTrue(StunManager.isStunned(f.victim),"Nested new source hidden");}
                        throw new IllegalArgumentException("expected fixture exception");
                    });
                }catch(IllegalArgumentException expected){}
                h.assertTrue(StunManager.isStunned(f.victim),"Exception leaked recovery eligibility");h.succeed();
            }finally{StunManager.cancel(f.victim);}
        }
    }
    @GameTest(template="stage_two_arena",timeoutTicks=20)
    public static void liveParryOfWallImpactDoesNotLeaveItsNewStun(GameTestHelper h){
        try(var f=new StageSixPunchCompensationGameTests.Fixture(h)){
            try{
                for(int x=7;x<=10;x++)for(int y=1;y<=4;y++)h.setBlock(new BlockPos(x,y,6),Blocks.STONE);
                f.punch(f.source);ParryManager.timeline(f.victim).press(2,ParryManager.clock(f.victim));
                f.victim.move(MoverType.SELF,f.victim.getDeltaMovement());
                h.assertTrue(f.victim.getHealth()==90&&ParryManager.timeline(f.victim).state()==ParryTimeline.State.ACTIVE,"Live wall impact did not parry");
                h.assertTrue(!StunManager.isStunned(f.victim),"Negated wall impact added control");h.succeed();
            }finally{StunManager.cancel(f.victim);}
        }
    }
}
