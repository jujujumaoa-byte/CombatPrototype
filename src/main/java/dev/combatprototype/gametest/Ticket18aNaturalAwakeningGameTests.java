package dev.combatprototype.gametest;

import com.mojang.logging.LogUtils;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.attack.OrdinaryActionEvent;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.gametest.Ticket18aCombatGameTests.Gear;
import dev.combatprototype.gametest.Ticket18aCombatGameTests.ReplayConnection;
import dev.combatprototype.playerrage.EmergencyHealth;
import dev.combatprototype.playerrage.PlayerRage;
import dev.combatprototype.rating.HostileHealthLossEvent;
import dev.combatprototype.rating.ServerRating;
import dev.combatprototype.state.ChargeKind;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import org.slf4j.Logger;

/** Rates for a fixed server replay policy against unscripted vanilla AI. */
@GameTestHolder(Ticket18aNaturalAwakeningGameTests.NAMESPACE)
public final class Ticket18aNaturalAwakeningGameTests {
    static final String NAMESPACE = "combatprototype_18a_natural";
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int WINDOW = 600;
    private static final int[] PUNCH_PERIODS = {12, 16, 20, 24};

    private enum Opponents { SOLO, GROUP }
    private enum Food {
        LOW(17, 0), FED(20, 5);

        final int level, saturation;
        Food(int level, int saturation) {
            this.level = level;
            this.saturation = saturation;
        }
    }

    private enum Endpoint { AWAKENING, DEATH, CLEAR, WINDOW }
    private record Cell(Opponents opponents, Gear gear, Food food) {}

    @GameTestGenerator
    public static List<TestFunction> ticket18aNaturalAwakening() {
        List<Cell> cells = new ArrayList<>();
        for (var opponents : Opponents.values()) {
            for (var gear : Gear.values()) {
                for (var food : Food.values()) cells.add(new Cell(opponents, gear, food));
            }
        }
        int timeout = cells.size() * PUNCH_PERIODS.length * (WINDOW + 1) + 20;
        return List.of(new TestFunction("ticket_18a_natural", "ticket18anaturalawakenings.native_ai_cohort",
                NAMESPACE + ":" + Ticket18aCombatGameTests.ARENA, timeout, 0, true,
                helper -> new Cohort(helper, cells).start()));
    }

    private static final class Totals {
        int samples, awakened, deaths, clears, windows, injured, healed;
        long readyTicks;

        void add(Trial trial, Endpoint end, long ticks) {
            samples++;
            readyTicks += ticks;
            if (trial.hits > 0) injured++;
            if (trial.regenHp > 0) healed++;
            switch (end) {
                case AWAKENING -> awakened++;
                case DEATH -> deaths++;
                case CLEAR -> clears++;
                case WINDOW -> windows++;
            }
        }

        String fields() {
            return "samples=" + samples + " awakened=" + awakened + " encounterRate=" + ((double) awakened / samples)
                    + " readyTicks=" + readyTicks + " awakeningsPerReadyGameHour=" + (awakened * 72000.0 / readyTicks)
                    + " deaths=" + deaths + " clears=" + clears + " windows=" + windows
                    + " injured=" + injured + " healed=" + healed;
        }
    }

    private static final class Cohort {
        final GameTestHelper helper;
        final List<Cell> cells;
        final Totals overall = new Totals();
        Totals cellTotals = new Totals();
        int trialIndex;

        Cohort(GameTestHelper helper, List<Cell> cells) {
            this.helper = helper;
            this.cells = cells;
        }

