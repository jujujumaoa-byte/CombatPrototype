package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.control.StunManager;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cow;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID) @PrefixGameTestTemplate(false)
public final class FinisherControlGameTests {
    @GameTest(template="empty",timeoutTicks=30)
    public static void timedOwnedControlExpiresWithoutClearingAnotherTimedSource(GameTestHelper h){
        Cow c=new Cow(EntityType.COW,h.getLevel());StunManager.stun(c,30);var lease=StunManager.holdFor(c,5);
        h.runAfterDelay(6,()->{try{h.assertTrue(!StunManager.hasControlLease(c)&&StunManager.remainingTicks(c)==24,"Timed hold expired wrong or removed another source");lease.close();h.assertTrue(StunManager.remainingTicks(c)==24,"Late close removed remaining stun");h.succeed();}finally{lease.close();StunManager.cancel(c);c.discard();}});
    }
    @GameTest(template="empty",timeoutTicks=30)
    public static void cancellingOneTimedLeaseKeepsAnotherOwnedDeadline(GameTestHelper h){
        Cow c=new Cow(EntityType.COW,h.getLevel());var first=StunManager.holdFor(c,60);var second=StunManager.holdFor(c,30);
        first.close();h.assertTrue(StunManager.remainingTicks(c)==30,"Wrong source closed");
        h.runAfterDelay(10,()->{try{h.assertTrue(StunManager.remainingTicks(c)==20,"Other owned source was refreshed");second.close();h.assertTrue(!StunManager.isStunned(c),"Both closed leases leaked");h.succeed();}finally{first.close();second.close();StunManager.cancel(c);c.discard();}});
    }
}
