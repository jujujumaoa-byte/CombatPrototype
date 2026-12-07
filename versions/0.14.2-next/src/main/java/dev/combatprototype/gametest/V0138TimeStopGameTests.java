package dev.combatprototype.gametest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.charge.SlashCooldown;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.ParryEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.ultimate.UltimateCooldown;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Runs the packaged switches, damage pipeline, final death commits, and real entity ticks. */
@GameTestHolder(CombatMod.ID) @PrefixGameTestTemplate(false)
public final class V0138TimeStopGameTests {
    private static final String ARENA = "stage_two_arena";

    static final class Fixture implements AutoCloseable {
        final StageEightPunchGameTests.Fixture base;
        final ServerPlayer caster;
        final GameTestHelper h;
        final ResourceLocation provider;
        final boolean beforePvp;
        final List<ServerPlayer> others = new ArrayList<>();
        final List<Entity> shots = new ArrayList<>();
        ParryEffects.RunningEffect original;
        Fixture(GameTestHelper h) {
            this.h = h;
            base = new StageEightPunchGameTests.Fixture(h);
            caster = base.player;
            h.getLevel().addNewPlayer(caster);
            beforePvp = caster.server.isPvpAllowed();
            caster.server.setPvpAllowed(true);
            provider = ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "test/v0138/" + caster.getUUID());
            ParryEffects.register(provider, new ParryEffects.Provider() {
                @Override public boolean supports(ServerPlayer player, ParryOutcome outcome) {
                    return player == caster && outcome == ParryOutcome.TIME_STOP;
                }
                @Override public ParryEffects.RunningEffect start(ServerPlayer player, ParryOutcome outcome) {
                    return original = TimeStopManager.start(player);
                }
            });
        }
        ServerPlayer other(double x, double z) {
            ServerPlayer p = StageFiveEvasionGameTests.player(h);
            var at = base.at.add(x, 0, z);
            p.moveTo(at.x, at.y, at.z, 180, 0);
            h.getLevel().addNewPlayer(p);
            others.add(p);
            return p;
        }
        void start() {
            press(caster, 1);
            caster.hurt(caster.damageSources().magic(), 4);
            h.assertTrue(original != null && original.isActive(), "Fixture failed to activate a real parry");
        }
        <T extends Entity> T spawn(EntityType<T> type, ServerPlayer shooter, Vec3 at, Vec3 motion, boolean setAfterJoin) {
            T entity = type.create(h.getLevel());
            entity.setPos(at);
            entity.setNoGravity(true);
            if (entity instanceof Projectile projectile) projectile.setOwner(shooter);
            if (!setAfterJoin) entity.setDeltaMovement(motion);
            h.assertTrue(h.getLevel().addFreshEntity(entity), "Spawn denied: " + type);
            if (setAfterJoin) entity.setDeltaMovement(motion);
            shots.add(entity);
            return entity;
        }
        @Override public void close() {
            if (original != null) original.stop();
            for (ServerPlayer p : others) StageFiveEvasionGameTests.cleanup(p);
            base.close();
            for (Entity shot : shots) shot.discard();
            caster.server.setPvpAllowed(beforePvp);
            ParryEffects.unregister(provider);
        }
    }
    private static void press(ServerPlayer p, long token) {
        ParryManager.handle(p, new ParryInputPayload(token, ParryInputPayload.PRESS, ParryManager.clock(p)));
    }
    private static void cd(GameTestHelper h, ServerPlayer p, int ticks) {
        h.assertTrue(ParryManager.ordinaryBalance(p) == ticks, "Ordinary cooldown: expected " + ticks + ", got " + ParryManager.ordinaryBalance(p));
    }

    @GameTest(template=ARENA, batch="v0138_refund", timeoutTicks=32)
    public static void fourConfirmedDeathsRefundTwelveSecondsAndBalanceWaitsForThaw(GameTestHelper h) {
        var f = new Fixture(h);
        try {
            f.start(); cd(h, f.caster, 250);
            DamageSource playerHit = f.caster.damageSources().playerAttack(f.caster);
            var shortLife = f.base.mob(1,0,4);
            shortLife.getAttribute(Attributes.MAX_HEALTH).setBaseValue(18.9);
            shortLife.setHealth(2);
            shortLife.hurt(playerHit, 60);
            var falling = f.base.mob(-1,0,4);
            falling.setHealth(1);
            falling.hurt(falling.damageSources().fall(), 60);
            cd(h, f.caster, 250);
            // One normal area attack, four targets at low current HP; max HP controls eligibility.
            for (double x : new double[] {-1.2, -.4, .4, 1.2}) f.base.mob(x,0,2.4).setHealth(1);
            dev.combatprototype.charge.ChargeManager.ordinaryAttack(f.caster, -1);
            cd(h, f.caster, 10);
            NeoForge.EVENT_BUS.post(new LivingDeathEvent(shortLife, playerHit));
            cd(h, f.caster, 10);
            h.runAfterDelay(3, () -> {
                try {
                    cd(h, f.caster, 10);
                    f.original.stop(); cd(h, f.caster, 10);
                    h.runAfterDelay(1, () -> {
                        try { cd(h, f.caster, 9); h.succeed(); } finally { f.close(); }
                    });
                } catch (RuntimeException | Error error) { f.close(); throw error; }
            });
        } catch (RuntimeException | Error error) { f.close(); throw error; }
    }

    @GameTest(template=ARENA, batch="v0138_refund_branches", timeoutTicks=20)
    public static void derivedRevokesEarlierRefundAndHostilePlayerClearsOnlyTheOrdinaryBalance(GameTestHelper h) {
        try (var f = new Fixture(h)) {
            f.start();
            var first = f.base.mob(1,0,2); first.setHealth(1);
            first.hurt(f.caster.damageSources().playerAttack(f.caster), 40);
            cd(h, f.caster, 190);
            h.assertTrue(ParryManager.derivedStarted(f.caster, f.original.sourceId()), "Source did not mark an actual derivative");
            cd(h, f.caster, 500);
            var next = f.base.mob(1,0,3); next.setHealth(1);
            next.hurt(f.caster.damageSources().playerAttack(f.caster), 40);
            f.original.stop(); cd(h, f.caster, 500);
            var victim = f.other(2,2);
            // Simulate a second earned ordinary cooldown via the existing timeline, without retaining the first.
            var timeline = ParryManager.timeline(f.caster);
            long now = ParryManager.clock(f.caster);
            timeline.clearCooldown(now);
            timeline.press(2, now);
            timeline.commit(timeline.reserve(now, false), now);
            timeline.effectEnded(now);
            cd(h, f.caster, 250);
            victim.getAttribute(Attributes.MAX_HEALTH).setBaseValue(10);
            victim.setHealth(1); victim.invulnerableTime = 0;
            victim.hurt(f.caster.damageSources().playerAttack(f.caster), 40);
            h.assertTrue(!victim.isAlive(), "PvP test did not produce a real death");
            cd(h, f.caster, 0);
            timeline.press(3, now);
            timeline.commit(timeline.reserve(now, false), now);
            timeline.effectEnded(now); cd(h, f.caster, 250);
            victim.die(f.caster.damageSources().playerAttack(f.caster));
            cd(h, f.caster, 250); // Duplicate die is not a second life/credit.
            h.succeed();
        }
    }

    @GameTest(template=ARENA, batch="v0138_counter_success", timeoutTicks=210)
    public static void realPvpHitAtTickThreeSwapsOnlyOneSourceAndHoldsBothCooldowns(GameTestHelper h) {
        var f = new Fixture(h);
        try {
            ServerPlayer b = f.other(0,4);
            double radius = CombatConfig.TIME_STOP_RADIUS.get();
            Vec3 oldExclusive = f.base.at.add(0, 1, -radius + 2);
            h.getLevel().getChunkAt(BlockPos.containing(oldExclusive));
            var oldShot = f.spawn(EntityType.SNOWBALL, f.caster, oldExclusive, new Vec3(0, 0, 0.25), false);
            var sharedShot = f.spawn(EntityType.EGG, b, f.base.at.add(2, 2, 3), new Vec3(.5, .1, 0), false);
            f.start();
            var oldSource = f.original.sourceId();
            h.assertTrue(EntityFreezeManager.hasSource(b, oldSource) && EntityFreezeManager.hasSource(sharedShot, oldSource)
                    && EntityFreezeManager.hasSource(oldShot, oldSource), "Initial capture incomplete");
            b.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_AXE));
            press(b, 1);
            press(b, 1); // Duplicate packet must not extend the window.
            h.assertTrue(f.original.isActive() && !TimeStopManager.isOwnerActive(b), "Use alone stole time");
            h.runAfterDelay(3, () -> {
                try {
                    float hp = b.getHealth();
                    b.hurt(b.damageSources().playerAttack(f.caster), 11);
                    var replacement = TimeStopManager.snapshot(b);
                    h.assertTrue(b.getHealth() == hp && !f.original.isActive() && replacement != null
                            && replacement.remainingTicks() == 180 && replacement.center().equals(b.position()),
                            "Tick-three match did not absorb that real hit/start the full replacement stop");
                    h.assertTrue(EntityFreezeManager.hasSource(f.caster, replacement.source())
                            && EntityFreezeManager.sources(sharedShot).equals(Set.of(replacement.source()))
                            && !EntityFreezeManager.isFrozen(oldShot), "Swap lost the overlap or retained the old sphere");
                    h.assertTrue(ParryManager.counterCooldownRemaining(b) == 300 && ParryManager.counterCooldownRemaining(f.caster) == 0,
                            "Independent cooldown did not start only for the successful defender");
                    press(f.caster, 2);
                    float oldHp = f.caster.getHealth(); f.caster.invulnerableTime = 0;
                    f.caster.hurt(f.caster.damageSources().playerAttack(b), 7);
                    h.assertTrue(f.caster.getHealth() < oldHp && TimeStopManager.isOwnerActive(b)
                            && !TimeStopManager.isOwnerActive(f.caster), "Replacement let A counter B again");
                    h.runAfterDelay(4, () -> h.assertTrue(ParryManager.counterCooldownRemaining(b) == 300 && TimeStopManager.isOwnerActive(b),
                            "Counter cooldown counted down in the replacement stop"));
                    h.runAfterDelay(10, () -> {
                        try {
                            h.assertTrue(!TimeStopManager.isOwnerActive(b) && !EntityFreezeManager.isFrozen(sharedShot),
                                    "Normal attack-tail end left an old/new lease");
                            cd(h, b, 300); cd(h, f.caster, 300);
                            h.assertTrue(ParryManager.counterCooldownRemaining(b) == 300, "Independent countdown started a tick early");
                            h.runAfterDelay(1, () -> {
                                try {
                                    cd(h, b, 299); cd(h, f.caster, 299);
                                    h.assertTrue(ParryManager.counterCooldownRemaining(b) == 299, "Independent cooldown did not start at thaw");
                                    LogUtils.getLogger().info("[V0138] PVP: player hit at window +3 -> full 180-tick replacement; "
                                            + "old-only projectile thawed, shared lease transferred; A/B 300/300, defender special 300 at final thaw.");
                                    h.succeed();
                                } finally { f.close(); }
                            });
                        } catch (RuntimeException | Error error) { f.close(); throw error; }
                    });
                } catch (RuntimeException | Error error) { f.close(); throw error; }
            });
        } catch (RuntimeException | Error error) { f.close(); throw error; }
    }

    @GameTest(template=ARENA, batch="v0138_counter_failure", timeoutTicks=25)
    public static void expiredCounterCannotRearmAndOrdinaryItemsCannotOpenOrEndIt(GameTestHelper h) {
        var f = new Fixture(h);
        try {
            ServerPlayer b = f.other(0,4);
            f.start();
            for (var item : List.of(Items.BOW, Items.SPLASH_POTION, Items.LINGERING_POTION, Items.TRIDENT, Items.FIRE_CHARGE, Items.FLINT_AND_STEEL)) {
                f.caster.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(item));
                press(f.caster, ParryManager.timeline(f.caster).lastToken() + 1);
                h.assertTrue(f.original.isActive(), "A use edge with a native item canceled the stop: " + item);
            }
            b.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW)); press(b, 1);
            b.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            h.runAfterDelay(1, () -> { // Real window begins here, not on the earlier bow.
                press(b, 2);
                b.setHealth(100);
                b.hurt(b.damageSources().magic(), 3);
                h.assertTrue(b.getHealth() < 100 && !TimeStopManager.isOwnerActive(b), "Environment hit advanced a PvP counter");
            });
            h.runAfterDelay(7, () -> {
                try {
                    press(b, 3); // Exact sixth tick, then a fresh token: neither restores the spent window.
                    b.invulnerableTime = 0;
                    float hp = b.getHealth();
                    b.hurt(b.damageSources().playerAttack(f.caster), 6);
                    h.assertTrue(b.getHealth() < hp && f.original.isActive() && !TimeStopManager.isOwnerActive(b),
                            "Expired window or replay swapped the original stop");
                    cd(h, b, 0);
                    f.caster.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
                    press(f.caster, ParryManager.timeline(f.caster).lastToken() + 1);
                    h.assertTrue(!f.original.isActive(), "Eligible sword press no longer cancels the owner's stop");
                    cd(h, f.caster, 250); cd(h, b, 300);
                    h.assertTrue(ParryManager.counterCooldownRemaining(b) == 0, "Failure started the dedicated CD");
                    LogUtils.getLogger().info("[V0138] PVP: environmental hit ignored; +6 expiry/repress did not swap; original 250, attempted defender 300 / special 0.");
                    h.succeed();
                } finally { f.close(); }
            });
        } catch (RuntimeException | Error error) { f.close(); throw error; }
    }

    private record Held(Entity entity, Vec3 anchor, Vec3 velocity, int age, Entity owner, int fuse) {
        Held(Entity entity) {
            this(entity, entity.position(), entity.getDeltaMovement(), entity.tickCount,
                    entity instanceof Projectile projectile ? projectile.getOwner() : null,
                    entity instanceof PrimedTnt tnt ? tnt.getFuse() : -1);
        }
        void unchanged(GameTestHelper h) {
            h.assertTrue(!entity.isRemoved() && entity.position().equals(anchor) && entity.getDeltaMovement().equals(velocity)
                    && entity.tickCount == age
                    && (fuse < 0 || ((PrimedTnt)entity).getFuse()==fuse)
                    && (!(entity instanceof Projectile projectile) || projectile.getOwner()==owner),
                    "Freeze mutated launch state: " + entity.getType());
        }
    }
    @GameTest(template=ARENA, batch="v0138_projectiles", timeoutTicks=45)
    public static void sequentialVanillaProjectileSpawnsAndPrimedTntResumeTogether(GameTestHelper h) {
        var f = new Fixture(h);
        var held = new ArrayList<Held>();
        Vec3 velocity = new Vec3(.25, .1, .4);
        Vec3 launch = f.base.at.add(-4, 4, 0);
        try {
            // This player shoots before being captured. Their existing shot and the caster's later shots freeze alike.
            ServerPlayer second = f.other(2, 4);
            var existing = f.spawn(EntityType.SPECTRAL_ARROW, second, launch, velocity, false);
            held.add(new Held(existing)); f.start();
            h.assertTrue(EntityFreezeManager.isFrozen(existing), "Already airborne arrow was not captured");
            h.runAfterDelay(1, () -> {
                for (var type : List.of(EntityType.ARROW, EntityType.TRIDENT, EntityType.POTION, EntityType.FIREBALL, EntityType.SMALL_FIREBALL,
                        EntityType.FIREWORK_ROCKET, EntityType.SNOWBALL, EntityType.EGG, EntityType.ENDER_PEARL,
                        EntityType.EXPERIENCE_BOTTLE, EntityType.WIND_CHARGE)) {
                    held.add(new Held(f.spawn(type, f.caster, launch, velocity, true)));
                }
            });
            h.runAfterDelay(3, () -> {
                f.caster.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.FISHING_ROD));
                held.add(new Held(f.spawn(EntityType.FISHING_BOBBER, f.caster, launch, velocity, true)));
                var tnt = f.spawn(EntityType.TNT, f.caster, launch, velocity, true);
                tnt.setFuse(17); held.add(new Held(tnt));
            });
            h.runAfterDelay(7, () -> {
                try {
                    for (Held state : held) {
                        h.assertTrue(EntityFreezeManager.isFrozen(state.entity), "Missing capture: " + state.entity.getType());
                        state.entity.setDeltaMovement(0, -4, 0); // Outside physics must not corrupt the stored launch vector.
                        state.unchanged(h);
                    }
                    f.original.stop();
                    for (Held state : held) {
                        h.assertTrue(!EntityFreezeManager.isFrozen(state.entity), "Release was not simultaneous/incomplete");
                        state.unchanged(h); // No synchronous movement, fuse decrement, or collision on release.
                    }
                    h.runAfterDelay(1, () -> {
                        try {
                            var tnt = (PrimedTnt)held.getLast().entity;
                            h.assertTrue(tnt.getFuse() == 16 && !tnt.position().equals(launch), "TNT did not resume its original fuse/physics");
                            h.assertTrue(!existing.position().equals(launch) && existing.getOwner() == second,
                                    "Vanilla flight/ownership did not resume");
                            LogUtils.getLogger().info("[V0138] Freeze/restore: {} projectiles/TNT from both players at +0/+1/+3; "
                                    + "no age, motion, owner or fuse drift; all thawed together; TNT fuse 17 -> 16 on the next vanilla tick.", held.size());
                            h.succeed();
                        } finally { f.close(); }
                    });
                } catch (RuntimeException | Error error) { f.close(); throw error; }
            });
        } catch (RuntimeException | Error error) { f.close(); throw error; }
    }

    @GameTest(template=ARENA, batch="v0138_flight_boundary", timeoutTicks=30)
    public static void fastShotCrossingBothSidesStopsBeforeHitAndThenHitsNormally(GameTestHelper h) {
        var f = new Fixture(h);
        try {
            var target = f.base.mob(2,0,4);
            double radius = CombatConfig.TIME_STOP_RADIUS.get();
            Vec3 origin = f.base.at.add(2, radius + 2, 4);
            h.getLevel().getChunkAt(BlockPos.containing(origin));
            // The GameTest template can have structure blocks above the arena. Open a single
            // clear flight column so vanilla collision after thaw has only the intended target.
            BlockPos base = BlockPos.containing(target.position());
            for (int dy = 1; dy <= radius + 3; dy++) h.getLevel().setBlockAndUpdate(base.above(dy), Blocks.AIR.defaultBlockState());
            Vec3 velocity = new Vec3(0,-radius * 2 - 5,0);
            var arrow = f.spawn(EntityType.ARROW, f.caster, origin, velocity, false);
            f.start();
            h.assertTrue(!EntityFreezeManager.isFrozen(arrow), "Outside shot froze before it travelled");
            // GameTest does not guarantee that a loaded chunk 26 blocks from a small structure
            // is entity-ticking. Invoke the actual level tick entry for this one projectile.
            h.getLevel().tickNonPassenger(arrow);
            h.runAfterDelay(1, () -> {
                try {
                    h.assertTrue(EntityFreezeManager.isFrozen(arrow) && target.getHealth()==100
                            && Math.abs(arrow.position().distanceTo(f.base.at) - radius) < .0001,
                            "Fast shot tunnelled or hit early: pos=" + arrow.position() + ", age=" + arrow.tickCount
                                    + ", frozen=" + EntityFreezeManager.isFrozen(arrow) + ", hp=" + target.getHealth());
                    f.original.stop();
                    h.assertTrue(target.getHealth()==100 && !EntityFreezeManager.isFrozen(arrow) && velocity.equals(arrow.getDeltaMovement()),
                            "Unfreeze dealt synchronous damage or changed the stored flight velocity");
                    h.runAfterDelay(1, () -> {
                        try {
                            if (target.getHealth() == 100 && !arrow.isRemoved()) h.getLevel().tickNonPassenger(arrow);
                            h.assertTrue(target.getHealth() < 100 && arrow.getOwner()==f.caster,
                                    "Flight did not cause the real vanilla hit: pos="+arrow.position()+" v="+arrow.getDeltaMovement()
                                            +" age="+arrow.tickCount+" target="+target.position()+" hp="+target.getHealth());
                            LogUtils.getLogger().info("[V0138] Fast flight: stopped at first sphere entry, thawed with original velocity and owner, then damaged its target on a vanilla tick.");
                            h.succeed();
                        } finally { f.close(); }
                    });
                } catch (RuntimeException | Error error) { f.close(); throw error; }
            });
        } catch (RuntimeException | Error error) { f.close(); throw error; }
    }

    @GameTest(template=ARENA, batch="v0139_reset_cooldown", timeoutTicks=25)
    public static void adminResetClearsOnlySelectedCooldownsAndKeepsAnActiveDuelRunning(GameTestHelper h) {
        try (var f = new Fixture(h)) {
            var player = f.other(0, 4);
            var dispatcher = f.caster.server.getCommands().getDispatcher();
            String reset = "combatprototype reset_cooldowns";
            f.start();
            cd(h, f.caster, 250);
            try {
                dispatcher.execute(reset, f.caster.createCommandSourceStack().withPermission(0));
                h.fail("Non-operator could reset cooldowns");
            } catch (CommandSyntaxException expected) {
                cd(h, f.caster, 250);
            }
            h.assertTrue(dispatcher.execute(reset, f.caster.createCommandSourceStack().withPermission(2)) == 1,
                    "Default reset did not select the executing player");
            cd(h, f.caster, 0);
            h.assertTrue(f.original.isActive(), "Cooldown reset cancelled an active time stop");

            press(player, 1);
            player.hurt(player.damageSources().playerAttack(f.caster), 6);
            h.assertTrue(TimeStopManager.isOwnerActive(player) && ParryManager.counterCooldownRemaining(player) == 300,
                    "Counter time stop did not book its independent cooldown");
            SlashCooldown.start(player);
            SlashCooldown.start(f.caster);
            UltimateCooldown.start(player, UltimateCooldown.Kind.DIMENSION_CUT);
            UltimateCooldown.start(player, UltimateCooldown.Kind.BODYSLAM);
            h.assertTrue(dispatcher.execute(reset + " @s", player.createCommandSourceStack().withPermission(2)) == 1,
                    "Player selector did not reset the selected player");
            h.assertTrue(TimeStopManager.isOwnerActive(player) && ParryManager.counterCooldownRemaining(player) == 0
                    && SlashCooldown.remaining(player) == 0 && SlashCooldown.remaining(f.caster) > 0
                    && UltimateCooldown.remaining(player, UltimateCooldown.Kind.DIMENSION_CUT) == 0
                    && UltimateCooldown.remaining(player, UltimateCooldown.Kind.BODYSLAM) == 0,
                    "Reset left a cooldown, cleared another player's cooldown or ended the replacement stop");
            ParryManager.cancel(player);
            cd(h, player, 0);
            cd(h, f.caster, 300);
            h.assertTrue(ParryManager.counterCooldownRemaining(player) == 0, "An already reset duel reapplied its dedicated cooldown");
            LogUtils.getLogger().info("[V0139] Reset command: permission and selector checked; timed duel remained active; saved deadlines cleared for one player only.");
            h.succeed();
        } catch (CommandSyntaxException error) {
            h.fail(error.getMessage());
        }
    }

    private V0138TimeStopGameTests() {}
}
