package dev.combatprototype.gametest;

import dev.combatprototype.attack.*;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.*;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.ParryInputPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Final-only selection. Real server entities, native hurt/attack, packet interception and collision;
 * no test is automatically run in production or at any intermediate development stage. */
@GameTestHolder("combatprototype_v09") @PrefixGameTestTemplate(false)
public final class V09FinalGameTests {
    private static final String ARENA="stage_two_arena";
    private static void near(GameTestHelper h,double actual,double expected,String why){StageEightPunchGameTests.near(h,actual,expected,why);}
    private static void dodge(StageEightPunchGameTests.Fixture f){
        long now=ParryManager.clock(f.player);var timeline=ParryManager.timeline(f.player);
        timeline.pressAt(1,now-31,now);timeline.advance(now);
        ParryManager.handle(f.player,new ParryInputPayload(2,ParryInputPayload.COOLDOWN_PRESS,now,0,1,0));
        f.h.assertTrue(MicroDodgeManager.protectionRemaining(f.player)==2,"Actual cooldown micro did not start");
    }
    private static Mob reward(StageEightPunchGameTests.Fixture f){
        Mob attacker=f.mob(2.8,0,-2);dodge(f);
        f.h.assertTrue(!f.player.hurt(f.player.damageSources().mobAttack(attacker),5),"Micro hurt was not blocked");
        f.h.assertTrue(PerfectCounterattack.remaining(f.player)==70,"Actual intercepted attack did not grant one layer");
        return attacker;
    }
    private static void sword(StageEightPunchGameTests.Fixture f,ItemStack stack){
        f.player.setItemInHand(InteractionHand.MAIN_HAND,stack);
        for(int i=0;i<25;i++)f.player.doTick();f.player.setPos(f.at);f.player.setDeltaMovement(Vec3.ZERO);f.player.setOnGround(true);f.player.fallDistance=0;
    }
    private static List<Packet<?>> packets(StageEightPunchGameTests.Fixture f){
        List<Packet<?>> result=new ArrayList<>();
        new ServerGamePacketListenerImpl(f.h.getLevel().getServer(),new Connection(PacketFlow.SERVERBOUND),f.player,
                CommonListenerCookie.createInitial(f.player.getGameProfile(),false)){
            @Override public void send(Packet<?> packet){result.add(packet);}
            @Override public void send(Packet<?> packet,PacketSendListener listener){result.add(packet);}
        };return result;
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void ordinaryUnarmedUsesAllFrontBodiesWithoutChargedWallTracking(GameTestHelper h){
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            var a=f.mob(-1,0,2);var b=f.mob(1,0,2.8);var immune=f.mob(0,0,1);immune.setInvulnerable(true);
            var rear=f.mob(0,0,-1);var side=f.mob(2.3,0,2);var above=f.mob(0,4,2);
            ChargeManager.ordinaryAttack(f.player,-1);
            near(h,a.getHealth(),99,"Unarmed left body");near(h,b.getHealth(),99,"Unarmed edge body");
            for(var m:List.of(immune,rear,side,above))near(h,m.getHealth(),100,"Illegal or outside victim");
            h.assertTrue(!KnockbackWallCollision.isTracked(a)&&!KnockbackWallCollision.isTracked(b),"Ordinary attack gained a charged wall source");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void ordinaryRotatesWithYawAndKeepsOneCooldownSnapshot(GameTestHelper h){
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            f.player.setYRot(90);f.player.resetAttackStrengthTicker();float scale=f.player.getAttackStrengthScale(.5F);double expected=.2+.8*scale*scale;
            var a=f.mob(-2,0,-1);var b=f.mob(-2,0,1);var wrong=f.mob(0,0,2);ChargeManager.ordinaryAttack(f.player,-1);
            near(h,100-a.getHealth(),expected,"First target cooldown");near(h,100-b.getHealth(),expected,"Later target cooldown reset");near(h,wrong.getHealth(),100,"World-fixed forward");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void swordFourForwardUsesEnchantmentAndOnlyOneNativeHurtPerCore(GameTestHelper h){
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            ItemStack stack=new ItemStack(Items.IRON_SWORD);stack.enchant(h.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SHARPNESS),2);sword(f,stack);
            var a=f.mob(-1,0,2);var b=f.mob(0,0,3.9);var large=f.mob(EntityType.IRON_GOLEM,1,0,4.5);var out=f.mob(0,0,4.9);
            java.util.Map<java.util.UUID,Integer> incoming=new java.util.HashMap<>();
            Consumer<LivingIncomingDamageEvent> listener=e->{if(e.getSource().getEntity()==f.player)incoming.merge(e.getEntity().getUUID(),1,Integer::sum);};NeoForge.EVENT_BUS.addListener(listener);
            try{ChargeManager.ordinaryAttack(f.player,-1);}finally{NeoForge.EVENT_BUS.unregister(listener);}
            double expected=f.player.getAttributeValue(Attributes.ATTACK_DAMAGE)+1.5;
            for(var m:List.of(a,b,large)){near(h,100-m.getHealth(),expected,"Native weapon/enchantment damage");h.assertTrue(incoming.getOrDefault(m.getUUID(),0)==1,"Sweep or reentry dealt another hurt");}
            near(h,out.getHealth(),100,"Sword depth grew beyond four");h.assertTrue(stack.getDamageValue()==1,"One swing charged durability once per victim");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void finalDurabilityPointDoesNotTurnLaterSwordVictimsIntoEmptyHandHits(GameTestHelper h){
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            ItemStack stack=new ItemStack(Items.IRON_SWORD);stack.setDamageValue(stack.getMaxDamage()-1);sword(f,stack);
            var a=f.mob(-1,0,2);var b=f.mob(1,0,2);ChargeManager.ordinaryAttack(f.player,-1);
            near(h,a.getHealth(),94,"Last durability first body");near(h,b.getHealth(),94,"Last durability later body");h.assertTrue(f.player.getMainHandItem().isEmpty(),"Last wear was not applied");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void actualMicroBlockGrantsOneLayerAndNativeGoldSubtitleWithoutChangingTheBox(GameTestHelper h){
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            var messages=packets(f);var before=f.player.getBoundingBox();reward(f);
            near(h,f.player.getBoundingBox().getXsize(),before.getXsize(),"Real width changed");near(h,f.player.getBoundingBox().getYsize(),before.getYsize(),"Real height changed");
            near(h,f.player.getZ()-f.at.z,1,"Micro displacement changed");h.assertTrue(f.player.invulnerableTime==0&&MicroDodgeManager.cooldownRemaining(f.player)==40,"Micro extended native immunity or changed CD");
            var text=messages.stream().filter(p->p instanceof ClientboundSetSubtitleTextPacket).map(p->((ClientboundSetSubtitleTextPacket)p).text()).toList();
            h.assertTrue(text.size()==1&&text.getFirst().getString().equals("完美闪避")&&text.getFirst().getStyle().isBold()
                    &&text.getFirst().getStyle().getColor().getValue()==ChatFormatting.GOLD.getColor(),"Wrong native perfect subtitle");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void environmentZeroDamageAndOtherModsCancellationDoNotGrantPerfectDodge(GameTestHelper h){
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            var enemy=f.mob(2.8,0,-2);dodge(f);f.player.hurt(f.player.damageSources().onFire(),5);f.player.hurt(f.player.damageSources().starve(),5);f.player.hurt(f.player.damageSources().mobAttack(enemy),0);
            h.assertTrue(PerfectCounterattack.remaining(f.player)==0,"Environment or zero amount rewarded");
            Consumer<LivingIncomingDamageEvent> cancel=e->{if(e.getEntity()==f.player)e.setCanceled(true);};NeoForge.EVENT_BUS.addListener(EventPriority.HIGH,cancel);
            try{f.player.hurt(f.player.damageSources().mobAttack(enemy),5);}finally{NeoForge.EVENT_BUS.unregister(cancel);}
            h.assertTrue(PerfectCounterattack.remaining(f.player)==0,"Another mod's cancellation was rewarded");f.player.setInvulnerable(true);f.player.hurt(f.player.damageSources().mobAttack(enemy),5);
            h.assertTrue(PerfectCounterattack.remaining(f.player)==0,"Independent invulnerability rewarded");f.player.setInvulnerable(false);h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void missesAndFullyImmuneTargetsKeepTheBuffThenAllOrdinaryBodiesReceiveIt(GameTestHelper h){
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            reward(f);ChargeManager.ordinaryAttack(f.player,-1);h.assertTrue(PerfectCounterattack.remaining(f.player)==70,"Miss consumed buff");
            var immune=f.mob(0,0,2);immune.setInvulnerable(true);ChargeManager.ordinaryAttack(f.player,-1);h.assertTrue(PerfectCounterattack.remaining(f.player)==70,"Immune body consumed buff");
            var a=f.mob(-1,0,2);var b=f.mob(1,0,2);for(int i=0;i<10;i++)f.player.doTick();f.player.fallDistance=0;f.player.setOnGround(true);
            ChargeManager.ordinaryAttack(f.player,-1);
            for(var m:List.of(a,b)){near(h,m.getHealth(),96,"Whole action +3");h.assertTrue(StunManager.remainingTicks(m)==20&&m.getDeltaMovement().horizontalDistance()>.3,"Bonus impulse/stun missing");}
            h.assertTrue(PerfectCounterattack.remaining(f.player)==0&&!KnockbackWallCollision.isTracked(a),"Wrong consumption or ordinary wall bonus");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void blackFlashStacksEighteenThenRealWallTwentyThreeAndOneFiveHpReward(GameTestHelper h){
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            var messages=packets(f);reward(f);f.player.setHealth(5);
            // Preserve the original launch angle and its wall-normal speed independently of the dodge distance.
            f.player.setPos(f.at.add(0,0,.5));
            for(int x=5;x<=10;x++)for(int y=1;y<=4;y++)h.setBlock(new BlockPos(x,y,7),Blocks.STONE);
            var a=f.mob(-.8,0,2);var b=f.mob(.8,0,2);f.flash();
            for(var m:List.of(a,b)){near(h,m.getHealth(),82,"Black15 plus counter3");h.assertTrue(KnockbackWallCollision.isTracked(m),"Bonus impulse cleared the real punch flight");m.move(MoverType.SELF,m.getDeltaMovement());near(h,m.getHealth(),77,"Real wall5");h.assertTrue(StunManager.remainingTicks(m)==40,"Stuns added or shortened");}
            near(h,f.player.getHealth(),10,"Black reward is not once5HP");h.assertTrue(ParryManager.timeline(f.player).cooldownRemaining(ParryManager.clock(f.player))==0&&MicroDodgeManager.cooldownRemaining(f.player)==40,"Black changed independent CD");
            var last=messages.stream().filter(p->p instanceof ClientboundSetSubtitleTextPacket).map(p->((ClientboundSetSubtitleTextPacket)p).text()).reduce((a1,b1)->b1).orElseThrow();
            h.assertTrue(last.getString().equals("黑闪")&&last.getStyle().isBold()&&last.getStyle().getColor().getValue()==ChatFormatting.BLACK.getColor(),"Black subtitle missing");
            PerfectCounterattack.grant(f.player);h.assertTrue(messages.stream().filter(p->p instanceof ClientboundSetSubtitleTextPacket).count()==2,"Perfect replaced same-tick black priority");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void ordinarySwordGroupUsesSingleLayerAndKeepsLongerStun(GameTestHelper h){
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            sword(f,new ItemStack(Items.IRON_SWORD));reward(f);var a=f.mob(-1,0,2);var b=f.mob(1,0,3.8);StunManager.stun(a,60);
            ChargeManager.ordinaryAttack(f.player,-1);near(h,a.getHealth(),91,"Sword+3 first");near(h,b.getHealth(),91,"Sword+3 second");
            h.assertTrue(StunManager.remainingTicks(a)==60&&StunManager.remainingTicks(b)==20&&PerfectCounterattack.remaining(f.player)==0,"Stun stacking or buff consumption");h.succeed();
        }
    }
    @GameTest(template=ARENA,batch="v09_slash",timeoutTicks=20)
    public static void greatSlashKeepsOneActionAcrossTicksAndSixtyTickStun(GameTestHelper h){
        var f=new StageEightPunchGameTests.Fixture(h);sword(f,new ItemStack(Items.IRON_SWORD));reward(f);var a=f.mob(-1,0,2);var b=f.mob(1,0,5);
        SwordSlashHandler.start(f.player,42);near(h,a.getHealth(),37,"Slash15+45+3");near(h,b.getHealth(),37,"Whole slash +3");
        h.assertTrue(StunManager.remainingTicks(a)==60,"Counter shortened existing slash stun");h.runAfterDelay(3,()->{try{near(h,a.getHealth(),37,"Slash repeated health core");h.assertTrue(PerfectCounterattack.remaining(f.player)==0,"Slash failed to consume");h.succeed();}finally{f.close();}});
    }
    @GameTest(template=ARENA,batch="v09_lifetime",timeoutTicks=90)
    public static void sameMicroDodgeCannotRefreshTheCounterBuff(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        Mob enemy = reward(f);
        h.runAfterDelay(1, () -> {
            f.player.hurt(f.player.damageSources().mobAttack(enemy), 6);
            h.assertTrue(PerfectCounterattack.remaining(f.player) == 69, "Duplicate perfect dodge refreshed the buff");
        });
        h.runAfterDelay(69, () -> h.assertTrue(PerfectCounterattack.remaining(f.player) == 1, "Counter buff expired early"));
        h.runAfterDelay(70, () -> {
            try { h.assertTrue(PerfectCounterattack.remaining(f.player) == 0, "Buff outlived 70 ticks"); h.succeed(); }
            finally { f.close(); }
        });
    }
    @GameTest(template=ARENA,batch="v09_pvp_motion",timeoutTicks=20)
    public static void realPlayerVictimReceivesNativeMotionAndOneCounterStun(GameTestHelper h){
        boolean pvp=h.getLevel().getServer().isPvpAllowed();h.getLevel().getServer().setPvpAllowed(true);
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            reward(f);var victim=StageFiveEvasionGameTests.player(h);List<Packet<?>> sent=new ArrayList<>();
            new ServerGamePacketListenerImpl(h.getLevel().getServer(),new Connection(PacketFlow.SERVERBOUND),victim,CommonListenerCookie.createInitial(victim.getGameProfile(),false)){
                @Override public void send(Packet<?> packet){sent.add(packet);}
                @Override public void send(Packet<?> packet,PacketSendListener listener){sent.add(packet);}
            };
            victim.moveTo(f.player.getX(),f.player.getY(),f.player.getZ()+2,0,0);victim.setOnGround(true);victim.setDeltaMovement(Vec3.ZERO);h.getLevel().addNewPlayer(victim);
            try{
                ChargeManager.ordinaryAttack(f.player,-1);near(h,victim.getHealth(),96,"Native PvP plus3");
                h.assertTrue(StunManager.remainingTicks(victim)==20&&PerfectCounterattack.remaining(f.player)==0,"Player counter stun/consumption");
                h.assertTrue(sent.stream().filter(p->p instanceof net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket).count()==1,"Native player motion was lost or duplicated");h.succeed();
            }finally{StunManager.cancel(victim);StageFiveEvasionGameTests.cleanup(victim);}
        }finally{h.getLevel().getServer().setPvpAllowed(pvp);}
    }
    @GameTest(template=ARENA,batch="v09_grab_buff",timeoutTicks=85)
    public static void autoGrabKeepsThreeTensAndDoesNotConsumeManualCounterLayer(GameTestHelper h){
        var f=new StageSevenGrabGameTests.Fixture(h,EntityType.ZOMBIE);f.startTimeStop();PerfectCounterattack.grant(f.player);f.doubleTap();
        f.after(51,()->{try{near(h,f.target.getHealth(),76,"Automatic combo gained manual +3");h.assertTrue(PerfectCounterattack.remaining(f.player)==19,"Automatic combo consumed manual counter layer");h.succeed();}finally{f.close();}});
    }
    @GameTest(template=ARENA,batch="v09_intercept_expiry",timeoutTicks=20)
    public static void protectionEndsAtTwoAndDoesNotBlockTheNextAttack(GameTestHelper h){
        var f=new StageEightPunchGameTests.Fixture(h);var enemy=reward(f);h.runAfterDelay(2,()->{try{
            h.assertTrue(MicroDodgeManager.protectionRemaining(f.player)==0,"Virtual/protection lingered");float before=f.player.getHealth();f.player.hurt(f.player.damageSources().mobAttack(enemy),5);
            near(h,before-f.player.getHealth(),5,"Extra native hurt tail installed");h.assertTrue(PerfectCounterattack.remaining(f.player)==68,"Expired protection refreshed reward");h.succeed();
        }finally{f.close();}});
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void actualVanillaMeleeNearMissAndInterceptShareOneAttackId(GameTestHelper h){
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            var enemy=f.mob(0,0,-1);dodge(f);
            // Zombie native attack box ends ~0.17 before the real player but reaches the temporary +0.2 box.
            enemy.setPos(f.player.position().add(0,0,-1.6));
            List<PerfectDodgeEvent> events=new ArrayList<>();Consumer<PerfectDodgeEvent> listener=e->{if(e.player==f.player)events.add(e);};NeoForge.EVENT_BUS.addListener(listener);
            try{enemy.doHurtTarget(f.player);}finally{NeoForge.EVENT_BUS.unregister(listener);}
            h.assertTrue(events.size()==1&&events.getFirst().evidence==PerfectDodgeEvent.Evidence.VIRTUAL_MELEE,"Committed virtual melee evidence missing or rewarded twice");h.assertTrue(PerfectCounterattack.remaining(f.player)==70,"Committed melee missed reward");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void travelledVanillaArrowCanGrazeVirtualAreaWhileIdleOrDistantArrowsCannot(GameTestHelper h){
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            var enemy=f.mob(3,0,-2);dodge(f);var real=f.player.getBoundingBox();Vec3 from=new Vec3(real.maxX+.4,real.minY+1,real.minZ-2),to=from.add(0,0,4);
            Arrow arrow=new Arrow(EntityType.ARROW,h.getLevel());arrow.setOwner(enemy);arrow.setPos(from);arrow.setDeltaMovement(0,0,4);h.getLevel().addFreshEntity(arrow);
            try{
                PerfectDodgeManager.projectileBefore(new EntityTickEvent.Pre(arrow));h.assertTrue(PerfectCounterattack.remaining(f.player)==0,"Nearby idle arrow rewarded");
                arrow.tick();PerfectDodgeManager.projectileAfter(new EntityTickEvent.Post(arrow));
                h.assertTrue(PerfectCounterattack.remaining(f.player)==70,"Real travelled grazing segment not detected");near(h,f.player.getBoundingBox().getXsize(),real.getXsize(),"Arrow detection resized player");h.succeed();
            }finally{arrow.discard();}
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void distantAndWallBlockedArrowSegmentsNeverGrantNearMiss(GameTestHelper h){
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            var enemy=f.mob(3,0,-2);dodge(f);var real=f.player.getBoundingBox();
            for(boolean blocked:List.of(false,true)){
                Vec3 from=new Vec3(real.maxX+(blocked?.4:2),real.minY+1,real.minZ-2);
                Arrow arrow=new Arrow(EntityType.ARROW,h.getLevel());arrow.setOwner(enemy);arrow.setPos(from);arrow.setDeltaMovement(0,0,4);h.getLevel().addFreshEntity(arrow);
                if(blocked)h.getLevel().setBlockAndUpdate(BlockPos.containing(from.add(0,0,1)),Blocks.STONE.defaultBlockState());
                try{PerfectDodgeManager.projectileBefore(new EntityTickEvent.Pre(arrow));arrow.tick();PerfectDodgeManager.projectileAfter(new EntityTickEvent.Post(arrow));}
                finally{arrow.discard();}
            }
            h.assertTrue(PerfectCounterattack.remaining(f.player)==0,"Distant/blocked trajectory invented a dodge");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20) public static void existingMultipartCoreDedup(GameTestHelper h){StageEightPunchGameTests.sharedDragonPartsAreSelectedOnceThroughAnActualPart(h);}
    @GameTest(template=ARENA,timeoutTicks=20) public static void existingFriendlyTargetRules(GameTestHelper h){StageEightPunchGameTests.tamedAndFriendlyBodiesDoNotConsumeOtherTargets(h);}
    @GameTest(template=ARENA,timeoutTicks=20) public static void existingImmuneBlackFlashHasNoReward(GameTestHelper h){StageEightPunchGameTests.immuneTargetsGiveNoBlackFlashReward(h);}
    @GameTest(template=ARENA,timeoutTicks=20) public static void existingBlackFlashRewardOnce(GameTestHelper h){StageEightPunchGameTests.blackFlashHealsOnceAndPreservesSharedCooldownForSeveralTargets(h);}
    @GameTest(template=ARENA,timeoutTicks=20) public static void existingMicroWallCollision(GameTestHelper h){MicroDodgeGameTests.wallClipsTheActualPlayerBoxAndZeroSpaceGivesNoProtection(h);}
    @GameTest(template=ARENA,timeoutTicks=20) public static void existingMicroInterruptsCharge(GameTestHelper h){MicroDodgeGameTests.microDodgeInterruptsChargeAndReleaseCannotExecuteIt(h);}
    @GameTest(template=ARENA,batch="v09_crossbow",timeoutTicks=40) public static void existingVanillaCrossbowDamage(GameTestHelper h){CrossbowGameTests.realVanillaArrowsDealTwentyOneToEachSeparateUnarmoredBody(h);}
    @GameTest(template=ARENA,timeoutTicks=20) public static void existingCrossbowSixtyFourBlockRange(GameTestHelper h){CrossbowGameTests.sixtyFourBlockLockBoundaryAndGuidanceRetainTheDistantTarget(h);}
    @GameTest(template=ARENA,batch="v09_break_ranks",timeoutTicks=80) public static void existingBreakRanksNoDamageOrStun(GameTestHelper h){StageEightBreakRanksGameTests.finalGrabHitKnocksBystandersWithoutDamageOrStun(h);}
    @GameTest(template=ARENA,batch="v09_grab_regression",timeoutTicks=85) public static void acceptedSingleTargetGrabAndBreakRanks(GameTestHelper h){GrabPresentationGameTests.fiveBlockGrabThawsImmediatelyPullsSafelyAndDealsThreeFormulaHitsOverFiftyTicks(h);}
    @GameTest(template=ARENA,batch="v09_charge59",timeoutTicks=100) public static void serverRelease59IsOrdinary(GameTestHelper h){StageEightPunchGameTests.release59IsOrdinaryInV09(h);}
    @GameTest(template=ARENA,batch="v09_charge61",timeoutTicks=100) public static void serverRelease61IsBlackFlash(GameTestHelper h){StageEightPunchGameTests.release61IsLateBlackFlash(h);}
    @GameTest(template=ARENA,batch="v09_charge62",timeoutTicks=100) public static void serverRelease62IsBlackFlash(GameTestHelper h){StageEightPunchGameTests.release62IsBlackFlashInV09(h);}
    private V09FinalGameTests(){}
}
