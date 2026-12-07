package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.TimeStopGrabEvent;
import dev.combatprototype.attack.TimeStopGrabManager;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.TimeStopManager;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID) @PrefixGameTestTemplate(false)
public final class GrabPresentationGameTests {
    @GameTest(template="stage_two_arena",batch="grab_revision_normal_time",timeoutTicks=85)
    public static void fiveBlockGrabThawsImmediatelyPullsSafelyAndDealsThreeFormulaHitsOverFiftyTicks(GameTestHelper h) {
        var f=new StageSevenGrabGameTests.Fixture(h,EntityType.ZOMBIE);
        f.target.setPos(f.target.position().add(0,0,2.75));
        var neighbor=EntityType.COW.create(h.getLevel());neighbor.setNoAi(true);neighbor.setNoGravity(true);
        neighbor.setPos(f.player.position().add(-3,0,0));h.getLevel().addFreshEntity(neighbor);
        List<Long> hits=new ArrayList<>(),windups=new ArrayList<>();
        Consumer<TimeStopGrabEvent> listener=e->{if(e.player()==f.player){
            if(e.stage()==TimeStopGrabEvent.Stage.HIT)hits.add(ParryManager.clock(f.player)-e.startedTick());
            if(e.stage()==TimeStopGrabEvent.Stage.WINDUP)windups.add(ParryManager.clock(f.player)-e.startedTick());
        }};
        NeoForge.EVENT_BUS.addListener(listener);
        Runnable cleanup=()->{NeoForge.EVENT_BUS.unregister(listener);neighbor.discard();f.close();};
        try {
            f.startTimeStop();h.assertTrue(EntityFreezeManager.isFrozen(neighbor),"Neighbor was not captured by actual time stop");
            f.doubleTap();
            h.assertTrue(TimeStopGrabManager.isActorActive(f.player),"Five-block target was not grabbed");
            h.assertTrue(!TimeStopManager.isOwnerActive(f.player)&&!EntityFreezeManager.isFrozen(neighbor)&&!EntityFreezeManager.isFrozen(f.target),"Grab did not restore normal entity time immediately");
            h.assertTrue(StunManager.hasControlLease(f.target)&&f.target.getHealth()==100,"Capture needs held stun without an immediate punch");
        }catch(RuntimeException|Error error){cleanup.run();throw error;}
        int neighborTick=neighbor.tickCount;
        f.after(9,()->{
            h.assertTrue(neighbor.tickCount>neighborTick,"Unrelated entity remained frozen during the grab");
            h.assertTrue(f.target.position().distanceTo(f.player.position())<1.6,"Target was not pulled to the left-hand grip");
            h.assertTrue(f.target.getHealth()==100&&StunManager.hasControlLease(f.target),"Lead-in ended control or dealt early damage");
        });
        f.after(15,()->h.assertTrue(f.target.getHealth()==94,"First unsuited grab node did not deal six"));
        f.after(33,()->h.assertTrue(f.target.getHealth()==88&&StunManager.hasControlLease(f.target),"Second six-point hit missing or grab released early"));
        f.after(51,()->{try{
            h.assertTrue(f.target.getHealth()==76,"Three grab nodes did not total the unsuited 24-point formula");
            h.assertTrue(hits.equals(List.of(14L,32L,50L))&&windups.equals(List.of(8L,26L,44L)),"Wrong authoritative schedule: "+hits+" / "+windups);
            h.assertTrue(!TimeStopGrabManager.isActorActive(f.player)&&!StunManager.hasControlLease(f.target)&&StunManager.remainingTicks(f.target)>=59,"Final launch/control handover failed");
            h.succeed();
        }finally{cleanup.run();}});
    }
    @GameTest(template="stage_two_arena",batch="grab_revision_obstruction",timeoutTicks=35)
    public static void wallInsertedDuringPullCancelsWithoutGhostDamageOrPassingThroughIt(GameTestHelper h) {
        var f=new StageSevenGrabGameTests.Fixture(h,EntityType.ZOMBIE);
        f.target.setPos(f.target.position().add(0,0,2.75));f.startTimeStop();f.doubleTap();
        for(int y=1;y<=4;y++)h.getLevel().setBlockAndUpdate(h.absolutePos(new BlockPos(8,y,5)),Blocks.STONE.defaultBlockState());
        f.after(18,()->{try{
            h.assertTrue(f.target.getHealth()==100&&!TimeStopGrabManager.isActorActive(f.player)&&!StunManager.hasControlLease(f.target),"Blocked pull left damage or control");
            h.assertTrue(f.target.getBoundingBox().minZ>=h.absolutePos(new BlockPos(8,1,6)).getZ()-.001,"Pull crossed the real wall");
            h.succeed();
        }finally{f.close();}});
    }
    private GrabPresentationGameTests() {}
}
