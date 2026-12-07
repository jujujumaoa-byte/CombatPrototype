package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.defense.BuiltinDefenseEffects;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.ParryClockSync;
import dev.combatprototype.defense.ParryDamageHistory;
import dev.combatprototype.defense.ParryEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.defense.ParryTimeline;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.network.ParryClockReplyPayload;
import dev.combatprototype.network.ParryInputPayload;
import java.util.function.Consumer;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real hurt/write/history/dispatcher integration; packet transmission alone is a transport stub. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageSixLatencyGameTests {
    private static final long CLIENT_SAMPLE = 100_000;
    private static final Map<ServerPlayer, Long> SAMPLES = new WeakHashMap<>();

    /** Answer a real server-issued nonce, rather than injecting a testing clock offset. */
    private static long calibrate(GameTestHelper h, ServerPlayer player) {
        var probe = ParryClockSync.probe(player);
        h.assertTrue(ParryClockSync.reply(player, new ParryClockReplyPayload(probe.epoch(), probe.nonce(), probe.serverTick())),
                "The authentic probe/reply clock sample was not accepted");
        SAMPLES.put(player, probe.serverTick());
        h.assertTrue(ParryClockSync.ready(player), "A valid clock sample did not become ready");
        return probe.epoch();
    }
    private static void press(ServerPlayer player, long epoch, long clientTick, long token) {
        // The symbolic baseline keeps tier fixtures readable; packets echo an actual received server tick.
        long beaconTick = Math.addExact(SAMPLES.get(player), Math.subtractExact(clientTick, CLIENT_SAMPLE));
        ParryManager.handle(player, new ParryInputPayload(token, ParryInputPayload.PRESS, beaconTick, epoch));
    }
    private static void hurt(ServerPlayer player, float amount) {
        player.invulnerableTime = 0;
        player.hurt(player.damageSources().magic(), amount);
    }
    private static void near(GameTestHelper h, double actual, double expected, String message) {
        h.assertTrue(Math.abs(actual - expected) < 1.0E-3, message + ": " + actual + " expected " + expected);
    }
    private static void lateTier(GameTestHelper h, int age, ParryOutcome expected) {
        var f = new StageFourParryGameTests.Fixture(h, true);
        long epoch = calibrate(h, f.player);
        Runnable check = () -> {
            try {
                hurt(f.player, 5);
                near(h, f.player.getHealth(), 95, "The attack must really damage health before the input arrives");
                press(f.player, epoch, CLIENT_SAMPLE, 1);
                near(h, f.player.getHealth(), 100, "Late accepted parry did not refund this hit's ordinary health");
                h.assertTrue(f.provider.starts == 1 && f.provider.selected == expected, "Wrong historical parry tier at age " + age);
                h.assertTrue(ParryManager.timeline(f.player).state() == ParryTimeline.State.ACTIVE, "Historical success did not commit the actual provider");
                h.succeed();
            } finally { f.close(); }
        };
        if (age == 0) check.run(); else h.runAfterDelay(age, check);
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void lateInputAtAgeZeroSelectsTimeStop(GameTestHelper h) { lateTier(h, 0, ParryOutcome.TIME_STOP); }
    @GameTest(template = "empty", timeoutTicks = 20)
    public static void lateInputAtAgeTwoSelectsTimeStop(GameTestHelper h) { lateTier(h, 2, ParryOutcome.TIME_STOP); }
    @GameTest(template = "empty", timeoutTicks = 20)
    public static void lateInputAtAgeFiveSelectsPhase(GameTestHelper h) { lateTier(h, 5, ParryOutcome.PHASE); }
    @GameTest(template = "empty", timeoutTicks = 20)
    public static void lateInputAtAgeTenSelectsPhase(GameTestHelper h) { lateTier(h, 10, ParryOutcome.PHASE); }
    @GameTest(template = "empty", timeoutTicks = 20)
    public static void lateInputAtAgeFourteenSelectsDodge(GameTestHelper h) { lateTier(h, 14, ParryOutcome.DODGE); }
    @GameTest(template = "empty", timeoutTicks = 30)
    public static void lateInputAtAgeTwentySelectsDodge(GameTestHelper h) { lateTier(h, 20, ParryOutcome.DODGE); }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void lateFallInEarliestWindowStillSelectsOnlyDodge(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            long epoch = calibrate(h, f.player);
            f.player.hurt(f.player.damageSources().fall(), 5);
            press(f.player, epoch, CLIENT_SAMPLE, 1);
            near(h, f.player.getHealth(), 100, "Historical fall health was not restored");
            h.assertTrue(f.provider.selected == ParryOutcome.DODGE, "Historical fall selected time stop or phase");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void absorptionAndOrdinaryHealthAreMeasuredSeparately(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            long epoch = calibrate(h, f.player);
            f.player.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(20);
            f.player.setAbsorptionAmount(5);
            hurt(f.player, 10);
            near(h, f.player.getHealth(), 95, "Mixed absorption fixture did not lose exactly five ordinary health");
            near(h, f.player.getAbsorptionAmount(), 0, "Mixed fixture did not consume its absorption");
            press(f.player, epoch, CLIENT_SAMPLE, 1);
            near(h, f.player.getHealth(), 100, "Historical refund used raw damage instead of actual ordinary health loss");
            near(h, f.player.getAbsorptionAmount(), 0, "Historical compensation restored yellow absorption hearts");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void absorptionOnlyImpactCanTriggerWithoutRestoringAbsorption(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            long epoch = calibrate(h, f.player);
            f.player.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(20);
            f.player.setAbsorptionAmount(5);
            hurt(f.player, 3);
            near(h, f.player.getHealth(), 100, "Absorption-only hit lost ordinary health");
            near(h, f.player.getAbsorptionAmount(), 2, "Absorption-only fixture did not take its real hit");
            press(f.player, epoch, CLIENT_SAMPLE, 1);
            h.assertTrue(f.provider.starts == 1, "A real absorption-only impact was omitted from history");
            near(h, f.player.getAbsorptionAmount(), 2, "Absorption-only parry refunded yellow hearts");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void sameTickDistinctHitsRefundOnlyTheFirstActualHit(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            long epoch = calibrate(h, f.player);
            hurt(f.player, 5); hurt(f.player, 7);
            near(h, f.player.getHealth(), 88, "Two-hit fixture did not apply both real attacks");
            var hits = ParryDamageHistory.ledger(f.player).hits();
            h.assertTrue(hits.size() == 2 && hits.get(0).id() != hits.get(1).id(), "Same-tick damage IDs were merged");
            press(f.player, epoch, CLIENT_SAMPLE, 1);
            near(h, f.player.getHealth(), 93, "Late parry refunded another attack or all damage in the tick");
            h.assertTrue(f.provider.starts == 1, "Multiple historical hits started multiple effects");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void postDamageHealingDoesNotHideTheActualHealthWrite(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            long epoch = calibrate(h, f.player);
            f.player.setHealth(50);
            Consumer<LivingDamageEvent.Post> heal = event -> { if (event.getEntity() == f.player) f.player.heal(3); };
            NeoForge.EVENT_BUS.addListener(heal);
            try {
                hurt(f.player, 5);
                near(h, f.player.getHealth(), 48, "Post-damage healing fixture did not run");
                press(f.player, epoch, CLIENT_SAMPLE, 1);
                near(h, f.player.getHealth(), 53, "Refund measured net hurt health instead of this attack's actual five-point write");
                h.succeed();
            } finally { NeoForge.EVENT_BUS.unregister(heal); }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void unrelatedPostDamageHealthMutationIsNotClaimedByTheAttack(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            long epoch = calibrate(h, f.player);
            Consumer<LivingDamageEvent.Post> extra = event -> {
                if (event.getEntity() == f.player) f.player.setHealth(f.player.getHealth() - 3);
            };
            NeoForge.EVENT_BUS.addListener(extra);
            try {
                hurt(f.player, 5);
                near(h, f.player.getHealth(), 92, "Independent post-damage mutation did not run");
                press(f.player, epoch, CLIENT_SAMPLE, 1);
                near(h, f.player.getHealth(), 97, "Refund captured unrelated health mutation inside the wider hurt call");
                h.succeed();
            } finally { NeoForge.EVENT_BUS.unregister(extra); }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void nestedPostDamageKeepsSeparateIdsAndActualImpactOrdering(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            long epoch = calibrate(h, f.player);
            boolean[] entered = {false};
            Consumer<LivingDamageEvent.Post> nested = event -> {
                if (event.getEntity() == f.player && !entered[0]) { entered[0] = true; hurt(f.player, 7); }
            };
            NeoForge.EVENT_BUS.addListener(nested);
            try {
                hurt(f.player, 5);
                near(h, f.player.getHealth(), 88, "Nested hit fixture did not apply both attacks");
                var hits = ParryDamageHistory.ledger(f.player).hits();
                h.assertTrue(hits.size() == 2 && hits.get(0).id() != hits.get(1).id(), "Nested hurt reused an outer damage ID");
                h.assertTrue(hits.stream().anyMatch(hit -> hit.healthLoss() == 5)
                                && hits.stream().anyMatch(hit -> hit.healthLoss() == 7), "Nested loss was counted twice or merged");
                press(f.player, epoch, CLIENT_SAMPLE, 1);
                near(h, f.player.getHealth(), 93, "Completion order replaced actual outer-first impact ordering");
                h.succeed();
            } finally { NeoForge.EVENT_BUS.unregister(nested); }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void rejectedZeroDamageDoesNotBecomeACompensationCandidate(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            long epoch = calibrate(h, f.player);
            Consumer<LivingDamageEvent.Pre> zero = event -> { if (event.getEntity() == f.player) event.setNewDamage(0); };
            NeoForge.EVENT_BUS.addListener(zero);
            try { hurt(f.player, 5); } finally { NeoForge.EVENT_BUS.unregister(zero); }
            h.assertTrue(ParryDamageHistory.ledger(f.player).hits().isEmpty(), "Zero damage created historical authority");
            press(f.player, epoch, CLIENT_SAMPLE, 1);
            h.assertTrue(f.provider.starts == 0, "Rejected damage triggered a historical effect");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void successfulCompensationClearsHarmfulEffectsAndPreservesHelpfulEffects(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            long epoch = calibrate(h, f.player);
            hurt(f.player, 5);
            f.player.addEffect(new MobEffectInstance(MobEffects.POISON, 100));
            f.player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 100));
            f.player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 100));
            f.player.setRemainingFireTicks(100);
            press(f.player, epoch, CLIENT_SAMPLE, 1);
            h.assertTrue(!f.player.hasEffect(MobEffects.POISON) && !f.player.hasEffect(MobEffects.MOVEMENT_SLOWDOWN)
                    && !f.player.isOnFire(), "Historical success retained a harmful effect or burning");
            h.assertTrue(f.player.hasEffect(MobEffects.MOVEMENT_SPEED), "Historical success removed a beneficial effect");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void refundNeverExceedsCurrentMaximumHealth(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            long epoch = calibrate(h, f.player);
            hurt(f.player, 5);
            f.player.setHealth(99);
            press(f.player, epoch, CLIENT_SAMPLE, 1);
            near(h, f.player.getHealth(), 100, "Historical refund exceeded the current health cap");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void refundStopsMotionOnceAndAllowsIndependentPushAfterCommit(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            long epoch = calibrate(h, f.player);
            var attacker = new net.minecraft.world.entity.animal.Cow(net.minecraft.world.entity.EntityType.COW, h.getLevel());
            attacker.setPos(f.player.position().add(2, 0, 0));
            f.player.invulnerableTime = 0;
            f.player.hurt(f.player.damageSources().mobAttack(attacker), 5);
            attacker.discard();
            var hit = ParryDamageHistory.ledger(f.player).hits().getFirst();
            Vec3 later = new Vec3(0.2, 0.4, 0.6);
            h.assertTrue(hit.context().velocityAfter().subtract(hit.context().velocityBefore()).lengthSqr() > 0,
                    "The fixture must include a real attack impulse before testing intervening velocity");
            f.player.setDeltaMovement(f.player.getDeltaMovement().add(later));
            press(f.player, epoch, CLIENT_SAMPLE, 1);
            near(h, f.player.getDeltaMovement().length(), 0, "Historical parry did not stop all three axes at commit");
            f.player.push(later.x, later.y, later.z);
            near(h, f.player.getDeltaMovement().distanceTo(later), 0, "Later independent motion was suppressed");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void failedProviderDoesNotRefundOrClearEffects(GameTestHelper h) {
        var f = new StageFourParryGameTests.Fixture(h, true);
        long epoch = calibrate(h, f.player);
        h.runAfterDelay(20, () -> {
            try {
                hurt(f.player, 5);
                f.player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 100));
                f.provider.failToStart = true;
                press(f.player, epoch, CLIENT_SAMPLE, 1);
                near(h, f.player.getHealth(), 95, "Unavailable provider granted a historical health refund");
                h.assertTrue(f.player.hasEffect(MobEffects.MOVEMENT_SLOWDOWN), "Failed activation cleared harmful effects");
                h.assertTrue(ParryManager.timeline(f.player).state() == ParryTimeline.State.WINDOW
                        && ParryManager.timeline(f.player).windowElapsed(ParryManager.clock(f.player)) == 20,
                        "Failed provider moved the original window deadline");
                h.succeed();
            } finally { f.close(); }
        });
    }

    private static void rejectStamp(GameTestHelper h, int clientDelta, boolean wrongEpoch) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            long epoch = calibrate(h, f.player);
            hurt(f.player, 5);
            press(f.player, wrongEpoch ? epoch + 1 : epoch, CLIENT_SAMPLE + clientDelta, 1);
            near(h, f.player.getHealth(), 95, "Untrusted timestamp/epoch refunded real damage");
            h.assertTrue(f.provider.starts == 0, "Untrusted timestamp/epoch started an effect");
            h.assertTrue(ParryManager.timeline(f.player).lastToken() == 1, "Rejected fresh token was not consumed");
            h.succeed();
        }
    }
    @GameTest(template = "empty", timeoutTicks = 20)
    public static void wrongEpochCannotRefundDamage(GameTestHelper h) { rejectStamp(h, 0, true); }
    @GameTest(template = "empty", timeoutTicks = 60)
    public static void overLateInputCannotRefundDamage(GameTestHelper h) {
        var f = new StageFourParryGameTests.Fixture(h, true);
        long epoch = calibrate(h, f.player);
        hurt(f.player, 5);
        h.runAfterDelay(41, () -> {
            try {
                press(f.player, epoch, CLIENT_SAMPLE, 1);
                near(h, f.player.getHealth(), 95, "A real input older than the configured 40-tick bound refunded damage");
                h.assertTrue(f.provider.starts == 0, "Over-late transport started a historical effect");
                h.succeed();
            } finally { f.close(); }
        });
    }
    @GameTest(template = "empty", timeoutTicks = 20)
    public static void futureInputOutsideToleranceCannotRefundDamage(GameTestHelper h) { rejectStamp(h, 3, false); }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void staleEpochAfterResetCannotClaimEarlierHistory(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            long epoch = calibrate(h, f.player);
            hurt(f.player, 5);
            ParryClockSync.reset(f.player);
            press(f.player, epoch, CLIENT_SAMPLE, 1);
            near(h, f.player.getHealth(), 95, "Previous connection epoch claimed history after reset");
            h.assertTrue(f.provider.starts == 0, "Stale epoch started an effect");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void unsynchronizedInputUsesReceiptWithoutHistoricalRefund(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            hurt(f.player, 5);
            f.press(1);
            near(h, f.player.getHealth(), 95, "Unmeasured client time was trusted for a historical refund");
            h.assertTrue(f.provider.starts == 0 && ParryManager.timeline(f.player).state() == ParryTimeline.State.WINDOW,
                    "Unsynchronized timely input did not retain ordinary receipt-time behavior");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void replayAndActiveCancelCannotRefundASecondHit(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            long epoch = calibrate(h, f.player);
            hurt(f.player, 5); press(f.player, epoch, CLIENT_SAMPLE, 1);
            near(h, f.player.getHealth(), 100, "First compensation failed");
            hurt(f.player, 7);
            press(f.player, epoch, CLIENT_SAMPLE, 1);
            near(h, f.player.getHealth(), 93, "Replayed input refunded another damage entry");
            press(f.player, epoch, CLIENT_SAMPLE, 2);
            near(h, f.player.getHealth(), 93, "Cancel press also compensated a second attack");
            h.assertTrue(f.provider.starts == 1 && !f.provider.effect.active
                    && ParryManager.timeline(f.player).state() == ParryTimeline.State.COOLDOWN,
                    "Active cancellation reopened the historical window");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void deadPlayerIsNeverRevivedByLateInput(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            long epoch = calibrate(h, f.player);
            f.player.setHealth(3); hurt(f.player, 5);
            h.assertTrue(!f.player.isAlive(), "Lethal damage fixture did not die");
            press(f.player, epoch, CLIENT_SAMPLE, 1);
            h.assertTrue(!f.player.isAlive() && f.player.getHealth() <= 0 && f.provider.starts == 0,
                    "Historical parry revived a dead player");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void teleportLifecycleClearsPreviousDamageHistory(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            long epoch = calibrate(h, f.player);
            hurt(f.player, 5);
            NeoForge.EVENT_BUS.post(new EntityTeleportEvent(f.player, f.player.getX() + 1, f.player.getY(), f.player.getZ()));
            h.assertTrue(ParryDamageHistory.ledger(f.player).hits().isEmpty(), "Teleport retained previous location's damage IDs");
            press(f.player, epoch, CLIENT_SAMPLE, 1);
            near(h, f.player.getHealth(), 95, "Teleport lifecycle claimed old health loss");
            h.assertTrue(f.provider.starts == 0, "Teleport reused an old damage event");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void mappedInputWithoutHistoryRetainsOnlyOriginalRemainingWindow(GameTestHelper h) {
        var f = new StageFourParryGameTests.Fixture(h, true);
        long epoch = calibrate(h, f.player);
        h.runAfterDelay(10, () -> {
            try {
                press(f.player, epoch, CLIENT_SAMPLE, 1);
                h.assertTrue(ParryManager.timeline(f.player).windowElapsed(ParryManager.clock(f.player)) == 10,
                        "Mapped input silently restarted a full receipt-time window");
                hurt(f.player, 5);
                h.assertTrue(f.provider.selected == ParryOutcome.PHASE, "Future hit ignored the original input age");
                near(h, f.player.getHealth(), 100, "Valid remaining-window live hit was not parried");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = "empty", timeoutTicks = 50)
    public static void thirtyTickTransportDelayCanStillMatchAnEarlierRealHit(GameTestHelper h) {
        var f = new StageFourParryGameTests.Fixture(h, true);
        long epoch = calibrate(h, f.player);
        hurt(f.player, 5);
        h.runAfterDelay(30, () -> {
            try {
                press(f.player, epoch, CLIENT_SAMPLE, 1);
                near(h, f.player.getHealth(), 100, "Input arriving after the 20-tick window failed to match its actual earlier hit");
                h.assertTrue(f.provider.starts == 1 && f.provider.selected == ParryOutcome.TIME_STOP,
                        "Transport delay was confused with press-to-impact age");
                h.succeed();
            } finally { f.close(); }
        });
    }

    private static ResourceLocation actualProvider(ServerPlayer player) {
        var id = ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "gametest/latency_actual/" + player.getUUID());
        ParryEffects.register(id, new ParryEffects.Provider() {
            @Override public boolean supports(ServerPlayer candidate, ParryOutcome outcome) { return candidate == player; }
            @Override public ParryEffects.RunningEffect start(ServerPlayer candidate, ParryOutcome outcome) {
                return BuiltinDefenseEffects.activate(candidate, outcome);
            }
        });
        return id;
    }

    @GameTest(template = "stage_two_arena", timeoutTicks = 20)
    public static void lateCompensationStartsActualPhaseAndItsRealImmunity(GameTestHelper h) {
        ServerPlayer player = StageFiveEvasionGameTests.player(h);
        ResourceLocation provider = actualProvider(player);
        long epoch = calibrate(h, player);
        h.runAfterDelay(5, () -> {
            try {
                hurt(player, 5); press(player, epoch, CLIENT_SAMPLE, 1);
                h.assertTrue(EvasiveEffects.isPhased(player), "Historical phase used a placeholder effect");
                near(h, player.getHealth(), 100, "Actual phase did not refund its historical hit");
                hurt(player, 7);
                near(h, player.getHealth(), 100, "Actual historical phase did not protect a later ordinary attack");
                h.succeed();
            } finally { StageFiveEvasionGameTests.cleanup(player); ParryEffects.unregister(provider); }
        });
    }

    @GameTest(template = "stage_two_arena", batch = "stage6_late_actual_time_stop", timeoutTicks = 20)
    public static void lateCompensationStartsActualTimeStopAndItsRealImmunity(GameTestHelper h) {
        ServerPlayer player = StageFiveEvasionGameTests.player(h);
        ResourceLocation provider = actualProvider(player);
        try {
            long epoch = calibrate(h, player);
            hurt(player, 5); press(player, epoch, CLIENT_SAMPLE, 1);
            h.assertTrue(TimeStopManager.isOwnerActive(player), "Historical time stop used a placeholder effect");
            near(h, player.getHealth(), 100, "Actual time stop did not refund its historical hit");
            hurt(player, 7);
            near(h, player.getHealth(), 100, "Actual historical time stop did not protect its owner");
            h.succeed();
        } finally { StageFiveEvasionGameTests.cleanup(player); ParryEffects.unregister(provider); }
    }

    private StageSixLatencyGameTests() {}
}
