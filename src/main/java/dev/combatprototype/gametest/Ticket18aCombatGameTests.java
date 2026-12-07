package dev.combatprototype.gametest;

import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.ability.Ability;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.attack.OrdinaryActionEvent;
import dev.combatprototype.attack.PunchPrototype;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.PhaseDashManager;
import dev.combatprototype.defense.PhaseJabEvent;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.rage.MonsterRage;
import dev.combatprototype.rage.RedEyeRevolt;
import dev.combatprototype.rating.HostileHealthLossEvent;
import dev.combatprototype.rating.RatingProgression.Snapshot;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import dev.combatprototype.state.ChargeKind;
import dev.combatprototype.threat.ThreatEvent;
import dev.combatprototype.threat.ThreatEvents;
import dev.combatprototype.threat.VanillaMeleeThreats;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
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
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import org.slf4j.Logger;

@GameTestHolder(Ticket18aCombatGameTests.NAMESPACE)
@EventBusSubscriber(modid = CombatMod.ID)
public final class Ticket18aCombatGameTests {
    static final String NAMESPACE = "combatprototype_18a";
    static final String ARENA = "ticket18a_combat_arena";
    private static final int LIMIT = 1250;
    private static final int START = 72;
    private static final int UNITS = 40;
    private static final int WINDUP = VanillaMeleeThreats.GOLEM_WINDUP_TICKS;
    private static final boolean PACED = Boolean.getBoolean("combatprototype.ticket18a.paced");
    private static final long TICK_NANOS = TimeUnit.MILLISECONDS.toNanos(50);
    private static final int[] VARIETY = {0, PunchPrototype.FORWARD_KEY, PunchPrototype.LEFT_KEY, PunchPrototype.BACK_KEY};
    private static final List<RatingRank> MILESTONES = List.of(RatingRank.B, RatingRank.A, RatingRank.S, RatingRank.SSS);
    private static final Logger LOGGER = LogUtils.getLogger();
    private static long nextTickNanos;

    private enum Economy { NONE, HIT, NO_CONTACT }

    enum Gear {
        BARE,
        LEATHER(Items.LEATHER_HELMET, Items.LEATHER_CHESTPLATE, Items.LEATHER_LEGGINGS, Items.LEATHER_BOOTS),
        IRON(Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS),
        DIAMOND(Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS);

        private static final List<EquipmentSlot> SLOTS = List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                EquipmentSlot.LEGS, EquipmentSlot.FEET);
        private final Item[] armor;

        Gear(Item... armor) { this.armor = armor; }

