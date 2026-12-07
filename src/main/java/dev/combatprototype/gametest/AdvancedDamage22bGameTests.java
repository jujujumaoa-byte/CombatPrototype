package dev.combatprototype.gametest;

import static dev.combatprototype.attack.ForcedHealthDamage.Reason.PERFECT_DIMENSION_CUT;
import static dev.combatprototype.attack.ForcedHealthDamage.Reason.SUPER_BODYSLAM;

import dev.combatprototype.CombatMod;
import dev.combatprototype.ability.Ability;
import dev.combatprototype.ability.AbilityRequest;
import dev.combatprototype.ability.AbilityTransaction.Execution;
import dev.combatprototype.ability.AbilityTransactions;
import dev.combatprototype.attack.CombatDamageSources;
import dev.combatprototype.attack.CombatHitScope;
import dev.combatprototype.attack.ForcedHealthDamage;
import dev.combatprototype.attack.LethalDamage;
import dev.combatprototype.compatibility.SlashTargetAdapter;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.mixin.LivingEntityDamageAccess;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("combatprototype_22b")
@PrefixGameTestTemplate(false)
public final class AdvancedDamage22bGameTests {
    private static final String ARENA = "stage_two_arena";
    private static final String TEMPLATE_NAMESPACE = "combatprototype_23a";
    private static final String BATCH = "ticket_22b";
    private static final Set<Entity> ADAPTED = Collections.newSetFromMap(new IdentityHashMap<>());
    private static final String REQUIRED_FLOOR = "combatprototype_gametest_22b_required_floor";
    private static final String CLOSED_PHASE = "combatprototype_gametest_22b_closed_phase";
    private static final float NATIVE_BUCKET = 0.1F;
    private static boolean fixtureRegistered;

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 65)
    public static void eng10RequiredPhaseStopsDamageAndDiscardsOverflow(GameTestHelper helper) {
        withUltimate(helper, Ability.DIMENSION_CUT, (fixture, execution) -> {
            var player = fixture.player;
            var target = bucketedTarget(fixture);
            ADAPTED.add(target);
            target.addTag(REQUIRED_FLOOR);
            var source = CombatDamageSources.dimensionCut(player);
            try (var hit = CombatHitScope.open(target, source, true)) {
                var permit = ForcedHealthDamage.prepare(PERFECT_DIMENSION_CUT, execution, player, target, source, hit);
                helper.assertTrue(permit != null, "Known phase floor rejected a valid Perfect Dimension Cut");
                float nativeAmount = permit.limitNative(100);
                near(helper, nativeAmount, 20, "Raw native amount at the starting floor");
                helper.assertTrue(hit.hurtSkill(target, nativeAmount), "Native damage bucket rejected the hit");
                near(helper, target.getHealth(), 319.9, "Health after the native damage bucket");
                helper.assertTrue(permit.finish(100), "Valid direct component did not spend its permit");
                near(helper, target.getHealth(), 300, "Health after the required phase floor");
                helper.assertTrue(!permit.finish(100), "Direct component permitted a replay");
            }

            target.removeTag(REQUIRED_FLOOR);
            var laterCause = CombatDamageSources.dimensionCut(player);
            try (var hit = CombatHitScope.open(target, laterCause, true)) {
                helper.assertTrue(ForcedHealthDamage.prepare(PERFECT_DIMENSION_CUT, execution, player, target, laterCause, hit) == null,
                        "The same execution reclaimed the core after its next phase opened");
            }
            near(helper, target.getHealth(), 300, "Health in the next phase of the same execution");
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 65)
    public static void eng10PhaseWindowCanDenyBeforeOrAfterNativeDamage(GameTestHelper helper) {
        withUltimate(helper, Ability.DIMENSION_CUT, (fixture, execution) -> {
            var player = fixture.player;
            var denied = bucketedTarget(fixture);
            ADAPTED.add(denied);
            denied.addTag(CLOSED_PHASE);
            var source = CombatDamageSources.dimensionCut(player);
            try (var hit = CombatHitScope.open(denied, source, true)) {
                helper.assertTrue(ForcedHealthDamage.prepare(PERFECT_DIMENSION_CUT, execution, player, denied, source, hit) == null,
                        "A closed adapter window granted direct damage");
                helper.assertTrue(hit.hurtSkill(denied, 100), "Closed window fixture did not accept its native component");
                near(helper, denied.getHealth(), 319.9, "Health when the adapter requires native-only damage");
            }

            var closing = fixture.mob(1, 0, 2);
            ADAPTED.add(closing);
            try (var hit = CombatHitScope.open(closing, source, true)) {
                var permit = ForcedHealthDamage.prepare(PERFECT_DIMENSION_CUT, execution, player, closing, source, hit);
                helper.assertTrue(permit != null && hit.hurtSkill(closing, permit.limitNative(1)),
                        "An open window did not permit the native component");
                near(helper, closing.getHealth(), 99, "Native loss before the phase closes");
                closing.addTag(CLOSED_PHASE);
                helper.assertTrue(!permit.finish(50), "Direct damage ignored a phase that closed during the hit");
                near(helper, closing.getHealth(), 99, "Health after the newly closed phase rejected direct damage");
            }
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 65)
    public static void eng10DirectPermitRequiresMatchingCauseAndLiveExecution(GameTestHelper helper) {
        withUltimate(helper, Ability.DIMENSION_CUT, (fixture, execution) -> {
            var player = fixture.player;
            var target = fixture.mob(0, 0, 2);
            ADAPTED.add(target);
            var slam = CombatDamageSources.bodyslam(player);
            try (var hit = CombatHitScope.open(target, slam, true)) {
                helper.assertTrue(ForcedHealthDamage.prepare(SUPER_BODYSLAM, execution, player, target, slam, hit) == null,
                        "A Dimension Cut execution authorized Super Bodyslam");
                helper.assertTrue(ForcedHealthDamage.prepare(PERFECT_DIMENSION_CUT, execution, player, target, slam, hit) == null,
                        "Perfect Dimension Cut accepted an unrelated damage type");
            }

            var source = CombatDamageSources.dimensionCut(player);
            var differentCause = CombatDamageSources.dimensionCut(player);
            try (var hit = CombatHitScope.open(target, source, true)) {
                helper.assertTrue(ForcedHealthDamage.prepare(PERFECT_DIMENSION_CUT, execution, player, target, differentCause, hit) == null,
                        "A separate DamageSource instance matched the scope by type alone");
                var permit = ForcedHealthDamage.prepare(PERFECT_DIMENSION_CUT, execution, player, target, source, hit);
                helper.assertTrue(permit != null && hit.hurtSkill(target, permit.limitNative(1)), "Matching cause failed to reach live native damage");
                near(helper, target.getHealth(), 99, "Native loss before execution closure");
                helper.assertTrue(AbilityTransactions.finish(execution), "The fixture could not close the live execution");
                helper.assertTrue(!permit.finish(50), "A prepared permit survived execution closure");
                near(helper, target.getHealth(), 99, "Health after the closed execution rejected direct damage");
            }

            var fresh = fixture.mob(1, 0, 2);
            ADAPTED.add(fresh);
            try (var hit = CombatHitScope.open(fresh, source, true)) {
                helper.assertTrue(ForcedHealthDamage.prepare(PERFECT_DIMENSION_CUT, execution, player, fresh, source, hit) == null,
                        "A closed execution granted a fresh core's permit");
            }
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 65)
    public static void eng10DirectPermitNeedsPositiveNativeLossFromItsOwnCause(GameTestHelper helper) {
        withUltimate(helper, Ability.DIMENSION_CUT, (fixture, execution) -> {
            var player = fixture.player;
            var zeroed = fixture.mob(0, 0, 2);
            var source = CombatDamageSources.dimensionCut(player);
            Consumer<LivingDamageEvent.Pre> zeroDamage = event -> {
                if (event.getEntity() == zeroed && event.getSource() == source) event.setNewDamage(0);
            };
            NeoForge.EVENT_BUS.addListener(zeroDamage);
            try (var hit = CombatHitScope.open(zeroed, source, true)) {
                var permit = ForcedHealthDamage.prepare(PERFECT_DIMENSION_CUT, execution, player, zeroed, source, hit);
                helper.assertTrue(permit != null && hit.hurtSkill(zeroed, permit.limitNative(1)),
                        "The zero-loss fixture did not exercise a true native hurt return");
                helper.assertTrue(!permit.finish(50), "An accepted hurt with zero loss unlocked direct damage");
                near(helper, zeroed.getHealth(), 100, "Health after an accepted zero-loss hurt");
            } finally {
                NeoForge.EVENT_BUS.unregister(zeroDamage);
            }

            var unrelated = fixture.mob(1, 0, 2);
            try (var hit = CombatHitScope.open(unrelated, source, true)) {
                var permit = ForcedHealthDamage.prepare(PERFECT_DIMENSION_CUT, execution, player, unrelated, source, hit);
                helper.assertTrue(permit != null && unrelated.hurt(CombatDamageSources.dimensionCut(player), 1),
                        "The separate cause did not apply live native damage");
                near(helper, unrelated.getHealth(), 99, "Native loss from the separate cause");
                helper.assertTrue(!permit.finish(50), "A separate cause's positive loss unlocked direct damage");
                near(helper, unrelated.getHealth(), 99, "Health after the cause mismatch");
            }
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 65)
    public static void eng10UnadaptedProtectedCoreKeepsNativeDamageBucket(GameTestHelper helper) {
        withUltimate(helper, Ability.DIMENSION_CUT, (fixture, execution) -> {
            var player = fixture.player;
            var target = bucketedTarget(fixture);
            var source = CombatDamageSources.dimensionCut(player);
            try (var hit = CombatHitScope.open(target, source, true)) {
                helper.assertTrue(ForcedHealthDamage.prepare(PERFECT_DIMENSION_CUT, execution, player, target, source, hit) == null,
                        "An unadapted protected core received a direct permit");
                helper.assertTrue(hit.hurtSkill(target, 100), "The unadapted core rejected its native fallback");
                near(helper, target.getHealth(), 319.9, "Health after the unadapted core's native damage bucket");
            }
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 65)
    public static void eng10NativeAndDirectLethalHitsUseHeldTotems(GameTestHelper helper) {
        withUltimate(helper, Ability.BODYSLAM, (fixture, execution) -> {
            var player = fixture.player;
            var nativeVictim = fixture.mob(0, 0, 2);
            nativeVictim.setHealth(0.5F);
            nativeVictim.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            var nativeSource = CombatDamageSources.bodyslam(player);
            try (var hit = CombatHitScope.open(nativeVictim, nativeSource, true)) {
                var permit = ForcedHealthDamage.prepare(SUPER_BODYSLAM, execution, player, nativeVictim, nativeSource, hit);
                helper.assertTrue(permit != null && hit.hurtSkill(nativeVictim, permit.limitNative(1)), "Native lethal hit did not reach the totem check");
                helper.assertTrue(hit.wasLethal() && !permit.finish(100), "A lethal native hit allowed a direct follow-up");
                assertTotemSurvivor(helper, nativeVictim, "Native");
            }

            var directVictim = fixture.mob(1, 0, 2);
            ADAPTED.add(directVictim);
            directVictim.setHealth(4);
            directVictim.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            var directSource = CombatDamageSources.bodyslam(player);
            try (var hit = CombatHitScope.open(directVictim, directSource, true)) {
                var permit = ForcedHealthDamage.prepare(SUPER_BODYSLAM, execution, player, directVictim, directSource, hit);
                helper.assertTrue(permit != null && hit.hurtSkill(directVictim, permit.limitNative(1)), "Super Bodyslam did not reach the second core");
                near(helper, directVictim.getHealth(), 3, "Health before the lethal direct component");
                helper.assertTrue(permit.finish(100) && hit.wasLethal(), "Direct damage did not reach the lethal adjudication");
                assertTotemSurvivor(helper, directVictim, "Direct");
            }
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 65)
    public static void eng10UnsavedDirectLethalHitCommitsDeathOnce(GameTestHelper helper) {
        withUltimate(helper, Ability.BODYSLAM, (fixture, execution) -> {
            var attacker = fixture.player;
            var target = fixture.mob(0, 0, 2);
            target.setHealth(4);
            var source = CombatDamageSources.bodyslam(attacker);
            int[] deaths = {0};
            Consumer<LivingDeathEvent> onDeath = event -> {
                if (event.getEntity() != target || event.getSource() != source) return;
                if (++deaths[0] == 1) LethalDamage.finishDirect(target, source);
            };
            NeoForge.EVENT_BUS.addListener(onDeath);
            try (var hit = CombatHitScope.open(target, source, true)) {
                var permit = ForcedHealthDamage.prepare(SUPER_BODYSLAM, execution, attacker, target, source, hit);
                helper.assertTrue(permit != null && hit.hurtSkill(target, permit.limitNative(1)),
                        "Super Bodyslam did not reach the native component");
                near(helper, target.getHealth(), 3, "Health before the direct component");
                helper.assertTrue(permit.finish(100) && hit.wasLethal(), "Direct damage did not reach lethal adjudication");
                helper.assertTrue(((LivingEntityDamageAccess) target).combatprototype$isDeathStarted(),
                        "Unsaved direct damage did not commit the native death transition");
                helper.assertTrue(target.getKillCredit() == attacker, "Direct death lost its attacker attribution");
                helper.assertTrue(deaths[0] == 1, "Direct damage missed or repeated the attributed death event");
            } finally {
                NeoForge.EVENT_BUS.unregister(onDeath);
            }
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 65)
    public static void eng10ShieldRejectsWellFormedPermission(GameTestHelper helper) {
        withUltimate(helper, Ability.DIMENSION_CUT, fixture -> {
            var target = fixture.mob(0, 0, 2.5);
            ADAPTED.add(target);
            target.setYRot(180);
            target.setYHeadRot(180);
            target.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
            target.startUsingItem(InteractionHand.OFF_HAND);
        }, (fixture, execution) -> {
            var player = fixture.player;
            var target = fixture.targets.getFirst();
            var source = CombatDamageSources.dimensionCut(player);
            helper.assertTrue(((LivingEntityDamageAccess) target).combatprototype$blocked(source), "Shield fixture was not blocking");
            try (var hit = CombatHitScope.open(target, source, true)) {
                helper.assertTrue(ForcedHealthDamage.prepare(PERFECT_DIMENSION_CUT, execution, player, target, source, hit) == null,
                        "Approved ability bypassed an active native shield");
                hit.hurtSkill(target, 4);
                near(helper, target.getHealth(), 100, "Health after the shield blocked native fallback");
            }
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 65)
    public static void eng10FloorAlsoClampsNativePreDamageAmplification(GameTestHelper helper) {
        withUltimate(helper, Ability.DIMENSION_CUT, (fixture, execution) -> {
            var player = fixture.player;
            var target = fixture.mob(0, 0, 2);
            target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(320);
            target.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(5);
            target.setHealth(320);
            target.setAbsorptionAmount(5);
            ADAPTED.add(target);
            target.addTag(REQUIRED_FLOOR);
            var source = CombatDamageSources.dimensionCut(player);
            Consumer<LivingDamageEvent.Pre> amplify = event -> {
                if (event.getEntity() == target && event.getSource() == source) event.setNewDamage(100);
            };
            NeoForge.EVENT_BUS.addListener(amplify);
            try (var hit = CombatHitScope.open(target, source, true)) {
                var permit = ForcedHealthDamage.prepare(PERFECT_DIMENSION_CUT, execution, player, target, source, hit);
                helper.assertTrue(permit != null && hit.hurtSkill(target, permit.limitNative(1)), "Native hit lacked the phase floor");
                near(helper, target.getHealth(), 300, "Native Pre amplification crossed the phase floor");
                near(helper, target.getAbsorptionAmount(), 0, "Native floor skipped existing absorption");
                helper.assertTrue(!permit.finish(100), "Direct health bypassed the reached phase floor");
            } finally {
                NeoForge.EVENT_BUS.unregister(amplify);
            }
        });
    }

    private static void withUltimate(GameTestHelper helper, Ability ability, BiConsumer<StageEightPunchGameTests.Fixture, Execution> test) {
        withUltimate(helper, ability, ignored -> {}, test);
    }

    private static void withUltimate(GameTestHelper helper, Ability ability, Consumer<StageEightPunchGameTests.Fixture> setup,
                                     BiConsumer<StageEightPunchGameTests.Fixture, Execution> test) {
        registerFixtureAdapter();
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        setup.accept(fixture);
        var player = fixture.player;
        ServerRating.basicParry(player, PerfectCounterattack.nextActionId());
        for (int tick = 11; tick <= 33; tick += 11) {
            helper.runAfterDelay(tick, () -> ServerRating.redeemDodge(player, PerfectCounterattack.nextActionId(), 200, true));
        }
        helper.runAfterDelay(44, () -> {
            try (fixture) {
                helper.assertTrue(ServerRating.snapshot(player).effectiveRank() == RatingRank.SSS, "The fixture did not reach settled SSS");
                var execution = AbilityTransactions.commit(AbilityRequest.direct(player, ability, true));
                helper.assertTrue(execution != null, "The fixture could not commit " + ability);
                try {
                    test.accept(fixture, execution);
                } finally {
                    AbilityTransactions.finish(execution);
                }
                helper.succeed();
            } finally {
                ADAPTED.removeAll(fixture.targets);
            }
        });
    }

    private static void registerFixtureAdapter() {
        if (fixtureRegistered) return;
        var id = ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "gametest_22b_direct_health");
        ForcedHealthDamage.registerAdapter(id, new SlashTargetAdapter() {
            @Override public boolean supports(Entity struck) {
                return ADAPTED.contains(struck);
            }

            @Override public LivingEntity healthCore(Entity struck) {
                return (LivingEntity) struck;
            }

            @Override public DirectHealthWindow directHealthWindow(ServerPlayer attacker, Entity struck, LivingEntity core, DamageSource source) {
                if (struck.getTags().contains(CLOSED_PHASE)) return null;
                if (struck.getTags().contains(REQUIRED_FLOOR)) return new DirectHealthWindow(300, false);
                return new DirectHealthWindow(0, true);
            }
        });
        fixtureRegistered = true;
    }

    private static Cow bucketedTarget(StageEightPunchGameTests.Fixture fixture) {
        var target = new BucketedCow(fixture.h.getLevel());
        target.setNoAi(true);
        target.setNoGravity(true);
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(320);
        target.setHealth(320);
        target.moveTo(fixture.at.x, fixture.at.y, fixture.at.z + 2, 0, 0);
        fixture.h.getLevel().addFreshEntity(target);
        fixture.targets.add(target);
        return target;
    }

    private static final class BucketedCow extends Cow {
        BucketedCow(Level level) { super(EntityType.COW, level); }

        @Override public boolean hurt(DamageSource source, float amount) {
            return super.hurt(source, Math.min(amount, NATIVE_BUCKET));
        }
    }

    private static void assertTotemSurvivor(GameTestHelper helper, LivingEntity target, String channel) {
        helper.assertTrue(target.isAlive() && target.getHealth() == 1 && target.getOffhandItem().isEmpty(),
                channel + " lethal hit did not consume a totem and restore the target to 1 HP");
    }

    private static void near(GameTestHelper helper, double actual, double expected, String label) {
        StageEightPunchGameTests.near(helper, actual, expected, label);
    }

    private AdvancedDamage22bGameTests() {}
}
