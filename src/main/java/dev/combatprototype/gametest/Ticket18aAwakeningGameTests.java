package dev.combatprototype.gametest;

import com.mojang.logging.LogUtils;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.attack.OrdinaryActionEvent;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.playerrage.EmergencyHealth;
import dev.combatprototype.playerrage.PlayerRage;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import dev.combatprototype.state.ChargeKind;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import org.slf4j.Logger;

@GameTestHolder(Ticket18aCombatGameTests.NAMESPACE)
public final class Ticket18aAwakeningGameTests {
    private static final String CONTROL_BATCH = "ticket_18a_awakening_controls";
    private static final String TRIGGER_BATCH = "ticket_18a_awakening_trigger";
    private static final String TEMPLATE = Ticket18aCombatGameTests.NAMESPACE + ":ticket18a_combat_arena";
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int STREAM_END = 160;
    private static final int COOLDOWN_PROBE = 330;

    private enum Scenario {
        NONLETHAL, FOOD_HEALING, TOTEM, EMPTY_AND_SELF
    }

    @GameTestGenerator
    public static List<TestFunction> ticket18aAwakening() {
        // The positive burst can freeze mobs in a neighboring arena of the same batch.
        return List.of(Scenario.values()).stream().map(scenario -> new TestFunction(
                scenario == Scenario.NONLETHAL ? TRIGGER_BATCH : CONTROL_BATCH,
                "ticket18aawakening." + scenario.name().toLowerCase(Locale.ROOT), TEMPLATE,
                COOLDOWN_PROBE + 30, 0, true, helper -> new Replay(helper, scenario).tick(0))).toList();
    }

    private static final class Replay implements AutoCloseable {
        private final GameTestHelper helper;
        private final Scenario scenario;
        private final StageEightPunchGameTests.Fixture arena;
        private final ServerPlayer player;
        private final Mob opponent;
        private final long startTick;
        private final long startNanos = System.nanoTime();
        private final Consumer<OrdinaryActionEvent.Committed> commitment = this::onCommit;
        private final Consumer<OrdinaryActionEvent.Finished> settlement = this::onFinish;
        private int punches, commitments, misses, nativeHits, foodHeals;
        private float nativeHealthLost, foodHealthRestored;
        private double rageBeforeCommit;
        private long lastHit = -1, crossingTick = -1, activationTick = -1, endTick = -1;
        private UUID freezeSource;
        private boolean potionCompleted, d1, d2, d3, closed;

        Replay(GameTestHelper helper, Scenario scenario) {
            this.helper = helper;
            this.scenario = scenario;
            arena = new StageEightPunchGameTests.Fixture(helper);
            player = arena.player;
            startTick = helper.getLevel().getGameTime();
            player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(20);
            player.setHealth(20);
            boolean foodHealing = scenario == Scenario.FOOD_HEALING;
            player.getFoodData().setFoodLevel(foodHealing ? 20 : 17);
            player.getFoodData().setSaturation(foodHealing ? 20 : 0);
            if (scenario == Scenario.TOTEM) player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            helper.getLevel().addNewPlayer(player);
            opponent = scenario == Scenario.EMPTY_AND_SELF ? null : arena.mob(0, 0, 1.6);
            NeoForge.EVENT_BUS.addListener(commitment);
            NeoForge.EVENT_BUS.addListener(settlement);
        }

        void tick(int age) {
            try {
                tickPlayer();
                observeSession();
                if (age == 0) start();
                if (scenario == Scenario.EMPTY_AND_SELF) {
                    if (age == 2 || age == 46 || age == 90) {
                        anchorPlayer();
                        selfDamage("own_fall", player.damageSources().fall());
                        punch();
                    }
                    if (age == 24 || age == 68 || age == 112) {
                        selfDamage("own_attack", player.damageSources().playerAttack(player));
                    }
                } else {
                    pressure(age);
                }
                if ((age == STREAM_END && scenario != Scenario.NONLETHAL) || age == COOLDOWN_PROBE) {
                    end();
                    return;
                }
                helper.runAfterDelay(1, () -> tick(age + 1));
            } catch (RuntimeException | Error failure) {
                row("abort", "type=" + failure.getClass().getSimpleName());
                close();
                throw failure;
            }
        }

