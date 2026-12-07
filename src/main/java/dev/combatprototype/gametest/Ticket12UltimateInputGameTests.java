package dev.combatprototype.gametest;

import dev.combatprototype.ability.Ability;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.defense.BodyslamManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.DefenseProtection;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.dimensioncut.DimensionCutManager;
import dev.combatprototype.dimensioncut.DimensionCutSession;
import dev.combatprototype.network.CombatNetworking;
import dev.combatprototype.network.DerivedSkillInputPayload;
import dev.combatprototype.rating.RatingProgression;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import dev.combatprototype.ultimate.UltimateCooldown;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import static dev.combatprototype.gametest.Ticket11TimeStopGameTests.after;
import static dev.combatprototype.gametest.Ticket11TimeStopGameTests.succeed;
import static dev.combatprototype.network.DerivedSkillInputPayload.COMPLETE;
import static dev.combatprototype.network.DerivedSkillInputPayload.MODIFIER;
import static dev.combatprototype.network.DerivedSkillInputPayload.PRESS;
import static dev.combatprototype.network.DerivedSkillInputPayload.RELEASE;
import static dev.combatprototype.network.DerivedSkillInputPayload.ULTIMATE_SNEAK;

@GameTestHolder("combatprototype_23a")
@PrefixGameTestTemplate(false)
public final class Ticket12UltimateInputGameTests {
    private static final String ARENA = "stage_two_arena";
    private static final String BATCH = "ticket_12_ultimate_input";
    private static final long FIVE_TICKS_NANOS = 250_000_000L;

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 70)
    public static void capsSneakSelectsBodyslamWithEmptyHand(GameTestHelper helper) {
        withSss(helper, fixture -> confirmWinner(helper, fixture, Ability.BODYSLAM));
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 70)
    public static void capsSneakSelectsDimensionCutWithSword(GameTestHelper helper) {
        withSss(helper, fixture -> {
            fixture.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            confirmWinner(helper, fixture, Ability.DIMENSION_CUT);
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 70)
    public static void earlyCompletionAndCapsReleaseCannotConfirm(GameTestHelper helper) {
        withSss(helper, fixture -> {
            var player = fixture.player;
            var balance = ServerRating.snapshot(player);
            long pressedAt = System.nanoTime();
            long completeAt = pressedAt + FIVE_TICKS_NANOS;
            edge(player, 1, MODIFIER, PRESS, pressedAt - 1);
            edge(player, 2, ULTIMATE_SNEAK, PRESS, pressedAt);
            edge(player, 2, ULTIMATE_SNEAK, COMPLETE, pressedAt + 200_000_000L);
            assertConfirmationOnly(helper, player, balance, "At four ticks");
            edge(player, 2, ULTIMATE_SNEAK, RELEASE, completeAt - 1);
            edge(player, 2, ULTIMATE_SNEAK, COMPLETE, completeAt);
            assertConfirmationOnly(helper, player, balance, "After releasing before five ticks");

            long nextPress = completeAt + 1;
            edge(player, 3, ULTIMATE_SNEAK, PRESS, nextPress);
            edge(player, 1, MODIFIER, RELEASE, nextPress + FIVE_TICKS_NANOS - 1);
            edge(player, 3, ULTIMATE_SNEAK, COMPLETE, nextPress + FIVE_TICKS_NANOS);
            edge(player, 3, ULTIMATE_SNEAK, RELEASE, nextPress + FIVE_TICKS_NANOS + 1);
            assertConfirmationOnly(helper, player, balance, "After rejected completion");
            succeed(helper, fixture);
        });
    }

    private static void confirmWinner(GameTestHelper helper, StageEightPunchGameTests.Fixture fixture, Ability winner) {
        var player = fixture.player;
        var balance = ServerRating.snapshot(player);
        long pressedAt = System.nanoTime();
        edge(player, 1, MODIFIER, PRESS, pressedAt - 1);
        edge(player, 2, ULTIMATE_SNEAK, PRESS, pressedAt);
        assertConfirmationOnly(helper, player, balance, "At press");

        after(helper, fixture, 5, () -> {
            assertConfirmationOnly(helper, player, balance, "Before confirmation");
            long completeAt = pressedAt + FIVE_TICKS_NANOS;
            edge(player, 2, ULTIMATE_SNEAK, COMPLETE, completeAt);
            var cut = DimensionCutManager.snapshot(player);
            helper.assertTrue(winner == Ability.BODYSLAM ? BodyslamManager.isActorActive(player) && cut == null
                            : !BodyslamManager.isActorActive(player) && cut != null && cut.timeStopSource() == null
                              && cut.branch() == DimensionCutSession.Branch.PERFECT,
                    "Expected direct SSS " + winner + " at the five-tick boundary, got " + cut);
            helper.assertTrue(DefenseProtection.immuneTo(player, player.damageSources().fall()), "Started without protection");
            edge(player, 2, ULTIMATE_SNEAK, COMPLETE, completeAt + 1);
            helper.assertTrue(UltimateCooldown.remainingShared(player) == 0,
                    "Replaying completion ended the cast or started cooldown during the show");
            edge(player, 2, ULTIMATE_SNEAK, RELEASE, completeAt + 2);
            edge(player, 1, MODIFIER, RELEASE, completeAt + 3);
            succeed(helper, fixture);
        });
    }

    private static void assertConfirmationOnly(GameTestHelper helper, ServerPlayer player,
                                               RatingProgression.Snapshot balance, String phase) {
        var rating = ServerRating.snapshot(player);
        helper.assertTrue(rating.settledUnits() == balance.settledUnits() && rating.availableUnits() == balance.availableUnits(),
                phase + " changed the settled or spendable score");
        helper.assertTrue(!ChargeManager.isCharging(player) && !BodyslamManager.isBusy(player)
                        && !CombatStatus.hasActionSession(player), phase + " started a charge or action session");
        helper.assertTrue(!player.isInvulnerable() && !player.getAbilities().invulnerable
                        && player.invulnerableTime == 0 && !DefenseProtection.immuneTo(player, player.damageSources().fall()),
                phase + " granted protection");
        helper.assertTrue(UltimateCooldown.deadline(player, UltimateCooldown.Kind.BODYSLAM) == 0
                        && UltimateCooldown.deadline(player, UltimateCooldown.Kind.DIMENSION_CUT) == 0,
                phase + " set an ultimate cooldown");
    }

    static void withSss(GameTestHelper helper, Consumer<StageEightPunchGameTests.Fixture> test) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        var player = fixture.player;
        ServerRating.basicParry(player, PerfectCounterattack.nextActionId());
        after(helper, fixture, 11, () -> redeem(player, 200));
        after(helper, fixture, 22, () -> redeem(player, 100));
        after(helper, fixture, 33, () -> redeem(player, 100));
        after(helper, fixture, 44, () -> redeem(player, 200));
        after(helper, fixture, 55, () -> {
            helper.assertTrue(ServerRating.snapshot(player).effectiveRank() == RatingRank.SSS, "Expected effective SSS rank");
            test.accept(fixture);
        });
    }

    private static void redeem(ServerPlayer player, int ticks) {
        ServerRating.redeemDodge(player, PerfectCounterattack.nextActionId(), ticks, true);
    }

    static void edge(ServerPlayer player, long token, byte binding, byte action, long receipt) {
        CombatNetworking.receiveDerived(player, new DerivedSkillInputPayload(token, binding, action), receipt);
    }

    private Ticket12UltimateInputGameTests() {}
}