        void equip(ServerPlayer player) {
            for (int slot = 0; slot < armor.length; slot++) player.setItemSlot(SLOTS.get(slot), new ItemStack(armor[slot]));
        }
    }

    private record Profile(String name, int punchEvery, int threatEvery, boolean variety, boolean parryAnchor,
                           Gear gear, Economy economy, int limit) {
        Profile(String name, int punchEvery, int threatEvery, boolean variety, boolean parryAnchor, Gear gear, Economy economy) {
            this(name, punchEvery, threatEvery, variety, parryAnchor, gear, economy, LIMIT);
        }

        Profile(String name, int punchEvery, int threatEvery, boolean variety, boolean parryAnchor) {
            this(name, punchEvery, threatEvery, variety, parryAnchor, Gear.BARE, Economy.NONE);
        }

        boolean extendsToTop() { return limit > LIMIT; }
    }

    @GameTestGenerator
    public static List<TestFunction> ticket18aCombat() {
        var profiles = List.of(new Profile("offense_low_repeat", 32, 0, false, false),
                new Profile("offense_high_repeat", 12, 0, false, false),
                new Profile("offense_high_variety", 12, 0, true, false),
                new Profile("offense_high_variety_from_b", 12, 0, true, true),
                new Profile("defense_low", 0, 48, false, true),
                new Profile("defense_high", 0, 24, false, true),
                new Profile("defense_high_extended", 0, 24, false, true, Gear.BARE, Economy.NONE, 2250),
                new Profile("mixed_high", 24, 24, true, true),
                new Profile("defense_leather", 0, 24, false, true, Gear.LEATHER, Economy.NONE),
                new Profile("defense_iron", 0, 24, false, true, Gear.IRON, Economy.NONE),
                new Profile("defense_diamond", 0, 24, false, true, Gear.DIAMOND, Economy.NONE),
                new Profile("economy_hit", 0, 24, false, true, Gear.BARE, Economy.HIT),
                new Profile("economy_no_contact", 0, 24, false, true, Gear.BARE, Economy.NO_CONTACT));
        List<TestFunction> cases = new ArrayList<>();
        for (var profile : profiles) cases.add(new TestFunction("ticket_18a_combat", "ticket18acombat." + profile.name(),
                NAMESPACE + ":" + ARENA, profile.limit() + 30, 0, true, helper -> new Sample(helper, profile).run(0)));
        cases.add(new TestFunction("ticket_18a_combat", "ticket18acombat.native_solo", NAMESPACE + ":" + ARENA,
                225, 0, true, helper -> new NativeEncounter(helper, false).run(0)));
        cases.add(new TestFunction("ticket_18a_combat", "ticket18acombat.native_group", NAMESPACE + ":" + ARENA,
                225, 0, true, helper -> new NativeEncounter(helper, true).run(0)));
        return cases;
    }

    @SubscribeEvent
    public static void loadTemplate(ServerAboutToStartEvent event) {
        if (!(event.getServer() instanceof GameTestServer)) return;
        if (namespaceEnabled(NAMESPACE)) {
            nextTickNanos = 0;
            installTemplate(event, NAMESPACE);
        }
        if (namespaceEnabled(Ticket18aNaturalAwakeningGameTests.NAMESPACE)) {
            installTemplate(event, Ticket18aNaturalAwakeningGameTests.NAMESPACE);
        }
    }

    private static void installTemplate(ServerAboutToStartEvent event, String namespace) {
        var templates = event.getServer().getStructureManager();
        var source = templates.get(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "stage_two_arena")).orElseThrow();
        templates.getOrCreate(ResourceLocation.fromNamespaceAndPath(namespace, ARENA))
                .load(BuiltInRegistries.BLOCK.asLookup(), source.save(new CompoundTag()));
    }

    @SubscribeEvent
    public static void pace(ServerTickEvent.Pre event) {
        if (!PACED || !(event.getServer() instanceof GameTestServer) || !namespaceEnabled(NAMESPACE)) return;
        long now = System.nanoTime();
        while (nextTickNanos > now && !Thread.currentThread().isInterrupted()) {
            LockSupport.parkNanos(nextTickNanos - now);
            now = System.nanoTime();
        }
        nextTickNanos = now + TICK_NANOS;
    }

    private static boolean namespaceEnabled(String namespace) {
        return List.of(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(",")).contains(namespace);
    }

    private record Crossing(long gameTick, long wallMs, int units) {}

    static final class ReplayConnection extends ServerGamePacketListenerImpl {
        private int positionId = -1;

        ReplayConnection(ServerPlayer player) {
            super(player.server, new Connection(PacketFlow.SERVERBOUND), player,
                    CommonListenerCookie.createInitial(player.getGameProfile(), false));
        }

        @Override public void send(Packet<?> packet) { send(packet, null); }

        @Override public void send(Packet<?> packet, PacketSendListener listener) {
            if (packet instanceof ClientboundPlayerPositionPacket position) positionId = position.getId();
        }

        void acknowledgePosition() {
            if (positionId < 0) return;
            int id = positionId;
            positionId = -1;
            handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(id));
        }
    }

    private static final class Sample implements AutoCloseable {
        final GameTestHelper helper;
        final Profile profile;
        final StageEightPunchGameTests.Fixture arena;
        final ReplayConnection connection;
        final long startNanos = System.nanoTime(), startGame;
        final EnumMap<RatingRank, Crossing> earned = new EnumMap<>(RatingRank.class);
        final EnumMap<RatingRank, Crossing> effective = new EnumMap<>(RatingRank.class);
        final Consumer<OrdinaryActionEvent.Resolved> contact = this::contact;
        final Consumer<OrdinaryActionEvent.Finished> beforeFinish = this::beforeFinish;
        final Consumer<OrdinaryActionEvent.Finished> finish = this::finish;
        final Consumer<HostileHealthLossEvent> hostileHit = this::hostileHit;
        final Consumer<PhaseJabEvent> jabStage = this::jabStage;
        final Consumer<MonsterRage.Full> cap = this::cap;
        final Consumer<RedEyeRevolt.PhaseChanged> red = this::red;
        IronGolem target, threat;
        MeleeAttackGoal goal;
        ThreatEvent.Key threatKey;
        int attempts, admitted, finished, hits, contacts, threats, commitments, expectedExits, avoids, extremeAvoids;
        int neutralControls, unprovedExits, unprovedWhileControlled, rejectedMoves, paidUnits, postADodges, postSDodges;
        int dodgeUnits, attackUnits, hurtUnits;
        int encounters, redCaps, redWarnings, redExecutes, redControls, controlTicks, reactionStarts, hurtCount;
        int jabTick = -1, jabBefore, jabStrikes, scoreBeforeAttack;
        float outgoing, advancedHp, jabTargetBefore;
        double incoming;
        boolean lowDenied, moved, beforeMoveInReach, closed;

        Sample(GameTestHelper helper, Profile profile) {
            this.helper = helper;
            this.profile = profile;
            arena = new StageEightPunchGameTests.Fixture(helper);
            startGame = helper.getLevel().getGameTime();
            var player = arena.player;
            connection = new ReplayConnection(player);
            player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(20);
            player.setHealth(20);
            player.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
            player.getFoodData().setFoodLevel(17);
            profile.gear().equip(player);
            helper.getLevel().addNewPlayer(player);
            NeoForge.EVENT_BUS.addListener(contact);
            NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, beforeFinish);
            NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, finish);
            NeoForge.EVENT_BUS.addListener(hostileHit);
            NeoForge.EVENT_BUS.addListener(jabStage);
            NeoForge.EVENT_BUS.addListener(cap);
            NeoForge.EVENT_BUS.addListener(red);
        }

        void run(int tick) {
            try {
                var player = arena.player;
                player.doTick();
                connection.acknowledgePosition();
                var rating = ServerRating.snapshot(player);
                float health = player.getHealth();
                if (target != null && StunManager.isStunned(target)) controlTicks++;
                if (tick == 0) {
                    helper.assertTrue(rating.projectedUnits() == 0 && rating.effectiveRank() == RatingRank.NONE, "Nonzero initial rating");
                    row("start", "player=" + player.getUUID() + " scoreUnits=0 unitsPerPoint=40 playerMaxHealth=" + player.getMaxHealth()
                            + " punchEvery=" + profile.punchEvery() + " threatEvery=" + profile.threatEvery()
                            + " variety=" + profile.variety() + " limit=" + profile.limit() + " parryAnchor=" + profile.parryAnchor()
                            + " gear=" + profile.gear() + " armor=" + player.getArmorValue()
                            + " toughness=" + player.getAttributeValue(Attributes.ARMOR_TOUGHNESS)
                            + " knockbackResistance=" + player.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE)
                            + " seed=" + player.serverLevel().getSeed() + " difficulty=" + player.level().getDifficulty()
                            + " food=" + player.getFoodData().getFoodLevel()
                            + " naturalRegenRule=" + player.level().getGameRules().getBoolean(GameRules.RULE_NATURAL_REGENERATION)
                            + " health=" + health + " absorption=" + player.getAbsorptionAmount() + " paced=" + PACED
                            + " target=stationary_native_golem threat=scripted_native_golem_goal attackAttribute=2");
                    if (profile.economy() != Economy.NONE) {
                        lowDenied = !buy(rating);
                        helper.assertTrue(ServerRating.snapshot(player).projectedUnits() == 0, "Denied jab charged score");
                    }
                    if (profile.parryAnchor()) basicParry();
                    rating = ServerRating.snapshot(player);
                }
                recordRank("earned", rating.projectedRank(), rating.projectedUnits(), earned);
                recordRank("effective", rating.effectiveRank(), rating.settledUnits(), effective);
                if (jabTick >= 0 && !PhaseDashManager.isActorActive(player) && tick > jabTick) {
                    paidUnits = jabBefore - rating.projectedUnits();
                    advancedHp = target == null ? 0 : jabTargetBefore - target.getHealth();
                    row("paid", "ability=PHASE_JAB paidUnits=" + paidUnits + " beforeUnits=" + jabBefore
                            + " afterUnits=" + rating.projectedUnits() + " refundUnits=0 strikes=" + jabStrikes
                            + " targetHpBefore=" + jabTargetBefore + " targetHpAfter=" + (target == null ? 0 : target.getHealth())
                            + " effectiveHp=" + advancedHp);
                    helper.assertTrue(lowDenied && paidUnits == Ability.PHASE_JAB.cost() * UNITS, "Unexpected jab denial or fee");
                    helper.assertTrue(profile.economy() == Economy.HIT ? jabStrikes == 1 && advancedHp > 0
                            : jabStrikes == 0 && advancedHp == 0, "Unexpected paid jab result");
                    end(rating);
                    return;
                }
                Crossing top = effective.get(RatingRank.SSS);
                if (tick == profile.limit() || profile.extendsToTop() && top != null
                        && rating.tick() - top.gameTick() > profile.threatEvery()) {
                    end(rating);
                    return;
                }
                if (jabTick < 0 && tick >= START) {
                    int offset = tick - START;
                    if (profile.threatEvery() > 0 && (goal != null || tick < profile.limit() - WINDUP - 2))
                        defense(offset % profile.threatEvery(), rating, health);
                    if (tick < profile.limit() - 20 && profile.punchEvery() > 0
                            && offset % profile.punchEvery() == (profile.threatEvery() > 0 ? 13 : 0)) punch();
                    if (profile.economy() != Economy.NONE && offset % profile.threatEvery() == 13 && rating.effectiveRank() == RatingRank.A) {
                        positionForJab();
                        jabBefore = rating.projectedUnits();
                        if (buy(rating)) jabTick = tick;
                    }
                }
                helper.runAfterDelay(1, () -> run(tick + 1));
            } catch (RuntimeException | Error failure) {
                row("abort", "type=" + failure.getClass().getSimpleName());
                close();
                throw failure;
            }
        }

        boolean buy(Snapshot before) {
            boolean started = PhaseDashManager.startDirect(arena.player);
            row("purchase", "ability=PHASE_JAB cost=" + Ability.PHASE_JAB.cost() + " admitted=" + started
                    + " rank=" + before.effectiveRank() + " beforeUnits=" + before.projectedUnits()
                    + " afterUnits=" + ServerRating.snapshot(arena.player).projectedUnits());
            return started;
        }

        void positionForJab() {
            if (profile.economy() != Economy.HIT || target != null) return;
            var player = arena.player;
            player.setYRot(0);
            target = spawnTarget(player.position().add(0, 0, 2.25));
            jabTargetBefore = target.getHealth();
        }

        void basicParry() {
            var player = arena.player;
            var enemy = arena.mob(0, 0, 1.5);
            enemy.setTarget(player);
            float beforeHealth = player.getHealth();
            ParryManager.handle(player, new ParryInputPayload(1, ParryInputPayload.PRESS, ParryManager.clock(player)));
            enemy.doHurtTarget(player);
            var after = ServerRating.snapshot(player);
            boolean started = ParryManager.isOrdinaryPhased(player);
            if (started) reactionStarts++;
            row("reaction", "attempt=1 action=basic_parry start=" + started + " scoreUnits=" + after.projectedUnits()
                    + " playerHealth=" + player.getHealth());
            helper.assertTrue(started && after.projectedUnits() == 500 * UNITS
                    && player.getHealth() == beforeHealth, "Native hostile melee did not yield the 500-point parry anchor");
            recordRank("earned", after.projectedRank(), after.projectedUnits(), earned);
            enemy.discard();
        }

        void punch() {
            var player = arena.player;
            player.setPos(arena.at);
            player.setDeltaMovement(Vec3.ZERO);
            player.setOnGround(true);
            if (target == null || !target.isAlive()) {
                if (target != null) target.discard();
                target = spawnTarget(arena.at);
                encounters++;
            }
            int keys = profile.variety() ? VARIETY[attempts % VARIETY.length] : 0;
            double lateral = keys == PunchPrototype.LEFT_KEY ? .8 : 0;
            double range = keys == PunchPrototype.FORWARD_KEY ? 2.2 : keys == PunchPrototype.BACK_KEY ? 1.2 : 1.75;
            target.setPos(player.position().add(lateral, 0, range));
            target.setDeltaMovement(Vec3.ZERO);
            target.setTarget(player);
            player.setYRot(0);
            boolean started = AttackWindup.prototype(player, ++attempts, target.getId(), ChargeKind.PUNCH, keys, null, null, false);
            if (started) admitted++;
            row("punch", "attempt=" + attempts + " keys=" + keys + " admitted=" + started + " encounter=" + encounters
                    + " targetHealth=" + target.getHealth() + " scoreUnits=" + ServerRating.snapshot(player).projectedUnits());
        }

        IronGolem spawnTarget(Vec3 position) {
            var golem = new IronGolem(EntityType.IRON_GOLEM, helper.getLevel());
            golem.setNoAi(true);
            golem.setNoGravity(true);
            golem.moveTo(position, 0, 0);
            golem.setTarget(arena.player);
            helper.assertTrue(helper.getLevel().addFreshEntity(golem), "Failed to spawn target");
            return golem;
        }

        void defense(int age, Snapshot rating, float health) {
            var player = arena.player;
            if (age == 0) {
                threats++;
                threat = new IronGolem(EntityType.IRON_GOLEM, helper.getLevel());
                threat.getRandom().setSeed(18_000L + threats);
                threat.setPos(player.position().add(0, 0, 1.5));
                threat.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(2);
                threat.setTarget(player);
                goal = new MeleeAttackGoal(threat, 1, true);
                goal.start();
                threatKey = null;
                moved = false;
                beforeMoveInReach = false;
            }
            if (goal == null) return;
            boolean stay = threats == 1 || threats % 23 == 0;
            if (!stay && age == WINDUP - (threats % 2 == 0 ? 2 : 4)) {
                beforeMoveInReach = threat.isWithinMeleeAttackRange(player) && threat.hasLineOfSight(player);
                moved = walk(-0.45);
                if (!moved) rejectedMoves++;
            }
            threat.getSensing().tick();
            goal.tick();
            var ledger = ThreatEvents.ledger(player.server);
            if (age == 0) {
                threatKey = ledger.events().stream().filter(event -> event.source().directEntity().equals(threat.getUUID()))
                        .map(ThreatEvent::key).findFirst().orElse(null);
                if (threatKey != null) commitments++;
                row("threat", "attempt=" + threats + " committed=" + (threatKey != null) + " stay=" + stay
                        + " key=" + key(threatKey) + " source=" + threat.getUUID());
            }
            if (age == WINDUP) {
                final int threatAttempt = threats;
                var observation = threatKey == null ? null : ledger.event(threatKey)
                        .map(event -> event.observations().get(player.getUUID())).orElse(null);
                var proof = ledger.previewBest(player.getUUID(), player.serverLevel().dimension(), rating.tick())
                        .filter(value -> value.key().equals(threatKey)).orElse(null);
                boolean expectedExit = beforeMoveInReach && moved && !threat.isWithinMeleeAttackRange(player)
                        && threat.hasLineOfSight(player);
                boolean controlled = StunManager.isStunned(player);
                if (stay) neutralControls++;
                if (expectedExit) expectedExits++;
                if (expectedExit && proof == null) {
                    unprovedExits++;
                    if (controlled) unprovedWhileControlled++;
                }
                if (proof != null) avoids++;
                if (proof != null && proof.precision() == ThreatEvent.Precision.EXTREME) extremeAvoids++;
                row("defense", "attempt=" + threats + " key=" + key(threatKey) + " moved=" + moved + " expectedExit=" + expectedExit
                        + " playerControlled=" + controlled + " outcome="
                        + (observation == null ? "NA" : observation.outcome()) + " precision=" + (proof == null ? "NA" : proof.precision())
                        + " moveLead=" + (proof == null ? -1 : proof.decisionTick() - proof.actionTick())
                        + " healthLost=" + Math.max(0, health - player.getHealth()) + " rank=" + rating.effectiveRank());
                int afterNative = ServerRating.snapshot(player).projectedUnits();
                hurtUnits += Math.max(0, rating.projectedUnits() - afterNative);
                boolean returnMove = moved;
                goal.stop();
                threat.discard();
                goal = null;
                helper.runAfterDelay(1, () -> {
                    int score = ServerRating.snapshot(player).projectedUnits();
                    int observedGain = Math.max(0, score - afterNative);
                    if (proof != null) {
                        dodgeUnits += observedGain;
                        if (observedGain > 0 && rating.effectiveRank().ordinal() >= RatingRank.A.ordinal()) postADodges++;
                        if (observedGain > 0 && rating.effectiveRank().ordinal() >= RatingRank.S.ordinal()) postSDodges++;
                    }
                    row("defense_score", "attempt=" + threatAttempt + " nativeDeltaUnits=" + (afterNative - rating.projectedUnits())
                            + " postNativeDeltaUnits=" + (score - afterNative) + " scoreUnits=" + score);
                    if (returnMove) walk(0.45);
                });
            }
        }

        static String key(ThreatEvent.Key key) { return key == null ? "NA" : key.attackId() + "/" + key.phaseId(); }

        boolean walk(double dz) {
            var player = arena.player;
            connection.acknowledgePosition();
            Vec3 destination = player.position().add(0, 0, dz);
            connection.resetPosition();
            connection.handleMovePlayer(new ServerboundMovePlayerPacket.Pos(destination.x, destination.y, destination.z, true));
            return player.position().distanceToSqr(destination) < 1.0E-8;
        }

        void contact(OrdinaryActionEvent.Resolved event) {
            if (event.action.player() != arena.player || event.receipt == null) return;
            contacts++;
            outgoing += event.receipt.effectiveHealthLoss();
            row("contact", "input=" + event.action.inputToken() + " action=" + event.action.attackId()
                    + " target=" + event.target + " move=" + event.action.punch() + " effective=" + event.effective
                    + " hp=" + event.receipt.effectiveHealthLoss());
        }

        void beforeFinish(OrdinaryActionEvent.Finished event) {
            if (event.action.player() == arena.player) scoreBeforeAttack = ServerRating.snapshot(arena.player).projectedUnits();
        }

        void finish(OrdinaryActionEvent.Finished event) {
            if (event.action.player() != arena.player) return;
            finished++;
            if (event.effective) hits++;
            int score = ServerRating.snapshot(arena.player).projectedUnits();
            int gain = score - scoreBeforeAttack;
            attackUnits += gain;
            row("punch_end", "input=" + event.action.inputToken() + " effective=" + event.effective
                    + " gainUnits=" + gain + " scoreUnits=" + score);
        }

        void hostileHit(HostileHealthLossEvent event) {
            if (event.player != arena.player) return;
            hurtCount++;
            incoming += event.healthLost;
            row("hostile_hit", "id=" + event.eventId + " source=" + event.source.getMsgId()
                    + " healthLost=" + event.healthLost + " health=" + event.player.getHealth()
                    + " scoreUnits=" + ServerRating.snapshot(arena.player).projectedUnits());
        }

        void jabStage(PhaseJabEvent event) {
            if (event.player != arena.player) return;
            if (event.stage == PhaseJabEvent.Stage.STRIKE) jabStrikes++;
            row("jab_motion", "stage=" + event.stage + " targetHealth=" + (target == null ? 0 : target.getHealth()));
        }

        void cap(MonsterRage.Full event) {
            if (event.core() != target || closed) return;
            redCaps++;
            row("red_cap", "encounter=" + encounters + " rage=" + event.snapshot().rage());
        }

        void red(RedEyeRevolt.PhaseChanged event) {
            if (event.core() != target || closed) return;
            var phase = event.snapshot() == null ? null : event.snapshot().phase();
            if (phase == RedEyeRevolt.Phase.WARNING) redWarnings++;
            if (phase == RedEyeRevolt.Phase.SUPERARMOR) redExecutes++;
            boolean controlled = phase == RedEyeRevolt.Phase.SUPERARMOR && StunManager.isStunned(arena.player);
            if (controlled) redControls++;
            row("red", "encounter=" + encounters + " phase=" + (phase == null ? "END" : phase)
                    + " generation=" + (phase == null ? event.previous().id() : event.snapshot().id())
                    + " playerControlledAtDecision=" + controlled
                    + " reason=" + (event.endReason() == null ? "NA" : event.endReason()));
        }

        void recordRank(String kind, RatingRank rank, int units, EnumMap<RatingRank, Crossing> crossed) {
            for (var threshold : MILESTONES) {
                if (rank.ordinal() < threshold.ordinal() || crossed.containsKey(threshold)) continue;
                var crossing = new Crossing(helper.getLevel().getGameTime(), wallMs(), units);
                crossed.put(threshold, crossing);
                var anchor = crossed.get(RatingRank.B);
                var activeB = effective.get(RatingRank.B);
                row("rank", "track=" + kind + " threshold=" + threshold + " observed=" + rank + " units=" + units
                        + " bUnits=" + anchor.units() + " fromBTicks=" + (crossing.gameTick() - anchor.gameTick())
                        + " fromBWallMs=" + (crossing.wallMs() - anchor.wallMs())
                        + " fromEffectiveBTicks=" + (activeB == null ? "NA" : crossing.gameTick() - activeB.gameTick())
                        + " fromEffectiveBWallMs=" + (activeB == null ? "NA" : crossing.wallMs() - activeB.wallMs()));
            }
        }

        void end(Snapshot rating) {
            for (var rank : MILESTONES) row("threshold", "rank=" + rank + " earned=" + status(earned, rank)
                    + " effective=" + status(effective, rank));
            int units = rating.projectedUnits();
            int parryUnits = reactionStarts * 500 * UNITS;
            int trackedCredit = parryUnits + attackUnits + dodgeUnits;
            int otherUnits = units - (trackedCredit - hurtUnits - paidUnits);
            var player = arena.player;
            row("terminal", "scoreUnits=" + units + " settledUnits=" + rating.settledUnits() + " availableUnits=" + rating.availableUnits()
                    + " pending=" + rating.queuedEvents() + " punches=" + attempts + " admitted=" + admitted + " finished=" + finished
                    + " effectivePunches=" + hits + " contacts=" + contacts + " outgoingHp=" + outgoing + " incomingHp=" + incoming
                    + " playerFinalHp=" + player.getHealth() + " hostileHits=" + hurtCount + " advancedHp=" + advancedHp
                    + " creditedAttackUnits=" + attackUnits + " creditedDodgeUnits=" + dodgeUnits + " creditedParryUnits=" + parryUnits
                    + " observedHurtUnits=" + hurtUnits + " otherNetUnits=" + otherUnits + " paidUnits=" + paidUnits
                    + " hpPerRecordedCreditPoint=" + (trackedCredit > 0 ? (outgoing + advancedHp) * UNITS / trackedCredit : "NA")
                    + " advancedHpPerPaidPoint=" + (paidUnits > 0 ? advancedHp * UNITS / paidUnits : "NA")
                    + " reactionOpportunities=" + (profile.parryAnchor() ? 1 : 0) + " reactionStarts=" + reactionStarts
                    + " threatAttempts=" + threats + " nativeCommitments=" + commitments + " verifiedAvoids=" + avoids
                    + " expectedExits=" + expectedExits + " unprovedExits=" + unprovedExits
                    + " unprovedWhileControlled=" + unprovedWhileControlled + " rejectedMoves=" + rejectedMoves
                    + " noMoveControls=" + neutralControls + " extremeAvoids=" + extremeAvoids
                    + " postADodgeCredits=" + postADodges + " postSDodgeCredits=" + postSDodges
                    + " targetStunTicks=" + controlTicks + " redEncounters=" + encounters + " redCaps=" + redCaps
                    + " redWarnings=" + redWarnings + " redExecutes=" + redExecutes + " redControls=" + redControls);
            helper.assertTrue(profile.punchEvery() == 0 ? attempts == 0 : hits > 0 && outgoing > 0, "Missing strike-path evidence");
            helper.assertTrue(profile.threatEvery() == 0 || avoids > 1 && extremeAvoids > 0 && avoids > extremeAvoids
                            && commitments == threats && incoming > 0,
                    "Missing native threat, accepted exit, or pressure-control failure evidence");
            helper.assertTrue(profile.economy() == Economy.NONE || paidUnits > 0, "No paid live transaction");
            helper.assertTrue(!profile.extendsToTop() || effective.containsKey(RatingRank.SSS),
                    "Extended zero-punch profile did not reach SSS");
            close();
            helper.succeed();
        }

        String status(EnumMap<RatingRank, Crossing> observed, RatingRank rank) { return observed.containsKey(rank) ? "reached" : "censored"; }

        long wallMs() { return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos); }

        void row(String event, String fields) {
            long game = helper.getLevel().getGameTime(), elapsed = game - startGame;
            LOGGER.info("18A_COMBAT kind=server profile={} event={} tick={} gameTick={} gameMs={} wallMs={} {}",
                    profile.name(), event, elapsed, game, elapsed * 50, wallMs(), fields);
        }

        @Override public void close() {
            if (closed) return;
            closed = true;
            NeoForge.EVENT_BUS.unregister(contact);
            NeoForge.EVENT_BUS.unregister(beforeFinish);
            NeoForge.EVENT_BUS.unregister(finish);
            NeoForge.EVENT_BUS.unregister(hostileHit);
            NeoForge.EVENT_BUS.unregister(jabStage);
            NeoForge.EVENT_BUS.unregister(cap);
            NeoForge.EVENT_BUS.unregister(red);
            if (goal != null) goal.stop();
            if (threat != null) threat.discard();
            if (target != null) target.discard();
            arena.close();
        }
    }

    private static final class NativeEncounter implements AutoCloseable {
        private static final int WINDOW = 200;
        final GameTestHelper helper;
        final StageEightPunchGameTests.Fixture arena;
        final ReplayConnection connection;
        final String name;
        final long startNanos = System.nanoTime();
        final long startGame;
        final List<Mob> enemies = new ArrayList<>();
        final Consumer<OrdinaryActionEvent.Resolved> contact = this::contact;
        final Consumer<HostileHealthLossEvent> hostileHit = this::hostileHit;
        int attempts, admitted, contacts, hostileHits, arrowHits;
        double outgoingHp, incomingHp;

        NativeEncounter(GameTestHelper helper, boolean group) {
            this.helper = helper;
            name = group ? "native_group" : "native_solo";
            startGame = helper.getLevel().getGameTime();
            arena = new StageEightPunchGameTests.Fixture(helper);
            var player = arena.player;
            connection = new ReplayConnection(player);
            player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(20);
            player.setHealth(20);
            player.getFoodData().setFoodLevel(17);
            Vec3 start = arena.at.add(0, 0, 2);
            player.setPos(start);
            helper.getLevel().addNewPlayer(player);
            try {
                spawn(EntityType.ZOMBIE, start.add(0, 0, 3));
                if (group) {
                    spawn(EntityType.ZOMBIE, start.add(0, 0, -3));
                    spawn(EntityType.SKELETON, start.add(4, 0, 0)).setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
                }
            } catch (RuntimeException | Error failure) {
                arena.close();
                throw failure;
            }
            NeoForge.EVENT_BUS.addListener(contact);
            NeoForge.EVENT_BUS.addListener(hostileHit);
        }

        Mob spawn(EntityType<? extends Mob> type, Vec3 position) {
            Mob mob = type.create(helper.getLevel());
            if (mob == null) throw new IllegalStateException("Cannot create " + type);
            mob.moveTo(position, 0, 0);
            mob.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.CARVED_PUMPKIN));
            mob.setPersistenceRequired();
            mob.setTarget(arena.player);
            arena.targets.add(mob);
            enemies.add(mob);
            helper.assertTrue(helper.getLevel().addFreshEntity(mob), "Cannot spawn native attack target");
            return mob;
        }

        void run(int tick) {
            try {
                var player = arena.player;
                if (tick == 0) {
                    helper.assertTrue(ServerRating.snapshot(player).projectedUnits() == 0, "Native encounter must start at zero");
                    row("start", "player=" + player.getUUID() + " scoreUnits=0 source=native_ai seed=" + helper.getLevel().getSeed()
                            + " gear=BARE food=17 health=20 difficulty=" + helper.getLevel().getDifficulty()
                            + " targetCount=" + enemies.size() + " paced=" + PACED);
                }
                connection.acknowledgePosition();
                if (player.isAlive()) player.doTick();
                int alive = (int) enemies.stream().filter(Mob::isAlive).count();
                if (tick >= WINDOW || !player.isAlive() || alive == 0) {
                    row("terminal", "punches=" + attempts + " admitted=" + admitted + " contacts=" + contacts
                            + " outgoingHp=" + outgoingHp + " incomingHp=" + incomingHp + " hostileHits=" + hostileHits
                            + " arrowHits=" + arrowHits + " enemiesAlive=" + alive + " playerHealth=" + player.getHealth()
                            + " scoreUnits=" + ServerRating.snapshot(player).projectedUnits()
                            + " endpoint=" + (!player.isAlive() ? "player_dead" : alive == 0 ? "all_targets_dead" : "window"));
                    helper.assertTrue(contacts > 0 && outgoingHp > 0 && hostileHits > 0, "Missing two-way native combat");
                    helper.assertTrue(enemies.size() == 1 || arrowHits > 0, "Missing resolved native projectile in group");
                    close();
                    helper.succeed();
                    return;
                }
                if (tick >= 12 && (tick - 12) % 16 == 0) punch();
                helper.runAfterDelay(1, () -> run(tick + 1));
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        void punch() {
            var player = arena.player;
            Mob closest = null;
            double reach = 2.15 * 2.15;
            for (Mob mob : enemies) {
                double distance = player.distanceToSqr(mob);
                if (mob.isAlive() && distance < reach && player.hasLineOfSight(mob)) {
                    closest = mob;
                    reach = distance;
                }
            }
            if (closest == null) return;
            Vec3 direction = closest.position().subtract(player.position());
            player.setYRot((float) Math.toDegrees(Math.atan2(-direction.x, direction.z)));
            boolean started = AttackWindup.prototype(player, ++attempts, closest.getId(), ChargeKind.PUNCH, 0, null, null, false);
            if (started) admitted++;
            row("punch", "attempt=" + attempts + " target=" + closest.getUUID() + " admitted=" + started);
        }

        void contact(OrdinaryActionEvent.Resolved event) {
            if (event.action.player() != arena.player || event.receipt == null) return;
            contacts++;
            outgoingHp += event.receipt.effectiveHealthLoss();
            row("contact", "attempt=" + event.action.inputToken() + " target=" + event.target
                    + " hp=" + event.receipt.effectiveHealthLoss());
        }

        void hostileHit(HostileHealthLossEvent event) {
            if (event.player != arena.player) return;
            hostileHits++;
            incomingHp += event.healthLost;
            if (event.source.getDirectEntity() != null && event.source.getDirectEntity().getType() == EntityType.ARROW) arrowHits++;
            row("hostile_hit", "id=" + event.eventId + " source=" + event.source.getMsgId()
                    + " healthLost=" + event.healthLost + " health=" + event.player.getHealth());
        }

        void row(String event, String fields) {
            long game = helper.getLevel().getGameTime();
            LOGGER.info("18A_NATIVE kind=server profile={} event={} tick={} gameTick={} wallMs={} {}",
                    name, event, game - startGame, game, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos), fields);
        }

        @Override public void close() {
            NeoForge.EVENT_BUS.unregister(contact);
            NeoForge.EVENT_BUS.unregister(hostileHit);
            arena.close();
        }
    }

    private Ticket18aCombatGameTests() {}
}
