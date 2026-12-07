package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.control.StunManager;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cow;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageSevenControlGameTests {
    @GameTest(template = "empty", timeoutTicks = 40)
    public static void ownedControlHasNoInventedDurationAndEndsOnRelease(GameTestHelper h) {
        Cow c = new Cow(EntityType.COW, h.getLevel());
        var lease = StunManager.hold(c);
        h.runAfterDelay(25, () -> {
            try {
                h.assertTrue(StunManager.isStunned(c) && StunManager.hasControlLease(c), "Owned hold expired before release");
                lease.close(); lease.close();
                h.assertTrue(!StunManager.isStunned(c), "Released hold leaked a timed stun"); h.succeed();
            } finally { lease.close(); c.discard(); }
        });
    }
    @GameTest(template = "empty", timeoutTicks = 30)
    public static void releasingGrabControlPreservesAndDoesNotRefreshOtherTimedStun(GameTestHelper h) {
        Cow c = new Cow(EntityType.COW, h.getLevel()); StunManager.stun(c, 100);
        var lease = StunManager.hold(c);
        h.runAfterDelay(10, () -> {
            try {
                lease.close(); h.assertTrue(StunManager.remainingTicks(c) == 90, "Releasing hold cleared/reset another timed stun"); h.succeed();
            } finally { lease.close(); StunManager.cancel(c); c.discard(); }
        });
    }
    @GameTest(template = "empty", timeoutTicks = 20)
    public static void releasingOneSourcePreservesAnotherControlLease(GameTestHelper h) {
        Cow c = new Cow(EntityType.COW, h.getLevel());
        var first = StunManager.hold(c); var second = StunManager.hold(c);
        try {
            first.close(); h.assertTrue(StunManager.isStunned(c), "One source cleared the other hold");
            second.close(); h.assertTrue(!StunManager.isStunned(c), "Final owned release failed"); h.succeed();
        } finally { first.close(); second.close(); StunManager.cancel(c); c.discard(); }
    }
    @GameTest(template = "empty", timeoutTicks = 20)
    public static void staleControlLeaseCannotReleaseAReplacementState(GameTestHelper h) {
        Cow c = new Cow(EntityType.COW, h.getLevel()); var old = StunManager.hold(c);
        try {
            StunManager.cancel(c); StunManager.stun(c, 60); old.close();
            h.assertTrue(StunManager.remainingTicks(c) == 60, "Stale lease removed replacement control"); h.succeed();
        } finally { old.close(); StunManager.cancel(c); c.discard(); }
    }
}
