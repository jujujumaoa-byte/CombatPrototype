package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.KnockbackWallCollision;
import dev.combatprototype.attack.TimeStopGrabEvent;
import dev.combatprototype.attack.TimeStopGrabManager;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.BuiltinDefenseEffects;
import dev.combatprototype.defense.ParryEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryTimeline;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.ParryInputPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageSevenGrabGameTests {
    private static final String ARENA = "stage_two_arena";
    static final class Fixture implements AutoCloseable {
        final GameTestHelper h;
        final ServerPlayer player;
        final Mob target;
        final ResourceLocation provider;
        final List<TimeStopGrabEvent> events = new ArrayList<>();
        final Consumer<TimeStopGrabEvent> listener;
        final Consumer<AttackEntityEvent> attackListener;
        int attackEvents;
        Fixture(GameTestHelper h, EntityType<? extends Mob> type) {
            this.h = h;
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++)
                h.getLevel().setBlockAndUpdate(h.absolutePos(new BlockPos(x, 0, z)), Blocks.STONE.defaultBlockState());
            player = StageFiveEvasionGameTests.player(h);
            Vec3 at = h.absoluteVec(new Vec3(8.5, 1, 3.5)); player.moveTo(at.x, at.y, at.z, 0, 0);
            player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            target = type.create(h.getLevel());
            target.setNoAi(true); target.setNoGravity(true); target.setPersistenceRequired();
            if (type == EntityType.ZOMBIE) {
                target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
                target.getAttribute(Attributes.ARMOR).setBaseValue(0);
                target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(0);
                // The longer normal-time sequence must not mix sunlight ticks into punch damage assertions.
                target.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, new ItemStack(Items.CARVED_PUMPKIN));
            }
            target.setHealth(target.getMaxHealth());
            target.moveTo(at.x, at.y, at.z + 2, 0, 0); target.setOnGround(true);
            h.getLevel().addFreshEntity(target);
            provider = ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "gametest/grab/" + player.getUUID());
            ParryEffects.register(provider, new ParryEffects.Provider() {
                public boolean supports(ServerPlayer p, dev.combatprototype.defense.ParryOutcome o) { return p == player; }
                public ParryEffects.RunningEffect start(ServerPlayer p, dev.combatprototype.defense.ParryOutcome o) { return BuiltinDefenseEffects.activate(p, o); }
            });
            listener = event -> { if (event.player() == player) events.add(event); };
            NeoForge.EVENT_BUS.addListener(listener);
            attackListener = event -> { if (event.getEntity() == player && event.getTarget() == target) attackEvents++; };
            NeoForge.EVENT_BUS.addListener(attackListener);
        }
        void startTimeStop() {
            ParryManager.handle(player, new ParryInputPayload(1, ParryInputPayload.PRESS, ParryManager.clock(player)));
            player.invulnerableTime = 0; player.hurt(player.damageSources().magic(), 5);
            h.assertTrue(TimeStopManager.isOwnerActive(player) && EntityFreezeManager.isFrozen(target), "Actual own-time-stop fixture failed");
        }
        void input(long token, byte action) { ChargeManager.handle(player, new ChargeInputPayload(token, action, target.getId())); }
        void doubleTap() {
            float before = target.getHealth();
            input(1, ChargeInputPayload.START); input(1, ChargeInputPayload.RELEASE);
            near(h, target.getHealth(), before, "First click escaped the double-tap buffer");
            input(2, ChargeInputPayload.START); input(2, ChargeInputPayload.RELEASE);
        }
        void after(int ticks, Runnable body) {
            h.runAfterDelay(ticks, () -> { try { body.run(); } catch (RuntimeException | Error e) { close(); throw e; } });
        }
        long hitEvents() { return events.stream().filter(e -> e.stage() == TimeStopGrabEvent.Stage.HIT).count(); }
        @Override public void close() {
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(player));
            StageFiveEvasionGameTests.cleanup(player); ParryEffects.unregister(provider);
            NeoForge.EVENT_BUS.unregister(listener); StunManager.cancel(target); KnockbackWallCollision.clear(target); target.discard();
            NeoForge.EVENT_BUS.unregister(attackListener);
        }
    }
    private static void near(GameTestHelper h, double actual, double expected, String why) {
        h.assertTrue(Math.abs(actual - expected) < 0.001, why + ": " + actual + " expected " + expected);
    }

    @GameTest(template = ARENA, batch = "v07_grab_complete", timeoutTicks = 80)
    public static void grabHasThreeFormulaHitsNoExtraFirstClickAndImmediateFullCooldown(GameTestHelper h) {
        Fixture f = new Fixture(h, EntityType.ZOMBIE); f.startTimeStop(); f.doubleTap();
        try {
            near(h, f.target.getHealth(), 100, "Grab lead-in dealt premature damage");
            h.assertTrue(!TimeStopManager.isOwnerActive(f.player) && !EntityFreezeManager.isFrozen(f.target), "Grab failed to end time stop immediately");
            h.assertTrue(StunManager.hasControlLease(f.target), "Combo control was not owned");
            h.assertTrue(ParryManager.timeline(f.player).cooldownRemaining(ParryManager.clock(f.player)) == 400, "Triple grab did not start its 20-second main cooldown immediately");
            f.player.invulnerableTime = 0;
            h.assertTrue(f.player.hurt(f.player.damageSources().magic(), 5), "Grab invented extra invulnerability after time stop");
            f.input(2, ChargeInputPayload.START); f.input(2, ChargeInputPayload.RELEASE);
            near(h, f.target.getHealth(), 100, "Replayed second input dealt extra damage");
        } catch (RuntimeException | Error e) { f.close(); throw e; }
        f.after(15, () -> {
            near(h, f.target.getHealth(), 94, "First unsuited grab node should deal six points");
            h.assertTrue(!f.target.hurt(f.target.damageSources().magic(), 1), "Unrelated ordinary hurt bypassed vanilla hit cooldown");
        });
        f.after(33, () -> {
            near(h, f.target.getHealth(), 88, "Second independent six-point hit was swallowed by vanilla hit cooldown");
            h.assertTrue(f.target.getDeltaMovement().horizontalDistance() < 0.001, "First two nodes launched target out of grab");
        });
        f.after(51, () -> {
            try {
                near(h, f.target.getHealth(), 76, "The unsuited triple formula did not total 24 health loss");
                h.assertTrue(f.hitEvents() == 3 && !TimeStopGrabManager.isActorActive(f.player), "Wrong node count or leaked actor state");
                h.assertTrue(f.attackEvents == 3, "Scheduled nodes duplicated ordinary attack permission events");
                h.assertTrue(!StunManager.hasControlLease(f.target) && StunManager.remainingTicks(f.target) >= 59, "Final timed stun/control cleanup incorrect");
                h.assertTrue(f.target.getDeltaMovement().horizontalDistance() > 1 && KnockbackWallCollision.isTracked(f.target), "Final punch did not reuse strong launch");
                h.assertTrue(ParryManager.timeline(f.player).cooldownRemaining(ParryManager.clock(f.player)) == 349, "Triple grab reset or delayed its 20-second main cooldown");
                f.input(1, ChargeInputPayload.START); f.input(2, ChargeInputPayload.START);
                near(h, f.target.getHealth(), 76, "Replay after completion dealt another punch"); h.succeed();
            } finally { f.close(); }
        });
    }
    private static void resistant(GameTestHelper h, EntityType<? extends Mob> type) {
        Fixture f = new Fixture(h, type); float before = f.target.getHealth(); f.startTimeStop(); f.doubleTap();
        f.after(51, () -> {
            try {
                near(h, f.target.getHealth(), before - 24, "Full knockback resistance swallowed the unsuited 24-point combo");
                h.assertTrue(f.hitEvents() == 3 && StunManager.remainingTicks(f.target) >= 59, "Resistant target lost control or nodes");
                near(h, f.target.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE), 1, "Grab changed a native resistance attribute");
                h.assertTrue(f.target.getDeltaMovement().horizontalDistance() > 1 && KnockbackWallCollision.isTracked(f.target),
                        "The final fist did not push the fully resistant target"); h.succeed();
            } finally { f.close(); }
        });
    }
    @GameTest(template = ARENA, batch = "v07_grab_warden", timeoutTicks = 80)
    public static void grabUsesFormulaAndFinalStunOnRealWarden(GameTestHelper h) { resistant(h, EntityType.WARDEN); }
    @GameTest(template = ARENA, batch = "v07_grab_golem", timeoutTicks = 80)
    public static void grabUsesFormulaAndFinalStunOnRealIronGolem(GameTestHelper h) { resistant(h, EntityType.IRON_GOLEM); }

    @GameTest(template = ARENA, batch = "v07_grab_wall", timeoutTicks = 80)
    public static void finalGrabLaunchWallBonusIsOnceAndUsesMaxStunInsteadOfAdding(GameTestHelper h) {
        Fixture f = new Fixture(h, EntityType.ZOMBIE);
        for (int x = 6; x <= 10; x++) for (int y = 1; y <= 5; y++)
            h.getLevel().setBlockAndUpdate(h.absolutePos(new BlockPos(x, y, 7)), Blocks.STONE.defaultBlockState());
        f.startTimeStop(); f.doubleTap();
        f.after(51, () -> {
            try {
                near(h, f.target.getHealth(), 76, "Pre-wall combo total");
                f.target.move(MoverType.SELF, f.target.getDeltaMovement());
                h.assertTrue(f.target.horizontalCollision, "Final launch did not physically collide");
                near(h, f.target.getHealth(), 71, "Final wall did not add the formula five-point wall hit");
                h.assertTrue(StunManager.remainingTicks(f.target) >= 59 && StunManager.remainingTicks(f.target) <= 60, "Wall stun was added instead of taking max");
                f.target.setDeltaMovement(0, 0, 1); f.target.move(MoverType.SELF, f.target.getDeltaMovement());
                near(h, f.target.getHealth(), 71, "Consumed launch gave a second wall bonus"); h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, batch = "v07_grab_miss", timeoutTicks = 20)
    public static void missedDoubleTapDoesNotEndTimeStopOrCreatePunches(GameTestHelper h) {
        try (Fixture f = new Fixture(h, EntityType.ZOMBIE)) {
            f.startTimeStop(); f.player.setYRot(180); f.doubleTap();
            h.assertTrue(TimeStopManager.isOwnerActive(f.player) && !TimeStopGrabManager.isActorActive(f.player), "Failed grab ended time stop");
            near(h, f.target.getHealth(), 100, "Missed grab created damage"); h.assertTrue(f.events.isEmpty(), "Missed grab emitted a sequence"); h.succeed();
        }
    }
    @GameTest(template = ARENA, batch = "v07_grab_range", timeoutTicks = 20)
    public static void grabNeverSelectsAnEntityBeyondFiveBlockRay(GameTestHelper h) {
        try (Fixture f = new Fixture(h, EntityType.ZOMBIE)) {
            f.target.setPos(f.target.position().add(0, 0, 4)); f.startTimeStop(); f.doubleTap();
            near(h, f.target.getHealth(), 100, "Out-of-range grab damaged target");
            h.assertTrue(TimeStopManager.isOwnerActive(f.player), "Out-of-range grab ended effect"); h.succeed();
        }
    }
    @GameTest(template = ARENA, batch = "v07_grab_occluded", timeoutTicks = 20)
    public static void grabCannotSelectThroughAnActualSolidWall(GameTestHelper h) {
        try (Fixture f = new Fixture(h, EntityType.ZOMBIE)) {
            for (int y = 1; y <= 4; y++) h.getLevel().setBlockAndUpdate(h.absolutePos(new BlockPos(8, y, 4)), Blocks.STONE.defaultBlockState());
            f.startTimeStop(); f.doubleTap(); near(h, f.target.getHealth(), 100, "Grab passed through wall");
            h.assertTrue(TimeStopManager.isOwnerActive(f.player), "Occluded grab ended effect"); h.succeed();
        }
    }
    @GameTest(template = ARENA, batch = "v07_grab_outside", timeoutTicks = 20)
    public static void doubleTapOutsideOwnTimeStopRetainsOrdinaryAttack(GameTestHelper h) {
        Fixture f = new Fixture(h, EntityType.ZOMBIE);
        f.input(1, ChargeInputPayload.START);
        f.input(1, ChargeInputPayload.RELEASE);
        f.after(5, () -> {
            h.assertTrue(f.target.getHealth() < 100 && !TimeStopGrabManager.isActorActive(f.player), "Ordinary attack was wrongly buffered outside time stop");
            f.close();
            h.succeed();
        });
    }
    @GameTest(template = ARENA, batch = "v07_grab_long_hold", timeoutTicks = 100)
    public static void ordinaryFullPunchChargeStillWorksInsideTimeStop(GameTestHelper h) {
        Fixture f = new Fixture(h, EntityType.ZOMBIE); f.startTimeStop(); f.input(1, ChargeInputPayload.START);
        int ticks = CombatConfig.PUNCH_CHARGE_TICKS.get();
        for (int t = 10; t < ticks; t += 10) f.after(t, () -> f.input(1, ChargeInputPayload.KEEP_ALIVE));
        f.after(ticks, () -> f.input(1, ChargeInputPayload.RELEASE));
        f.after(ticks + 5, () -> {
            near(h, f.target.getHealth(), CombatConfig.BLACK_FLASH_ENABLED.get() ? 85 : 90, "Full hold was swallowed by double-tap interpretation");
            h.assertTrue(f.events.isEmpty() && TimeStopManager.isOwnerActive(f.player), "Full hold incorrectly started grab or ended time stop instantly");
            f.close();
            h.succeed();
        });
    }
    @GameTest(template = ARENA, batch = "v07_grab_logout", timeoutTicks = 80)
    public static void actorLogoutStopsRemainingNodesAndReleasesOnlyItsLease(GameTestHelper h) {
        Fixture f = new Fixture(h, EntityType.ZOMBIE); f.startTimeStop(); f.doubleTap();
        NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(f.player));
        h.assertTrue(!StunManager.hasControlLease(f.target) && !StunManager.isStunned(f.target), "Logout leaked owned control");
        f.after(51, () -> { try { near(h, f.target.getHealth(), 100, "Logout produced ghost remaining hits"); h.succeed(); } finally { f.close(); } });
    }
    @GameTest(template = ARENA, batch = "v07_grab_other_stun", timeoutTicks = 80)
    public static void cancellingComboPreservesAnUnrelatedLongerStun(GameTestHelper h) {
        Fixture f = new Fixture(h, EntityType.ZOMBIE); StunManager.stun(f.target, 200); f.startTimeStop(); f.doubleTap();
        NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(f.player));
        try {
            h.assertTrue(!StunManager.hasControlLease(f.target) && StunManager.remainingTicks(f.target) == 200, "Combo cancellation cleared another stun"); h.succeed();
        } finally { f.close(); }
    }
    @GameTest(template = ARENA, batch = "v07_grab_target_remove", timeoutTicks = 80)
    public static void removedTargetCannotReceiveRemainingNodes(GameTestHelper h) {
        Fixture f = new Fixture(h, EntityType.ZOMBIE); f.startTimeStop(); f.doubleTap(); f.target.discard();
        f.after(51, () -> { try {
            h.assertTrue(!TimeStopGrabManager.isActorActive(f.player) && f.hitEvents() == 0, "Removed target left ghost sequence"); h.succeed();
        } finally { f.close(); } });
    }
    @GameTest(template = ARENA, batch = "v07_grab_dimension", timeoutTicks = 80)
    public static void dimensionLifecycleEventCancelsWithoutDamageInTheOldDimension(GameTestHelper h) {
        Fixture f = new Fixture(h, EntityType.ZOMBIE); f.startTimeStop(); f.doubleTap();
        NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerChangedDimensionEvent(f.player, Level.OVERWORLD, Level.NETHER));
        f.after(51, () -> { try {
            near(h, f.target.getHealth(), 100, "Dimension lifecycle produced old-world hits");
            h.assertTrue(!TimeStopGrabManager.isActorActive(f.player) && !StunManager.hasControlLease(f.target), "Dimension cleanup leaked state"); h.succeed();
        } finally { f.close(); } });
    }
    @GameTest(template = ARENA, batch = "v07_grab_weapon_swap", timeoutTicks = 80)
    public static void weaponSwapStopsSequenceWithoutRetargeting(GameTestHelper h) {
        Fixture f = new Fixture(h, EntityType.ZOMBIE); f.startTimeStop(); f.doubleTap();
        f.player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        f.after(51, () -> { try {
            near(h, f.target.getHealth(), 100, "Weapon swap continued automatic punches");
            h.assertTrue(!StunManager.hasControlLease(f.target), "Weapon swap leaked control"); h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "v07_grab_crouch", timeoutTicks = 80)
    public static void ownTimeStopCrouchingEntityDoubleTapAlsoGrabs(GameTestHelper h) {
        Fixture f = new Fixture(h, EntityType.ZOMBIE); f.startTimeStop(); f.player.setShiftKeyDown(true); f.doubleTap();
        f.after(51, () -> { try {
            near(h, f.target.getHealth(), 76, "Crouching silently added a forbidden grab condition"); h.succeed();
        } finally { f.close(); } });
    }
    @GameTest(template = ARENA, batch = "v07_grab_veto", timeoutTicks = 20)
    public static void attackPermissionVetoMakesGrabFailBeforeEndingTimeStop(GameTestHelper h) {
        try (Fixture f = new Fixture(h, EntityType.ZOMBIE)) {
            Consumer<AttackEntityEvent> veto = e -> { if (e.getEntity() == f.player && e.getTarget() == f.target) e.setCanceled(true); };
            NeoForge.EVENT_BUS.addListener(veto);
            try {
                f.startTimeStop(); f.doubleTap();
                h.assertTrue(TimeStopManager.isOwnerActive(f.player) && !StunManager.hasControlLease(f.target), "Vetoed grab ended skill or applied control");
                near(h, f.target.getHealth(), 100, "Vetoed grab applied damage"); h.succeed();
            } finally { NeoForge.EVENT_BUS.unregister(veto); }
        }
    }
    @GameTest(template = ARENA, batch = "v07_grab_cancel_buffer", timeoutTicks = 20)
    public static void cancelAfterReleaseRetractsOnlyTheMatchingBufferedClick(GameTestHelper h) {
        try (Fixture f = new Fixture(h, EntityType.ZOMBIE)) {
            f.startTimeStop(); f.input(1, ChargeInputPayload.START); f.input(1, ChargeInputPayload.RELEASE);
            f.input(1, ChargeInputPayload.CANCEL);
            f.input(2, ChargeInputPayload.START);
            h.assertTrue(!TimeStopGrabManager.isActorActive(f.player) && ChargeManager.isCharging(f.player), "Retracted click still participated in a grab");
            near(h, f.target.getHealth(), 100, "Retracted click produced an ordinary attack"); h.succeed();
        }
    }
    @GameTest(template = ARENA, batch = "v07_grab_target_death", timeoutTicks = 80)
    public static void targetDeathStopsRemainingNodesWithoutRetargeting(GameTestHelper h) {
        Fixture f = new Fixture(h, EntityType.ZOMBIE); f.startTimeStop(); f.doubleTap();
        f.target.setHealth(0); f.target.die(f.player.damageSources().playerAttack(f.player));
        f.after(51, () -> { try {
            h.assertTrue(f.hitEvents() == 0 && !TimeStopGrabManager.isActorActive(f.player), "Dead target produced ghost attacks"); h.succeed();
        } finally { f.close(); } });
    }
    @GameTest(template = ARENA, batch = "v07_actual_natural_cd", timeoutTicks = 200)
    public static void naturalTimeStopEndStartsHalfCooldownAtExactEnd(GameTestHelper h) {
        Fixture f = new Fixture(h, EntityType.ZOMBIE); f.startTimeStop();
        f.after(179, () -> h.assertTrue(TimeStopManager.isOwnerActive(f.player) && ParryManager.timeline(f.player).cooldownRemaining(ParryManager.clock(f.player)) == 0, "CD began while natural effect was active"));
        f.after(180, () -> { try {
            h.assertTrue(!TimeStopManager.isOwnerActive(f.player) && ParryManager.timeline(f.player).cooldownRemaining(ParryManager.clock(f.player)) == 250, "Natural end CD origin was wrong"); h.succeed();
        } finally { f.close(); } });
    }
    @GameTest(template = ARENA, batch = "v07_actual_range_cd", timeoutTicks = 20)
    public static void leavingFixedSphereStartsTimeStopCooldownImmediately(GameTestHelper h) {
        try (Fixture f = new Fixture(h, EntityType.ZOMBIE)) {
            f.startTimeStop(); f.player.setPos(f.player.position().add(25, 0, 0));
            h.assertTrue(!TimeStopManager.isOwnerActive(f.player) && ParryManager.timeline(f.player).cooldownRemaining(ParryManager.clock(f.player)) == 250, "Range termination did not begin half CD at actual end"); h.succeed();
        }
    }
    @GameTest(template = ARENA, batch = "v07_actual_attack_cd", timeoutTicks = 80)
    public static void firstEffectiveAttackEndsTimeStopTenTicksLaterThenStartsCooldown(GameTestHelper h) {
        Fixture f = new Fixture(h, EntityType.ZOMBIE); f.startTimeStop();
        h.assertTrue(f.target.hurt(f.player.damageSources().playerAttack(f.player), 1), "Effective attack fixture failed");
        f.after(9, () -> h.assertTrue(TimeStopManager.isOwnerActive(f.player), "Attack ended time stop before ten ticks"));
        f.after(10, () -> { try {
            h.assertTrue(!TimeStopManager.isOwnerActive(f.player) && ParryManager.timeline(f.player).cooldownRemaining(ParryManager.clock(f.player)) == 250, "Attack-end CD origin was wrong"); h.succeed();
        } finally { f.close(); } });
    }
    @GameTest(template = ARENA, batch = "v013_single_tap_expiry", timeoutTicks = 45)
    public static void unpairedTimeStopTapResolvesOnceTwentyTicksAfterRelease(GameTestHelper h) {
        Fixture f = new Fixture(h, EntityType.ZOMBIE);
        f.startTimeStop();
        f.input(1, ChargeInputPayload.START);
        f.input(1, ChargeInputPayload.RELEASE);
        near(h, f.target.getHealth(), 100, "Single click was not initially buffered");
        f.after(19, () -> {
            near(h, f.target.getHealth(), 100, "Single click caused early damage");
            h.assertTrue(f.attackEvents == 0 && f.events.isEmpty(), "Single click evaluated a target before expiry");
        });
        f.after(21, () -> {
            float loss = 100 - f.target.getHealth();
            h.assertTrue(loss > 0 && loss <= 1.001, "Expired click did not retain ordinary punch damage/cooldown: " + loss);
            h.assertTrue(f.attackEvents == 1 && f.events.isEmpty(), "Unpaired tap created a grab or repeated attack");
            f.close();
            h.succeed();
        });
    }
    @GameTest(template = ARENA, batch = "next_grab_spare_early", timeoutTicks = 80)
    public static void firstLethalGrabNodeIsCappedAndIndependentDamageCanStillKill(GameTestHelper h) {
        Fixture f = new Fixture(h, EntityType.ZOMBIE);
        f.target.setHealth(5);
        f.startTimeStop(); f.doubleTap(); f.player.setShiftKeyDown(true);
        f.after(15, () -> near(h, f.target.getHealth(), 1, "First lethal hit was not capped"));
        f.after(33, () -> near(h, f.target.getHealth(), 1, "Second hit crossed the floor"));
        f.after(51, () -> { try {
            near(h, f.target.getHealth(), 1, "Final hit crossed the floor");
            h.assertTrue(f.hitEvents() == 3 && f.target.isAlive(), "Spared combo did not finish its three nodes");
            f.target.invulnerableTime = 0;
            h.assertTrue(f.target.hurt(f.target.damageSources().magic(), 3) && !f.target.isAlive(), "Third-party damage inherited spare protection");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "next_grab_spare_wall", timeoutTicks = 80)
    public static void finalGrabNodeCarriesSpareDecisionIntoActualWallImpact(GameTestHelper h) {
        Fixture f = new Fixture(h, EntityType.ZOMBIE);
        f.target.setHealth(28);
        for (int x = 6; x <= 10; x++) for (int y = 1; y <= 5; y++)
            h.getLevel().setBlockAndUpdate(h.absolutePos(new BlockPos(x, y, 7)), Blocks.STONE.defaultBlockState());
        f.startTimeStop(); f.doubleTap();
        f.after(49, () -> f.player.setShiftKeyDown(true));
        f.after(51, () -> { try {
            near(h, f.target.getHealth(), 4, "Unsuited triple formula did not leave four before the wall check");
            f.player.setShiftKeyDown(false);
            f.target.move(MoverType.SELF, f.target.getDeltaMovement());
            h.assertTrue(f.target.horizontalCollision, "Fixture did not hit a solid wall");
            near(h, f.target.getHealth(), 1, "Five-point wall hit did not inherit the final node's spare decision");
            h.succeed();
        } finally { f.close(); } });
    }
    @GameTest(template = ARENA, batch = "v07_grab_armor", timeoutTicks = 80)
    public static void scheduledGrabDamageHonorsVanillaArmorInsteadOfForcedHealth(GameTestHelper h) {
        Fixture f = new Fixture(h, EntityType.ZOMBIE); f.target.getAttribute(Attributes.ARMOR).setBaseValue(20);
        f.startTimeStop(); f.doubleTap();
        f.after(51, () -> { try {
            near(h, f.target.getHealth(), 90.88, "Three formula nodes (6, 6, 12) did not retain per-hit vanilla armor mitigation"); h.succeed();
        } finally { f.close(); } });
    }
}