        void start() {
            helper.assertTrue(helper.getLevel().getGameRules().getBoolean(GameRules.RULE_NATURAL_REGENERATION),
                    "The cohort needs vanilla natural regeneration enabled");
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    if (x != 0 && x != 15 && z != 0 && z != 15) continue;
                    for (int y = 1; y <= 3; y++) helper.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                }
            }
            next();
        }

        void next() {
            int repeats = PUNCH_PERIODS.length;
            new Trial(this, cells.get(trialIndex / repeats), trialIndex % repeats).start();
        }

        void finished(Trial trial, Endpoint end, long ticks) {
            overall.add(trial, end, ticks);
            cellTotals.add(trial, end, ticks);
            int repeats = PUNCH_PERIODS.length;
            if (++trialIndex % repeats == 0) {
                helper.assertTrue(cellTotals.injured > 0 && cellTotals.readyTicks > 0, "Cell lacked native combat exposure");
                LOGGER.info("18A_NATURAL event=cell {} {}", trial.cellFields(), cellTotals.fields());
                cellTotals = new Totals();
            }
            if (trialIndex == cells.size() * repeats) {
                helper.assertTrue(overall.healed > 0, "No vanilla healing measured in the cohort");
                LOGGER.info("18A_NATURAL event=cohort {}", overall.fields());
                helper.succeed();
            } else {
                // Finish cleanup before admitting a fresh player into the same arena.
                helper.runAfterDelay(1, this::next);
            }
        }
    }

    private static final class Trial implements AutoCloseable {
        final Cohort cohort;
        final GameTestHelper helper;
        final Cell cell;
        final int repeat;
        final StageEightPunchGameTests.Fixture arena;
        final ServerPlayer player;
        final ReplayConnection connection;
        final Vec3 center;
        final long startTick;
        final List<Entity> remnants = new ArrayList<>();
        final Consumer<EntityJoinLevelEvent> remnant = this::onRemnant;
        final Consumer<HostileHealthLossEvent> injury = this::onInjury;
        final Consumer<OrdinaryActionEvent.Finished> settlement = this::onSettlement;
        int attempts, admitted, landed, misses, hits, foreignHits;
        double damage, regenHp;
        boolean closed;

        Trial(Cohort cohort, Cell cell, int repeat) {
            this.cohort = cohort;
            helper = cohort.helper;
            this.cell = cell;
            this.repeat = repeat;
            arena = new StageEightPunchGameTests.Fixture(helper);
            player = arena.player;
            connection = new ReplayConnection(player);
            center = arena.at.add(0, 0, 4);
            startTick = helper.getLevel().getGameTime();
            NeoForge.EVENT_BUS.addListener(remnant);
            NeoForge.EVENT_BUS.addListener(injury);
            NeoForge.EVENT_BUS.addListener(settlement);
        }

        void start() {
            try {
                player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(20);
                player.setHealth(20);
                player.setPos(center);
                player.getFoodData().setFoodLevel(cell.food().level);
                player.getFoodData().setSaturation(cell.food().saturation);
                cell.gear().equip(player);
                helper.getLevel().addNewPlayer(player);
                helper.assertTrue(player.isAlive() && !player.getAbilities().instabuild
                                && player.getMainHandItem().isEmpty() && player.getOffhandItem().isEmpty()
                                && ServerRating.score(player) == 0 && PlayerRage.rage(player) == 0
                                && EmergencyHealth.cooldownReady(player) && !TimeStopManager.hasEmergencySession(player),
                        "Trial " + (cohort.trialIndex + 1) + " did not start clean: hp=" + player.getHealth()
                                + " instabuild=" + player.getAbilities().instabuild + " main=" + player.getMainHandItem()
                                + " off=" + player.getOffhandItem() + " score=" + ServerRating.score(player)
                                + " rage=" + PlayerRage.rage(player) + " cooldown=" + EmergencyHealth.remainingCooldown(player));
                spawn(EntityType.ZOMBIE, 0, 3);
                if (cell.opponents() == Opponents.GROUP) {
                    spawn(EntityType.ZOMBIE, 0, -3);
                    spawn(EntityType.SKELETON, 4, 0).setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
                }
                row("start", "seed=" + helper.getLevel().getSeed() + " difficulty=" + helper.getLevel().getDifficulty()
                        + " maxTicks=" + WINDOW + " punchPeriod=" + PUNCH_PERIODS[repeat] + " rotation=" + (repeat * 90)
                        + " foodLevel=" + cell.food().level + " saturation=" + cell.food().saturation);
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
            tick();
        }

        Mob spawn(EntityType<? extends Mob> type, int x, int z) {
            Mob mob = type.create(helper.getLevel());
            if (mob == null) throw new IllegalStateException("Could not create " + type);
            Vec3 pos = center.add(new Vec3(x, 0, z).yRot((float) (repeat * Math.PI / 2)));
            mob.moveTo(pos, 0, 0);
            mob.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.CARVED_PUMPKIN));
            mob.setPersistenceRequired();
            mob.setTarget(player);
            arena.targets.add(mob);
            helper.assertTrue(helper.getLevel().addFreshEntity(mob), "Could not spawn native opponent");
            return mob;
        }

        void tick() {
            try {
                connection.acknowledgePosition();
                if (player.isAlive() && !TimeStopManager.hasEmergencySession(player)) {
                    float before = player.getHealth();
                    player.doTick();
                    regenHp += Math.max(0, player.getHealth() - before);
                }
                long age = age();
                boolean awakened = TimeStopManager.hasEmergencySession(player);
                helper.assertTrue(foreignHits == 0, "Hostile damage from outside the trial");
                helper.assertTrue(awakened == !EmergencyHealth.cooldownReady(player), "Unexpected cooldown without activation");
                Endpoint end = awakened ? Endpoint.AWAKENING : !player.isAlive() ? Endpoint.DEATH
                        : arena.targets.stream().noneMatch(Mob::isAlive) ? Endpoint.CLEAR : age >= WINDOW ? Endpoint.WINDOW : null;
                if (end != null) {
                    row("terminal", "endpoint=" + end + " readyTicks=" + age + " generation="
                            + ServerRating.snapshot(player).emergencyGeneration() + " cooldown=" + EmergencyHealth.remainingCooldown(player)
                            + " rage=" + PlayerRage.rage(player) + " hp=" + player.getHealth()
                            + " punches=" + attempts + " admitted=" + admitted + " landed=" + landed + " misses=" + misses
                            + " hits=" + hits + " damageHp=" + damage + " regenHp=" + regenHp);
                    close();
                    cohort.finished(this, end, age);
                    return;
                }
                if (age >= 12 && (age - 12) % PUNCH_PERIODS[repeat] == 0) punch();
                helper.runAfterDelay(1, this::tick);
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        void punch() {
            Mob nearest = null;
            double reach = 2.15 * 2.15;
            for (Mob mob : arena.targets) {
                double distance = player.distanceToSqr(mob);
                if (mob.isAlive() && distance < reach && player.hasLineOfSight(mob)) {
                    nearest = mob;
                    reach = distance;
                }
            }
            if (nearest == null) return;
            Vec3 dir = nearest.position().subtract(player.position());
            player.setYRot((float) Math.toDegrees(Math.atan2(-dir.x, dir.z)));
            if (AttackWindup.prototype(player, ++attempts, nearest.getId(), ChargeKind.PUNCH, 0, null, null, false)) admitted++;
        }

        void onRemnant(EntityJoinLevelEvent event) {
            if (event.getLevel() != helper.getLevel()) return;
            Entity entity = event.getEntity();
            if (entity instanceof Projectile shot && arena.targets.contains(shot.getOwner())
                    || (entity instanceof ItemEntity || entity instanceof ExperienceOrb) && entity.distanceToSqr(center) < 16 * 16) {
                remnants.add(entity);
            }
        }

        void onInjury(HostileHealthLossEvent event) {
            if (event.player != player) return;
            if (!arena.targets.contains(event.source.getEntity())) foreignHits++;
            hits++;
            damage += event.healthLost;
            row("hostile_hit", "cause=" + event.source.getMsgId() + " loss=" + event.healthLost
                    + " hp=" + player.getHealth() + " rage=" + PlayerRage.rage(player));
        }

        void onSettlement(OrdinaryActionEvent.Finished event) {
            if (event.action.player() != player) return;
            if (event.effective) landed++;
            else misses++;
            row("punch_end", "input=" + event.action.inputToken() + " effective=" + event.effective
                    + " hp=" + player.getHealth() + " rage=" + PlayerRage.rage(player));
        }

        long age() { return helper.getLevel().getGameTime() - startTick; }

        String cellFields() {
            return "opponents=" + cell.opponents() + " gear=" + cell.gear() + " food=" + cell.food();
        }

        void row(String event, String fields) {
            LOGGER.info("18A_NATURAL event={} trial={} {} tick={} {}", event, cohort.trialIndex + 1, cellFields(), age(), fields);
        }

        @Override public void close() {
            if (closed) return;
            closed = true;
            NeoForge.EVENT_BUS.unregister(remnant);
            NeoForge.EVENT_BUS.unregister(injury);
            NeoForge.EVENT_BUS.unregister(settlement);
            remnants.forEach(Entity::discard);
            arena.close();
        }
    }

    private Ticket18aNaturalAwakeningGameTests() {}
}