        private void start() {
            near(PlayerRage.rage(player), 0, "Initial rage");
            near(ServerRating.score(player), 0, "Initial score");
            helper.assertTrue(EmergencyHealth.cooldownReady(player), "Initial cooldown");
            helper.assertTrue(!player.getAbilities().instabuild && player.getMainHandItem().isEmpty(), "Survival unarmed setup");
            helper.assertTrue(helper.getLevel().getGameRules().getBoolean(GameRules.RULE_NATURAL_REGENERATION),
                    "The food control requires native regeneration");
            if (scenario == Scenario.TOTEM) {
                helper.assertTrue(!CombatConfig.EMERGENCY_RAGE_FIRST.get(), "The default totem-first priority is required");
            }
            row("start", "score=0 rage=0 hp=20 survival=true food=" + player.getFoodData().getFoodLevel()
                    + " saturation=" + player.getFoodData().getSaturationLevel() + " naturalRegeneration=true"
                    + " difficulty=" + helper.getLevel().getDifficulty() + " totem=" + (scenario == Scenario.TOTEM));
        }

        private void tickPlayer() {
            float before = player.getHealth();
            double rageBefore = PlayerRage.rage(player);
            Vec3 positionBefore = player.position();
            boolean usingPotion = player.isUsingItem() && player.getUseItem().is(Items.POTION);
            player.doTick();
            double rageAfter = PlayerRage.rage(player);
            if (rageAfter > rageBefore) {
                row("passive_move", "distance=" + positionBefore.distanceTo(player.position()) + " hp=" + player.getHealth()
                        + " rageBefore=" + rageBefore + " rage=" + rageAfter);
                if (rageAfter == 200) recordCrossing(tick(), "passive_move");
            }
            float gained = player.getHealth() - before;
            if (usingPotion && !player.isUsingItem()) {
                helper.assertTrue(player.getMainHandItem().is(Items.GLASS_BOTTLE), "Vanilla did not finish drinking");
                potionCompleted = true;
                player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                row("potion", "item=strong_healing beforeHp=" + before + " hp=" + player.getHealth() + " rage=" + rageAfter);
                if (scenario != Scenario.FOOD_HEALING) near(gained, 8, "Instant Health II");
            } else if (gained > 0 && scenario == Scenario.FOOD_HEALING) {
                foodHeals++;
                foodHealthRestored += gained;
                row("food_heal", "amount=" + gained + " hp=" + player.getHealth()
                        + " food=" + player.getFoodData().getFoodLevel() + " rage=" + PlayerRage.rage(player));
            }
        }

        private void pressure(int age) {
            switch (age) {
                case 2 -> hostileHit(8, "hostile");
                case 22, 68 -> punch();
                case 46 -> hostileHit(7, "hostile");
                case 78 -> startPotion();
                case 126 -> {
                    helper.assertTrue(potionCompleted, "The survival potion did not complete in time");
                    hostileHit(scenario == Scenario.TOTEM ? 5 : 11, "hostile");
                }
                case 143 -> {
                    if (scenario == Scenario.FOOD_HEALING) punch();
                }
                case 152 -> {
                    if (scenario == Scenario.TOTEM) testTotem();
                }
                case COOLDOWN_PROBE -> {
                    helper.assertTrue(activationTick >= 0 && endTick >= 0 && freezeSource != null
                                    && !EntityFreezeManager.hasSource(opponent, freezeSource),
                            "Nonlethal session did not activate, expire and release its source");
                    int cooldown = EmergencyHealth.remainingCooldown(player);
                    helper.assertTrue(cooldown > 0, "The cooldown expired with the burst");
                    hostileHit(1, "cooldown_hit");
                    near(PlayerRage.rage(player), 0, "Cooldown damage gained rage");
                    helper.assertTrue(cooldown == EmergencyHealth.remainingCooldown(player), "Damage changed the cooldown");
                }
                default -> { }
            }
        }

        private void startPotion() {
            var potion = PotionContents.createItemStack(Items.POTION, Potions.STRONG_HEALING);
            player.setItemInHand(InteractionHand.MAIN_HAND, potion);
            Items.POTION.use(helper.getLevel(), player, InteractionHand.MAIN_HAND);
            helper.assertTrue(player.isUsingItem(), "Vanilla did not start drinking");
            row("potion_start", "item=strong_healing remaining=" + player.getUseItemRemainingTicks());
        }

