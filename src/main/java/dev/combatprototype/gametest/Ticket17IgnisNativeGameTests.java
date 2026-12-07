package dev.combatprototype.gametest;

import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.ability.Ability;
import dev.combatprototype.ability.AbilityRequest;
import dev.combatprototype.ability.AbilityTransaction.Execution;
import dev.combatprototype.ability.AbilityTransactions;
import dev.combatprototype.attack.CombatDamageSources;
import dev.combatprototype.attack.CombatHitScope;
import dev.combatprototype.attack.ForcedHealthDamage;
import dev.combatprototype.attack.OrdinaryDamage;
import dev.combatprototype.attack.OrdinaryMelee;
import dev.combatprototype.attack.PveDamage;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.rating.ServerRating;
import dev.combatprototype.threat.IgnisThreats;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.stream.Stream;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import org.slf4j.Logger;

@GameTestHolder(Ticket17IgnisNativeGameTests.NAMESPACE)
@EventBusSubscriber(modid = CombatMod.ID)
public final class Ticket17IgnisNativeGameTests {
    static final String NAMESPACE = "combatprototype_17_ignis";
    private static final ResourceLocation TEMPLATE = ResourceLocation.fromNamespaceAndPath(NAMESPACE, "stage_two_arena");
    private static final ResourceLocation IGNIS = ResourceLocation.fromNamespaceAndPath("cataclysm", "ignis");
    private static final Logger LOGGER = LogUtils.getLogger();

    private enum Phase {
        TWO("PHASE_2", 0, .60F, 34), THREE("PHASE_3", 1, .30F, 58);

        final String clip;
        final int startingPhase;
        final float healthFraction;
        final int milestone;

        Phase(String clip, int startingPhase, float healthFraction, int milestone) {
            this.clip = clip;
            this.startingPhase = startingPhase;
            this.healthFraction = healthFraction;
            this.milestone = milestone;
        }

        void seed(Mob boss) {
            nativeCall(boss, "setBossPhase", int.class, startingPhase);
            boss.setHealth(boss.getMaxHealth() * healthFraction);
        }
    }

    private enum Contact {
        OPEN(true, null), SHIELD_FRONT(false, null), SHIELD_REAR(true, null),
        PHASE_TWO_LOCK(false, Phase.TWO), PHASE_THREE_LOCK(false, Phase.THREE);

        final boolean effective;
        final Phase phase;

        Contact(boolean effective, Phase phase) {
            this.effective = effective;
            this.phase = phase;
        }
    }

    private static boolean enabled() {
        return Arrays.asList(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(",")).contains(NAMESPACE)
                && ModList.get().getModContainerById("cataclysm")
                        .filter(mod -> mod.getModInfo().getVersion().toString().equals(IgnisThreats.CATACLYSM_VERSION)).isPresent();
    }

    @GameTestGenerator
    public static List<TestFunction> tests() {
        if (!enabled()) return List.of();
        var ordinary = Arrays.stream(Contact.values()).map(sample -> test("ordinary_" + sample.name().toLowerCase(Locale.ROOT),
                20, helper -> ordinaryContact(helper, sample)));
        return Stream.concat(ordinary, Stream.of(
                test("perfect_cut_native_settlement", 75, Ticket17IgnisNativeGameTests::perfectCutSettlement),
                test("phase_two_freeze_resume", 105, helper -> phaseTransition(helper, Phase.TWO, true)),
                test("phase_three_freeze_resume", 105, helper -> phaseTransition(helper, Phase.THREE, true)),
                test("phase_two_no_freeze_control", 105, helper -> phaseTransition(helper, Phase.TWO, false)),
                test("phase_three_no_freeze_control", 105, helper -> phaseTransition(helper, Phase.THREE, false)))).toList();
    }

    private static TestFunction test(String name, int timeout, Consumer<GameTestHelper> action) {
        return new TestFunction(NAMESPACE, "ticket17ignisnativegametests." + name, TEMPLATE.toString(), timeout, 0, true, action);
    }

