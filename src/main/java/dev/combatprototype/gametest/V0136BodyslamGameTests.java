package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.config.TrialProfiles;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.BodyslamFocus;
import dev.combatprototype.defense.BodyslamManager;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.defense.SusanooManager;
import dev.combatprototype.network.DerivedSkillStatePayload;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.dimensioncut.DimensionCutManager;
import dev.combatprototype.ultimate.BodyslamTimeline;
import dev.combatprototype.ultimate.BodyslamTimeline.Branch;
import dev.combatprototype.ultimate.BodyslamTimeline.Phase;
import dev.combatprototype.ultimate.UltimateCooldown;
import dev.combatprototype.ultimate.UltimateCooldown.Kind;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class V0136BodyslamGameTests {
    private static final String ARENA = "stage_two_arena";

    @GameTest(template = ARENA, batch = "v0136_no_stop", timeoutTicks = 35)
    public static void requiresOwnTimeStopAndEmptyHand(GameTestHelper h) {
        try (var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE)) {
            f.player.setShiftKeyDown(true);
            h.assertTrue(!BodyslamManager.start(f.player, 1) && f.player.isShiftKeyDown(), "Normal sneak did not stay vanilla");
            f.startTimeStop();
            f.player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
            h.assertTrue(!BodyslamManager.start(f.player, 2) && DimensionCutManager.start(f.player, 1), "Sword did not route to Dimension Cut");
            h.assertTrue(UltimateCooldown.remaining(f.player, Kind.BODYSLAM) == 0, "Refused input used the cooldown");
            h.succeed();
        }
    }
    @GameTest(template = ARENA, batch = "v0136_slam39", timeoutTicks = 60)
    public static void thirtyNineCancelsWithoutCooldown(GameTestHelper h) {
        var f = prepare(h, true);
        charge(f, 39);
        f.after(39, () -> {
            try {
                h.assertTrue(!BodyslamManager.release(f.player, 1) && BodyslamManager.snapshot(f.player) == null, "Early release started a cast");
                h.assertTrue(TimeStopManager.isOwnerActive(f.player) && UltimateCooldown.remaining(f.player, Kind.BODYSLAM) == 0,
                        "Early release ended time stop or consumed cooldown");
                h.succeed();
            } finally { f.close(); }
        });
    }
    @GameTest(template = ARENA, batch = "v0136_stop_end", timeoutTicks = 65)
    public static void sourceEndingCancelsCharge(GameTestHelper h) {
        var f = prepare(h, true);
        charge(f, 40);
        f.after(38, () -> ParryManager.cancel(f.player));
        f.after(40, () -> {
            try {
                h.assertTrue(BodyslamManager.snapshot(f.player) == null && !BodyslamManager.release(f.player, 1)
                        && UltimateCooldown.remaining(f.player, Kind.BODYSLAM) == 0, "Expired source released its cast");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, batch = "v0136_slam40", timeoutTicks = 80)
    public static void tickFortySelectsSuper(GameTestHelper h) { releaseOnly(h, 40, Branch.SUPER); }
    @GameTest(template = ARENA, batch = "v0136_slam41", timeoutTicks = 80)
    public static void tickFortyOneSelectsSuper(GameTestHelper h) { releaseOnly(h, 41, Branch.SUPER); }
    @GameTest(template = ARENA, batch = "v0136_slam42", timeoutTicks = 80)
    public static void tickFortyTwoSelectsSuper(GameTestHelper h) { releaseOnly(h, 42, Branch.SUPER); }

    private static void releaseOnly(GameTestHelper h, int time, Branch expected) {
        var f = prepare(h, false);
        charge(f, time);
        f.after(time, () -> {
            try {
                h.assertTrue(BodyslamManager.release(f.player, 1), "Bodyslam release rejected");
                var state = BodyslamManager.snapshot(f.player);
                h.assertTrue(state != null && state.branch() == expected && state.phase() == Phase.STARTUP,
                        "Wrong branch at tick " + time);
                h.assertTrue(!BodyslamManager.release(f.player, 1) && !BodyslamManager.start(f.player, 2), "Replay started a second cast");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, batch = "v0137_gaze", timeoutTicks = 90)
    public static void releasedOpeningUsesAnInclusiveSphereAndRestoresFrozenLookOnAbort(GameTestHelper h) {
        var f = prepare(h, false);
        var origin = f.player.position();
        var edge = neighbor(h, origin.add(-10, 0, 0));
        var diagonal = neighbor(h, origin.add(8, 0, 7));
        var above = neighbor(h, origin.add(0, 11, -2));
        var extraFreeze = java.util.UUID.randomUUID();
        EntityFreezeManager.addSource(edge, extraFreeze);
        float oldYaw = edge.getYRot(), oldPitch = edge.getXRot();
        charge(f, 43);
        f.after(43, () -> {
            h.assertTrue(BodyslamFocus.facing(edge) == null, "The full-charge wait took the audience's look");
            h.assertTrue(BodyslamManager.release(f.player, 1), "Opening setup failed");
            h.assertTrue(BodyslamFocus.facing(edge) != null && lookingAt(edge, f.player), "The audience on the 10-block boundary was not turned");
            h.assertTrue(BodyslamFocus.facing(diagonal) == null && BodyslamFocus.facing(above) == null,
                    "A horizontal/vertical point outside the sphere was included");
            edge.setYRot(oldYaw);
            h.assertTrue(lookingAt(edge, f.player), "A frozen watcher escaped the gaze override");
        });
        f.after(49, () -> StunManager.stun(f.player, 20));
        f.after(52, () -> {
            try {
                h.assertTrue(BodyslamManager.snapshot(f.player) == null && BodyslamFocus.facing(edge) == null,
                        "An interrupted opening kept its audience");
                h.assertTrue(EntityFreezeManager.hasSource(edge, extraFreeze) && edge.getYRot() == oldYaw && edge.getXRot() == oldPitch,
                        "Restoring the gaze damaged an independent time-stop snapshot");
                h.succeed();
            } finally { edge.discard(); diagonal.discard(); above.discard(); f.close(); }
        });
    }

    private static boolean lookingAt(net.minecraft.world.entity.LivingEntity spectator, net.minecraft.world.entity.LivingEntity actor) {
        return spectator.getViewVector(1).dot(actor.getEyePosition().subtract(spectator.getEyePosition()).normalize()) > .995;
    }

    @GameTest(template = ARENA, batch = "v0136_miss", timeoutTicks = 110)
    public static void missRefundsOnlyOnceWithTheUnusedTimeStopReduction(GameTestHelper h) {
        var f = prepare(h, false);
        int charge = 43;
        charge(f, charge);
        f.after(charge, () -> {
            h.assertTrue(BodyslamManager.release(f.player, 1) && UltimateCooldown.remaining(f.player, Kind.BODYSLAM) == 3600,
                    "Release did not charge the full deadline before the miss");
            h.assertTrue(UltimateCooldown.remaining(f.player, Kind.DIMENSION_CUT) == 0, "Bodyslam touched the other cooldown");
        });
        f.after(charge + timing().grab + 1, () -> {
            long now = ParryManager.clock(f.player);
            h.assertTrue(BodyslamManager.snapshot(f.player).branch() == Branch.MISS && !TimeStopManager.isOwnerActive(f.player), "Miss did not end the source");
            h.assertTrue(UltimateCooldown.remaining(f.player, Kind.BODYSLAM) == 299, "Confirmed grab miss did not settle at 300 ticks");
            int mainCooldown = ParryManager.timeline(f.player).cooldownRemaining(now);
            h.assertTrue(mainCooldown == 249, "Grab miss main cooldown at +GRAB_AT+1 was " + mainCooldown + ", expected 249");
            f.after(1, () -> {
                int nextMainCooldown = ParryManager.timeline(f.player).cooldownRemaining(ParryManager.clock(f.player));
                h.assertTrue(nextMainCooldown == 248,
                        "Grab miss main cooldown on the following tick was " + nextMainCooldown + ", expected 248");
            });
            h.assertTrue(!BodyslamManager.release(f.player, 1), "Miss re-played");
        });
        f.after(charge + timing().end(Branch.MISS) + 2, () -> {
            try {
                h.assertTrue(BodyslamManager.snapshot(f.player) == null && !BodyslamManager.controlsMotion(f.player),
                        "Miss did not clean the animation and root lock");
                h.assertTrue(UltimateCooldown.remaining(f.player, Kind.BODYSLAM)
                        == 300 - (timing().end(Branch.MISS) - timing().grab) - 2 && f.target.getHealth() == 300,
                        "Miss changed a target or reset its refund");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, batch = "v0136_slam_reach", timeoutTicks = 105)
    public static void stepDoesNotExtendTheSixBlockGrab(GameTestHelper h) { obstructedCatch(h, false); }

    @GameTest(template = ARENA, batch = "v0136_slam_wall", timeoutTicks = 105)
    public static void stepAndCatchStopAtASolidWall(GameTestHelper h) { obstructedCatch(h, true); }

    private static void obstructedCatch(GameTestHelper h, boolean wall) {
        var f = prepare(h, true, wall ? 4.8 : 6.45);
        var origin = f.player.position();
        var barrier = BlockPos.containing(origin).south();
        if (wall) {
            for (int height = 0; height < 3; height++)
                h.getLevel().setBlockAndUpdate(barrier.above(height), Blocks.STONE.defaultBlockState());
        }
        int release = 43;
        charge(f, release);
        f.after(release, () -> h.assertTrue(BodyslamManager.release(f.player, 1), "Catch did not release"));
        f.after(release + timing().grab + 1, () -> {
            try {
                h.assertTrue(BodyslamManager.snapshot(f.player).branch() == Branch.MISS && f.target.getHealth() == 300,
                        "The approach picked a target beyond the original safe reach");
                if (wall) h.assertTrue(f.player.getBoundingBox().maxZ <= barrier.getZ() + .001
                        && h.getLevel().getBlockState(barrier).is(Blocks.STONE), "The approach crossed or modified the barrier");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, batch = "v0136_slam_last_second", timeoutTicks = 345)
    public static void unconfirmedApproachCannotOutliveTheOriginalTimeStopDeadline(GameTestHelper h) {
        var f = prepare(h, true);
        int full = BodyslamTimeline.FULL;
        int release = CombatConfig.TIME_STOP_TICKS.get() - 7;
        int start = release - full;
        f.after(start, () -> h.assertTrue(BodyslamManager.start(f.player, 1), "Late charge did not start"));
        for (int tick = 10; tick < full; tick += 10)
            f.after(start + tick, () -> BodyslamManager.keepAlive(f.player, 1));
        f.after(release, () -> h.assertTrue(BodyslamManager.release(f.player, 1), "Valid late release failed"));
        f.after(release + 8, () ->
                h.assertTrue(!TimeStopManager.isOwnerActive(f.player) && f.target.getHealth() == 300 && BodyslamManager.snapshot(f.player)==null,
                        "An unconfirmed grab borrowed ultimate time"));
        f.after(release + timing().grab + 1, () ->
                h.assertTrue(!TimeStopManager.isOwnerActive(f.player) && f.target.getHealth() == 300,
                        "An expired approach dealt catch damage"));
        f.after(release + timing().superImpact + 1, () -> {
            try {
                h.assertTrue(f.target.getHealth() == 300, "Cancelled approach later settled a phantom hit");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, batch = "v0136_slam_normal", timeoutTicks = 185)
    public static void normalHitsBothNodesThenSettlesOnceAndRestoresBody(GameTestHelper h) { damageMatrix(h, false); }
    @GameTest(template = ARENA, batch = "v0136_slam_super", timeoutTicks = 315)
    public static void superAscendsSpinsAndSettlesDirectHealthOnce(GameTestHelper h) { damageMatrix(h, true); }

    @GameTest(template=ARENA,batch="v014_super_cross_deadline",timeoutTicks=285)
    public static void qualifiedSuperFinaleKeepsSourceThroughImpactButNotRecovery(GameTestHelper h) {
        var f=prepare(h,true); var p=f.player; var target=f.target;
        // Model a target immune to the two ordinary pre-hits. No damage -> no ten-tick deadline.
        java.util.function.Consumer<net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent> resist=e->{
            if(e.getEntity()==target && e.getSource().is(dev.combatprototype.attack.CombatDamageSources.BODYSLAM) && e.getAmount()==6) e.setCanceled(true);
        };
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(resist);
        int release = 100;
        f.after(release - BodyslamTimeline.FULL, () -> charge(f, BodyslamTimeline.FULL));
        f.after(release, () -> h.assertTrue(BodyslamManager.release(p, 1), "Super release failed"));
        f.after(181,()->h.assertTrue(TimeStopManager.isOwnerActive(p) && dev.combatprototype.defense.TimeStopOwnerFlight.owns(p)
                && target.getHealth()==300,"Legally committed super finale did not retain the original source beyond 180"));
        f.after(release+timing().superImpact+1,()->{ try {
            h.assertTrue(target.getHealth()==226 && !TimeStopManager.isOwnerActive(p) && !dev.combatprototype.defense.TimeStopOwnerFlight.owns(p),"With both pre-hits canceled, the super impact must settle its 74-point final node once"); h.succeed();
        } finally { net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(resist); f.close(); } });
    }

    private static void damageMatrix(GameTestHelper h, boolean sup) {
        var f = prepare(h, true);
        var p = f.player;
        var target = f.target;
        Branch branch = sup ? Branch.SUPER : Branch.NORMAL;
        var schedule = timing();
        int release = sup ? 40 : 43, impact = schedule.impact(branch);
        long[] releasedAt = {-1};
        var contacts = new java.util.ArrayList<Long>();
        var origin = p.position();
        var inside = neighbor(h, origin.add(sup ? 6.9 : 5.2, 0, 1.45));
        var outside = neighbor(h, origin.add(sup ? 5.4 : 5.3, 0, sup ? -6.0 : -3.5));
        var outsideDamage = new java.util.ArrayList<Float>();
        java.util.function.Consumer<net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent> watch =
                event -> {
                    if (!event.getSource().is(dev.combatprototype.attack.CombatDamageSources.BODYSLAM)) return;
                    if (event.getEntity() == outside) outsideDamage.add(event.getAmount());
                    if (event.getEntity() == target) contacts.add(ParryManager.clock(p) - releasedAt[0]);
                };
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(watch);
        var solid = BlockPos.containing(origin.add(0, -0.5, 1.45));
        var block = h.getLevel().getBlockState(solid);
        double upright = target.getBbHeight();
        float casterHealth = p.getHealth();
        charge(f, release);
        f.after(release, () -> {
            h.assertTrue(BodyslamManager.release(p, 1), "Release rejected");
            var releaseFrame = BodyslamManager.snapshot(p);
            releasedAt[0] = releaseFrame.started();
            h.assertTrue(releaseFrame.timing() == schedule, "The frame did not carry the server's profile");
            var raw = io.netty.buffer.Unpooled.buffer();
            try {
                var wire = new net.minecraft.network.RegistryFriendlyByteBuf(raw, h.getLevel().registryAccess());
                var codec = dev.combatprototype.network.BodyslamStatePayload.CODEC;
                codec.encode(wire, releaseFrame);
                h.assertTrue(releaseFrame.equals(codec.decode(wire)) && !wire.isReadable(), "State wire round trip changed the cast");
            } finally { raw.release(); }
            h.assertTrue(lookingAt(inside, p), "Opening did not lock the bystander's gaze");
        });
        f.after(release + timing().approach + 2, () -> h.assertTrue(BodyslamFocus.facing(inside) != null,
                "The audience was released at the start of the grab"));
        f.after(release + timing().grab + 1, () -> {
            h.assertTrue(target.getHealth() == 294 && TimeStopManager.isOwnerActive(p)==sup, "First unsuited grab node should deal six: " + target.getHealth());
            h.assertTrue(p.position().subtract(origin).horizontalDistance() > .55 && p.getZ() <= origin.z + .73,
                    "The caster did not step into the catch: " + p.position().subtract(origin));
            h.assertTrue(UltimateCooldown.remaining(p, Kind.BODYSLAM) == 3600 - timing().grab - 1
                    && UltimateCooldown.remaining(p, Kind.DIMENSION_CUT) == 0, "Successful grab got a refund or affected another ultimate");
            h.assertTrue((sup ? TimeStopManager.isOwnerActive(p) : ParryManager.timeline(p).cooldownRemaining(ParryManager.clock(p)) == 499), "Successful grab refunded parry");
        });
        f.after(release + timing().head + 1, () -> {
            h.assertTrue(!TimeStopManager.isOwnerActive(p), "The ordinary grip started a ten-tick deadline before the formal finale");
            h.assertTrue(target.getHealth() == 288 && target.getBbHeight() < upright * .5,
                    "Head hit or low body dimensions failed: hp=" + target.getHealth() + " height=" + target.getBbHeight());
            h.assertTrue(BodyslamFocus.facing(inside) != null && lookingAt(inside, p), "Knockdown lost the gaze after time resumed");
        });
        if (sup) {
            f.after(release + timing().split + 5, () -> h.assertTrue(BodyslamFocus.facing(inside) != null,
                    "Shoulder carry lost the audience"));
            f.after(release + timing().shoulderEnd + 7,
                    () -> h.assertTrue(target.getY() - origin.y > 1.7 && target.getY() - origin.y < 2.6, "Toss height out of range"));
            f.after(release + timing().ascendEnd + 1, () -> {
                h.assertTrue(BodyslamManager.snapshot(p).phase() == Phase.SUPER_ROTATE && p.getY() - origin.y >= 19.9,
                        "Clear-air ascent did not reach 20 blocks: " + (p.getY() - origin.y));
                h.assertTrue(target.getY() > origin.y + 20, "Target did not keep the aerial hold");
                h.assertTrue(BodyslamFocus.facing(inside) != null && lookingAt(inside, p), "Airborne embrace lost the ground-level audience");
                double hold = target.position().subtract(p.position()).horizontalDistance();
                h.assertTrue(hold > .6 && hold < 1.25, "Caster and target separated during the lift: " + hold);
            });
            f.after(release + timing().rotateEnd - 1, () ->
                    h.assertTrue(BodyslamManager.snapshot(p).phase() == Phase.SUPER_ROTATE && p.getY() - origin.y >= 19.9
                            && target.getHealth() == 288, "The aerial hold ended its rotation or settled damage early"));
            if (schedule == BodyslamTimeline.B) {
                f.after(release + schedule.ascendEnd + 8, () ->
                        h.assertTrue(Math.abs(p.getX() - target.getX()) < .01 && target.getZ() > p.getZ() + .8,
                                "B's visual rotation moved the authoritative victim collider"));
            }
        }
        f.after(release + impact + 1, () -> {
            h.assertTrue(contacts.equals(java.util.List.of((long) schedule.grab, (long) schedule.head, (long) impact)),
                    "Expected exactly three settled damage nodes at the profile ticks, got " + contacts);
            h.assertTrue(BodyslamManager.controlsMotion(p), "Impact released the caster before the recovery tick");
            h.assertTrue(!TimeStopManager.isOwnerActive(p), "Impact finished but expired time stop or flight survived");
            h.assertTrue(target.getHealth() == (sup ? 214 : 258), "Incorrect 86/42-point single main settlement: " + target.getHealth());
            h.assertTrue(inside.getHealth() == (sup ? 274 : 285) && outsideDamage.isEmpty() && !StunManager.isStunned(outside),
                    "Wrong blast radius or damage: inside=" + inside.getHealth() + " outside skill hits=" + outsideDamage);
            h.assertTrue(p.getHealth() == casterHealth && h.getLevel().getBlockState(solid).equals(block), "Caster or terrain was hit by impact");
            h.assertTrue(p.getZ() - origin.z > (sup ? 1.35 : .90),
                    "The finish did not carry the caster forward: " + p.position().subtract(origin));
            h.assertTrue(StunManager.remainingTicks(target) == schedule.stunned(branch) - 1 && StunManager.remainingTicks(inside) == (sup ? 59 : 19),
                    "Stun duration mismatch");
        });
        f.after(release + impact + 3, () -> h.assertTrue(BodyslamFocus.facing(inside) == null,
                "The audience remained locked during normal recovery"));
        f.after(release + impact + 2, () -> {
            var recovery = BodyslamManager.snapshot(p);
            h.assertTrue(recovery.phase() == Phase.RECOVERY && recovery.phaseStarted() == releasedAt[0] + impact + 1
                    && !BodyslamManager.controlsMotion(p) && !p.isNoGravity() && !BodyslamManager.isActorActive(p),
                    "The caster could not move or act at impact + 1");
        });
        f.after(release + schedule.end(branch) + 1, () ->
                h.assertTrue(BodyslamManager.snapshot(p) == null, "The performance outlived its recovery"));
        f.after(release + impact + schedule.stunned(branch) - 1, () ->
                h.assertTrue(StunManager.remainingTicks(target) == 1, "Target control ended before the last tick"));
        f.after(release + impact + schedule.stunned(branch) + 1, () -> {
            try {
                h.assertTrue(!StunManager.isStunned(target) && Math.abs(target.getBbHeight() - upright) < .01
                        && BodyslamManager.snapshot(p) == null && !BodyslamManager.controlsMotion(p) && !p.isNoGravity(),
                        "Hitbox, gravity or cast leaked after timed stun");
                h.succeed();
            } finally {
                net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(watch);
                inside.discard(); outside.discard(); f.close();
            }
        });
    }

    @GameTest(template = ARENA, batch = "v0136_target_dies", timeoutTicks = 110)
    public static void fatalGrabStopsTheSequenceAndRestoresCaster(GameTestHelper h) {
        var f = prepare(h, true);
        f.target.setHealth(5);
        charge(f, 40);
        f.after(40, () -> h.assertTrue(BodyslamManager.release(f.player, 1), "Fatal-grab setup failed"));
        f.after(40 + timing().grab + 2, () -> {
            try {
                h.assertTrue(!f.target.isAlive() && BodyslamManager.snapshot(f.player) == null && !f.player.isNoGravity(),
                        "Killed target retained a cast or gravity");
                h.assertTrue(UltimateCooldown.remaining(f.player, Kind.BODYSLAM) > 2300, "A lethal catch was treated as a miss");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, batch = "v0146_slam_low_ceiling", timeoutTicks = 235)
    public static void superSlamUsesClearanceUnderALowCeiling(GameTestHelper h) {
        var f = prepare(h, true);
        var p = f.player;
        var origin = p.position();
        var roof = BlockPos.containing(origin).above(3);
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 6; z++)
            h.getLevel().setBlockAndUpdate(roof.offset(x, 0, z), Blocks.STONE.defaultBlockState());
        int release = 40;
        charge(f, release);
        f.after(release, () -> h.assertTrue(BodyslamManager.release(p, 1), "Low-ceiling release failed"));
        f.after(release + timing().ascendEnd + 1, () -> {
            h.assertTrue(BodyslamManager.snapshot(p) != null && p.getBoundingBox().maxY <= roof.getY()
                    && f.target.getBoundingBox().maxY <= roof.getY(), "Scripted ascent clipped the ceiling or lost a legal path");
        });
        f.after(release + timing().superImpact + 2, () -> {
            try {
                h.assertTrue(f.target.getHealth() == 214 && !BodyslamManager.controlsMotion(p),
                        "The shortened ascent changed the impact or kept the caster locked");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, batch = "v0146_slam_invalid_target", timeoutTicks = 160)
    public static void losingTheTargetAfterHeadStrikeKeepsFullCooldown(GameTestHelper h) {
        var f = prepare(h, true);
        var p = f.player;
        var target = f.target;
        var neighbor = neighbor(h, p.position().add(-3, 0, 2));
        int release = 40, lostAt = release + timing().head + 1;
        charge(f, release);
        f.after(release, () -> h.assertTrue(BodyslamManager.release(p, 1), "Target-loss release failed"));
        f.after(lostAt, () -> {
            h.assertTrue(target.getHealth() == 288 && BodyslamManager.controlsMotion(target), "No held target to invalidate");
            target.discard();
        });
        f.after(lostAt + 2, () -> {
            try {
                h.assertTrue(BodyslamManager.snapshot(p) == null && !BodyslamManager.controlsMotion(p) && !p.isNoGravity()
                        && !BodyslamManager.controlsMotion(target) && !StunManager.isStunned(target)
                        && !TimeStopManager.isOwnerActive(p) && BodyslamFocus.facing(neighbor) == null,
                        "Target loss leaked a hold, camera, time stop or cast");
                h.assertTrue(UltimateCooldown.remaining(p, Kind.BODYSLAM) == 3600 - timing().head - 3,
                        "Target loss refunded the release cooldown");
                h.assertTrue(neighbor.getHealth() == 300, "The interrupted cast hit a neighbor");
                h.succeed();
            } finally { neighbor.discard(); f.close(); }
        });
    }

    private static StageSevenGrabGameTests.Fixture prepare(GameTestHelper h, boolean atFront) {
        return prepare(h, atFront, atFront ? 4.8 : -2.7);
    }

    private static StageSevenGrabGameTests.Fixture prepare(GameTestHelper h, boolean atFront, double targetDistance) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var p = f.player;
        var at = p.position();
        // Empty the test structure ceiling and the spin envelope. Unlike a low room this
        // fixture is intended to verify the full authored ascent.
        if (atFront) {
            var center = BlockPos.containing(at);
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 3; z++) for (int y = 1; y <= 23; y++) {
                var block = center.offset(x, y, z);
                if (!h.getLevel().isEmptyBlock(block)) h.getLevel().setBlockAndUpdate(block, Blocks.AIR.defaultBlockState());
            }
        }
        f.target.setHealth(100);
        f.target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(300);
        f.target.setHealth(300);
        f.target.setPos(at.add(0, 0, targetDistance));
        f.startTimeStop();
        p.setShiftKeyDown(true);
        return f;
    }
    private static Mob neighbor(GameTestHelper h, Vec3 pos) {
        h.getLevel().setBlockAndUpdate(BlockPos.containing(pos.add(0, -0.5, 0)), Blocks.STONE.defaultBlockState());
        var mob = EntityType.HUSK.create(h.getLevel());
        mob.setNoAi(true);
        mob.setNoGravity(true);
        mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(300);
        mob.getAttribute(Attributes.ARMOR).setBaseValue(0);
        mob.setHealth(300);
        // Keep the outside sample from taking independent suffocation damage from arena boundaries.
        for (int y = 0; y < 3; y++) {
            var block = BlockPos.containing(pos.add(0, y, 0));
            if (!h.getLevel().isEmptyBlock(block)) h.getLevel().setBlockAndUpdate(block, Blocks.AIR.defaultBlockState());
        }
        mob.setPos(pos);
        h.getLevel().addFreshEntity(mob);
        return mob;
    }
    private static void charge(StageSevenGrabGameTests.Fixture f, int ticks) {
        f.h.assertTrue(BodyslamManager.start(f.player, 1), "Valid charge did not begin");
        for (int i = 10; i < ticks; i += 10) f.after(i, () -> BodyslamManager.keepAlive(f.player, 1));
    }

    @GameTest(template = ARENA, batch = "v0136_susanoo_miss", timeoutTicks = 48)
    public static void susanooMissStillExtendsAndRetracts(GameTestHelper h) { susanoo(h, 0); }
    @GameTest(template = ARENA, batch = "v0136_susanoo_fatal", timeoutTicks = 48)
    public static void susanooFatalInitialHitStillExtendsAndRetracts(GameTestHelper h) { susanoo(h, 1); }
    @GameTest(template = ARENA, batch = "v0136_susanoo_mid_death", timeoutTicks = 54)
    public static void susanooMidGrabDeathReleasesAndFades(GameTestHelper h) { susanoo(h, 2); }

    private static void susanoo(GameTestHelper h, int scenario) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var p = f.player;
        var channel = NextSkillGameTests.derivedChannel(p);
        p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
        if (scenario == 0) f.target.setPos(p.position().add(0, 0, -2));
        else if (scenario == 1) f.target.setHealth(5);
        f.startTimeStop();
        long at = ParryManager.clock(p);
        long received = System.nanoTime();
        dev.combatprototype.charge.ChargeManager.handle(p, new ChargeInputPayload(1, ChargeInputPayload.START, -1), received);
        dev.combatprototype.charge.ChargeManager.handle(p, new ChargeInputPayload(1, ChargeInputPayload.RELEASE, -1), received + 1);
        dev.combatprototype.charge.ChargeManager.handle(p, new ChargeInputPayload(2, ChargeInputPayload.START, -1), received + 2);
        var first = SusanooManager.armSnapshot(p);
        byte expected = scenario == 2 ? DerivedSkillStatePayload.SUSANOO_ARM_EXTEND : DerivedSkillStatePayload.SUSANOO_ARM_RETRACT;
        h.assertTrue(first != null && first.started() == at && first.skill() == expected, "Missing independent arm timeline");
        if (scenario == 2) f.after(9, () -> f.target.kill());
        f.after(10, () -> {
            var end = SusanooManager.armSnapshot(p);
            h.assertTrue(end != null && end.skill() == DerivedSkillStatePayload.SUSANOO_ARM_RETRACT && end.instance().equals(first.instance()),
                    "Closing target spawned a second arm or skipped the retreat");
            h.assertTrue(end.radius()==(scenario==0?0:Math.round(f.target.getBbWidth()*256)), "Miss must stay open; a real grab retains its exact grip through retraction");
            h.assertTrue(!SusanooManager.isActorActive(p) && (scenario == 0 ? f.target.getHealth() == 100 : !f.target.isAlive()),
                    "Visual state incorrectly retained an active target or applied damage on miss");
        });
        f.after(25, () -> {
            try {
                h.assertTrue(SusanooManager.armSnapshot(p) == null && !StunManager.hasControlLease(f.target),
                        "Arm or target control leaked");
                h.succeed();
            } finally { f.close(); channel.finishAndReleaseAll(); }
        });
    }
    private static BodyslamTimeline timing() {
        return TrialProfiles.fastSlam() ? BodyslamTimeline.B : BodyslamTimeline.A;
    }

    private V0136BodyslamGameTests() {}
}
