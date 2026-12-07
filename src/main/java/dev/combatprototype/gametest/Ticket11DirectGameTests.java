package dev.combatprototype.gametest;

import dev.combatprototype.attack.TimeStopGrabManager;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.DomainSkills;
import dev.combatprototype.defense.GrabOwnership;
import dev.combatprototype.defense.SusanooManager;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.finisher.FinisherManager;
import dev.combatprototype.network.CombatNetworking;
import dev.combatprototype.network.DerivedSkillInputPayload;
import dev.combatprototype.rating.ServerRating;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import static dev.combatprototype.gametest.StageEightPunchGameTests.near;
import static dev.combatprototype.gametest.Ticket11TimeStopGameTests.*;
import static dev.combatprototype.input.DerivedGesture.TICK_NANOS;
import static dev.combatprototype.network.DerivedSkillInputPayload.*;

@GameTestHolder("combatprototype_23a")
@PrefixGameTestTemplate(false)
public final class Ticket11DirectGameTests {
    private static final String BATCH = "ticket_11_direct";

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 50)
    public static void directEmptyAttackStartsTripleGrab(GameTestHelper helper) {
        withS(helper, fixture -> {
            var player = fixture.player;
            var target = fixture.mob(0, 0, 3);
            var bystander = fixture.mob(-4, 0, -2);
            edge(player, 1, MODIFIER, PRESS);
            click(player, 2, DIRECT_ATTACK);
            helper.assertTrue(TimeStopGrabManager.isActorActive(player) && StunManager.isStunned(target),
                    "Modifier attack with an empty hand did not start the triple grab");
            edge(player, 1, MODIFIER, RELEASE);
            assertNoWorldStop(helper, player, bystander);
            succeed(helper, fixture);
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 75)
    public static void directSwordAttackStartsLargeSusanoo(GameTestHelper helper) {
        withS(helper, fixture -> {
            var player = fixture.player;
            sword(player);
            var target = fixture.mob(0, 0, 3);
            var bystander = fixture.mob(-4, 0, -2);
            double startingScore = ServerRating.score(player);
            edge(player, 1, MODIFIER, PRESS);
            edge(player, 2, DIRECT_ATTACK, PRESS);
            helper.assertTrue(SusanooManager.isActorActive(player) && StunManager.isStunned(target),
                    "Modifier attack with a sword did not start Susanoo");
            assertNoWorldStop(helper, player, bystander);
            edge(player, 2, DIRECT_ATTACK, RELEASE);
            edge(player, 1, MODIFIER, RELEASE);
            edge(player, 3, ATTACK, PRESS);
            after(helper, fixture, 30, () -> {
                helper.assertTrue(!SusanooManager.isActorActive(player) && !StunManager.isStunned(target),
                        "The direct Susanoo release did not settle its grab");
                near(helper, ServerRating.score(player), startingScore - 750, "Large Susanoo fee");
                succeed(helper, fixture);
            });
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 50)
    public static void directEmptyDoubleBackStartsGarden(GameTestHelper helper) {
        withS(helper, fixture -> {
            var player = fixture.player;
            var target = fixture.mob(0, 0, 3);
            var bystander = fixture.mob(-4, 0, -2);
            edge(player, 1, MODIFIER, PRESS);
            long firstBack = System.nanoTime();
            click(player, 2, DIRECT_BACK, firstBack);
            helper.assertTrue(!DomainSkills.isCasting(player), "Garden began on the first back press");
            after(helper, fixture, 1, () -> {
                long secondBack = firstBack + TICK_NANOS;
                click(player, 3, DIRECT_BACK, secondBack);
                helper.assertTrue(DomainSkills.isCasting(player), "Modifier double-back with an empty hand did not begin Garden");
                edge(player, 1, MODIFIER, RELEASE, secondBack + 2);
                try (var competing = GrabOwnership.acquire(target)) {
                    helper.assertTrue(competing == null, "The cast did not reserve Garden's aimed target");
                }
                helper.assertTrue(DomainSkills.gardenCooldown(player) == 0, "Garden started its cooldown before expansion");
                assertNoWorldStop(helper, player, bystander);
                succeed(helper, fixture);
            });
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 50)
    public static void directSwordDoubleBackStartsLargeDance(GameTestHelper helper) {
        withS(helper, fixture -> {
            var player = fixture.player;
            sword(player);
            var target = fixture.mob(0, 0, 3);
            var bystander = fixture.mob(-4, 0, -2);
            double startingScore = ServerRating.score(player);
            edge(player, 1, MODIFIER, PRESS);
            long firstBack = System.nanoTime();
            click(player, 2, DIRECT_BACK, firstBack);
            helper.assertTrue(!FinisherManager.isActorActive(player), "Sword dance began on the first back press");
            after(helper, fixture, 1, () -> {
                long secondBack = firstBack + TICK_NANOS;
                click(player, 3, DIRECT_BACK, secondBack);
                helper.assertTrue(FinisherManager.isActorActive(player) && StunManager.isStunned(target),
                        "Modifier double-back with a sword did not start sword dance");
                edge(player, 1, MODIFIER, RELEASE, secondBack + 2);
                assertNoWorldStop(helper, player, bystander);
                FinisherManager.cancelRoutedInputThrough(player, 3);
                helper.assertTrue(!FinisherManager.isActorActive(player) && !StunManager.isStunned(target),
                        "Direct large dance left its control after cancellation");
                near(helper, ServerRating.score(player), startingScore - 700, "Large sword dance fee");
                succeed(helper, fixture);
            });
        });
    }

    private static void assertNoWorldStop(GameTestHelper helper, ServerPlayer player, net.minecraft.world.entity.Entity bystander) {
        helper.assertTrue(TimeStopManager.snapshot(player) == null && !EntityFreezeManager.isFrozen(bystander),
                "A direct large request created a world stop or froze a bystander");
    }

    private static void sword(ServerPlayer player) {
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
    }

    static void click(ServerPlayer player, long sequence, byte binding) {
        click(player, sequence, binding, System.nanoTime());
    }

    private static void click(ServerPlayer player, long sequence, byte binding, long receipt) {
        edge(player, sequence, binding, PRESS, receipt);
        edge(player, sequence, binding, RELEASE, receipt + 1);
    }

    private static void edge(ServerPlayer player, long sequence, byte binding, byte action) {
        edge(player, sequence, binding, action, System.nanoTime());
    }

    private static void edge(ServerPlayer player, long sequence, byte binding, byte action, long receipt) {
        CombatNetworking.receiveDerived(player, new DerivedSkillInputPayload(sequence, binding, action), receipt);
    }

    private Ticket11DirectGameTests() {}
}
