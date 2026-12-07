package dev.combatprototype.gametest;

import static dev.combatprototype.gametest.StageEightPunchGameTests.near;
import static dev.combatprototype.gametest.Ticket11TimeStopGameTests.after;
import static dev.combatprototype.gametest.Ticket11TimeStopGameTests.succeed;
import static dev.combatprototype.gametest.Ticket11TimeStopGameTests.withS;
import static dev.combatprototype.network.DerivedSkillInputPayload.ATTACK;
import static dev.combatprototype.network.DerivedSkillInputPayload.DIRECT_ATTACK;
import static dev.combatprototype.network.DerivedSkillInputPayload.MODIFIER;
import static dev.combatprototype.network.DerivedSkillInputPayload.PRESS;
import static dev.combatprototype.network.DerivedSkillInputPayload.RELEASE;

import dev.combatprototype.ability.Ability;
import dev.combatprototype.attack.CombatDamageSources;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.defense.SusanooManager;
import dev.combatprototype.network.CombatNetworking;
import dev.combatprototype.network.DerivedSkillInputPayload;
import dev.combatprototype.playerrage.PlayerRage;
import dev.combatprototype.rating.ServerRating;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("combatprototype_14")
@PrefixGameTestTemplate(false)
public final class Ticket14AdvancedGameTests {
    private static final String TEMPLATE = "stage_two_arena";
    private static final String TEMPLATE_NAMESPACE = "combatprototype_23a";
    private static final String BATCH = "ticket_14_advanced";

    @GameTest(template = TEMPLATE, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 175)
    public static void smallDirectGuardCreditsHalfOnlyAfterSettlement(GameTestHelper helper) {
        withA(helper, fixture -> blockedGrip(helper, fixture, Ability.SMALL_SUSANOO, false));
    }

    @GameTest(template = TEMPLATE, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 175)
    public static void largeDirectGuardCreditsHalfOnlyAfterSettlement(GameTestHelper helper) {
        withS(helper, fixture -> blockedGrip(helper, fixture, Ability.LARGE_SUSANOO, false));
    }

    @GameTest(template = TEMPLATE, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 65)
    public static void equipmentInterruptCannotTurnBlockedGripIntoFailureCredit(GameTestHelper helper) {
        withA(helper, fixture -> blockedGrip(helper, fixture, Ability.SMALL_SUSANOO, true));
    }

    @GameTest(template = TEMPLATE, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 70)
    public static void ownedFireballLossAfterBlockedGripPreventsFailureCredit(GameTestHelper helper) {
        withA(helper, fixture -> {
            var player = fixture.player;
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            edge(player, MODIFIER, PRESS, 1);
            var target = guardedTarget(helper, fixture, () -> edge(player, DIRECT_ATTACK, PRESS, 2));
            edge(player, DIRECT_ATTACK, RELEASE, 2);
            edge(player, MODIFIER, RELEASE, 1);
            edge(player, ATTACK, PRESS, 3);
            after(helper, fixture, 30, () -> {
                helper.assertTrue(!SusanooManager.isActorActive(player) && target.getHealth() < 100,
                        "The owned fireball failed to cause native loss and complete the grab");
                near(helper, PlayerRage.rage(player), 0, "A successful fireball rules out attack failure");
                succeed(helper, fixture);
            });
        });
    }

    private static void blockedGrip(GameTestHelper helper, StageEightPunchGameTests.Fixture fixture,
                                    Ability ability, boolean cancel) {
        var player = fixture.player;
        boolean large = ability == Ability.LARGE_SUSANOO;
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        double initialScore = ServerRating.score(player);
        helper.assertTrue(!SusanooManager.startDirect(player, large, 1), "Empty grab reached commitment");
        near(helper, PlayerRage.rage(player), 0, "Empty grab rage");
        near(helper, ServerRating.score(player), initialScore, "Empty grab fee");

        guardedTarget(helper, fixture, () -> helper.assertTrue(SusanooManager.startDirect(player, large, 2),
                "Credible defended target did not commit"));
        if (cancel) player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        after(helper, fixture, cancel ? 2 : SusanooManager.HOLD_TICKS + 1, () -> {
            helper.assertTrue(!SusanooManager.isActorActive(player), "Grab failed to close");
            near(helper, ServerRating.score(player), initialScore - ability.cost(), "Owned grab fee");
            near(helper, PlayerRage.rage(player), cancel ? 0 : 9, "Settled direct grab rage");
            succeed(helper, fixture);
        });
    }

    private static Mob guardedTarget(GameTestHelper helper, StageEightPunchGameTests.Fixture fixture, Runnable cast) {
        var player = fixture.player;
        var target = fixture.mob(0, 0, 3);
        Consumer<LivingShieldBlockEvent> shield = event -> {
            if (event.getEntity() == target && event.getDamageSource().is(CombatDamageSources.SUSANOO)) {
                event.setBlocked(true);
                event.setShieldDamage(0);
            }
        };
        NeoForge.EVENT_BUS.addListener(shield);
        try {
            cast.run();
            helper.assertTrue(SusanooManager.isActorActive(player), "Grab released before settlement");
            near(helper, target.getHealth(), 100, "Fully blocked native grip");
            near(helper, PlayerRage.rage(player), 0, "No rage while the transaction runs");
        } finally {
            NeoForge.EVENT_BUS.unregister(shield);
        }
        return target;
    }

    private static void edge(ServerPlayer player, byte binding, byte action, long token) {
        CombatNetworking.receiveDerived(player, new DerivedSkillInputPayload(token, binding, action), System.nanoTime());
    }

    private static void withA(GameTestHelper helper, Consumer<StageEightPunchGameTests.Fixture> test) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        var player = fixture.player;
        ServerRating.basicParry(player, PerfectCounterattack.nextActionId());
        after(helper, fixture, 11, () -> {
            ServerRating.redeemDodge(player, PerfectCounterattack.nextActionId(), 200, true);
            after(helper, fixture, 11, () -> test.accept(fixture));
        });
    }

    private Ticket14AdvancedGameTests() {}
}
