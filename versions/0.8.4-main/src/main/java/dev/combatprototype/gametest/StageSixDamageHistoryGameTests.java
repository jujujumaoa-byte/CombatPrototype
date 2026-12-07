package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.defense.ParryDamageHistory;
import dev.combatprototype.defense.ParryDamageRules;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryImpactGuard;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Actual ServerPlayer damage writes, with adversarial real event listeners around the writes. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageSixDamageHistoryGameTests {
    private static void near(GameTestHelper h, double actual, double expected, String message) {
        h.assertTrue(Math.abs(actual - expected) < 1.0E-3, message + ": " + actual + " expected " + expected);
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void actualOrdinaryLossRetainsExactSourceAndIndependentId(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            DamageSource source = f.player.damageSources().magic();
            f.player.hurt(source, 5);
            f.player.invulnerableTime = 0;
            f.player.hurt(source, 3);
            var hits = ParryDamageHistory.ledger(f.player).hits();
            h.assertTrue(hits.size() == 2, "Two real hits did not create exactly two entries");
            near(h, hits.get(0).healthLoss(), 5, "First ordinary-health loss was not measured");
            near(h, hits.get(1).healthLoss(), 3, "Second ordinary-health loss was not measured");
            h.assertTrue(hits.get(0).id() != hits.get(1).id(), "Damage IDs were reused");
            h.assertTrue(hits.get(0).context().source() == source && hits.get(0).context().qualifiedAtDamage(), "Source/qualification identity lost");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void absorptionOnlyHitIsEligibleButNeverInventsOrdinaryHealthRefund(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            f.player.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(8);
            f.player.setAbsorptionAmount(8);
            f.hurt();
            var hits = ParryDamageHistory.ledger(f.player).hits();
            h.assertTrue(hits.size() == 1, "Real absorption-only hit was not captured");
            near(h, hits.getFirst().healthLoss(), 0, "Absorption was mislabelled ordinary health");
            near(h, hits.getFirst().context().absorptionLoss(), 5, "Actual absorption delta lost");
            near(h, f.player.getHealth(), 100, "Absorbed attack changed ordinary health");
            near(h, f.player.getAbsorptionAmount(), 3, "Capture changed absorbed hearts");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void mixedAbsorptionAndHealthAreStoredSeparately(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            f.player.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(3);
            f.player.setAbsorptionAmount(3);
            f.hurt();
            var hit = ParryDamageHistory.ledger(f.player).hits().getFirst();
            near(h, hit.healthLoss(), 2, "Mixed hit refunded raw damage instead of ordinary loss");
            near(h, hit.context().absorptionLoss(), 3, "Mixed hit absorption mismatch");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void healingBeforeActualWriteDoesNotHideTheTrueDamage(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            f.player.setHealth(80);
            Consumer<LivingDamageEvent.Pre> heal = event -> { if (event.getEntity() == f.player) f.player.setHealth(100); };
            NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, heal);
            try {
                f.hurt();
                near(h, f.player.getHealth(), 95, "Pre-heal fixture did not run");
                near(h, ParryDamageHistory.ledger(f.player).hits().getFirst().healthLoss(), 5,
                        "Capture used hurt-wide net change, losing real damage after a heal");
                h.succeed();
            } finally { NeoForge.EVENT_BUS.unregister(heal); }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void postListenerHealingCannotEraseActualHealthWrite(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            Consumer<LivingDamageEvent.Post> heal = event -> { if (event.getEntity() == f.player) f.player.setHealth(100); };
            NeoForge.EVENT_BUS.addListener(heal);
            try {
                f.hurt();
                near(h, f.player.getHealth(), 100, "Post-heal fixture did not run");
                near(h, ParryDamageHistory.ledger(f.player).hits().getFirst().healthLoss(), 5,
                        "Post-heal erased measured actual loss");
                h.succeed();
            } finally { NeoForge.EVENT_BUS.unregister(heal); }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void unrelatedDirectSetHealthAfterDamageCannotEnterRefundAmount(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            Consumer<LivingDamageEvent.Post> extraLoss = event -> {
                if (event.getEntity() == f.player) f.player.setHealth(f.player.getHealth() - 17);
            };
            NeoForge.EVENT_BUS.addListener(extraLoss);
            try {
                f.hurt();
                near(h, f.player.getHealth(), 78, "Direct-health compatibility fixture did not run");
                near(h, ParryDamageHistory.ledger(f.player).hits().getFirst().healthLoss(), 5,
                        "Unknown direct setHealth loss was incorrectly added to ordinary refund");
                h.succeed();
            } finally { NeoForge.EVENT_BUS.unregister(extraLoss); }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void nestedHurtEachOwnsOnlyItsExactHealthWrite(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            DamageSource outer = f.player.damageSources().magic();
            DamageSource nested = f.player.damageSources().fall();
            Consumer<LivingDamageEvent.Post> reenter = event -> {
                if (event.getEntity() == f.player && event.getSource() == outer) {
                    f.player.invulnerableTime = 0;
                    f.player.hurt(nested, 3);
                }
            };
            NeoForge.EVENT_BUS.addListener(reenter);
            try {
                f.player.hurt(outer, 5);
                var hits = ParryDamageHistory.ledger(f.player).hits();
                h.assertTrue(hits.size() == 2, "Nested hurt scopes were merged or lost");
                var outerHit = hits.stream().filter(hit -> hit.context().source() == outer).findFirst().orElseThrow();
                var nestedHit = hits.stream().filter(hit -> hit.context().source() == nested).findFirst().orElseThrow();
                near(h, outerHit.healthLoss(), 5, "Outer journal incorrectly included nested loss");
                near(h, nestedHit.healthLoss(), 3, "Nested journal lost its own actual loss");
                h.assertTrue(nestedHit.fall() && nestedHit.context().kind() == ParryDamageRules.Kind.FALL,
                        "Nested source/fall classification was inherited from parent scope");
                near(h, f.player.getHealth(), 92, "Nested actual health mismatch");
                h.succeed();
            } finally { NeoForge.EVENT_BUS.unregister(reenter); }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void zeroAndCancelledAndInvulnerabilityRejectedHitsHaveNoHistory(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            Consumer<LivingDamageEvent.Pre> zero = event -> { if (event.getEntity() == f.player) event.setNewDamage(0); };
            NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, zero);
            try { f.hurt(); } finally { NeoForge.EVENT_BUS.unregister(zero); }
            h.assertTrue(ParryDamageHistory.ledger(f.player).hits().isEmpty(), "Raw positive but final zero hit entered journal");
            Consumer<LivingIncomingDamageEvent> cancel = event -> { if (event.getEntity() == f.player) event.setCanceled(true); };
            NeoForge.EVENT_BUS.addListener(cancel);
            try { f.hurt(); } finally { NeoForge.EVENT_BUS.unregister(cancel); }
            h.assertTrue(ParryDamageHistory.ledger(f.player).hits().isEmpty(), "Cancelled hit entered journal");
            f.hurt();
            f.player.hurt(f.player.damageSources().magic(), 1);
            h.assertTrue(ParryDamageHistory.ledger(f.player).hits().size() == 1, "Invulnerability-rejected second hit entered journal");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void actualNeoForgePoisonIsNeverACompensationCandidate(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            MobEffects.POISON.value().applyEffectTick(f.player, 0);
            near(h, f.player.getHealth(), 99, "Real poison fixture did not damage health");
            h.assertTrue(ParryDamageHistory.ledger(f.player).hits().isEmpty(), "Poison became a retrospective parry candidate");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void nativeSuccessfulParryDoesNotCreateCompensatableHistory(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            f.press(1);
            f.hurt();
            h.assertTrue(f.provider.starts == 1, "Live parry fixture failed");
            h.assertTrue(ParryDamageHistory.ledger(f.player).hits().isEmpty(), "Already-parried damage was journalled for a second refund");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void realDeathInvalidatesPreviousHitsAndCannotBeReplayedToRevive(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            f.hurt();
            var ledger = ParryDamageHistory.ledger(f.player);
            var claim = ledger.reserve(ledger.hits().getFirst());
            f.player.invulnerableTime = 0;
            f.player.hurt(f.player.damageSources().magic(), 1000);
            h.assertTrue(!f.player.isAlive(), "Lethal fixture did not actually die");
            h.assertTrue(ledger.hits().isEmpty() && !ledger.commit(claim), "Death retained an old claim");
            h.assertTrue(ParryDamageHistory.ledger(f.player).hits().isEmpty(), "Lethal hit became a resurrection candidate");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void externalTeleportAndGameModeAndLogoutInvalidateClaims(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            f.hurt();
            var ledger = ParryDamageHistory.ledger(f.player);
            var claim = ledger.reserve(ledger.hits().getFirst());
            NeoForge.EVENT_BUS.post(new EntityTeleportEvent(f.player, f.player.getX() + 1, f.player.getY(), f.player.getZ()));
            h.assertTrue(ledger.hits().isEmpty() && !ledger.commit(claim), "External teleport retained pending damage");
            f.hurt();
            var modeLedger = ParryDamageHistory.ledger(f.player);
            f.player.setGameMode(GameType.CREATIVE);
            h.assertTrue(modeLedger.hits().isEmpty(), "Game mode transition retained old history");
            f.player.setGameMode(GameType.SURVIVAL);
            f.hurt();
            var logoutLedger = ParryDamageHistory.ledger(f.player);
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(f.player));
            h.assertTrue(logoutLedger.hits().isEmpty(), "Logout retained old history");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void velocityUndoRequiresExactLastWriteAndNeverChangesPosition(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            f.player.setDeltaMovement(new Vec3(0.1, 0.2, 0.3));
            Vec3 position = f.player.position();
            f.hurt();
            var context = ParryDamageHistory.ledger(f.player).hits().getFirst().context();
            Vec3 current = f.player.getDeltaMovement();
            Vec3 pushed = current.add(0.4, 0, 0);
            f.player.setDeltaMovement(pushed);
            h.assertTrue(ParryDamageHistory.appendVelocity(f.player, context.source(), current, pushed), "Same-impact extra impulse association failed");
            h.assertTrue(ParryDamageHistory.undoVelocity(f.player, context), "Unchanged recorded velocity could not be undone");
            h.assertTrue(f.player.getDeltaMovement().equals(context.velocityBefore()), "Velocity correction restored the wrong vector");
            h.assertTrue(f.player.position().equals(position), "Velocity correction rolled back position");
            Vec3 unrelated = pushed.add(1, 1, 1);
            f.player.setDeltaMovement(unrelated);
            h.assertTrue(!ParryDamageHistory.undoVelocity(f.player, context), "Later foreign velocity was overwritten");
            h.assertTrue(f.player.getDeltaMovement().equals(unrelated), "Rejected undo modified unrelated motion");
            h.succeed();
        }
    }
    @GameTest(template = "empty", timeoutTicks = 20)
    public static void outerKnockbackUndoPreservesNestedPostAttackImpulse(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            Cow left = new Cow(EntityType.COW, h.getLevel());
            Cow right = new Cow(EntityType.COW, h.getLevel());
            left.moveTo(f.player.getX() + 3, f.player.getY(), f.player.getZ());
            right.moveTo(f.player.getX(), f.player.getY(), f.player.getZ() + 3);
            DamageSource outer = f.player.damageSources().mobAttack(left);
            DamageSource nested = f.player.damageSources().mobAttack(right);
            Vec3[] nestedAfter = new Vec3[1];
            Consumer<LivingDamageEvent.Post> reenter = event -> {
                if (event.getEntity() == f.player && event.getSource() == outer) {
                    f.player.invulnerableTime = 0;
                    f.player.hurt(nested, 3);
                    nestedAfter[0] = f.player.getDeltaMovement();
                }
            };
            NeoForge.EVENT_BUS.addListener(reenter);
            try {
                f.player.setDeltaMovement(Vec3.ZERO);
                f.player.hurt(outer, 5);
                var hits = ParryDamageHistory.ledger(f.player).hits();
                var outerHit = hits.stream().filter(hit -> hit.context().source() == outer).findFirst().orElseThrow();
                h.assertTrue(nestedAfter[0] != null && nestedAfter[0].lengthSqr() > 0, "Nested attack produced no real knockback");
                h.assertTrue(ParryDamageHistory.undoVelocity(f.player, outerHit.context()), "Latest outer write was not available for undo");
                near(h, f.player.getDeltaMovement().distanceTo(nestedAfter[0]), 0,
                        "Undoing outer damage also erased the independent nested attack's impulse");
                h.succeed();
            } finally {
                NeoForge.EVENT_BUS.unregister(reenter);
                left.discard(); right.discard();
            }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void noKnockbackDamageNeverClaimsForeignPostPush(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            Vec3 foreign = new Vec3(0.7, 0.2, -0.4);
            Consumer<LivingDamageEvent.Post> push = event -> {
                if (event.getEntity() == f.player) f.player.setDeltaMovement(foreign);
            };
            NeoForge.EVENT_BUS.addListener(push);
            try {
                f.player.hurt(f.player.damageSources().fall(), 5);
                var context = ParryDamageHistory.ledger(f.player).hits().getFirst().context();
                h.assertTrue(ParryDamageHistory.undoVelocity(f.player, context), "No-op latest velocity context was rejected");
                h.assertTrue(f.player.getDeltaMovement().equals(foreign), "Fall refund erased another listener's push");
                h.succeed();
            } finally { NeoForge.EVENT_BUS.unregister(push); }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void knockbackEventPushIsPreservedOutsideTheActualOwnedSetter(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            Cow attacker = new Cow(EntityType.COW, h.getLevel());
            attacker.moveTo(f.player.getX() + 3, f.player.getY(), f.player.getZ());
            Vec3 foreign = new Vec3(0.9, 0.3, 0.2);
            Consumer<LivingKnockBackEvent> push = event -> {
                if (event.getEntity() == f.player) f.player.setDeltaMovement(foreign);
            };
            NeoForge.EVENT_BUS.addListener(push);
            try {
                f.player.hurt(f.player.damageSources().mobAttack(attacker), 5);
                var context = ParryDamageHistory.ledger(f.player).hits().getFirst().context();
                h.assertTrue(ParryDamageHistory.undoVelocity(f.player, context), "Real owned knockback did not become undoable");
                near(h, f.player.getDeltaMovement().distanceTo(foreign), 0,
                        "Whole knockback-method capture erased a foreign event-listener velocity");
                h.succeed();
            } finally { NeoForge.EVENT_BUS.unregister(push); attacker.discard(); }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void extraImpulseRequiresExactDamageSourceIdentityAndAdjoiningWrite(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            f.hurt();
            var context = ParryDamageHistory.ledger(f.player).hits().getFirst().context();
            Vec3 before = f.player.getDeltaMovement();
            Vec3 after = before.add(0.3, 0.1, 0);
            DamageSource unrelated = new DamageSource(context.source().typeHolder());
            h.assertTrue(!ParryDamageHistory.appendVelocity(f.player, unrelated, before, after),
                    "Equivalent damage type incorrectly claimed another source object's impulse");
            h.assertTrue(!ParryDamageHistory.appendVelocity(f.player, context.source(), before.add(1, 0, 0), after),
                    "A non-adjoining foreign write was associated with the damage");
            h.assertTrue(context.velocityAfter().equals(before), "Rejected association mutated the recorded impulse");
            h.succeed();
        }
    }
    @GameTest(template = "empty", timeoutTicks = 20)
    public static void sharedSourceExplosionScopesCannotAppendToTheWrongCaller(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            // The real caller objects and real hurt scopes exercise the identity boundary without
            // actually detonating blocks or requiring the player fixture to join the world entity list.
            DamageSource shared = f.player.damageSources().fall();
            Explosion outer = new Explosion(h.getLevel(), null, shared, null, f.player.getX(), f.player.getY(), f.player.getZ(),
                    0, false, Explosion.BlockInteraction.KEEP, net.minecraft.core.particles.ParticleTypes.EXPLOSION,
                    net.minecraft.core.particles.ParticleTypes.EXPLOSION_EMITTER, net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE);
            Explosion inner = new Explosion(h.getLevel(), null, shared, null, f.player.getX(), f.player.getY(), f.player.getZ(),
                    0, false, Explosion.BlockInteraction.KEEP, net.minecraft.core.particles.ParticleTypes.EXPLOSION,
                    net.minecraft.core.particles.ParticleTypes.EXPLOSION_EMITTER, net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE);
            ParryImpactGuard.enterExplosion(outer);
            try {
                f.player.hurt(shared, 5);
                ParryImpactGuard.enterExplosion(inner);
                try { f.player.invulnerableTime = 0; f.player.hurt(shared, 3); }
                finally { ParryImpactGuard.exitExplosion(inner); }
            } finally { ParryImpactGuard.exitExplosion(outer); }
            var hits = ParryDamageHistory.ledger(f.player).hits();
            var outerHit = hits.stream().filter(hit -> hit.context().caller() == outer).findFirst().orElseThrow();
            var innerHit = hits.stream().filter(hit -> hit.context().caller() == inner).findFirst().orElseThrow();
            Vec3 before = f.player.getDeltaMovement(), after = before.add(0.4, 0.1, 0.2);
            h.assertTrue(ParryDamageHistory.appendVelocity(f.player, shared, outer, before, after),
                    "Exact outer caller could not associate its adjoining impulse");
            h.assertTrue(outerHit.context().velocityAfter().equals(after), "Outer caller's own record was not updated");
            h.assertTrue(innerHit.context().velocityAfter().equals(before), "Shared DamageSource misattributed outer impulse to inner caller");
            h.assertTrue(!ParryDamageHistory.appendVelocity(f.player, shared, new Object(), before, after),
                    "Unknown caller identity acquired a damage record");
            h.succeed();
        }
    }
    private StageSixDamageHistoryGameTests() {}
}
