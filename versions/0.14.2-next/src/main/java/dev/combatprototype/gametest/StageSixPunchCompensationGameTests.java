package dev.combatprototype.gametest;

import com.mojang.authlib.GameProfile;
import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.KnockbackWallCollision;
import dev.combatprototype.attack.PunchHandler;
import dev.combatprototype.defense.ParryClockSync;
import dev.combatprototype.defense.ParryDamageHistory;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryTimeline;
import dev.combatprototype.network.ParryClockProbePayload;
import dev.combatprototype.network.ParryClockReplyPayload;
import dev.combatprototype.network.ParryInputPayload;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Actual PunchHandler ray/hurt/strong knockback; the victim uses genuine ServerPlayer damage code. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageSixPunchCompensationGameTests {
    private static final String ARENA = "stage_two_arena";

    private static ServerPlayer attacker(GameTestHelper h, double z, float yaw) {
        // Group selection respects canHarmPlayer. NeoForge FakePlayer deliberately always returns
        // false there, so a real PvP source is required, with the same transport-only stub as the victim.
        ServerPlayer player = StageFiveEvasionGameTests.player(h);
        Vec3 at = h.absoluteVec(new Vec3(8.5, 1, z));
        player.moveTo(at.x, at.y, at.z, yaw, 0);
        player.setGameMode(GameType.SURVIVAL);
        player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        return player;
    }

    private static final class Fixture implements AutoCloseable {
        final GameTestHelper h;
        final StageFourParryGameTests.Fixture parry;
        final ServerPlayer victim, source;
        final ParryClockProbePayload probe;
        final boolean previousPvp;
        Fixture(GameTestHelper h) {
            this.h = h;
            // GameTestServer leaves MinecraftServer's PvP flag false. Exercise the real permitted
            // player-vs-player path, then restore this test environment setting on close.
            previousPvp = h.getLevel().getServer().isPvpAllowed();
            h.getLevel().getServer().setPvpAllowed(true);
            parry = new StageFourParryGameTests.Fixture(h, true);
            victim = parry.player;
            Vec3 at = h.absoluteVec(new Vec3(8.5, 1, 4.5));
            victim.moveTo(at.x, at.y, at.z, 0, 0);
            victim.setOnGround(true);
            h.getLevel().addNewPlayer(victim);
            source = attacker(h, 2.5, 0);
            probe = ParryClockSync.probe(victim);
            h.assertTrue(ParryClockSync.reply(victim,
                    new ParryClockReplyPayload(probe.epoch(), probe.nonce(), probe.serverTick())), "Authentic clock echo failed");
        }
        void punch(ServerPlayer player) {
            victim.invulnerableTime = 0;
            h.assertTrue(PunchHandler.punch(player), "The actual release ray did not damage the indexed genuine player");
        }
        void compensate() {
            ParryManager.handle(victim, new ParryInputPayload(1, ParryInputPayload.PRESS, probe.serverTick(), probe.epoch()));
        }
        @Override public void close() {
            try {
                KnockbackWallCollision.clear(victim);
                h.getLevel().removePlayerImmediately(victim, Entity.RemovalReason.DISCARDED);
                parry.close();
                NeoForge.EVENT_BUS.post(new net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent(source));
                source.discard();
            } finally { h.getLevel().getServer().setPvpAllowed(previousPvp); }
        }
    }

    private static void near(GameTestHelper h, double actual, double expected, String message) {
        h.assertTrue(Math.abs(actual - expected) < 1.0E-4, message + ": " + actual + " expected " + expected);
    }

    @GameTest(template = ARENA, batch = "v014_rejected_impulse", timeoutTicks = 20)
    public static void nextTickImpulseBelongsOnlyToTheParriedHit(GameTestHelper h) {
        var f = new Fixture(h);
        var other = attacker(h, 6.5, 180);
        try {
            var original = f.source.damageSources().playerAttack(f.source);
            ParryManager.handle(f.victim, new ParryInputPayload(1, ParryInputPayload.PRESS, f.probe.serverTick(), f.probe.epoch()));
            h.assertTrue(ParryManager.timeline(f.victim).state() == ParryTimeline.State.WINDOW, "Fixture did not open the live window");
            float before = f.victim.getHealth();
            f.victim.hurt(original, 5);
            h.assertTrue(f.parry.provider.starts == 1 && f.victim.getHealth() == before, "First attack was not parried");
            h.runAfterDelay(1, () -> {
                try {
                    Vec3 self = new Vec3(.14, .03, -.1);
                    f.victim.setDeltaMovement(self);
                    PunchHandler.applyStrongKnockback(f.source, f.victim, original);
                    h.assertTrue(f.victim.getDeltaMovement().equals(self), "Canceled hit overwrote next-tick player movement");
                    var independent = other.damageSources().playerAttack(other);
                    PunchHandler.applyStrongKnockback(other, f.victim, independent);
                    h.assertTrue(!f.victim.getDeltaMovement().equals(self), "Other player's independent impulse suppressed");
                    f.victim.setDeltaMovement(self);
                    PunchHandler.applyStrongKnockback(f.source, f.victim, f.source.damageSources().playerAttack(f.source));
                    h.assertTrue(!f.victim.getDeltaMovement().equals(self), "Fresh hit from original attacker suppressed");
                    f.victim.invulnerableTime = 0;
                    f.victim.hurt(original, 3);
                    h.assertTrue(f.victim.getHealth() < before, "New damage invocation reusing the object was blocked");
                    f.victim.setDeltaMovement(self);
                    PunchHandler.applyStrongKnockback(f.source, f.victim, original);
                    h.assertTrue(!f.victim.getDeltaMovement().equals(self), "New invocation inherited old suppression");
                    h.succeed();
                } finally { other.discard(); f.close(); }
            });
        } catch (RuntimeException | Error failure) { other.discard(); f.close(); throw failure; }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void latePunchParryRefundsTenAndCancelsOnlyItsOwnStrongLaunch(GameTestHelper h) {
        try (var f = new Fixture(h)) {
            f.punch(f.source);
            near(h, f.victim.getHealth(), 90, "Normal charged punch damage changed");
            h.assertTrue(f.victim.getDeltaMovement().horizontalDistance() > 1 && KnockbackWallCollision.isTracked(f.victim),
                    "Normal strong punch knockback or wall tracking changed");
            var hit = ParryDamageHistory.ledger(f.victim).hits().getFirst();
            h.assertTrue(hit.context().velocityAfter().equals(f.victim.getDeltaMovement()), "Post-hurt strong impulse was absent from its own hit");
            f.compensate();
            near(h, f.victim.getHealth(), 100, "The completed late parry did not refund exactly this punch's ordinary loss");
            h.assertTrue(ParryManager.timeline(f.victim).state() == ParryTimeline.State.ACTIVE, "No real effect committed");
            near(h, f.victim.getDeltaMovement().lengthSqr(), 0, "The same punch's extra strong knockback survived compensation");
            h.assertTrue(!KnockbackWallCollision.isTracked(f.victim), "The parried punch could still create a later wall stun");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void earlierPunchCompensationPreservesAReplacementLaunchFromAnotherAttacker(GameTestHelper h) {
        try (var f = new Fixture(h)) {
            f.punch(f.source);
            var replacementSource = attacker(h, 6.5, 180);
            f.punch(replacementSource);
            h.assertTrue(f.victim.getDeltaMovement().lengthSqr() > 0, "Replacement launch had no velocity");
            h.assertTrue(KnockbackWallCollision.isTracked(f.victim), "Second punch did not install its own launch");
            f.compensate();
            near(h, f.victim.getHealth(), 90, "Earlier claim refunded both ten-point punches");
            h.assertTrue(KnockbackWallCollision.isTracked(f.victim), "An old launch callback removed another attacker's replacement launch");
            h.assertTrue(f.victim.getDeltaMovement().equals(Vec3.ZERO), "Confirmation must stop existing motion without removing the independent launch tracker");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void failedEffectProviderKeepsPunchHealthLossVelocityAndWallTracking(GameTestHelper h) {
        try (var f = new Fixture(h)) {
            f.punch(f.source);
            Vec3 velocity = f.victim.getDeltaMovement();
            f.parry.provider.failToStart = true;
            f.compensate();
            near(h, f.victim.getHealth(), 90, "Failed effect granted a refund");
            h.assertTrue(f.victim.getDeltaMovement().equals(velocity), "Failed effect removed normal punch movement");
            h.assertTrue(KnockbackWallCollision.isTracked(f.victim), "Failed provider consumed the real punch launch");
            h.assertTrue(ParryManager.timeline(f.victim).state() == ParryTimeline.State.WINDOW, "Failed provider falsely committed success");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void anExternalVelocityWriteDoesNotPreventExactOwnedLaunchCancellation(GameTestHelper h) {
        try (var f = new Fixture(h)) {
            f.punch(f.source);
            Vec3 foreignVelocity = new Vec3(0.6, 0.2, -0.4);
            f.victim.setDeltaMovement(foreignVelocity);
            f.compensate();
            near(h, f.victim.getHealth(), 100, "Safe velocity skip incorrectly blocked health compensation");
            h.assertTrue(f.victim.getDeltaMovement().equals(Vec3.ZERO), "Previously written velocity must stop at success");
            f.victim.push(foreignVelocity.x, foreignVelocity.y, foreignVelocity.z);
            h.assertTrue(f.victim.getDeltaMovement().equals(foreignVelocity), "New unrelated push was blocked after confirmation");
            h.assertTrue(!KnockbackWallCollision.isTracked(f.victim), "Safe velocity skip left the canceled attack's launch armed");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void ordinaryCowPunchKeepsExistingDamageAndFlightWithoutPlayerHistory(GameTestHelper h) {
        ServerPlayer source = attacker(h, 2.5, 0);
        // A cow is shorter than a standing player's horizontal eye ray; aim at its body.
        source.setXRot(20);
        Cow cow = new Cow(EntityType.COW, h.getLevel());
        cow.getAttribute(Attributes.MAX_HEALTH).setBaseValue(40);
        cow.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(0);
        cow.setHealth(40);
        Vec3 at = h.absoluteVec(new Vec3(8.5, 1, 4.5));
        cow.moveTo(at.x, at.y, at.z, 0, 0);
        cow.setOnGround(true);
        cow.setNoAi(true);
        h.getLevel().addFreshEntity(cow);
        try {
            h.assertTrue(PunchHandler.punch(source), "The unchanged release ray did not hit the cow");
            near(h, cow.getHealth(), 30, "Non-player punch damage changed");
            h.assertTrue(cow.getDeltaMovement().horizontalDistance() > 1 && KnockbackWallCollision.isTracked(cow),
                    "Non-player strong punch or wall detection was weakened");
            h.succeed();
        } finally {
            KnockbackWallCollision.clear(cow);
            cow.discard();
        }
    }
    private static void foreignStrongKnockbackEvent(GameTestHelper h, boolean nestedKnockback) {
        try (var f = new Fixture(h)) {
            boolean[] invoked = {false};
            Consumer<LivingKnockBackEvent> foreign = event -> {
                if (event.getEntity() != f.victim || event.getStrength() <= 1 || invoked[0]) return;
                invoked[0] = true;
                if (nestedKnockback) f.victim.knockback(0.7, 1, 0);
                else f.victim.setDeltaMovement(f.victim.getDeltaMovement().add(0.6, 0.2, -0.4));
            };
            NeoForge.EVENT_BUS.addListener(foreign);
            try {
                f.punch(f.source);
                h.assertTrue(f.victim.getDeltaMovement().lengthSqr() > 0, "Foreign push did not reach the fixture");
                h.assertTrue(invoked[0] && KnockbackWallCollision.isTracked(f.victim), "Strong punch did not exercise the real event listener");
                f.compensate();
                near(h, f.victim.getHealth(), 100, "Foreign event work incorrectly prevented the ordinary-health refund");
                h.assertTrue(f.victim.getDeltaMovement().equals(Vec3.ZERO), "Successful defense did not clear accumulated motion once");
                h.assertTrue(!KnockbackWallCollision.isTracked(f.victim), "Foreign velocity prevented exact owned launch cleanup");
                h.succeed();
            } finally { NeoForge.EVENT_BUS.unregister(foreign); }
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void strongPunchEventForeignPushIsNeverAttributedToTheRefundedHit(GameTestHelper h) {
        foreignStrongKnockbackEvent(h, false);
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void nestedDirectKnockbackInStrongPunchEventIsNotTheOuterInvocation(GameTestHelper h) {
        foreignStrongKnockbackEvent(h, true);
    }
    private StageSixPunchCompensationGameTests() {}
    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void punchNestedInsideAnExplosionListenerKeepsItsOwnCallerAndLaunch(GameTestHelper h) {
        try (var f = new Fixture(h)) {
            var explosion = new net.minecraft.world.level.Explosion(h.getLevel(), null,
                    f.victim.getX(), f.victim.getY(), f.victim.getZ(), 0, false,
                    net.minecraft.world.level.Explosion.BlockInteraction.KEEP);
            dev.combatprototype.defense.ParryImpactGuard.enterExplosion(explosion);
            try { f.punch(f.source); }
            finally { dev.combatprototype.defense.ParryImpactGuard.exitExplosion(explosion); }
            var hit = ParryDamageHistory.ledger(f.victim).hits().getFirst();
            h.assertTrue(hit.context().caller() == f.source, "Unrelated outer explosion stole a nested punch's caller");
            f.compensate();
            near(h, f.victim.getHealth(), 100, "Nested punch ordinary damage did not refund");
            near(h, f.victim.getDeltaMovement().lengthSqr(), 0, "Nested punch strong impulse was not associated with its own hit");
            h.assertTrue(!KnockbackWallCollision.isTracked(f.victim), "Outer explosion prevented the exact punch launch cleanup");
            h.succeed();
        }
    }
}
