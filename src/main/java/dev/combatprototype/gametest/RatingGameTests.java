package dev.combatprototype.gametest;

import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.attack.ForcedHealthDamage;
import dev.combatprototype.attack.OrdinaryDamage;
import dev.combatprototype.attack.OrdinaryMelee;
import dev.combatprototype.attack.PunchHandler;
import dev.combatprototype.attack.PunchPrototype;
import dev.combatprototype.attack.SlashHit;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.rating.HostileHealthLossEvent;
import dev.combatprototype.rating.ServerRating;
import dev.combatprototype.state.ChargeKind;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class RatingGameTests {
    private static final String BATCH = "ticket_02_rating";

    private record LiveBase(String name, int keys, double x, double z, ChargeKind kind, boolean sprinting,
                            PunchPrototype.Charge charge, int points) {}

    @GameTestGenerator
    public static List<TestFunction> ticket02SelectedBases() {
        return List.of(
                new LiveBase("neutral", 0, 0, 1.5, ChargeKind.PUNCH, false, null, 25),
                new LiveBase("forward", PunchPrototype.FORWARD_KEY, 0, 2.2, ChargeKind.PUNCH, false, null, 35),
                new LiveBase("left", PunchPrototype.LEFT_KEY, .8, 1.5, ChargeKind.PUNCH, false, null, 30),
                new LiveBase("right", PunchPrototype.RIGHT_KEY, -.8, 1.5, ChargeKind.PUNCH, false, null, 30),
                new LiveBase("back", PunchPrototype.BACK_KEY, 0, 1.2, ChargeKind.PUNCH, false, null, 20),
                new LiveBase("sprint", PunchPrototype.FORWARD_KEY, 0, 2.8, ChargeKind.PUNCH, true, null, 45),
                new LiveBase("charged", 0, 0, 1.5, ChargeKind.PUNCH, false, PunchPrototype.charge(50), 60),
                new LiveBase("sword_sweep", 0, 0, 2, ChargeKind.SWORD, false, null, 30)
        ).stream().map(base -> new TestFunction(BATCH, "ratinggametests.ticket02base_" + base.name,
                "combatprototype:stage_two_arena", 24, 0, true, helper -> checkBase(helper, base))).toList();
    }

    private static void checkBase(GameTestHelper helper, LiveBase base) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        guard(fixture, () -> {
            Mob target = fixture.mob(base.x, 0, base.z);
            if (base.kind == ChargeKind.SWORD)
                fixture.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            fixture.player.setSprinting(base.sprinting);
            helper.assertTrue(AttackWindup.prototype(fixture.player, 1, target.getId(), base.kind, base.keys,
                    base.charge, null, false), "Could not start " + base.name);
            helper.runAfterDelay(10, () -> {
                try (fixture) {
                    helper.assertTrue(target.getHealth() < 100, base.name + " did not land");
                    score(helper, fixture.player, base.points, base.name);
                    helper.succeed();
                }
            });
        });
    }

    @GameTest(template = "stage_two_arena", batch = BATCH)
    public static void ticket02AreaCountsEffectiveTargetsAndCapsAtFour(GameTestHelper helper) {
        int[] counts = {1, 2, 3, 4, 10};
        int[] awards = {60, 78, 84, 90, 90};
        try (var fixture = new StageEightPunchGameTests.Fixture(helper)) {
            for (int index = 0; index < counts.length; index++) {
                var targets = punchTargets(fixture, counts[index]);
                var immune = fixture.mob(0, 0, 1.3);
                immune.setInvulnerable(true);
                helper.assertTrue(PunchHandler.punch(fixture.player), "Charged punch missed");
                helper.assertTrue(targets.stream().allMatch(target -> target.getHealth() < 100), "Area fixture missed a target");
                helper.assertTrue(immune.getHealth() == 100, "Area fixture damaged the protected target");
                score(helper, fixture.player, awards[index], "Area with " + counts[index] + " effective targets");
                targets.forEach(Mob::discard);
                immune.discard();
                NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(fixture.player));
            }
            helper.succeed();
        }
    }

    @GameTest(template = "stage_two_arena", batch = BATCH, timeoutTicks = 24)
    public static void ticket02DiversityAndLongComboUseOneRoundedAward(GameTestHelper helper) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        guard(fixture, () -> {
            var target = fixture.mob(0, 0, 2);
            int balance = 0;
            for (int combo = 1; combo < 30; combo++) {
                target.setHealth(100);
                target.invulnerableTime = 0;
                helper.assertTrue(PunchHandler.punch(fixture.player), "Charge " + combo + " missed");
                int award = combo <= 2 ? 60 : combo == 3 ? 51 : combo == 4 ? 36
                        : combo < 10 ? 38 : combo < 20 ? 40 : 41;
                balance += award;
                score(helper, fixture.player, balance, "Repeated charge " + combo);
            }
            target.discard();
            var targets = punchTargets(fixture, 4);
            int expected = balance + 81;
            helper.assertTrue(AttackWindup.prototype(fixture.player, 1, -1, ChargeKind.PUNCH,
                    PunchPrototype.FORWARD_KEY, null, null, false), "Could not start W punch");
            helper.runAfterDelay(8, () -> {
                try (fixture) {
                    helper.assertTrue(targets.stream().allMatch(mob -> mob.getHealth() < 100), "W punch did not hit all four targets");
                    score(helper, fixture.player, expected, "35 base, 1.5 area, 15 link, 1.2 combo");
                    helper.succeed();
                }
            });
        });
    }

    @GameTest(template = "stage_two_arena", batch = BATCH, timeoutTicks = 120)
    public static void ticket02OnlyEffectiveBehaviorRefreshesGrace(GameTestHelper helper) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        guard(fixture, () -> {
            var target = fixture.mob(0, 0, 2);
            target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
            OrdinaryMelee.resolve(fixture.player);
            score(helper, fixture.player, 25, "Initial neutral hit");
            helper.runAfterDelay(40, () -> guard(fixture, () -> {
                OrdinaryMelee.resolve(fixture.player);
                score(helper, fixture.player, 50, "Effective hit refreshes grace");
            }));
            helper.runAfterDelay(99, () -> guard(fixture, () -> {
                target.setInvulnerable(true);
                OrdinaryMelee.resolve(fixture.player);
                score(helper, fixture.player, 50, "Protected hit awards nothing");
            }));
            helper.runAfterDelay(101, () -> guard(fixture, () -> score(helper, fixture.player, 50, "Last tick of refreshed grace")));
            helper.runAfterDelay(102, () -> guard(fixture, () -> {
                score(helper, fixture.player, 49.85, "First decay tick");
                ServerRating.setPaused(fixture.player, ServerRating.Pause.RATING_TRANSITION, true);
            }));
            helper.runAfterDelay(105, () -> guard(fixture, () -> {
                score(helper, fixture.player, 49.85, "Paused decay");
                ServerRating.setPaused(fixture.player, ServerRating.Pause.RATING_TRANSITION, false);
            }));
            helper.runAfterDelay(106, () -> {
                try (fixture) {
                    score(helper, fixture.player, 49.70, "Decay resumes without charging paused ticks");
                    helper.succeed();
                }
            });
        });
    }

    @GameTest(template = "stage_two_arena", batch = BATCH)
    public static void ticket02LethalSlashSettlesOnceBeforeDeathClear(GameTestHelper helper) {
        var attacker = StageFiveEvasionGameTests.player(helper);
        var server = attacker.server;
        boolean previousPvp = server.isPvpAllowed();
        server.setPvpAllowed(true);
        try {
            checkLethalSlash(helper, attacker, 30, 5);
            checkLethalSlash(helper, attacker, 30, 40);
            helper.succeed();
        } finally {
            server.setPvpAllowed(previousPvp);
            StageFiveEvasionGameTests.cleanup(attacker);
        }
    }

    private static void checkLethalSlash(GameTestHelper helper, ServerPlayer attacker, float health, float physical) {
        try (var fixture = new StageEightPunchGameTests.Fixture(helper)) {
            var defender = fixture.player;
            defender.setHealth(health);
            ServerRating.basicParry(defender, PerfectCounterattack.nextActionId());
            var impacts = new ArrayList<HostileHealthLossEvent>();
            var balances = new ArrayList<Double>();
            Consumer<HostileHealthLossEvent> listener = event -> {
                if (event.player != defender) return;
                impacts.add(event);
                balances.add(ServerRating.score(defender));
            };
            NeoForge.EVENT_BUS.addListener(listener);
            try {
                SlashHit.resolve(attacker, defender, new ForcedHealthDamage.Target(defender, null), physical, 40);
                helper.assertTrue(!defender.isAlive(), "Slash did not kill the defender");
                helper.assertTrue(impacts.size() == 1 && impacts.getFirst().healthLost == health
                        && impacts.getFirst().maxHealth == 100 && impacts.getFirst().source.getEntity() == attacker,
                        "Expected one aggregated hostile loss before death clear; physical=" + physical + ", impacts=" + impacts.size());
                helper.assertTrue(balances.equals(List.of(400.0)), "Lethal loss should debit 100 before clear: " + balances);
                score(helper, defender, 0, "Death clears ordinary rating");
            } finally {
                NeoForge.EVENT_BUS.unregister(listener);
            }
        }
    }

    private static List<Mob> punchTargets(StageEightPunchGameTests.Fixture fixture, int count) {
        var targets = new ArrayList<Mob>();
        for (int index = 0; index < count; index++)
            targets.add(fixture.mob((index % 4 - 1.5) * .5, 0, 1.7 + index / 4 * .4));
        return targets;
    }

    private static void score(GameTestHelper helper, ServerPlayer player, double expected, String label) {
        StageEightPunchGameTests.near(helper, ServerRating.score(player), expected, label);
    }

    private static void guard(StageEightPunchGameTests.Fixture fixture, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException | Error failure) {
            fixture.close();
            throw failure;
        }
    }

    @GameTest(template = "stage_two_arena", batch = "ticket_02_rating")
    public static void ticket02ArmorAndProtectionUseTheActualReceipt(GameTestHelper helper) {
        try (var fixture = new StageEightPunchGameTests.Fixture(helper)) {
            var target = fixture.mob(0, 0, 2);
            target.getAttribute(Attributes.ARMOR).setBaseValue(30);
            target.getAttribute(Attributes.ARMOR_TOUGHNESS).setBaseValue(20);
            target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
            var receipts = new ArrayList<OrdinaryDamage.Receipt>();
            OrdinaryMelee.resolve(fixture.player, receipts::add);
            helper.assertTrue(receipts.size() == 1 && receipts.getFirst().effective(), "High armor did not return an effective native hit: " + receipts);
            helper.assertTrue(receipts.getFirst().effectiveHealthLoss() < 1, "Expected armor to mitigate the native 1 HP fist hit");
            helper.assertTrue(ServerRating.score(fixture.player) == 25, "Effective hit did not award the selected full base score");
            LogUtils.getLogger().info("ticket02 high armor: receipt={} score={}", receipts.getFirst(), ServerRating.score(fixture.player));
            target.setInvulnerable(true);
            receipts.clear();
            OrdinaryMelee.resolve(fixture.player, receipts::add);
            helper.assertTrue(receipts.size() == 1 && !receipts.getFirst().effective(), "Protected target produced creditable evidence: " + receipts);
            helper.assertTrue(ServerRating.score(fixture.player) == 25, "Invulnerability produced rating");
            LogUtils.getLogger().info("ticket02 protected: receipt={} score={}", receipts.getFirst(), ServerRating.score(fixture.player));
            helper.succeed();
        }
    }

    @GameTest(template = "stage_two_arena", batch = "ticket_02_rating")
    public static void ticket02HealthWritesShareOneWindowAndLogoutClears(GameTestHelper helper) {
        try (var fixture = new StageEightPunchGameTests.Fixture(helper)) {
            var player = fixture.player;
            ServerRating.basicParry(player, PerfectCounterattack.nextActionId());
            var impacts = new ArrayList<HostileHealthLossEvent>();
            Consumer<HostileHealthLossEvent> listener = event -> { if (event.player == player) impacts.add(event); };
            NeoForge.EVENT_BUS.addListener(listener);
            try {
                int[] losses = {5, 15, 30, 1};
                double[] scores = {470, 440, 400, 400};
                for (int index = 0; index < losses.length; index++) {
                    var enemy = fixture.mob(index - 4, 0, -2);
                    player.invulnerableTime = 0;
                    helper.assertTrue(player.hurt(player.damageSources().mobAttack(enemy), losses[index]), "Expected actual hostile damage");
                    helper.assertTrue(ServerRating.score(player) == scores[index], "Incorrect global damage-window total");
                }
                var enemy = fixture.mob(3, 0, -2);
                player.invulnerableTime = 0;
                player.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(10);
                player.setAbsorptionAmount(10);
                player.hurt(player.damageSources().mobAttack(enemy), 5);
                player.setAbsorptionAmount(0);
                player.invulnerableTime = 0;
                player.hurt(player.damageSources().fall(), 5);
                helper.assertTrue(impacts.size() == 4 && impacts.getLast().healthLost == 1, "Unexpected raw hostile losses: "
                        + impacts.stream().map(impact -> impact.healthLost).toList());
                helper.assertTrue(ServerRating.score(player) == 400, "Absorption or environment changed rating");
                NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(player));
                helper.assertTrue(ServerRating.score(player) == 0, "Logout retained ordinary rating");
            } finally {
                NeoForge.EVENT_BUS.unregister(listener);
            }
            helper.succeed();
        }
    }
}
