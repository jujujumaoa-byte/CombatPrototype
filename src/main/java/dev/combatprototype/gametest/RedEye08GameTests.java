package dev.combatprototype.gametest;

import dev.combatprototype.attack.ChargedAttackReleasedEvent;
import dev.combatprototype.attack.OrdinaryDamage;
import dev.combatprototype.attack.OrdinaryMelee;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.BStepManager;
import dev.combatprototype.defense.BasicParryResolvedEvent;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.rage.MonsterRage;
import dev.combatprototype.rage.MonsterRage.PressureGate;
import dev.combatprototype.rage.RedEyeRevolt;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import dev.combatprototype.state.ChargeKind;
import dev.combatprototype.threat.ThreatEvent;
import dev.combatprototype.threat.ThreatEvents;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("combatprototype_08")
@PrefixGameTestTemplate(false)
public final class RedEye08GameTests {
    private static final String ARENA = "stage_two_arena";
    private static final String TEMPLATE_NAMESPACE = "combatprototype_23a";
    private static final String BATCH = "ticket_08";
    private static final int WARNING_TICKS = 10;
    private static final int STUN_TICKS = 15;
    private static final int ARMOR_TICKS = 30;

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 55)
    public static void rg03OrdinaryWarningAndControlUseDefaultTiming(GameTestHelper helper) {
        var test = new Fixture(helper);
        test.check(() -> {
            var core = test.zombie(0);
            test.fillRage(core, 0);
            test.place(test.player, 0, .6, 0);
            Vec3 start = test.player.position();
            test.warning(core, decision -> test.at(decision, () -> {
                var warning = RedEyeRevolt.snapshot(core);
                helper.assertTrue(warning != null && warning.phase() == RedEyeRevolt.Phase.WARNING
                                && warning.decisionTick() - warning.phaseStartTick() == WARNING_TICKS,
                        "Ordinary revolt warning did not last 10 ticks");
                var committed = test.warningEvent(core, decision);
                helper.assertTrue(committed.commitmentTick() == warning.phaseStartTick(), "Red-eye committed after its warning began");
                test.untouched(test.player, start);
                test.rage(core, PressureGate.WARNING_LOCK, 100);
                test.at(decision + 1, () -> {
                    test.controlled(test.player, decision);
                    var contact = test.contact(core, test.player, decision, ThreatEvent.Outcome.HIT);
                    helper.assertTrue(contact.key().equals(committed.key()) && contact.target() == null
                                    && contact.observations().keySet().equals(Set.of(test.player.getUUID())),
                            "Single-player control did not resolve the warning phase");
                    test.near(test.player.getZ() - start.z, -1, "Revolt displacement away from the core");
                    test.near(test.player.getX(), start.x, "Revolt displacement across the radial direction");
                    test.rage(core, PressureGate.SUPERARMOR, 0);
                    test.at(decision + STUN_TICKS - 1, () -> {
                        test.controlled(test.player, decision);
                        test.at(decision + STUN_TICKS, () -> {
                            test.healthyAndFree(test.player);
                            test.at(decision + ARMOR_TICKS - 1, () -> {
                                test.rage(core, PressureGate.SUPERARMOR, 0);
                                test.at(decision + ARMOR_TICKS + 1, () -> {
                                    test.rage(core, PressureGate.OPEN, 0);
                                    test.succeed();
                                });
                            });
                        });
                    });
                });
            }));
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 30)
    public static void rg04WallRangeAndIndependentPlayers(GameTestHelper helper) {
        var test = new Fixture(helper);
        test.check(() -> {
            var core = test.zombie(0);
            test.fillRage(core, 0);
            test.place(test.player, 0, .6, 0);
            var south = test.otherPlayer(0, 3.4, 180);
            // The thin wall occludes a player whose radial distance matches the two clear players.
            helper.setBlock(new BlockPos(9, 1, 5), Blocks.IRON_BARS);
            helper.setBlock(new BlockPos(9, 2, 5), Blocks.IRON_BARS);
            var blocked = test.otherPlayer(1.4, 2, 90);
            var low = test.otherPlayer(-1.4, 2, -90);
            var outside = test.otherPlayer(0, 5.5, 180);
            Vec3 blockedStart = blocked.position(), outsideStart = outside.position();
            test.warning(core, decision -> {
                var committed = test.warningEvent(core, decision);
                test.at(decision, () -> {
                    helper.setBlock(new BlockPos(7, 2, 5), Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP));
                    helper.assertTrue(test.sight(core, low) == HitResult.Type.BLOCK, "Standing eye should be behind the upper slab");
                    low.setForcedPose(Pose.SWIMMING);
                    low.setPose(Pose.SWIMMING);
                    helper.assertTrue(test.sight(core, low) == HitResult.Type.MISS, "Low pose should be visible beneath the upper slab");
                });
                test.at(decision + 1, () -> {
                    test.controlled(test.player, decision);
                    test.controlled(south, decision);
                    test.controlled(low, decision);
                    test.untouched(blocked, blockedStart);
                    test.untouched(outside, outsideStart);
                    var phase = test.contact(core, test.player, decision, ThreatEvent.Outcome.HIT);
                    helper.assertTrue(phase.key().equals(committed.key()) && test.threats(core).equals(List.of(phase))
                                    && phase.observations().keySet().equals(Set.of(test.player.getUUID(), south.getUUID(),
                                            blocked.getUUID(), low.getUUID())), "Multiplayer control split the warning into multiple phases");
                    helper.assertTrue(phase.observations().get(south.getUUID()).outcome() == ThreatEvent.Outcome.HIT
                                    && phase.observations().get(low.getUUID()).outcome() == ThreatEvent.Outcome.HIT
                                    && phase.observations().get(blocked.getUUID()).obstruction() == ThreatEvent.Obstruction.BLOCK,
                            "Multiplayer receipt did not preserve pose and wall adjudication");
                    Vec3 northEnd = test.player.position(), southEnd = south.position();
                    test.after(2, () -> {
                        test.controlled(test.player, decision);
                        test.controlled(south, decision);
                        test.near(test.player.position().distanceTo(northEnd), 0, "North player was displaced a second time");
                        test.near(south.position().distanceTo(southEnd), 0, "South player was displaced a second time");
                        test.untouched(blocked, blockedStart);
                        test.untouched(outside, outsideStart);
                        test.succeed();
                    });
                });
            });
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 30)
    public static void rg04DeathDuringWarningCancelsRevolt(GameTestHelper helper) {
        var test = new Fixture(helper);
        test.check(() -> {
            var core = test.zombie(0);
            test.fillRage(core, 0);
            test.place(test.player, 0, .6, 0);
            Vec3 start = test.player.position();
            test.warning(core, decision -> {
                core.kill();
                helper.assertTrue(!core.isAlive(), "Death fixture did not kill the warning core");
                test.at(decision + 2, () -> {
                    test.untouched(test.player, start);
                    helper.assertTrue(RedEyeRevolt.snapshot(core) == null, "Dead core retained its revolt session");
                    test.succeed();
                });
            });
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 45)
    public static void rg04FrozenWarningCannotUseItsOldDecision(GameTestHelper helper) {
        var test = new Fixture(helper);
        test.check(() -> {
            var core = test.zombie(0);
            test.fillRage(core, 0);
            test.place(test.player, 0, .6, 0);
            Vec3 start = test.player.position();
            test.warning(core, decision -> {
                var committed = test.warningEvent(core, decision);
                UUID freeze = UUID.randomUUID();
                helper.assertTrue(EntityFreezeManager.addSource(core, freeze), "Freeze fixture could not freeze the warning core");
                test.at(decision + 2, () -> {
                    test.untouched(test.player, start);
                    var frozen = RedEyeRevolt.snapshot(core);
                    helper.assertTrue(EntityFreezeManager.isFrozen(core) && frozen != null && frozen.phase() == RedEyeRevolt.Phase.QUEUED,
                            "Revolt fired through freeze at the old decision tick");
                    var expired = ThreatEvents.ledger(core.getServer()).event(committed.key()).orElseThrow();
                    helper.assertTrue(expired.stage() == ThreatEvent.Stage.EXPIRED && expired.observations().isEmpty(),
                            "Frozen warning left an active phase or produced outcome evidence");
                    test.place(test.player, 0, -2, 0);
                    Vec3 outside = test.player.position();
                    EntityFreezeManager.removeSource(core, freeze);
                    helper.assertTrue(!EntityFreezeManager.isFrozen(core), "Freeze fixture did not thaw");
                    test.warning(core, thawedDecision -> {
                        helper.assertTrue(thawedDecision > decision, "Thawed warning reused the old decision tick");
                        var thawed = test.warningEvent(core, thawedDecision);
                        helper.assertTrue(thawed.key().attackId() == committed.key().attackId()
                                        && thawed.key().phaseId() == committed.key().phaseId() + 1,
                                "Thawed warning did not preserve the attack identity with a fresh phase");
                        test.at(thawedDecision + 1, () -> {
                            test.untouched(test.player, outside);
                            var settled = ThreatEvents.ledger(core.getServer()).event(thawed.key()).orElseThrow();
                            helper.assertTrue(settled.stage() == ThreatEvent.Stage.RESOLVED && settled.observations().isEmpty(),
                                    "Requeued warning did not settle as an empty phase when everyone was out of range");
                            test.succeed();
                        });
                    });
                });
            });
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = "ticket_23b_red_eye_rollback", timeoutTicks = 30)
    public static void redEyeControlAndParrySurviveObservationRollback(GameTestHelper helper) {
        var test = new Fixture(helper);
        test.check(() -> {
            var core = test.zombie(0);
            test.fillRage(core, 0);
            test.place(test.player, 0, .6, 0);
            var south = test.otherPlayer(0, 3.4, 180);
            var walker = test.otherPlayer(-1.4, 2, 90);
            var ledger = ThreatEvents.ledger(core.getServer());
            var adapter = BasicParryResolvedEvent.RED_EYE_ADAPTER;
            test.onClose = () -> ledger.setAdapterEnabled(adapter, true, test.now());
            test.warning(core, decision -> {
                var committed = test.warningEvent(core, decision);
                test.at(decision - 1, () -> test.walk(walker, new Vec3(-1, 0, 0)));
                test.at(decision, () -> {
                    ledger.setAdapterEnabled(adapter, false, test.now());
                    press(test.player, 1, 0);
                });
                test.at(decision + 1, () -> {
                    test.controlled(south, decision);
                    test.healthyAndFree(test.player);
                    helper.assertTrue(ledger.event(committed.key()).isEmpty() && test.threats(core).isEmpty(),
                            "Disabled observation still published a red-eye result");
                    helper.assertTrue(ParryManager.isOrdinaryPhased(test.player), "Observation rollback prevented a valid basic parry");
                    test.healthyAndFree(walker);
                    test.place(walker, -1.4, 2, -90);
                    test.effectiveHit(walker, core);
                    test.rage(core, PressureGate.SUPERARMOR, 0);
                    press(test.player, 2, 0);
                    test.effectiveHit(test.player, core);
                    test.rage(core, PressureGate.OPEN, 0);
                    test.succeed();
                });
            });
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = "ticket_23b_red_eye_revocation", timeoutTicks = 30)
    public static void redEyeRevocationInvalidatesAnUnspentWalkingCounterbreak(GameTestHelper helper) {
        var test = new Fixture(helper);
        test.check(() -> {
            var core = test.zombie(0);
            test.fillRage(core, 0);
            test.place(test.player, 0, -2, 0);
            var walker = test.otherPlayer(0, 3.4, 180);
            var ledger = ThreatEvents.ledger(core.getServer());
            var adapter = BasicParryResolvedEvent.RED_EYE_ADAPTER;
            test.onClose = () -> ledger.setAdapterEnabled(adapter, true, test.now());
            test.warning(core, decision -> {
                test.at(decision - 1, () -> test.walk(walker, new Vec3(0, 0, 1)));
                test.at(decision + 1, () -> {
                    var phase = test.contact(core, walker, decision, ThreatEvent.Outcome.GEOMETRIC_AVOIDANCE);
                    ledger.setAdapterEnabled(adapter, false, test.now());
                    ledger.setAdapterEnabled(adapter, true, test.now());
                    helper.assertTrue(ledger.event(phase.key()).isEmpty(), "Revoked evidence survived re-enabling the adapter");
                    test.effectiveHit(walker, core);
                    test.rage(core, PressureGate.SUPERARMOR, 0);
                    test.succeed();
                });
            });
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 30)
    public static void redEyeSourceMotionCannotCreateWalkingProof(GameTestHelper helper) {
        var test = new Fixture(helper);
        test.check(() -> {
            var core = test.zombie(0);
            test.fillRage(core, 0);
            test.place(test.player, 0, -2, 0);
            var walker = test.otherPlayer(0, 4.35, 180);
            test.warning(core, decision -> {
                var committed = test.warningEvent(core, decision);
                test.at(decision - 1, () -> {
                    var before = walker.getBoundingBox();
                    test.walk(walker, new Vec3(0, 0, 1));
                    core.setPos(core.position().add(0, 0, 1));
                    test.at(decision + 1, () -> {
                        var phase = ThreatEvents.ledger(core.getServer()).event(committed.key()).orElseThrow();
                        helper.assertTrue(phase.stage() == ThreatEvent.Stage.RESOLVED && !phase.committedGeometry().intersects(before)
                                        && phase.actualGeometry().intersects(before)
                                        && !phase.actualGeometry().intersects(walker.getBoundingBox()), "Source motion fixture missed the counterfactual");
                        helper.assertTrue(!phase.observations().containsKey(walker.getUUID()), "Source motion alone created walking proof");
                        test.place(walker, 0, 1.6, 0);
                        test.effectiveHit(walker, core);
                        test.rage(core, PressureGate.SUPERARMOR, 0);
                        test.succeed();
                    });
                });
            });
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 45)
    public static void rg05BStepBenefitsAndCounterbreakSettleIndependently(GameTestHelper helper) {
        var test = new Fixture(helper);
        test.check(() -> {
            var stepper = test.otherPlayer(0, -2, 0);
            ServerRating.basicParry(stepper, PerfectCounterattack.nextActionId());
            test.after(11, () -> {
                helper.assertTrue(ServerRating.snapshot(stepper).effectiveRank() == RatingRank.B, "B-step rank did not settle");
                var original = test.zombie(0);
                var other = test.zombie(4);
                test.fillRage(original, 0);
                test.fillRage(other, 4);
                test.place(test.player, 0, -2, 0);
                test.warning(original, decision -> test.at(decision, () -> {
                    test.place(stepper, 0, -.25, 0);
                    Vec3 before = stepper.position();
                    double score = ServerRating.score(stepper);
                    press(stepper, 1, 1);
                    test.near(stepper.getZ() - before.z, 1, "B-step movement into contact range");
                    helper.assertTrue(BStepManager.cooldownRemaining(stepper) == 50, "B-step did not start an ordinary cooldown");
                    test.at(decision + 1, () -> {
                        test.healthyAndFree(stepper);
                        var phase = test.contact(original, stepper, decision, ThreatEvent.Outcome.B_STEP_IMMUNE);
                        helper.assertTrue(phase.consumedPlayers().contains(stepper.getUUID()), "B-step evidence was not consumed");
                        helper.assertTrue(BStepManager.cooldownRemaining(stepper) == 24, "B-step refund did not set readiness to start + 25T");
                        long bonus = BStepManager.reinforcement(stepper);
                        helper.assertTrue(bonus > 0, "B-step did not grant reinforcement");
                        double postIntervalScore = ServerRating.score(stepper);
                        test.near(postIntervalScore - score, 1.875, "Independent B-step interval score");

                        stepper.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
                        test.place(stepper, 4, .6, 0);
                        var wrongHit = test.effectiveHit(stepper, other);
                        helper.assertTrue(wrongHit.reinforcementId() == bonus && BStepManager.reinforcement(stepper) == 0,
                                "Wrong-target sword hit did not independently spend B-step reinforcement");
                        test.near(ServerRating.score(stepper) - postIntervalScore, 80, "Wrong-target sword plus B-step score");
                        test.rage(other, PressureGate.SUPERARMOR, 0);
                        helper.assertTrue(!StunManager.hasControlLease(other), "Ordinary hit applied stagger through revolt armor");
                        test.rage(original, PressureGate.SUPERARMOR, 0);

                        test.place(stepper, 0, .6, 0);
                        var rightHit = test.effectiveHit(stepper, original);
                        helper.assertTrue(rightHit.reinforcementId() == 0, "The original-target hit reused the reinforcement");
                        test.near(wrongHit.effectiveHealthLoss() - rightHit.effectiveHealthLoss(), 3, "Independent B-step sword damage");
                        test.near(ServerRating.score(stepper) - postIntervalScore, 110, "Total score after both sword hits and counterbreak");
                        test.rage(original, PressureGate.OPEN, 0);
                        test.rage(other, PressureGate.SUPERARMOR, 0);
                        test.succeed();
                    });
                }));
            });
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 30)
    public static void rg06BasicParryTokenRespectsNativeWitherProtection(GameTestHelper helper) {
        var test = new Fixture(helper);
        test.check(() -> {
            var core = test.zombie(0);
            test.fillRage(core, 0);
            test.place(test.player, 0, -2, 0);
            var parrier = test.otherPlayer(0, .6, 0);
            var boss = (WitherBoss) test.arena.mob(EntityType.WITHER, -4, 0, 2);
            var receipts = new ArrayList<BasicParryResolvedEvent.Evidence>();
            Consumer<BasicParryResolvedEvent> listener = event -> {
                if (event.player() == parrier) receipts.add(event.evidence());
            };
            NeoForge.EVENT_BUS.addListener(listener);
            test.onClose = () -> NeoForge.EVENT_BUS.unregister(listener);
            test.warning(core, decision -> test.at(decision, () -> {
                press(parrier, 1, 0);
                test.at(decision + 1, () -> {
                    test.healthyAndFree(parrier);
                    helper.assertTrue(ParryManager.isOrdinaryPhased(parrier), "Basic parry did not open ordinary phase");
                    var phase = test.contact(core, parrier, decision, ThreatEvent.Outcome.PROTECTED);
                    helper.assertTrue(receipts.size() == 1 && receipts.getFirst() instanceof BasicParryResolvedEvent.RedEyeControl proof
                            && proof.originalAttacker().equals(core.getUUID()) && proof.threat().equals(phase.key()),
                            "Basic parry did not receipt the original revolt phase");
                    press(parrier, 2, 0);
                    helper.assertTrue(!ParryManager.isOrdinaryPhased(parrier), "Second press did not cancel ordinary phase");

                    test.place(parrier, -4, .6, 0);
                    boss.setInvulnerableTicks(200);
                    float before = boss.getHealth();
                    var rejected = test.swing(parrier, boss);
                    helper.assertTrue(!rejected.effective() && boss.getHealth() == before && boss.getInvulnerableTicks() == 200,
                            "Ordinary hit bypassed or cleared the native Wither charge-up protection");
                    helper.assertTrue(RedEyeRevolt.snapshot(boss) == null && MonsterRage.snapshot(boss) == null
                            && !StunManager.isStunned(boss), "Native Boss acquired generic revolt or stagger state");
                    test.rage(core, PressureGate.SUPERARMOR, 0);
                    test.place(parrier, 0, .6, 0);
                    test.effectiveHit(parrier, core);
                    test.rage(core, PressureGate.OPEN, 0);
                    test.succeed();
                });
            }));
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 30)
    public static void new15FullChargeInterruptsWarningAfterEffectiveLightHits(GameTestHelper helper) {
        var test = new Fixture(helper);
        test.check(() -> {
            var core = test.zombie(0);
            test.fillRage(core, 0);
            test.place(test.player, 0, .6, 0);
            Vec3 start = test.player.position();
            test.warning(core, decision -> {
                var warning = RedEyeRevolt.snapshot(core);
                test.effectiveHit(test.player, core);
                test.effectiveHit(test.player, core);
                helper.assertTrue(Objects.equals(warning, RedEyeRevolt.snapshot(core)), "Effective light hits changed the warning session or timing");
                test.rage(core, PressureGate.WARNING_LOCK, 100);
                helper.assertTrue(!StunManager.hasControlLease(core), "Light hits reintroduced ordinary stagger during warning");
                float before = core.getHealth();
                core.invulnerableTime = 0;
                int full = ChargeManager.threshold(ChargeKind.PUNCH);
                NeoForge.EVENT_BUS.post(new ChargedAttackReleasedEvent(test.player, ChargeKind.PUNCH, full, 1));
                helper.assertTrue(core.isAlive() && core.getHealth() < before, "Full-charge punch did not deal effective damage");
                test.rage(core, PressureGate.OPEN, 40);
                test.at(decision + 2, () -> {
                    test.untouched(test.player, start);
                    test.rage(core, PressureGate.OPEN, 40);
                    test.succeed();
                });
            });
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 30)
    public static void new15WalkingOutProducesGeometricCounterbreak(GameTestHelper helper) {
        var test = new Fixture(helper);
        test.check(() -> {
            var core = test.zombie(0);
            test.fillRage(core, 0);
            test.place(test.player, 0, -2, 0);
            var walker = test.otherPlayer(0, 3.4, 180);
            test.warning(core, decision -> test.at(decision - 1, () -> {
                Vec3 exit = test.walk(walker, new Vec3(0, 0, 1));
                test.at(decision + 1, () -> {
                    test.untouched(walker, exit);
                    var phase = test.contact(core, walker, decision, ThreatEvent.Outcome.GEOMETRIC_AVOIDANCE);
                    var observed = phase.observations().get(walker.getUUID());
                    helper.assertTrue(observed.movement() != null && observed.movement().tick() == decision - 1
                            && phase.committedGeometry().intersects(observed.movement().before())
                            && phase.actualGeometry().intersects(observed.movement().before())
                            && !phase.actualGeometry().intersects(observed.movement().after()), "Missing committed inside-to-outside movement evidence");
                    helper.assertTrue(BStepManager.reinforcement(walker) == 0 && BStepManager.cooldownRemaining(walker) == 0,
                            "Walking exit granted B-step benefits");
                    test.rage(core, PressureGate.SUPERARMOR, 0);
                    test.effectiveHit(walker, core);
                    test.rage(core, PressureGate.OPEN, 0);
                    test.succeed();
                });
            }));
        });
    }

    private static void press(ServerPlayer player, long token, float forward) {
        ParryManager.handle(player, new ParryInputPayload(token, ParryInputPayload.PRESS, ParryManager.clock(player), 0, forward, 0));
    }

    private static final class Fixture implements AutoCloseable {
        final GameTestHelper helper;
        final StageEightPunchGameTests.Fixture arena;
        final ServerPlayer player;
        final ArrayList<ServerPlayer> others = new ArrayList<>();
        Runnable onClose = () -> {};
        boolean closed;

        Fixture(GameTestHelper helper) {
            this.helper = helper;
            arena = new StageEightPunchGameTests.Fixture(helper);
            player = arena.player;
            helper.getLevel().addNewPlayer(player);
        }

        Mob zombie(double x) {
            var core = arena.mob(x, 0, 2);
            core.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
            core.setTarget(player);
            return core;
        }

        ServerPlayer otherPlayer(double x, double z, float yaw) {
            var other = StageFiveEvasionGameTests.player(helper);
            others.add(other);
            place(other, x, z, yaw);
            helper.getLevel().addNewPlayer(other);
            return other;
        }

        void place(ServerPlayer actor, double x, double z, float yaw) {
            Vec3 position = arena.at.add(x, 0, z);
            actor.moveTo(position.x, position.y, position.z, yaw, 0);
            actor.setDeltaMovement(Vec3.ZERO);
            actor.setOnGround(true);
            actor.fallDistance = 0;
        }

        void fillRage(Mob core, double x) {
            place(player, x, 0, 0);
            for (int hit = 0; hit < 4; hit++) effectiveHit(player, core);
            var rage = MonsterRage.snapshot(core);
            helper.assertTrue(rage != null && rage.tier() == MonsterRage.Tier.ORDINARY, "Expected an ordinary rage core");
            near(rage.rage(), 100, "Rage from four real light hits");
        }

        OrdinaryDamage.Receipt effectiveHit(ServerPlayer actor, LivingEntity target) {
            var receipt = swing(actor, target);
            helper.assertTrue(receipt.effective(), "Expected an effective ordinary hit on " + target.getType());
            return receipt;
        }

        OrdinaryDamage.Receipt swing(ServerPlayer actor, LivingEntity target) {
            Vec3 from = actor.position();
            for (int tick = 0; tick < 25; tick++) actor.doTick();
            actor.setPos(from);
            actor.setDeltaMovement(Vec3.ZERO);
            actor.setOnGround(true);
            actor.fallDistance = 0;
            target.invulnerableTime = 0;
            var receipts = new ArrayList<OrdinaryDamage.Receipt>();
            helper.assertTrue(OrdinaryMelee.resolve(actor, receipts::add) == OrdinaryMelee.Contact.CONTACT,
                    "Ordinary attack found no contact");
            return receipts.stream().filter(receipt -> receipt.coreId().equals(target.getUUID())).findFirst()
                    .orElseThrow(() -> new IllegalStateException("Missing ordinary receipt for " + target.getType()));
        }

        List<ThreatEvent> threats(LivingEntity core) {
            return ThreatEvents.ledger(core.getServer()).events().stream()
                    .filter(phase -> phase.source().adapter().equals(BasicParryResolvedEvent.RED_EYE_ADAPTER)
                            && core.getUUID().equals(phase.source().attacker()))
                    .toList();
        }

        ThreatEvent warningEvent(LivingEntity core, long decision) {
            return threats(core).stream()
                    .filter(phase -> phase.stage() == ThreatEvent.Stage.COMMITTED && phase.decisionTick() == decision)
                    .findFirst().orElseThrow(() -> new IllegalStateException("Missing scheduled red-eye warning"));
        }

        ThreatEvent contact(LivingEntity core, ServerPlayer actor, long decision, ThreatEvent.Outcome outcome) {
            return threats(core).stream()
                    .filter(phase -> phase.stage() == ThreatEvent.Stage.RESOLVED && phase.decisionTick() == decision)
                    .filter(phase -> phase.observations().containsKey(actor.getUUID())
                            && phase.observations().get(actor.getUUID()).outcome() == outcome)
                    .findFirst().orElseThrow(() -> new IllegalStateException("Missing red-eye avoidance receipt: " + outcome));
        }

        HitResult.Type sight(LivingEntity core, ServerPlayer actor) {
            return helper.getLevel().clip(new ClipContext(core.getEyePosition(), actor.getEyePosition(),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, core)).getType();
        }

        Vec3 walk(ServerPlayer actor, Vec3 motion) {
            Vec3 exit = actor.position().add(motion);
            actor.connection.resetPosition();
            actor.connection.handleMovePlayer(new ServerboundMovePlayerPacket.Pos(exit.x, exit.y, exit.z, true));
            near(actor.position().distanceTo(exit), 0, "Accepted walking packet displacement");
            return exit;
        }

        void warning(LivingEntity core, LongConsumer action) {
            warning(core, action, 8);
        }

        private void warning(LivingEntity core, LongConsumer action, int ticksLeft) {
            var revolt = RedEyeRevolt.snapshot(core);
            if (revolt != null && revolt.phase() == RedEyeRevolt.Phase.WARNING) {
                action.accept(revolt.decisionTick());
                return;
            }
            helper.assertTrue(ticksLeft > 0, "Full ordinary rage did not enter warning");
            after(1, () -> warning(core, action, ticksLeft - 1));
        }

        void rage(LivingEntity core, PressureGate gate, double amount) {
            var state = MonsterRage.snapshot(core);
            helper.assertTrue(state != null && state.gate() == gate, "Expected rage gate " + gate + ", got " + state);
            near(state.rage(), amount, "Rage in " + gate);
        }

        void controlled(ServerPlayer actor, long decision) {
            near(actor.getHealth(), actor.getMaxHealth(), "Health after red-eye control");
            near(StunManager.remainingTicks(actor), STUN_TICKS - (now() - decision), "Revolt stun ticks remaining");
        }

        void healthyAndFree(ServerPlayer actor) {
            near(actor.getHealth(), actor.getMaxHealth(), "Player health");
            helper.assertTrue(!StunManager.isStunned(actor), "Player unexpectedly acquired a stun");
        }

        void untouched(ServerPlayer actor, Vec3 expected) {
            healthyAndFree(actor);
            near(actor.position().distanceTo(expected), 0, "Unexpected player displacement");
        }

        long now() {
            return ThreatEvents.now(helper.getLevel().getServer());
        }

        void near(double actual, double expected, String message) {
            StageEightPunchGameTests.near(helper, actual, expected, message);
        }

        void at(long gameTick, Runnable action) {
            // GameTest callbacks run before ServerTickEvent.Post. Observe a decision's effects on the following tick.
            long delay = gameTick - now();
            helper.assertTrue(delay > 0, "Invalid GameTest deadline " + gameTick + " at " + now());
            after(delay, action);
        }

        void after(long ticks, Runnable action) {
            helper.runAfterDelay(ticks, () -> check(action));
        }

        void check(Runnable action) {
            if (closed) return;
            try {
                action.run();
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        void succeed() {
            close();
            helper.succeed();
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            onClose.run();
            for (var other : others) {
                StunManager.cancel(other);
                StageFiveEvasionGameTests.cleanup(other);
            }
            StunManager.cancel(player);
            arena.close();
        }
    }

    private RedEye08GameTests() {}
}
