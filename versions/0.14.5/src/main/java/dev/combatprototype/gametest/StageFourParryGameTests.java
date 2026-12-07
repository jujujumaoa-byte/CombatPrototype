package dev.combatprototype.gametest;

import com.mojang.authlib.GameProfile;
import dev.combatprototype.CombatMod;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.defense.ParryEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.defense.ParryTimeline;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.ParryInputPayload;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Real ServerPlayer.hurt integration, not FakePlayer's permanent invulnerability override.
 * Test providers support only their fixture UUID and exercise the dispatcher contract; they do
 * not implement, enable, or prove the future time-stop/phase/dodge gameplay effects.
 */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageFourParryGameTests {
    static final class TestEffect implements ParryEffects.RunningEffect {
        boolean active = true;
        boolean refuseStop;
        int stops;
        @Override public boolean isActive() { return active; }
        @Override public int remainingTicks() { return active ? 40 : 0; }
        @Override public void stop() { if (!refuseStop) active = false; stops++; }
    }
    static final class TestProvider implements ParryEffects.Provider {
        final UUID owner;
        int starts;
        boolean failToStart;
        ParryOutcome selected;
        TestEffect effect;
        TestProvider(UUID owner) { this.owner = owner; }
        @Override public boolean supports(ServerPlayer player, ParryOutcome outcome) { return player.getUUID().equals(owner); }
        @Override public ParryEffects.RunningEffect start(ServerPlayer player, ParryOutcome outcome) {
            starts++; selected = outcome;
            if (failToStart) return null;
            effect = new TestEffect();
            return effect;
        }
    }
    static final class Fixture implements AutoCloseable {
        final ServerPlayer player;
        final ResourceLocation providerId;
        final TestProvider provider;
        Fixture(GameTestHelper h, boolean installProvider) {
            player = realPlayer(h, new GameProfile(UUID.randomUUID(), "ParryRealTest"));
            provider = new TestProvider(player.getUUID());
            providerId = ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "gametest/parry/" + player.getUUID());
            if (installProvider) ParryEffects.register(providerId, provider);
        }
        void press(long token) {
            ParryManager.handle(player, new ParryInputPayload(token, ParryInputPayload.PRESS, ParryManager.clock(player)));
        }
        void hurt() {
            player.invulnerableTime = 0;
            player.hurt(player.damageSources().magic(), 5);
        }
        @Override public void close() {
            ParryManager.cancel(player); ChargeManager.cancel(player);
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(player));
            ParryEffects.unregister(providerId);
            player.discard();
        }
    }
    private static ServerPlayer realPlayer(GameTestHelper h, GameProfile profile) {
        ServerPlayer player = new ServerPlayer(h.getLevel().getServer(), h.getLevel(), profile, ClientInformation.createDefault());
        // This is only a transport stub. The target remains a genuine ServerPlayer for damage checks.
        player.connection = FakePlayerFactory.get(h.getLevel(), new GameProfile(UUID.randomUUID(), "ParryTransport")).connection;
        Vec3 at = h.absoluteVec(new Vec3(2.5, 2, 2.5));
        player.moveTo(at.x, at.y, at.z, 0, 0);
        player.setGameMode(GameType.SURVIVAL);
        player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
        player.getAttribute(Attributes.ARMOR).setBaseValue(0);
        player.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(0);
        player.setHealth(100);
        // ServerPlayer.tick owns the real spawn protection counter; do not mock hurt or access that field.
        for (int i = 0; i < 61; i++) player.tick();
        player.invulnerableTime = 0;
        player.setDeltaMovement(Vec3.ZERO);
        return player;
    }
    private static void near(GameTestHelper h, double actual, double expected, String message) {
        h.assertTrue(Math.abs(actual - expected) < 1.0E-3, message + ": " + actual + " expected " + expected);
    }
    private static void selectedAt(GameTestHelper h, int age, ParryOutcome expected) {
        Fixture f = new Fixture(h, true);
        f.press(1);
        Runnable check = () -> {
            try {
                f.hurt();
                near(h, f.player.getHealth(), 100, "Successful parry should cancel the current ordinary health loss");
                h.assertTrue(f.provider.starts == 1 && f.provider.selected == expected, "Wrong actual-damage parry tier at tick " + age);
                h.assertTrue(ParryManager.timeline(f.player).state() == ParryTimeline.State.ACTIVE, "Real effect was not committed");
                h.succeed();
            } finally { f.close(); }
        };
        if (age == 0) check.run(); else h.runAfterDelay(age, check);
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void actualDamageAtTickZeroSelectsTimeStop(GameTestHelper h) { selectedAt(h, 0, ParryOutcome.TIME_STOP); }
    @GameTest(template = "empty", timeoutTicks = 30)
    public static void actualDamageAtTickTwoStillSelectsTimeStop(GameTestHelper h) { selectedAt(h, 2, ParryOutcome.TIME_STOP); }
    @GameTest(template = "empty", timeoutTicks = 30)
    public static void actualDamageAtTickOneSelectsTimeStop(GameTestHelper h) { selectedAt(h, 1, ParryOutcome.TIME_STOP); }
    @GameTest(template = "empty", timeoutTicks = 30)
    public static void actualDamageAtTickThreeSelectsPhasePerUserCorrection(GameTestHelper h) { selectedAt(h, 3, ParryOutcome.PHASE); }
    @GameTest(template = "empty", timeoutTicks = 30)
    public static void actualDamageAtTickTwelveSelectsPhase(GameTestHelper h) { selectedAt(h, 12, ParryOutcome.PHASE); }
    @GameTest(template = "empty", timeoutTicks = 30)
    public static void actualDamageAtTickThirteenSelectsPhasePerUserCorrection(GameTestHelper h) { selectedAt(h, 13, ParryOutcome.PHASE); }
    @GameTest(template = "empty", timeoutTicks = 30)
    public static void actualDamageAtTickFiveSelectsPhase(GameTestHelper h) { selectedAt(h, 5, ParryOutcome.PHASE); }
    @GameTest(template = "empty", timeoutTicks = 30)
    public static void actualDamageAtTickTenStillSelectsPhase(GameTestHelper h) { selectedAt(h, 10, ParryOutcome.PHASE); }
    @GameTest(template = "empty", timeoutTicks = 40)
    public static void actualDamageAtTickFourteenSelectsDodge(GameTestHelper h) { selectedAt(h, 14, ParryOutcome.DODGE); }
    @GameTest(template = "empty", timeoutTicks = 40)
    public static void actualDamageAtTickThirtyStillSelectsDodge(GameTestHelper h) { selectedAt(h, 30, ParryOutcome.DODGE); }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void fallDamageInTheEarliestWindowCanOnlySelectDodge(GameTestHelper h) {
        try (Fixture f = new Fixture(h, true)) {
            f.press(1);
            f.player.hurt(f.player.damageSources().fall(), 5);
            h.assertTrue(f.provider.starts == 1 && f.provider.selected == ParryOutcome.DODGE, "Early landing damage selected time stop/phase");
            near(h, f.player.getHealth(), 100, "Parried fall still took ordinary health");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void absentProviderLeavesActualDamageAndWindowIntact(GameTestHelper h) {
        try (Fixture f = new Fixture(h, false)) {
            // This simultaneously proves the real-player fixture has no inherited FakePlayer immunity.
            f.press(1); f.hurt();
            near(h, f.player.getHealth(), 95, "Missing effect provider granted pretend immunity or fixture cannot take damage");
            h.assertTrue(ParryManager.timeline(f.player).state() == ParryTimeline.State.WINDOW, "Missing provider falsely committed success");
            h.assertTrue(f.provider.starts == 0, "Unregistered provider was called");
            f.hurt(); near(h, f.player.getHealth(), 90, "Unavailable effect prevented subsequent real damage");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void failedProviderAbortsWithoutConsumingDamageOrCallingSuccess(GameTestHelper h) {
        try (Fixture f = new Fixture(h, true)) {
            f.provider.failToStart = true;
            f.press(1); f.hurt();
            near(h, f.player.getHealth(), 95, "Failed activation consumed real damage");
            h.assertTrue(f.provider.starts == 1 && f.provider.effect == null, "Failure fixture did not run");
            h.assertTrue(ParryManager.timeline(f.player).state() == ParryTimeline.State.WINDOW, "Failed activation became success/cooldown");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void successfulDamageClearsHarmfulEffectsKeepsBenefitsAndOnlySuppressesThatKnockback(GameTestHelper h) {
        try (Fixture f = new Fixture(h, true)) {
            f.player.addEffect(new MobEffectInstance(MobEffects.POISON, 100, 0));
            f.player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 100, 0));
            f.player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 100, 0));
            f.player.setRemainingFireTicks(80);
            f.press(1); f.hurt();
            near(h, f.player.getHealth(), 100, "Successful parry lost health");
            h.assertTrue(!f.player.hasEffect(MobEffects.POISON) && !f.player.hasEffect(MobEffects.MOVEMENT_SLOWDOWN), "Harmful effect survived success");
            h.assertTrue(f.player.hasEffect(MobEffects.MOVEMENT_SPEED), "Beneficial effect was removed");
            h.assertTrue(!f.player.isOnFire(), "Burning survived success");
            near(h, f.player.getDeltaMovement().horizontalDistanceSqr(), 0, "Current parried hurt applied knockback");
            f.player.knockback(0.4, 1, 0);
            h.assertTrue(f.player.getDeltaMovement().horizontalDistanceSqr() > 0.01, "Unrelated later knockback was incorrectly blocked");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void zeroFinalDamageCannotStartAnEffect(GameTestHelper h) {
        try (Fixture f = new Fixture(h, true)) {
            Consumer<LivingDamageEvent.Pre> zero = event -> { if (event.getEntity() == f.player) event.setNewDamage(0); };
            NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, zero);
            try {
                f.press(1); f.hurt();
                h.assertTrue(f.provider.starts == 0, "A zero-damage attempt triggered a successful parry");
                h.assertTrue(ParryManager.timeline(f.player).state() == ParryTimeline.State.WINDOW, "Zero damage consumed the input window");
                h.succeed();
            } finally { NeoForge.EVENT_BUS.unregister(zero); }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void laterSamePriorityDamageRewriteCannotConsumeHealthOrAbsorptionAfterCommittedSuccess(GameTestHelper h) {
        try (Fixture f = new Fixture(h, true)) {
            f.player.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(12);
            f.player.setAbsorptionAmount(12);
            int[] rewrites = {0};
            Consumer<LivingDamageEvent.Pre> rewrite = event -> {
                if (event.getEntity() == f.player) { event.setNewDamage(5); rewrites[0]++; }
            };
            // Registered after ParryManager at the same priority, deliberately restoring damage after success.
            NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, rewrite);
            try {
                f.press(1); f.hurt();
                h.assertTrue(rewrites[0] == 1 && f.provider.starts == 1, "Late rewrite/success fixture did not run");
                near(h, f.player.getHealth(), 100, "Post-success listener restored normal health loss");
                near(h, f.player.getAbsorptionAmount(), 12, "Post-success listener consumed absorption");
                h.succeed();
            } finally { NeoForge.EVENT_BUS.unregister(rewrite); }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void cancellationCannotStartCooldownUntilProviderActuallyReportsStopped(GameTestHelper h) {
        Fixture f = new Fixture(h, true);
        f.press(1); f.hurt();
        f.provider.effect.refuseStop = true;
        f.press(2);
        try {
            h.assertTrue(f.provider.effect.active && f.provider.effect.stops == 1, "Refusing effect fixture unexpectedly stopped");
            h.assertTrue(ParryManager.timeline(f.player).state() == ParryTimeline.State.ACTIVE,
                    "A stop request alone started successful cooldown before the effect ended");
            h.assertTrue(ParryManager.timeline(f.player).cooldownRemaining(ParryManager.clock(f.player)) == 0,
                    "Still-active effect already has a running cooldown");
            f.provider.effect.refuseStop = false;
            f.provider.effect.stop();
        } catch (RuntimeException | Error error) { f.provider.effect.refuseStop = false; f.close(); throw error; }
        h.runAfterDelay(1, () -> {
            try {
                h.assertTrue(ParryManager.timeline(f.player).state() == ParryTimeline.State.COOLDOWN, "Actual effect end did not begin cooldown");
                h.assertTrue(ParryManager.timeline(f.player).cooldownRemaining(ParryManager.clock(f.player)) == 249,
                        "Actual stop did not begin its half success cooldown at the end tick");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = "empty", timeoutTicks = 65)
    public static void failedWindowCooldownStartsAtExpiryAndRejectsReplayedPress(GameTestHelper h) {
        Fixture f = new Fixture(h, true);
        f.press(1);
        h.runAfterDelay(31, () -> {
            f.press(2);
            h.assertTrue(ParryManager.timeline(f.player).state() == ParryTimeline.State.COOLDOWN, "Window did not expire after inclusive tick30");
            h.assertTrue(ParryManager.timeline(f.player).cooldownRemaining(ParryManager.clock(f.player)) == 20, "Failure cooldown start wrong");
        });
        h.runAfterDelay(51, () -> {
            try {
                f.press(2);
                h.assertTrue(ParryManager.timeline(f.player).state() == ParryTimeline.State.IDLE, "Previously rejected press replayed after cooldown");
                f.press(3);
                h.assertTrue(ParryManager.timeline(f.player).state() == ParryTimeline.State.WINDOW, "Fresh press could not open at tick51");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = "empty", timeoutTicks = 300)
    public static void activeEffectDoesNotStartCooldownAndRightCancelIsItsOwnPress(GameTestHelper h) {
        Fixture f = new Fixture(h, true);
        f.press(1); f.hurt();
        h.runAfterDelay(31, () -> {
            h.assertTrue(ParryManager.timeline(f.player).state() == ParryTimeline.State.ACTIVE, "Cooldown counted from original success while effect remained active");
            f.press(2);
            h.assertTrue(f.provider.effect.stops == 1 && !f.provider.effect.active, "Cancel press did not stop actual effect once");
            h.assertTrue(ParryManager.timeline(f.player).state() == ParryTimeline.State.COOLDOWN, "Cancel press also opened a new window");
            h.assertTrue(ParryManager.timeline(f.player).cooldownRemaining(ParryManager.clock(f.player)) == 250, "Success cooldown did not start from effect end");
            f.press(2); f.press(3);
            h.assertTrue(f.provider.starts == 1, "Duplicate/cooldown press restarted effect");
        });
        h.runAfterDelay(281, () -> {
            try {
                f.press(4);
                h.assertTrue(ParryManager.timeline(f.player).state() == ParryTimeline.State.WINDOW, "Fresh independent press could not open after success cooldown");
                f.hurt();
                h.assertTrue(f.provider.starts == 2, "New valid press/damage failed to activate");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void rightPressCancelsChargeAndOldReleaseCannotAttack(GameTestHelper h) {
        try (Fixture f = new Fixture(h, true)) {
            ChargeManager.handle(f.player, new ChargeInputPayload(1, ChargeInputPayload.START, -1));
            h.assertTrue(ChargeManager.isCharging(f.player), "Charge fixture failed to start");
            f.press(1);
            h.assertTrue(!ChargeManager.isCharging(f.player), "Right press did not cancel current charge");
            h.assertTrue(f.player.getAttribute(Attributes.MOVEMENT_SPEED).getModifier(ChargeControl.SPEED_ID) == null, "Charge speed modifier leaked");
            ChargeManager.handle(f.player, new ChargeInputPayload(1, ChargeInputPayload.RELEASE, -1));
            h.assertTrue(f.provider.starts == 0, "Press or canceled release activated without real damage");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void cloneCleanupStopsEffectAndPreservesConnectionTokenHistory(GameTestHelper h) {
        try (Fixture f = new Fixture(h, true)) {
            f.press(1); f.hurt();
            ServerPlayer clone = realPlayer(h, f.player.getGameProfile());
            try {
                NeoForge.EVENT_BUS.post(new PlayerEvent.Clone(clone, f.player, true));
                h.assertTrue(!f.provider.effect.active && f.provider.effect.stops == 1, "Clone retained prior effect");
                ParryManager.handle(clone, new ParryInputPayload(1, ParryInputPayload.PRESS, ParryManager.clock(clone)));
                var timeline = ParryManager.timeline(clone);
                h.assertTrue(timeline.lastToken() == 1 && timeline.state() == ParryTimeline.State.COOLDOWN
                        && timeline.cooldownRemaining(ParryManager.clock(clone)) == 250, "Clone lost the prior cooldown or token");
                ParryManager.handle(clone, new ParryInputPayload(2, ParryInputPayload.PRESS, ParryManager.clock(clone)));
                h.assertTrue(timeline.lastToken() == 2 && timeline.state() == ParryTimeline.State.COOLDOWN, "A fresh press bypassed the retained cooldown");
                h.succeed();
            } finally {
                ParryManager.cancel(clone);
                NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(clone));
                clone.discard();
            }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void logoutStopsEffectAndNewConnectionCanRestartTokenSequence(GameTestHelper h) {
        try (Fixture f = new Fixture(h, true)) {
            f.press(1); f.hurt();
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(f.player));
            h.assertTrue(!f.provider.effect.active && f.provider.effect.stops == 1, "Logout retained actual effect");
            f.press(1);
            var timeline = ParryManager.timeline(f.player);
            h.assertTrue(timeline.lastToken() == 1 && timeline.state() == ParryTimeline.State.COOLDOWN
                    && timeline.cooldownRemaining(ParryManager.clock(f.player)) == 250, "New connection lost cooldown or could not restart its token sequence");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void staleOriginalLifecycleEventsCannotCancelReboundClone(GameTestHelper h) {
        try (Fixture f = new Fixture(h, true)) {
            f.press(1);
            ServerPlayer clone = realPlayer(h, f.player.getGameProfile());
            try {
                NeoForge.EVENT_BUS.post(new PlayerEvent.Clone(clone, f.player, true));
                ParryManager.handle(clone, new ParryInputPayload(2, ParryInputPayload.PRESS, ParryManager.clock(clone)));
                h.assertTrue(ParryManager.timeline(clone).state() == ParryTimeline.State.WINDOW, "Clone could not open fresh window");
                ParryManager.cancel(f.player);
                NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(f.player));
                h.assertTrue(ParryManager.timeline(clone).state() == ParryTimeline.State.WINDOW, "Old entity cleanup canceled clone state");
                clone.invulnerableTime = 0;
                clone.hurt(clone.damageSources().magic(), 5);
                h.assertTrue(f.provider.starts == 1 && ParryManager.timeline(clone).state() == ParryTimeline.State.ACTIVE,
                        "Stale lifecycle event removed new window or its connection token history");
                h.succeed();
            } finally {
                ParryManager.cancel(clone);
                NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(clone));
                clone.discard();
            }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void actualEndCallbackRequiresCurrentInactiveEffectAndStartsCooldownImmediately(GameTestHelper h) {
        try (Fixture f = new Fixture(h, true)) {
            f.press(1); f.hurt();
            h.assertTrue(!ParryManager.effectEnded(f.player, f.provider.effect), "An active effect ended cooldown early");
            h.assertTrue(!ParryManager.effectEnded(f.player, new TestEffect()), "Foreign effect callback changed state");
            f.provider.effect.stop();
            h.assertTrue(ParryManager.effectEnded(f.player, f.provider.effect), "Actual end callback was rejected");
            h.assertTrue(ParryManager.timeline(f.player).cooldownRemaining(ParryManager.clock(f.player)) == 250,
                    "End callback waited for a later tick or shortened cooldown");
            h.assertTrue(!ParryManager.effectEnded(f.player, f.provider.effect), "Repeated end callback restarted cooldown");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void damageWhileAirborneStillUsesTimingAndDuplicateDamageDoesNotReactivate(GameTestHelper h) {
        try (Fixture f = new Fixture(h, true)) {
            f.player.setOnGround(false); f.press(1); f.hurt();
            h.assertTrue(f.provider.selected == ParryOutcome.TIME_STOP, "Airborne direct damage was mistaken for landing damage");
            f.press(1); f.hurt();
            h.assertTrue(f.provider.starts == 1, "Same press/damage loop reactivated while effect was already active");
            // Test effect has no generic invulnerability; a distinct later attack is outside the canceled attempt.
            near(h, f.player.getHealth(), 95, "Test provider accidentally granted permanent generic immunity");
            h.succeed();
        }
    }
    private StageFourParryGameTests() {}
}
