package dev.combatprototype.gametest;

import dev.combatprototype.attack.OrdinaryMelee;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.rage.RedEyeRevolt;
import dev.combatprototype.threat.ThreatEvents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("combatprototype_08")
@PrefixGameTestTemplate(false)
public final class RedEyeNativeMelee08GameTests {
    private static final int NATIVE_RECOVERY_TICKS = 5;
    private static final int STUN_TICKS = 15;

    @GameTest(template = "stage_two_arena", templateNamespace = "combatprototype_23a", batch = "ticket_08",
            setupTicks = 20, timeoutTicks = 45)
    public static void nativeZombieGoalResumesWhileRevoltVictimIsStunned(GameTestHelper helper) {
        var arena = new StageEightPunchGameTests.Fixture(helper);
        try {
            var player = arena.player;
            var zombie = arena.mob(0, 0, 2);
            helper.getLevel().addNewPlayer(player);
            zombie.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
            for (int hit = 0; hit < 4; hit++) {
                for (int tick = 0; tick < 25; tick++) player.doTick();
                zombie.invulnerableTime = 0;
                helper.assertTrue(OrdinaryMelee.resolve(player) == OrdinaryMelee.Contact.CONTACT,
                        "Rage setup missed the zombie");
            }
            var revolt = RedEyeRevolt.snapshot(zombie);
            helper.assertTrue(revolt != null && revolt.phase() == RedEyeRevolt.Phase.QUEUED, "Rage setup did not queue a revolt");

            // Keep the registered vanilla goal running just outside melee range until the revolt settles.
            zombie.setPos(arena.at.add(0, 0, 1.7));
            zombie.setDeltaMovement(Vec3.ZERO);
            zombie.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
            zombie.setNoGravity(false);
            zombie.setTarget(player);
            zombie.setNoAi(false);
            helper.assertTrue(!zombie.isWithinMeleeAttackRange(player), "Rage setup left the player in native melee range");
            helper.runAfterDelay(1, () -> checkFrame(helper, arena, zombie, 30));
        } catch (RuntimeException | Error failure) {
            arena.close();
            throw failure;
        }
    }

    private static void checkFrame(GameTestHelper helper, StageEightPunchGameTests.Fixture arena, Mob zombie, int ticksLeft) {
        try {
            var player = arena.player;
            var revolt = RedEyeRevolt.snapshot(zombie);
            helper.assertTrue(ticksLeft > 0 && revolt != null, "Revolt did not settle with a native melee follow-up");
            if (revolt.phase() == RedEyeRevolt.Phase.SUPERARMOR) {
                long elapsed = ThreatEvents.now(helper.getLevel().getServer()) - revolt.decisionTick();
                if (elapsed == 1) {
                    helper.assertTrue(StunManager.remainingTicks(player) == STUN_TICKS - 1, "Revolt did not stun the melee target");
                    // Put the player back within reach after the revolt's knockback.
                    player.setPos(zombie.position().add(0, 0, -1.15));
                    player.setDeltaMovement(Vec3.ZERO);
                    player.setOnGround(true);
                    helper.assertTrue(zombie.getTarget() == player && zombie.isWithinMeleeAttackRange(player)
                                    && zombie.hasLineOfSight(player), "Native goal has no reachable target during recovery");
                }
                if (elapsed >= NATIVE_RECOVERY_TICKS && player.getHealth() < player.getMaxHealth()) {
                    var source = player.getLastDamageSource();
                    helper.assertTrue(source != null && source.getDirectEntity() == zombie && StunManager.isStunned(player),
                            "Native melee did not hit the same player during the revolt stun");
                    arena.close();
                    helper.succeed();
                    return;
                }
                helper.assertTrue(elapsed < NATIVE_RECOVERY_TICKS + 2, "Native melee missed the end of revolt recovery");
            }
            helper.assertTrue(player.getHealth() == player.getMaxHealth(), "Native melee overlapped the revolt or its recovery");
            helper.runAfterDelay(1, () -> checkFrame(helper, arena, zombie, ticksLeft - 1));
        } catch (RuntimeException | Error failure) {
            arena.close();
            throw failure;
        }
    }

    private RedEyeNativeMelee08GameTests() {}
}
