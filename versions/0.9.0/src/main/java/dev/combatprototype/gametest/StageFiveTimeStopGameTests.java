package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.ChargedAttackReleasedEvent;
import dev.combatprototype.attack.ForcedHealthDamage;
import dev.combatprototype.attack.SwordSlashHandler;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.ParryEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.defense.ParryTimeline;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.state.ChargeKind;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Each radius test has its own batch: a real 24-block region must not freeze a neighbouring fixture. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageFiveTimeStopGameTests {
    private static final String ARENA = "stage_two_arena";

    private static final class Scenario implements AutoCloseable {
        final GameTestHelper h;
        final List<StageFourParryGameTests.Fixture> players = new ArrayList<>();
        final List<Entity> targets = new ArrayList<>();
        final List<ParryEffects.RunningEffect> effects = new ArrayList<>();
        final List<Runnable> cleanups = new ArrayList<>();
        final StageFourParryGameTests.Fixture fixture;
        final ServerPlayer owner;
        final Vec3 origin;
        boolean closed;

        Scenario(GameTestHelper h) {
            this.h = h;
            fixture = new StageFourParryGameTests.Fixture(h, false);
            players.add(fixture);
            owner = fixture.player;
            origin = h.absoluteVec(new Vec3(8.5, 1, 8.5));
            owner.moveTo(origin.x, origin.y, origin.z, 0, 0);
        }
        ServerPlayer anotherOwner(Vec3 position) {
            var fixture = new StageFourParryGameTests.Fixture(h, false);
            players.add(fixture);
            fixture.player.moveTo(position.x, position.y, position.z, 0, 0);
            return fixture.player;
        }
        Cow cow(double x, double y, double z) {
            Cow cow = new Cow(EntityType.COW, h.getLevel());
            cow.setNoAi(true); cow.setNoGravity(true);
            cow.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
            cow.setHealth(100);
            cow.moveTo(origin.x + x, origin.y + y, origin.z + z);
            h.getLevel().addFreshEntity(cow);
            targets.add(cow);
            return cow;
        }
        ParryEffects.RunningEffect start(ServerPlayer player) {
            var effect = TimeStopManager.start(player);
            h.assertTrue(effect != null && effect.isActive(), "Actual time stop did not start");
            effects.add(effect);
            return effect;
        }
        void after(int ticks, boolean finish, Runnable assertion) {
            h.runAfterDelay(ticks, () -> {
                try {
                    assertion.run();
                    if (finish) { close(); h.succeed(); }
                } catch (RuntimeException | Error error) { close(); throw error; }
            });
        }
        @Override public void close() {
            if (closed) return;
            closed = true;
            for (var cleanup : cleanups) cleanup.run();
            for (var effect : effects) effect.stop();
            for (var entity : targets) entity.discard();
            for (var fixture : players) {
                SwordSlashHandler.cancel(fixture.player);
                fixture.close();
            }
        }
    }

    @GameTest(template = ARENA, batch = "stage5_time_sphere", timeoutTicks = 20)
    public static void fixedThreeDimensionalSphereExcludesItsCubeCornersAndOwner(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            Cow inside = s.cow(0, 12, 0), corner = s.cow(20, 0, 20), above = s.cow(0, 25, 0);
            s.start(s.owner);
            h.assertTrue(EntityFreezeManager.isFrozen(inside), "Inside vertical sphere target was not frozen");
            h.assertTrue(!EntityFreezeManager.isFrozen(corner), "The sphere was replaced with its cube bounds");
            h.assertTrue(!EntityFreezeManager.isFrozen(above), "Out-of-radius vertical target froze");
            h.assertTrue(!EntityFreezeManager.isFrozen(s.owner), "Source froze its own owner");
            h.assertTrue(TimeStopManager.center(s.owner).equals(s.origin), "Center was not the activation position");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_time_fixed_center", timeoutTicks = 20)
    public static void movingOwnerDoesNotMoveCenterOrReleasePreviouslyFrozenTarget(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            Cow atOriginalEdge = s.cow(-23, 0, 0);
            s.start(s.owner);
            s.owner.moveTo(s.origin.x + 5, s.origin.y, s.origin.z, 0, 0);
            h.assertTrue(TimeStopManager.isOwnerActive(s.owner), "Owner inside its fixed sphere ended time stop");
            h.assertTrue(TimeStopManager.center(s.owner).equals(s.origin), "Sphere followed the owner");
            h.assertTrue(EntityFreezeManager.isFrozen(atOriginalEdge), "Frozen target was released when the owner moved");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_time_entry", timeoutTicks = 30)
    public static void standardMovementIntoRegionAndNewSpawnFreezeBeforeTheirNextWork(GameTestHelper h) {
        Scenario s = new Scenario(h);
        try {
            Cow entrant = s.cow(30, 0, 0);
            s.start(s.owner);
            h.assertTrue(!EntityFreezeManager.isFrozen(entrant), "Outside entrant started frozen");
            entrant.moveTo(s.origin.x + 3, s.origin.y, s.origin.z);
            h.assertTrue(EntityFreezeManager.isFrozen(entrant), "Standard setPos/move entry was not observed");
            Cow spawned = s.cow(4, 0, 0);
            s.after(1, true, () -> h.assertTrue(EntityFreezeManager.isFrozen(spawned), "New entity performed a tick before being captured"));
        } catch (RuntimeException | Error error) { s.close(); throw error; }
    }

    @GameTest(template = ARENA, batch = "stage5_time_exit", timeoutTicks = 20)
    public static void leavingFixedSphereEndsWholeSourceAndReleasesTargets(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            Cow cow = s.cow(3, 0, 0);
            var effect = s.start(s.owner);
            s.owner.moveTo(s.origin.x + CombatConfig.TIME_STOP_RADIUS.get() + 0.25, s.origin.y, s.origin.z, 0, 0);
            h.assertTrue(!effect.isActive() && !TimeStopManager.isOwnerActive(s.owner), "Outside owner kept time stop active");
            h.assertTrue(!EntityFreezeManager.isFrozen(cow), "Ending region left its target frozen");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_time_overlapping", timeoutTicks = 20)
    public static void overlappingRegionsKeepSeparateFreezeReasons(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            Cow cow = s.cow(20, 0, 0);
            ServerPlayer secondOwner = s.anotherOwner(s.origin.add(40, 0, 0));
            var first = s.start(s.owner);
            UUID firstId = TimeStopManager.sourceId(s.owner);
            var second = s.start(secondOwner);
            UUID secondId = TimeStopManager.sourceId(secondOwner);
            h.assertTrue(!firstId.equals(secondId) && EntityFreezeManager.hasSource(cow, firstId) && EntityFreezeManager.hasSource(cow, secondId),
                    "Overlap did not retain both distinct source identities");
            first.stop();
            h.assertTrue(EntityFreezeManager.isFrozen(cow) && EntityFreezeManager.hasSource(cow, secondId)
                    && !EntityFreezeManager.hasSource(cow, firstId), "Ending first source released second source's freeze");
            second.stop();
            h.assertTrue(!EntityFreezeManager.isFrozen(cow), "Last source failed to release target");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_time_source_reacquisition", timeoutTicks = 20)
    public static void activeRegionRecapturesClearedSourceButDoesNotPullAnOutsideRescueBack(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            Cow cow = s.cow(3, 0, 0);
            s.start(s.owner);
            UUID source = TimeStopManager.sourceId(s.owner);
            EntityFreezeManager.clear(cow);
            h.assertTrue(!EntityFreezeManager.isFrozen(cow), "Explicit clearing did not release freeze state");
            TimeStopManager.observe(cow);
            h.assertTrue(EntityFreezeManager.hasSource(cow, source), "Still-active region forgot a live entity after its source was cleared");
            // Administrative rescue clears first and moves synchronously; a now-outside entity
            // must not be pulled back to its old anchor just because it remains in captured history.
            EntityFreezeManager.clear(cow);
            cow.moveTo(s.origin.x + CombatConfig.TIME_STOP_RADIUS.get() + 1, s.origin.y, s.origin.z);
            TimeStopManager.observe(cow);
            h.assertTrue(!EntityFreezeManager.isFrozen(cow), "Outside rescued entity was recaptured from stale history");
            cow.moveTo(s.origin.x + 4, s.origin.y, s.origin.z);
            TimeStopManager.observe(cow);
            h.assertTrue(EntityFreezeManager.hasSource(cow, source), "Rescued entity could re-enter the active sphere without freezing");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_time_attack_countdown", timeoutTicks = 30)
    public static void realEffectiveAttackStartsTenTicksAndLaterHitsNeverExtendIt(GameTestHelper h) {
        Scenario s = new Scenario(h);
        try {
            Cow cow = s.cow(3, 0, 0);
            var effect = s.start(s.owner);
            cow.hurt(s.owner.damageSources().playerAttack(s.owner), 1);
            h.assertTrue(cow.getHealth() == 99 && effect.remainingTicks() == 10, "Actual effective attack did not begin ten-tick ending");
            s.after(5, false, () -> {
                cow.invulnerableTime = 0;
                cow.hurt(s.owner.damageSources().playerAttack(s.owner), 1);
                h.assertTrue(effect.remainingTicks() == 5, "Later hit extended the initial countdown");
            });
            s.after(9, false, () -> h.assertTrue(effect.isActive(), "Time stop ended before the full ten ticks"));
            s.after(10, true, () -> h.assertTrue(!effect.isActive(), "Ten-tick effective-attack deadline did not end time stop"));
        } catch (RuntimeException | Error error) { s.close(); throw error; }
    }

    @GameTest(template = ARENA, batch = "stage5_time_lethal", timeoutTicks = 25)
    public static void lethalForcedHealthAttackStillStartsEndingCountdown(GameTestHelper h) {
        Scenario s = new Scenario(h);
        try {
            Cow cow = s.cow(3, 0, 0); cow.setHealth(40);
            var effect = s.start(s.owner);
            h.assertTrue(ForcedHealthDamage.apply(s.owner, ForcedHealthDamage.resolve(cow), 100), "Forced lethal fixture did not apply");
            h.assertTrue(cow.isDeadOrDying() && effect.remainingTicks() == 10, "A lethal valid attack was excluded from time-stop ending");
            s.after(10, true, () -> h.assertTrue(!effect.isActive(), "Lethal-attack countdown did not end source"));
        } catch (RuntimeException | Error error) { s.close(); throw error; }
    }

    @GameTest(template = ARENA, batch = "stage5_time_absorbed_hit", timeoutTicks = 20)
    public static void rejectedAttackDoesNotCountButActualAbsorptionLossDoes(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            Cow cow = s.cow(3, 0, 0);
            cow.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(4);
            cow.setAbsorptionAmount(4);
            cow.setInvulnerable(true);
            var effect = s.start(s.owner);
            h.assertTrue(!cow.hurt(s.owner.damageSources().playerAttack(s.owner), 1) && effect.remainingTicks() == 180,
                    "An invulnerable/rejected attack started time-stop ending");
            cow.setInvulnerable(false);
            cow.hurt(s.owner.damageSources().playerAttack(s.owner), 1);
            h.assertTrue(cow.getHealth() == 100 && cow.getAbsorptionAmount() == 3 && effect.remainingTicks() == 10,
                    "An actual absorbed attack was excluded from effective-hit ending");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_time_stun_pause", timeoutTicks = 30)
    public static void timeStopPausesExistingStunAndEndingOneStateKeepsTheOther(GameTestHelper h) {
        Scenario s = new Scenario(h);
        try {
            Cow cow = s.cow(3, 0, 0);
            StunManager.stun(cow, 60);
            var effect = s.start(s.owner);
            s.after(5, false, () -> {
                h.assertTrue(StunManager.remainingTicks(cow) == 60, "Stun timer ran while entity time was frozen");
                effect.stop();
                h.assertTrue(!EntityFreezeManager.isFrozen(cow) && StunManager.isStunned(cow), "Time-stop ending also removed stun");
            });
            s.after(7, true, () -> h.assertTrue(StunManager.remainingTicks(cow) == 58, "Stun did not resume from its retained remaining time"));
        } catch (RuntimeException | Error error) { s.close(); throw error; }
    }

    @GameTest(template = ARENA, batch = "stage5_time_natural_and_blocks", timeoutTicks = 230)
    public static void naturalDurationIsOneHundredEightyTicksAndScheduledBlocksContinue(GameTestHelper h) {
        Scenario s = new Scenario(h);
        try {
            s.cow(3, 0, 0);
            BlockPos button = h.absolutePos(new BlockPos(2, 1, 2));
            h.getLevel().setBlockAndUpdate(button.below(), Blocks.STONE.defaultBlockState());
            h.getLevel().setBlockAndUpdate(button, Blocks.STONE_BUTTON.defaultBlockState().setValue(ButtonBlock.FACE, AttachFace.FLOOR).setValue(ButtonBlock.POWERED, true));
            h.getLevel().scheduleTick(button, Blocks.STONE_BUTTON, 2);
            var effect = s.start(s.owner);
            h.assertTrue(effect.remainingTicks() == 180, "Default duration differs from accepted 180 ticks");
            s.after(4, false, () -> {
                h.assertTrue(effect.isActive(), "Block timer ended time stop");
                h.assertTrue(!h.getLevel().getBlockState(button).getValue(ButtonBlock.POWERED), "World scheduled block ticks were paused by entity time stop");
            });
            s.after(179, false, () -> h.assertTrue(effect.isActive(), "Natural time stop ended before tick180"));
            s.after(180, true, () -> h.assertTrue(!effect.isActive(), "Natural tick180 failed to release source"));
        } catch (RuntimeException | Error error) { s.close(); throw error; }
    }

    private static void compensation(GameTestHelper h, int heldTicks, boolean expectFull) {
        Scenario s = new Scenario(h);
        int[] releases = {0};
        Consumer<ChargedAttackReleasedEvent> listener = event -> { if (event.player() == s.owner && event.kind() == ChargeKind.SWORD) releases[0]++; };
        NeoForge.EVENT_BUS.addListener(listener);
        s.cleanups.add(() -> NeoForge.EVENT_BUS.unregister(listener));
        try {
            s.owner.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
            var effect = s.start(s.owner);
            ChargeManager.handle(s.owner, new ChargeInputPayload(1, ChargeInputPayload.START, -1));
            h.assertTrue(ChargeManager.isCharging(s.owner), "Compensation fixture could not charge");
            for (int tick = 10; tick <= heldTicks; tick += 10)
                s.after(tick, false, () -> ChargeManager.handle(s.owner, new ChargeInputPayload(1, ChargeInputPayload.KEEP_ALIVE, -1)));
            s.after(heldTicks, false, () -> {
                try {
                    effect.stop();
                    h.assertTrue(ChargeManager.isCharging(s.owner) && releases[0] == 0, "Time-stop ending auto-released or canceled sword charge");
                    ChargeManager.handle(s.owner, new ChargeInputPayload(1, ChargeInputPayload.RELEASE, -1));
                    h.assertTrue(releases[0] == (expectFull ? 1 : 0), "Wrong continuous-charge compensation at " + heldTicks);
                    h.succeed();
                } finally { s.close(); }
            });
        } catch (RuntimeException | Error error) { s.close(); throw error; }
    }
    @GameTest(template = ARENA, batch = "stage5_time_compensation_160", timeoutTicks = 200)
    public static void sixSecondSwordChargeRequiresReleaseEvenWhenTimeStopEnds(GameTestHelper h) { compensation(h, 120, true); }
    @GameTest(template = ARENA, batch = "stage5_time_compensation_159", timeoutTicks = 200)
    public static void endingTimeStopNeverFillsAnUnderchargedSword(GameTestHelper h) { compensation(h, 119, false); }

    private static void compensationRequiresTheSameInRegionPress(GameTestHelper h, boolean chargeBeforeRegion) {
        Scenario s = new Scenario(h);
        int[] releases = {0};
        Consumer<ChargedAttackReleasedEvent> listener = event -> { if (event.player() == s.owner && event.kind() == ChargeKind.SWORD) releases[0]++; };
        NeoForge.EVENT_BUS.addListener(listener);
        s.cleanups.add(() -> NeoForge.EVENT_BUS.unregister(listener));
        try {
            s.owner.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
            if (!chargeBeforeRegion) s.start(s.owner);
            ChargeManager.handle(s.owner, new ChargeInputPayload(1, ChargeInputPayload.START, -1));
            h.assertTrue(ChargeManager.isCharging(s.owner), "Continuity fixture could not start its original press");
            for (int tick = 10; tick < 100; tick += 10)
                s.after(tick, false, () -> ChargeManager.handle(s.owner, new ChargeInputPayload(1, ChargeInputPayload.KEEP_ALIVE, -1)));
            s.after(100, false, () -> {
                if (chargeBeforeRegion) {
                    ChargeManager.handle(s.owner, new ChargeInputPayload(1, ChargeInputPayload.KEEP_ALIVE, -1));
                    s.start(s.owner);
                } else {
                    ChargeManager.cancel(s.owner);
                    ChargeManager.handle(s.owner, new ChargeInputPayload(2, ChargeInputPayload.START, -1));
                    h.assertTrue(ChargeManager.isCharging(s.owner), "Continuity fixture could not begin its replacement press");
                }
            });
            long finalToken = chargeBeforeRegion ? 1 : 2;
            for (int tick = 110; tick <= 160; tick += 10)
                s.after(tick, false, () -> ChargeManager.handle(s.owner, new ChargeInputPayload(finalToken, ChargeInputPayload.KEEP_ALIVE, -1)));
            s.after(160, false, () -> {
                try {
                    s.effects.getFirst().stop();
                    h.assertTrue(ChargeManager.isCharging(s.owner) && releases[0] == 0, "Ending changed the active press before release");
                    ChargeManager.handle(s.owner, new ChargeInputPayload(finalToken, ChargeInputPayload.RELEASE, -1));
                    h.assertTrue(releases[0] == (chargeBeforeRegion ? 1 : 0), chargeBeforeRegion
                            ? "Normal six-second charge was lost at time-stop end"
                            : "Interrupted presses were incorrectly combined to fill charge");
                    h.succeed();
                } finally { s.close(); }
            });
        } catch (RuntimeException | Error error) { s.close(); throw error; }
    }

    @GameTest(template = ARENA, batch = "stage5_time_compensation_preexisting", timeoutTicks = 200)
    public static void preexistingChargeDoesNotCountTimeBeforeTheRegion(GameTestHelper h) { compensationRequiresTheSameInRegionPress(h, true); }

    @GameTest(template = ARENA, batch = "stage5_time_compensation_interrupted", timeoutTicks = 200)
    public static void interruptedChargeCannotCombineIndependentPressesForCompensation(GameTestHelper h) { compensationRequiresTheSameInRegionPress(h, false); }

    @GameTest(template = ARENA, batch = "stage5_time_real_parry_cancel", timeoutTicks = 20)
    public static void actualParryProviderCommitsTimeStopAndIndependentRightPressEndsIt(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            Cow cow = s.cow(3, 0, 0);
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "gametest/time_stop/" + s.owner.getUUID());
            ParryEffects.register(id, new ParryEffects.Provider() {
                @Override public boolean supports(ServerPlayer player, ParryOutcome outcome) { return player == s.owner && outcome == ParryOutcome.TIME_STOP; }
                @Override public ParryEffects.RunningEffect start(ServerPlayer player, ParryOutcome outcome) {
                    var effect = TimeStopManager.start(player); if (effect != null) s.effects.add(effect); return effect;
                }
            });
            try {
                s.fixture.press(1); s.fixture.hurt();
                h.assertTrue(TimeStopManager.isOwnerActive(s.owner) && EntityFreezeManager.isFrozen(cow), "Real time-stop provider did not activate from actual damage");
                h.assertTrue(s.owner.getHealth() == 100 && ParryManager.timeline(s.owner).state() == ParryTimeline.State.ACTIVE, "Real time stop did not commit defense");
                ParryManager.handle(s.owner, new ParryInputPayload(2, ParryInputPayload.PRESS, ParryManager.clock(s.owner)));
                h.assertTrue(!TimeStopManager.isOwnerActive(s.owner) && !EntityFreezeManager.isFrozen(cow), "Independent cancel did not release actual time stop");
                h.assertTrue(ParryManager.timeline(s.owner).state() == ParryTimeline.State.COOLDOWN
                        && ParryManager.timeline(s.owner).cooldownRemaining(ParryManager.clock(s.owner)) == 100, "Cancel did not start post-effect cooldown only");
                h.succeed();
            } finally { ParryEffects.unregister(id); }
        }
    }
    private StageFiveTimeStopGameTests() {}
}