        private void hostileHit(float amount, String event) {
            anchorPlayer();
            opponent.setPos(arena.at.add(0, 0, 1.6));
            opponent.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(amount);
            float before = player.getHealth();
            double beforeRage = PlayerRage.rage(player);
            boolean hit = opponent.doHurtTarget(player);
            float lost = Math.max(0, before - player.getHealth());
            row(event, "source=zombie attackAttribute=" + amount + " accepted=" + hit + " beforeHp=" + before
                    + " hp=" + player.getHealth() + " hpLost=" + lost + " rageBefore=" + beforeRage
                    + " rage=" + PlayerRage.rage(player) + " cooldown=" + EmergencyHealth.remainingCooldown(player));
            helper.assertTrue(hit && player.isAlive() && lost > 0, "Expected settled hostile injury");
            if (!event.equals("cooldown_hit")) {
                nativeHits++;
                nativeHealthLost += lost;
                lastHit = tick();
                if (PlayerRage.rage(player) == 200) recordCrossing(tick(), event);
            }
        }

        private void testTotem() {
            near(player.getHealth(), 8, "HP before lethal control");
            helper.assertTrue(PlayerRage.rage(player) > 160 && PlayerRage.rage(player) < 200,
                    "The hostile lethal hit must be able to cross full rage");
            hostileHit(10, "totem_contact");
            near(player.getHealth(), 1, "Totem rescue HP");
            near(PlayerRage.rage(player), 160, "Totem guards the full-rage crossing");
            helper.assertTrue(player.getOffhandItem().isEmpty() && !TimeStopManager.hasEmergencySession(player)
                    && EmergencyHealth.cooldownReady(player), "The totem did not keep priority");
            row("totem_consumed", "item=totem_of_undying hp=1 rage=" + PlayerRage.rage(player) + " cooldown=0");
        }

        private void selfDamage(String kind, DamageSource damage) {
            float before = player.getHealth();
            boolean accepted = player.hurt(damage, 1);
            row("self", "kind=" + kind + " accepted=" + accepted + " hpLost=" + (before - player.getHealth())
                    + " rage=" + PlayerRage.rage(player));
            if (kind.equals("own_fall")) helper.assertTrue(before > player.getHealth(), "Self-harm control caused no actual loss");
            near(PlayerRage.rage(player), 0, "Self-attributed damage credited rage");
        }

        private void punch() {
            anchorPlayer();
            if (opponent != null) opponent.setPos(arena.at.add(0, 0, 1.6));
            boolean admitted = AttackWindup.prototype(player, ++punches, opponent == null ? -1 : opponent.getId(),
                    ChargeKind.PUNCH, 0, null, null, false);
            row("punch", "input=" + punches + " admitted=" + admitted + " initialTarget=" + (opponent == null ? "none" : "zombie"));
            helper.assertTrue(admitted, "The unarmed input was rejected");
        }

        private void onCommit(OrdinaryActionEvent.Committed event) {
            if (event.action.player() != player) return;
            commitments++;
            rageBeforeCommit = PlayerRage.rage(player);
            // Match a target exiting the fist's volume after a credible commitment.
            if (opponent != null) opponent.setPos(arena.at.add(0, 0, 3.4));
            row("commit", "input=" + event.action.inputToken() + " action=" + event.action.attackId()
                    + " targetExit=" + (opponent != null) + " rage=" + rageBeforeCommit);
        }

        private void onFinish(OrdinaryActionEvent.Finished event) {
            if (event.action.player() != player) return;
            if (!event.effective) misses++;
            double rage = PlayerRage.rage(player);
            row("punch_settlement", "input=" + event.action.inputToken() + " action=" + event.action.attackId()
                    + " effective=" + event.effective + " hp=" + player.getHealth()
                    + " rageBefore=" + rageBeforeCommit + " rage=" + rage);
            if (rage == 200) recordCrossing(tick(), "punch_settlement");
        }

