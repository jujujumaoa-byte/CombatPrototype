package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.BreakRanksEvent;
import dev.combatprototype.attack.KnockbackWallCollision;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.BuiltinDefenseEffects;
import dev.combatprototype.defense.ParryEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.ParryInputPayload;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID) @PrefixGameTestTemplate(false)
public final class StageEightBreakRanksGameTests {
    private static final String ARENA="stage_two_arena";
    @GameTest(template=ARENA,batch="v08_burst_normal",timeoutTicks=80) public static void finalGrabHitKnocksBystandersWithoutDamageOrStun(GameTestHelper h){run(h,false,false);}
    @GameTest(template=ARENA,batch="v08_burst_lethal",timeoutTicks=80) public static void lethalThirdHitStillProducesExactlyOneBurst(GameTestHelper h){run(h,true,false);}
    @GameTest(template=ARENA,batch="v08_burst_cancel",timeoutTicks=80) public static void cancellingBeforeThirdHitProducesNoBurst(GameTestHelper h){run(h,false,true);}
    private static void run(GameTestHelper h,boolean lethal,boolean cancel) {
        var f=new StageEightPunchGameTests.Fixture(h);
        Mob primary=f.mob(0,0,2),near=f.mob(2,0,2),outside=f.mob(-4.5,0,2);
        if(lethal)primary.setHealth(24); // Keep the fixture lethal under the unsuited 24-point triple formula.
        ResourceLocation id=ResourceLocation.fromNamespaceAndPath(CombatMod.ID,"test/burst/"+f.player.getUUID());
        ParryEffects.register(id,new ParryEffects.Provider(){
            public boolean supports(net.minecraft.server.level.ServerPlayer p,dev.combatprototype.defense.ParryOutcome o){return p==f.player;}
            public ParryEffects.RunningEffect start(net.minecraft.server.level.ServerPlayer p,dev.combatprototype.defense.ParryOutcome o){return BuiltinDefenseEffects.activate(p,o);}
        });
        int[] bursts={0}; Consumer<BreakRanksEvent> observer=e->{if(e.player()==f.player)bursts[0]++;};NeoForge.EVENT_BUS.addListener(observer);
        Runnable cleanup=()->{NeoForge.EVENT_BUS.unregister(observer);ParryEffects.unregister(id);f.close();};
        try {
            ParryManager.handle(f.player,new ParryInputPayload(1,ParryInputPayload.PRESS,ParryManager.clock(f.player)));
            f.player.invulnerableTime=0;f.player.hurt(f.player.damageSources().magic(),5);
            for(long t=1;t<=2;t++){ChargeManager.handle(f.player,new ChargeInputPayload(t,ChargeInputPayload.START,primary.getId()));ChargeManager.handle(f.player,new ChargeInputPayload(t,ChargeInputPayload.RELEASE,primary.getId()));}
            h.assertTrue(StunManager.hasControlLease(primary),"Grab fixture did not start");
            StageEightPunchGameTests.near(h,near.getHealth(),100,"First grab node became group damage");
            if(cancel)NeoForge.EVENT_BUS.post(new net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent(f.player));
        }catch(RuntimeException|Error e){cleanup.run();throw e;}
        h.runAfterDelay(51,()->{try{
            StageEightPunchGameTests.near(h,near.getHealth(),100,"Burst dealt bystander damage");
            StageEightPunchGameTests.near(h,outside.getHealth(),100,"Outside body damaged");
            h.assertTrue(!StunManager.isStunned(near)&&!KnockbackWallCollision.isTracked(near),"Burst created bystander stun/wall award");
            h.assertTrue(bursts[0]==(cancel?0:1),"Wrong burst count "+bursts[0]);
            h.assertTrue(cancel?near.getDeltaMovement().horizontalDistance()<.001:near.getDeltaMovement().horizontalDistance()>1,"Wrong bystander impulse");
            h.assertTrue(outside.getDeltaMovement().horizontalDistance()<.001,"Outside body was pushed");
            if(!cancel){StageEightPunchGameTests.near(h,primary.getHealth(),lethal?0:76,"Main-target combo damage changed"); if(!lethal)h.assertTrue(StunManager.remainingTicks(primary)>0,"Main final stun missing");}
            h.succeed();
        }finally{cleanup.run();}});
    }
}