    @SubscribeEvent
    public static void loadTemplate(ServerAboutToStartEvent event) {
        if (!(event.getServer() instanceof GameTestServer) || !enabled()) return;
        var templates = event.getServer().getStructureManager();
        var arena = templates.get(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "stage_two_arena")).orElseThrow();
        templates.getOrCreate(TEMPLATE).load(BuiltInRegistries.BLOCK.asLookup(), arena.save(new CompoundTag()));
    }

    private static void ordinaryContact(GameTestHelper helper, Contact sample) {
        try (var arena = new NativeArena(new StageEightPunchGameTests.Fixture(helper))) {
            var boss = arena.contact(sample);
            float before = boss.getHealth();
            double score = ServerRating.score(arena.player);
            var receipts = new ArrayList<OrdinaryDamage.Receipt>();
            OrdinaryMelee.resolve(arena.player, receipts::add);
            float loss = before - boss.getHealth();
            double scoreDelta = ServerRating.score(arena.player) - score;
            LOGGER.info("IGNIS17 ordinary sample={} tick={} phase={} health={}->{} scoreDelta={} receipts={}",
                    sample, helper.getLevel().getGameTime(), bossPhase(boss), before, boss.getHealth(), scoreDelta, receipts);
            helper.assertTrue(receipts.size() == 1, "Expected a single ordinary receipt for " + sample + ": " + receipts);
            var receipt = receipts.getFirst();
            helper.assertTrue(receipt.coreId().equals(boss.getUUID()) && receipt.attempted() && !receipt.duplicate(),
                    "The ordinary attack did not reach the registered Ignis core: " + receipt);
            helper.assertTrue(receipt.accepted() == sample.effective && receipt.effective() == sample.effective
                            && receipt.protectedHit() != sample.effective && (loss > 0) == sample.effective,
                    "Ordinary health and receipt disagreed with the native gate " + sample + ": " + receipt);
            StageEightPunchGameTests.near(helper, receipt.effectiveHealthLoss(), loss, "Native ordinary health loss");
            StageEightPunchGameTests.near(helper, scoreDelta, sample.effective ? 25 : 0, "Ordinary credit for " + sample);
            if (sample.effective) {
                var source = boss.getLastDamageSource();
                helper.assertTrue(source != null && source.is(DamageTypes.PLAYER_ATTACK)
                                && source.getEntity() == arena.player && source.getDirectEntity() == arena.player,
                        "Ordinary damage lost its native player source");
            }
        }
        helper.succeed();
    }

    private static void perfectCutSettlement(GameTestHelper helper) {
        Ticket12UltimateInputGameTests.withSss(helper, fixture -> {
            try (var arena = new NativeArena(fixture)) {
                var player = arena.player;
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
                var stats = PveDamage.snapshot(player);
                var execution = AbilityTransactions.commit(AbilityRequest.direct(player, Ability.DIMENSION_CUT, true));
                helper.assertTrue(execution != null, "Could not commit the perfect-cut settlement fixture");
                try {
                    for (var sample : Contact.values()) {
                        var boss = arena.contact(sample);
                        checkPerfectCut(helper, player, boss, execution, stats, sample.name(), sample.effective);
                        boss.discard();
                    }
                    var distant = arena.createBoss();
                    double range = ((Number) nativeCall(distant, "RangeLimit")).doubleValue();
                    arena.spawn(distant, range * 1.5 + 1, 0);
                    checkPerfectCut(helper, player, distant, execution, stats, "NATIVE_RANGE", false);
                } finally {
                    AbilityTransactions.finish(execution);
                }
            }
            helper.succeed();
        });
    }

    private static void checkPerfectCut(GameTestHelper helper, ServerPlayer player, Mob boss, Execution execution,
                                        PveDamage.Snapshot stats, String sample, boolean effective) {
        var source = CombatDamageSources.dimensionCut(player);
        float before = boss.getHealth();
        float cap = ((Number) nativeCall(boss, "DamageCap")).floatValue();
        float requested = stats.sword(8);
        float directRequested = stats.direct(1.5);
        float nativeLoss;
        boolean accepted;
        boolean direct;
        boolean hasPermit;
        try (var hit = CombatHitScope.open(boss, source, true)) {
            var permit = ForcedHealthDamage.prepare(ForcedHealthDamage.Reason.PERFECT_DIMENSION_CUT,
                    execution, player, boss, source, hit);
            hasPermit = permit != null;
            accepted = hit.hurtSkill(boss, hasPermit ? permit.limitNative(requested) : requested);
            nativeLoss = before - boss.getHealth();
            direct = hasPermit && permit.finish(directRequested);
        }
        float directLoss = before - boss.getHealth() - nativeLoss;
        LOGGER.info("IGNIS17 perfect_cut sample={} tick={} phase={} nativeRequested={} nativeLoss={} nativeCap={} directRequested={} directLoss={} accepted={} permit={} committedDirect={}",
                sample, helper.getLevel().getGameTime(), bossPhase(boss), requested, nativeLoss, cap, directRequested, directLoss,
                accepted, hasPermit, direct);
        helper.assertTrue(!hasPermit && !direct && directLoss == 0, "Unadapted native Ignis received direct health damage: " + sample);
        helper.assertTrue(accepted == effective && (effective ? nativeLoss > 0 && nativeLoss <= cap : nativeLoss == 0),
                "Native perfect-cut fallback disagreed with " + sample + ": loss=" + nativeLoss + ", cap=" + cap);
        if (sample.equals("OPEN")) {
            helper.assertTrue(requested > cap && boss.getLastDamageSource() == source, "Open sample did not exercise the native cap and source");
            float afterFirst = boss.getHealth();
            boolean repeatAccepted = boss.hurt(CombatDamageSources.dimensionCut(player), requested);
            float repeatLoss = afterFirst - boss.getHealth();
            LOGGER.info("IGNIS17 native_bucket tick={} firstLoss={} repeatLoss={} repeatAccepted={}",
                    helper.getLevel().getGameTime(), nativeLoss, repeatLoss, repeatAccepted);
            helper.assertTrue(repeatAccepted && repeatLoss > 0 && repeatLoss <= .1001F,
                    "Saturated native bucket did not apply its 0.1 HP fallback: " + repeatLoss);
        }
    }

    private static void phaseTransition(GameTestHelper helper, Phase transition, boolean freeze) {
        var arena = new NativeArena(new StageEightPunchGameTests.Fixture(helper));
        try {
            var boss = arena.createBoss();
            transition.seed(boss);
            helper.getLevel().addNewPlayer(arena.player);
            arena.spawn(boss, 8, 180);
            boss.setTarget(arena.player);
            var clip = animationField(boss, transition.clip).get(null);
            var owner = arena.player.getUUID();
            helper.onEachTick(new Runnable() {
                private long windowAt = -1;
                private long thawedAt = -1;
                private int thawFrame;

                @Override
                public void run() {
                    try {
                        var animation = nativeCall(boss, "getAnimation");
                        int frame = (int) nativeCall(boss, "getAnimationTick");
                        int phase = bossPhase(boss);
                        long now = helper.getLevel().getGameTime();
                        int holdFrame = transition.milestone - 2;
                        if (!freeze) {
                            helper.assertTrue(!EntityFreezeManager.isFrozen(boss) && !boss.isNoAi(),
                                    "The unfrozen phase control lost autonomous AI");
                        }
                        if (windowAt < 0) {
                            helper.assertTrue(helper.getTick() < 82, "Native AI did not reach " + transition.clip + " before the freeze window");
                            if (animation != clip || frame != holdFrame) return;
                            if (freeze) {
                                helper.assertTrue(phase == transition.startingPhase && !boss.isNoAi()
                                        && EntityFreezeManager.addSource(boss, owner), "Could not freeze the native phase before its milestone");
                            } else {
                                helper.assertTrue(phase == transition.startingPhase, "The unfrozen phase changed before its milestone");
                            }
                            windowAt = now;
                        } else if (!freeze) {
                            if (phase == transition.startingPhase && animation == clip && now - windowAt < 5) return;
                            LOGGER.info("IGNIS17 phase_control animation={} tick={}->{} frames={}->{} milestone={} phase={}->{} health={}/{}",
                                    transition.clip, windowAt, now, holdFrame, frame, transition.milestone,
                                    transition.startingPhase, phase, boss.getHealth(), boss.getMaxHealth());
                            helper.assertTrue(animation == clip && frame >= transition.milestone && phase == transition.startingPhase + 1,
                                    "Unfrozen Ignis did not cross the native phase milestone: " + transition.clip
                                            + " frame=" + frame + ", phase=" + phase);
                            arena.close();
                            helper.succeed();
                        } else if (thawedAt < 0) {
                            helper.assertTrue(EntityFreezeManager.hasSource(boss, owner)
                                    && EntityFreezeManager.anchorPosition(boss).equals(boss.position()), "Ignis escaped its owned freeze");
                            if (now - windowAt < 6) return;
                            thawFrame = frame;
                            LOGGER.info("IGNIS17 phase_freeze animation={} tick={}->{} frames={}->{} phase={}->{}",
                                    transition.clip, windowAt, now, holdFrame, thawFrame, transition.startingPhase, phase);
                            helper.assertTrue(phase == transition.startingPhase && animation == clip,
                                    "Native transition committed or replaced the clip during freeze");
                            helper.assertTrue(EntityFreezeManager.removeSource(boss, owner) && !EntityFreezeManager.isFrozen(boss),
                                    "Ignis did not release the freeze owner");
                            thawedAt = now;
                        } else if (phase != transition.startingPhase || animation != clip || now - thawedAt >= 5) {
                            LOGGER.info("IGNIS17 phase_resume animation={} thawTick={} readTick={} thawFrame={} readFrame={} phase={}",
                                    transition.clip, thawedAt, now, thawFrame, frame, phase);
                            helper.assertTrue(animation == clip && phase == transition.startingPhase + 1 && frame > thawFrame,
                                    "The same native transition skipped its phase milestone after thaw: " + transition.clip
                                            + " heldFrame=" + holdFrame + ", thawFrame=" + thawFrame + ", frame=" + frame + ", phase=" + phase);
                            helper.assertTrue(thawFrame == holdFrame, "Native transition timing advanced while frozen: " + transition.clip);
                            arena.close();
                            helper.succeed();
                        }
                    } catch (RuntimeException | Error failure) {
                        arena.close();
                        throw failure;
                    }
                }
            });
        } catch (ReflectiveOperationException | RuntimeException | Error failure) {
            arena.close();
            if (failure instanceof RuntimeException runtime) throw runtime;
            if (failure instanceof Error error) throw error;
            throw new IllegalStateException("Cannot read native Ignis clip " + transition.clip, failure);
        }
    }

    private static int bossPhase(Mob boss) {
        return (int) nativeCall(boss, "getBossPhase");
    }

    private static Object nativeCall(Mob boss, String name) {
        try {
            return boss.getClass().getMethod(name).invoke(boss);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot read native Ignis " + name, failure);
        }
    }

    private static void nativeCall(Mob boss, String name, Class<?> type, Object value) {
        try {
            boss.getClass().getMethod(name, type).invoke(boss, value);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot set native Ignis " + name, failure);
        }
    }

    private static java.lang.reflect.Field animationField(Mob boss, String name) throws NoSuchFieldException {
        return boss.getClass().getField(name);
    }

    private static final class NativeArena implements AutoCloseable {
        private final StageEightPunchGameTests.Fixture fixture;
        private final ServerPlayer player;
        private final EmbeddedChannel channel;

        NativeArena(StageEightPunchGameTests.Fixture fixture) {
            this.fixture = fixture;
            player = fixture.player;
            var connection = new Connection(PacketFlow.SERVERBOUND);
            channel = new EmbeddedChannel(connection);
            new ServerGamePacketListenerImpl(player.server, connection, player,
                    CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) {}
                @Override public void send(Packet<?> packet, PacketSendListener listener) {}
            };
        }

        Mob createBoss() {
            var entity = BuiltInRegistries.ENTITY_TYPE.getOptional(IGNIS).orElseThrow().create(fixture.h.getLevel());
            if (!(entity instanceof Mob boss) || !boss.getClass().getName().equals(IgnisThreats.ENTITY_CLASS))
                throw new IllegalStateException("The registered entity is not native Ignis: " + entity);
            fixture.targets.add(boss);
            return boss;
        }

        void spawn(Mob boss, double distance, float yaw) {
            var position = fixture.at.add(0, 0, distance);
            boss.moveTo(position.x, position.y, position.z, yaw, 0);
            boss.setYBodyRot(yaw);
            boss.setYHeadRot(yaw);
            boss.setOnGround(true);
            boss.setPersistenceRequired();
            fixture.h.assertTrue(fixture.h.getLevel().addFreshEntity(boss), "Could not spawn registered Ignis");
        }

        Mob contact(Contact sample) {
            var boss = createBoss();
            spawn(boss, 2, sample == Contact.SHIELD_FRONT ? 180 : 0);
            if (sample == Contact.SHIELD_FRONT || sample == Contact.SHIELD_REAR) {
                nativeCall(boss, "setIsShield", boolean.class, true);
                fixture.h.assertTrue((boolean) nativeCall(boss, "getIsShield"), "Native shield was not raised");
            }
            if (sample.phase != null) {
                sample.phase.seed(boss);
                try {
                    var field = animationField(boss, sample.phase.clip);
                    var clip = field.get(null);
                    nativeCall(boss, "setAnimation", field.getType(), clip);
                    fixture.h.assertTrue(nativeCall(boss, "getAnimation") == clip, "Native transition lock was not active");
                } catch (ReflectiveOperationException failure) {
                    throw new IllegalStateException("Cannot start native Ignis clip " + sample.phase.clip, failure);
                }
            }
            return boss;
        }

        @Override
        public void close() {
            try {
                for (var boss : fixture.targets) EntityFreezeManager.removeSource(boss, player.getUUID());
                fixture.close();
            } finally {
                channel.finishAndReleaseAll();
            }
        }
    }

    private Ticket17IgnisNativeGameTests() {}
}