        private void observeSession() {
            var stop = TimeStopManager.snapshot(player);
            if (activationTick < 0 && TimeStopManager.hasEmergencySession(player) && stop != null) {
                activationTick = tick();
                freezeSource = stop.source();
                var rating = ServerRating.snapshot(player);
                helper.assertTrue(scenario == Scenario.NONLETHAL && crossingTick >= 0 && rating.effectiveRank() == RatingRank.SSS
                                && rating.emergencyGeneration() > 0 && EntityFreezeManager.hasSource(opponent, freezeSource),
                        "Unexpected awakening or inactive emergency permissions");
                helper.assertTrue(d1 && d2 && d3, "Expected D1, D2 and D3 from the recorded injuries and missed commitments");
                near(PlayerRage.rage(player), 0, "Activated rage balance");
                near(player.getHealth(), 2, "Nonlethal activation must preserve HP");
                row("activation", "crossingTick=" + crossingTick + " hp=" + player.getHealth() + " rage=0 rank=SSS"
                        + " generation=" + rating.emergencyGeneration() + " source=" + freezeSource
                        + " remaining=" + stop.remainingTicks() + " cooldown=" + EmergencyHealth.remainingCooldown(player));
            } else if (activationTick >= 0 && endTick < 0 && !TimeStopManager.hasEmergencySession(player)) {
                endTick = tick();
                helper.assertTrue(ServerRating.snapshot(player).effectiveRank() == RatingRank.NONE,
                        "The temporary rating survived its session");
                row("burst_end", "source=" + freezeSource + " elapsedTicks=" + (endTick - activationTick)
                        + " rank=" + ServerRating.snapshot(player).effectiveRank() + " hp=" + player.getHealth()
                        + " cooldown=" + EmergencyHealth.remainingCooldown(player));
            }
        }

        private void recordCrossing(long crossing, String cause) {
            if (crossingTick >= 0) return;
            crossingTick = crossing;
            int frustrations = nativeHits + misses;
            // Independent reconstruction from this short replay's confirmed losses and ineffective commitments.
            d1 = player.getHealth() <= 3 && crossing - lastHit <= 100;
            d2 = frustrations >= 5;
            d3 = player.getHealth() <= 10 && nativeHealthLost >= 12 && frustrations >= 2;
            row("crossing", "crossingTick=" + crossing + " cause=" + cause + " hp=" + player.getHealth() + " nativeHpLost=" + nativeHealthLost
                    + " frustrations=" + frustrations + " outgoingHits=0 lastHostileTick=" + lastHit
                    + " d1=" + d1 + " d2=" + d2 + " d3=" + d3 + " flags=derived_from_replay");
        }

        private void end() {
            helper.assertTrue(commitments == punches && misses == punches, "Missing unarmed settlement");
            if (scenario == Scenario.NONLETHAL) {
                helper.assertTrue(activationTick >= 0 && crossingTick >= 0, "No nonlethal awakening from zero");
            } else {
                helper.assertTrue(activationTick < 0 && !TimeStopManager.hasEmergencySession(player)
                        && EmergencyHealth.cooldownReady(player), "A control triggered awakening");
            }
            if (scenario == Scenario.FOOD_HEALING) helper.assertTrue(foodHeals > 0, "No native food healing was observed");
            if (scenario == Scenario.EMPTY_AND_SELF) near(PlayerRage.rage(player), 0, "Empty swings or self-injury credited rage");
            row("terminal", "punches=" + punches + " misses=" + misses + " nativeHits=" + nativeHits
                    + " nativeHpLost=" + nativeHealthLost + " foodHeals=" + foodHeals + " foodHp=" + foodHealthRestored
                    + " hp=" + player.getHealth() + " rage=" + PlayerRage.rage(player) + " activationTick=" + activationTick
                    + " score=" + ServerRating.score(player) + " cooldown=" + EmergencyHealth.remainingCooldown(player));
            close();
            helper.succeed();
        }

        private void anchorPlayer() {
            player.setPos(arena.at);
            player.setYRot(0);
            player.setDeltaMovement(Vec3.ZERO);
            player.setOnGround(true);
        }

        private void near(double actual, double expected, String label) {
            StageEightPunchGameTests.near(helper, actual, expected, label);
        }

        private long tick() {
            return helper.getLevel().getGameTime() - startTick;
        }

        private void row(String event, String fields) {
            LOGGER.info("18A_AWAKENING scenario={} event={} tick={} gameTick={} wallMs={} {}", scenario, event,
                    tick(), helper.getLevel().getGameTime(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos), fields);
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            NeoForge.EVENT_BUS.unregister(commitment);
            NeoForge.EVENT_BUS.unregister(settlement);
            arena.close();
        }
    }

    private Ticket18aAwakeningGameTests() {}
}
