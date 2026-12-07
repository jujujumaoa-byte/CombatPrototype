package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.attack.PveDamage;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.BuiltinDefenseEffects;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.ParryEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.finisher.FinisherManager;
import dev.combatprototype.finisher.FinisherTimelineEvent;
import dev.combatprototype.network.FinisherInputPayload;
import dev.combatprototype.network.FinisherStatePayload;
import dev.combatprototype.network.ParryInputPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID) @PrefixGameTestTemplate(false)
public final class FinisherGameTests {
    private static final String ARENA="stage_two_arena";
    private static final class Fixture implements AutoCloseable {
        final StageEightPunchGameTests.Fixture base;
        final Mob target;
        final ResourceLocation provider;
        final List<FinisherStatePayload> events=new ArrayList<>();
        final Consumer<FinisherTimelineEvent> observer;
        Fixture(GameTestHelper h){
            base=new StageEightPunchGameTests.Fixture(h);target=base.mob(0,0,2);target.setYRot(180);
            base.player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.IRON_SWORD));
            provider=ResourceLocation.fromNamespaceAndPath(CombatMod.ID,"test/finisher/"+base.player.getUUID());
            ParryEffects.register(provider,new ParryEffects.Provider(){
                public boolean supports(net.minecraft.server.level.ServerPlayer p,ParryOutcome o){return p==base.player;}
                public ParryEffects.RunningEffect start(net.minecraft.server.level.ServerPlayer p,ParryOutcome o){return BuiltinDefenseEffects.activate(p,o);}
            });
            observer=e->{if(e.player()==base.player)events.add(e.data());};NeoForge.EVENT_BUS.addListener(observer);
        }
        void stop(){ParryManager.handle(base.player,new ParryInputPayload(1,ParryInputPayload.PRESS,ParryManager.clock(base.player)));base.player.invulnerableTime=0;base.player.hurt(base.player.damageSources().magic(),5);}
        void phase(GameTestHelper h,Runnable ready){
            ParryManager.handle(base.player,new ParryInputPayload(1,ParryInputPayload.PRESS,ParryManager.clock(base.player)));
            h.runAfterDelay(3,()->{base.player.invulnerableTime=0;base.player.hurt(base.player.damageSources().magic(),5);ready.run();});
        }
        void input(long token){
            FinisherManager.handle(base.player,new FinisherInputPayload(token,FinisherInputPayload.PRESS,0,ParryManager.clock(base.player)));
            FinisherManager.handle(base.player,new FinisherInputPayload(token,FinisherInputPayload.RELEASE,0,ParryManager.clock(base.player)));
        }
        void start(){input(1);input(2);}
        long count(byte stage){return events.stream().filter(e->e.stage()==stage).count();}
        @Override public void close(){FinisherManager.cancel(base.player,"test_cleanup");NeoForge.EVENT_BUS.unregister(observer);ParryEffects.unregister(provider);base.close();}
    }
    private static void near(GameTestHelper h,double actual,double expected,String why){StageEightPunchGameTests.near(h,actual,expected,why);}
    @GameTest(template=ARENA,batch="next_finisher_spare_stop",timeoutTicks=90)
    public static void timeStopFinisherCapsOnlyTheFinalHit(GameTestHelper h) {
        var f = new Fixture(h);
        f.stop();
        checkSparedFinish(h, f);
    }
    @GameTest(template=ARENA,batch="next_finisher_spare_phase",timeoutTicks=90)
    public static void phaseFinisherCapsOnlyTheFinalHit(GameTestHelper h) {
        var f = new Fixture(h);
        f.phase(h, () -> checkSparedFinish(h, f));
    }
    private static void checkSparedFinish(GameTestHelper h, Fixture f) {
        f.target.setHealth(12);
        f.target.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(4);
        f.target.setAbsorptionAmount(4);
        f.start();
        h.runAfterDelay(35, () -> {
            near(h, f.target.getHealth(), 12, "Finisher damaged during a choreography node");
            f.base.player.setShiftKeyDown(true);
        });
        h.runAfterDelay(37, () -> { try {
            near(h, f.target.getHealth(), 1, "Lethal finisher did not stop at one HP");
            near(h, f.target.getAbsorptionAmount(), 0, "Spare bypassed existing absorption");
            h.assertTrue(f.target.isAlive() && f.count(FinisherStatePayload.DAMAGE) == 1
                    && f.count(FinisherStatePayload.END) == 1, "Spared finisher settled more than once");
            h.succeed();
        } finally { f.close(); } });
    }
    @GameTest(template=ARENA,batch="finisher_stop",timeoutTicks=90)
    public static void timeStopEightActionsDoNotDamageUntilOneFinalFortyEight(GameTestHelper h){
        Fixture f=new Fixture(h);f.stop();f.start();
        h.assertTrue(FinisherManager.isActorActive(f.base.player),"Finisher did not start in own time stop");
        h.runAfterDelay(35,()->{near(h,f.target.getHealth(),100,"Presentation milestone dealt damage early");h.assertTrue(f.count(FinisherStatePayload.THRUST)==4&&f.count(FinisherStatePayload.SLASH)==4,"Wrong eight-action count");});
        h.runAfterDelay(37,()->{try{
            near(h,f.target.getHealth(),52,"Final 8*6 normal damage");h.assertTrue(f.count(FinisherStatePayload.DAMAGE)==1&&f.count(FinisherStatePayload.END)==1,"Final damage/end duplicated");
            h.assertTrue(TimeStopManager.isOwnerActive(f.base.player)&&TimeStopManager.snapshot(f.base.player).remainingTicks()<=9,"Existing attack countdown not used");
            h.assertTrue(!StunManager.isStunned(f.target),"Time-stop finisher invented target stun");
            h.assertTrue(f.base.player.getZ()>f.target.getZ()+3,"Autopath did not reach behind facing target");
            f.input(2);f.input(3);f.input(4);h.assertTrue(!FinisherManager.isActorActive(f.base.player),"Same defense admitted a second skill");h.succeed();
        }finally{f.close();}});
    }
    @GameTest(template=ARENA,batch="finisher_absorbed_accent",timeoutTicks=90)
    public static void absorbedFinalHitSignalsOneRealSettlement(GameTestHelper h) {
        var f = new Fixture(h);
        f.target.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(64);
        f.target.setAbsorptionAmount(64);
        f.stop();
        f.start();
        h.runAfterDelay(37, () -> {
            try {
                var hits = f.events.stream().filter(event -> event.stage() == FinisherStatePayload.DAMAGE).toList();
                h.assertTrue(hits.size() == 1 && hits.getFirst().healthLoss() == 0
                        && hits.getFirst().reason().equals("absorption_hit"), "An absorbed strike lost its real hit cue");
                near(h, f.target.getHealth(), 100, "Presentation feedback changed health");
                near(h, f.target.getAbsorptionAmount(), 16, "The finisher must settle exactly once");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template=ARENA,batch="finisher_phase",timeoutTicks=100)
    public static void phaseFinisherHasOneScopedDamageAndTimedOwnedStun(GameTestHelper h){
        Fixture f=new Fixture(h);f.phase(h,()->{
            f.start();h.assertTrue(FinisherManager.isActorActive(f.base.player),"Phase admission was blocked as an ordinary attack");
            near(h,StunManager.remainingTicks(f.target),60,"Phase stun starts at sixty");
            h.assertTrue(!f.target.hurt(f.base.player.damageSources().playerAttack(f.base.player),1),"Finisher opened ordinary phase attacks");
            h.runAfterDelay(37,()->{try{near(h,f.target.getHealth(),76,"Four phase slashes did not settle once for 4*6");h.assertTrue(f.count(FinisherStatePayload.SLASH)==4&&f.count(FinisherStatePayload.THRUST)==0&&f.count(FinisherStatePayload.DAMAGE)==1,"Phase branch did not present four matching slashes and one settlement");h.assertTrue(!FinisherManager.isActorActive(f.base.player)&&StunManager.remainingTicks(f.target)==23,"Timed source did not keep its original deadline");h.succeed();}finally{f.close();}});
        });
    }
    @GameTest(template=ARENA,batch="finisher_phase_expire",timeoutTicks=110)
    public static void naturallyExpiredPhaseDoesNotExtendImmunityOrCancelFinalDamage(GameTestHelper h){
        Fixture f=new Fixture(h);f.phase(h,()->h.runAfterDelay(40,()->{
            f.start();h.assertTrue(FinisherManager.isActorActive(f.base.player),"Late phase finisher refused");
            h.runAfterDelay(21,()->{h.assertTrue(!EvasiveEffects.isPhased(f.base.player),"Finisher extended phase");f.base.player.invulnerableTime=0;h.assertTrue(f.base.player.hurt(f.base.player.damageSources().magic(),1),"Skill left invulnerability after phase ended");});
            h.runAfterDelay(37,()->{try{near(h,f.target.getHealth(),76,"Expired phase did not settle its four-sword branch once");h.assertTrue(f.count(FinisherStatePayload.SLASH)==4&&f.count(FinisherStatePayload.THRUST)==0&&f.count(FinisherStatePayload.DAMAGE)==1,"Expired phase branch cues did not match damage branch");h.succeed();}finally{f.close();}});
        }));
    }
    @GameTest(template=ARENA,batch="finisher_phase_netherite",timeoutTicks=100)
    public static void phaseBranchUsesFourSlashesAndOneFourTimesPanelSettlement(GameTestHelper h){
        Fixture f=new Fixture(h);f.base.player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.NETHERITE_SWORD));
        f.phase(h,()->{f.start();h.runAfterDelay(37,()->{try{
            near(h,f.target.getHealth(),68,"Virtual branch did not use four times panel 8");
            h.assertTrue(f.count(FinisherStatePayload.SLASH)==4&&f.count(FinisherStatePayload.THRUST)==0
                    &&f.events.stream().filter(e->e.stage()==FinisherStatePayload.DAMAGE).count()==1,
                    "Virtual branch actions and settlement diverged");h.succeed();
        }finally{f.close();}});});
    }
    @GameTest(template=ARENA,batch="finisher_snapshot",timeoutTicks=90)
    public static void changingWeaponAfterStartKeepsSharedSnapshot(GameTestHelper h){
        Fixture f=new Fixture(h);f.stop();
        near(h,PveDamage.snapshot(f.base.player).sword(),6,"Shared snapshot missed equipped sword modifier");f.start();
        f.base.player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.NETHERITE_SWORD));
        h.runAfterDelay(37,()->{try{near(h,f.target.getHealth(),52,"Switching weapon raised damage");h.succeed();}finally{f.close();}});
    }
    @GameTest(template=ARENA,batch="finisher_diamond",timeoutTicks=80) public static void diamondPanelSevenDealsOneFiftySix(GameTestHelper h){damage(h,Items.DIAMOND_SWORD,56);}
    @GameTest(template=ARENA,batch="finisher_netherite",timeoutTicks=80) public static void netheritePanelEightDealsOneSixtyFour(GameTestHelper h){damage(h,Items.NETHERITE_SWORD,64);}
    private static void damage(GameTestHelper h,net.minecraft.world.item.Item sword,int requested){
        Fixture f=new Fixture(h);f.base.player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(sword));f.stop();f.start();
        h.runAfterDelay(37,()->{try{near(h,f.target.getHealth(),100-requested,"Actual snapshotted sword damage");h.assertTrue(f.count(FinisherStatePayload.DAMAGE)==1,"More than one health settlement");h.succeed();}finally{f.close();}});
    }
    @GameTest(template=ARENA,batch="finisher_46",timeoutTicks=200)
    public static void exactFortySixRemainingAllowsTheWholeTimelineAndOriginalEnd(GameTestHelper h){
        Fixture f=new Fixture(h);f.stop();h.runAfterDelay(134,()->{
            h.assertTrue(TimeStopManager.snapshot(f.base.player).remainingTicks()==46,"46 boundary fixture");f.start();h.assertTrue(FinisherManager.isActorActive(f.base.player),"Exact46 rejected");
            f.base.player.setYRot(90); // Camera direction after admission must not rewrite the stored route.
            h.runAfterDelay(37,()->{try{near(h,f.target.getHealth(),52,"46 boundary did not finish");h.assertTrue(f.base.player.getZ()>f.target.getZ()+3,"Camera redirected stored autopath");h.succeed();}finally{f.close();}});
        });
    }
    @GameTest(template=ARENA,batch="finisher_phase_cancel",timeoutTicks=60)
    public static void cancelledPhaseDoesNotKeepOwnedStunOrAllowAnotherSameEffectUse(GameTestHelper h){
        Fixture f=new Fixture(h);f.phase(h,()->{
            f.start();FinisherManager.cancel(f.base.player,"manual_test");h.assertTrue(!StunManager.isStunned(f.target),"Cancelled skill leaked its own hold");
            f.input(3);f.input(4);h.assertTrue(!FinisherManager.isActorActive(f.base.player),"Cancelled skill refunded same-effect use");h.succeed();f.close();
        });
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void vanillaSwordPanelsSnapshotSixSevenEight(GameTestHelper h){
        try(Fixture f=new Fixture(h)){
            near(h,PveDamage.snapshot(f.base.player).sword(),6,"Iron panel");
            f.base.player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.DIAMOND_SWORD));
            near(h,PveDamage.snapshot(f.base.player).sword(),7,"Diamond panel");
            f.base.player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.NETHERITE_SWORD));
            near(h,PveDamage.snapshot(f.base.player).sword(),8,"Netherite panel");h.succeed();
        }
    }
    @GameTest(template=ARENA,batch="finisher_wall",timeoutTicks=25)
    public static void blockedDestinationRejectsWithoutConsumingEffectOrCreatingDamage(GameTestHelper h){
        try(Fixture f=new Fixture(h)){
            f.stop();for(int x=0;x<16;x++)for(int y=1;y<=4;y++)for(int z=6;z<=12;z++)h.getLevel().setBlockAndUpdate(h.absolutePos(new BlockPos(x,y,z)),Blocks.STONE.defaultBlockState());
            f.start();h.assertTrue(!FinisherManager.isActorActive(f.base.player),"Finisher teleported into solid destination");near(h,f.target.getHealth(),100,"Rejected path damaged target");h.assertTrue(TimeStopManager.isOwnerActive(f.base.player),"Rejected path ended time stop");h.succeed();
        }
    }
    @GameTest(template=ARENA,batch="finisher_cancel",timeoutTicks=60)
    public static void rightCancelStopsTimeStopFinisherBeforeFinalDamage(GameTestHelper h){
        Fixture f=new Fixture(h);f.stop();f.start();
        ParryManager.handle(f.base.player,new ParryInputPayload(2,ParryInputPayload.PRESS,ParryManager.clock(f.base.player)));
        h.runAfterDelay(37,()->{try{near(h,f.target.getHealth(),100,"Cancelled source still dealt damage");h.assertTrue(!FinisherManager.isActorActive(f.base.player)&&f.count(FinisherStatePayload.CANCEL)==1,"Cancelled source leaked skill");h.succeed();}finally{f.close();}});
    }
    @GameTest(template=ARENA,batch="finisher_lease_cancel",timeoutTicks=60)
    public static void cancellationReleasesOnlyItsStunAndKeepsAnUnrelatedOne(GameTestHelper h){
        Fixture f=new Fixture(h);f.phase(h,()->{
            StunManager.stun(f.target,120);f.start();FinisherManager.cancel(f.base.player,"test_cancel");
            h.assertTrue(!FinisherManager.isActorActive(f.base.player)&&StunManager.remainingTicks(f.target)==120,"Cancel cleared someone else's stun");h.succeed();f.close();
        });
    }
    @GameTest(template=ARENA,batch="finisher_expiring_stop",timeoutTicks=190)
    public static void timeStopWithFewerThanFortySixTicksCannotStart(GameTestHelper h){
        Fixture f=new Fixture(h);f.stop();h.runAfterDelay(135,()->{try{h.assertTrue(TimeStopManager.snapshot(f.base.player).remainingTicks()==45,"Expiry fixture");f.start();h.assertTrue(!FinisherManager.isActorActive(f.base.player),"Short time stop was extended to fit skill");h.succeed();}finally{f.close();}});
    }
    @GameTest(template=ARENA,batch="finisher_outer_target",timeoutTicks=80)
    public static void validOuterTargetStillUsesTheOriginalTenTickEndWithoutExtendingRange(GameTestHelper h){
        Fixture f=new Fixture(h);f.target.discard();Mob outer=f.base.mob(0,0,11);outer.setYRot(0);
        double originalRadius=CombatConfig.TIME_STOP_RADIUS.get();
        try{CombatConfig.TIME_STOP_RADIUS.set(10.0);f.stop();}finally{CombatConfig.TIME_STOP_RADIUS.set(originalRadius);}
        f.base.player.connection.teleport(f.base.at.x,f.base.at.y,f.base.at.z+7,0,0);
        h.assertTrue(TimeStopManager.isOwnerActive(f.base.player)&&!dev.combatprototype.control.EntityFreezeManager.isFrozen(outer),"Outer-target fixture did not retain the original fixed sphere");
        f.start();h.assertTrue(FinisherManager.isActorActive(f.base.player),"Safe route to a legal forward target was rejected");
        h.runAfterDelay(37,()->{try{near(h,outer.getHealth(),52,"Outer summon normal damage");
            h.assertTrue(TimeStopManager.snapshot(f.base.player).remainingTicks()<=9,"Effective summon damage did not start the original ten-tick end");
            h.assertTrue(f.base.player.position().distanceToSqr(TimeStopManager.center(f.base.player))<=100,"Autopath extended the fixed sphere");h.succeed();
        }finally{f.close();}});
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void ordinaryStateAndEmptyHandCannotStart(GameTestHelper h){
        try(Fixture f=new Fixture(h)){f.start();h.assertTrue(!FinisherManager.isActorActive(f.base.player),"Ordinary state allowed");f.stop();f.base.player.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);f.input(3);f.input(4);h.assertTrue(!FinisherManager.isActorActive(f.base.player),"Empty hand allowed");h.succeed();}
    }
}
