package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.SpareDamage;
import dev.combatprototype.attack.SpareRecords;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.AxeDefense;
import dev.combatprototype.defense.BuiltinDefenseEffects;
import dev.combatprototype.defense.DerivedSkillInput;
import dev.combatprototype.defense.DomainSkills;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.Pacification;
import dev.combatprototype.defense.ParryEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.defense.SusanooManager;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.network.AxeDefenseInputPayload;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.DerivedSkillInputPayload;
import dev.combatprototype.network.ParryInputPayload;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class NextSkillGameTests {
    private static final String ARENA = "stage_two_arena";
    private static final long WINDOW = 1_000_000_000L;

    private static void near(GameTestHelper h, double actual, double expected, String what) {
        StageEightPunchGameTests.near(h, actual, expected, what);
    }
    private static void axe(ServerPlayer p, long token, byte action) {
        AxeDefense.handle(p, new AxeDefenseInputPayload(token, action));
    }
    private static void edge(ServerPlayer p, long token, byte binding, byte action, long nanos) {
        DerivedSkillInput.handle(p, new DerivedSkillInputPayload(token, binding, action), nanos);
    }
    private static EmbeddedChannel derivedChannel(ServerPlayer p) {
        var connection = new Connection(PacketFlow.SERVERBOUND);
        var channel = new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(p.server, connection, p, CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public boolean hasChannel(ResourceLocation id) { return id.equals(DerivedSkillInputPayload.TYPE.id()); }
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet, PacketSendListener listener) {}
        };
        return channel;
    }
    private static void pair(ServerPlayer p, byte binding) {
        long t = System.nanoTime();
        edge(p, 1, binding, DerivedSkillInputPayload.PRESS, t);
        edge(p, 1, binding, DerivedSkillInputPayload.RELEASE, t + 1);
        edge(p, 2, binding, DerivedSkillInputPayload.PRESS, t + WINDOW);
    }
    private static ResourceLocation startParry(ServerPlayer p) {
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "test/next/" + p.getUUID());
        ParryEffects.register(id, new ParryEffects.Provider() {
            @Override public boolean supports(ServerPlayer player, ParryOutcome outcome) { return player == p; }
            @Override public ParryEffects.RunningEffect start(ServerPlayer player, ParryOutcome outcome) {
                return BuiltinDefenseEffects.activate(player, outcome);
            }
        });
        ParryManager.handle(p, new ParryInputPayload(1, ParryInputPayload.PRESS, ParryManager.clock(p)));
        return id;
    }
    private static void parryHit(ServerPlayer p, ResourceLocation provider) {
        try {
            p.invulnerableTime = 0;
            p.hurt(p.damageSources().magic(), 4);
        } finally { ParryEffects.unregister(provider); }
    }

    @GameTest(template = ARENA, batch = "next_axe_perfect", timeoutTicks = 40)
    public static void perfectAxeGuardUsesRawDamageAndKeepsRearDamageUnreduced(GameTestHelper h) {
        try (var f = new StageEightPunchGameTests.Fixture(h)) {
            var p = f.player;
            p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_AXE));
            var front = f.mob(0, 0, 2.5);
            var rear = f.mob(0, 0, -2);
            double oldSpeed = p.getAttributeValue(Attributes.MOVEMENT_SPEED), originalZ = front.getZ();
            float oldHealth = p.getHealth();
            axe(p, 1, AxeDefenseInputPayload.PRESS);
            h.assertTrue(AxeDefense.snapshot(p).stage() == AxeDefense.Stage.WINDOW, "Axe press did not arm");
            h.assertTrue(!p.hurt(p.damageSources().mobAttack(front), 8), "Perfect axe did not cancel the actual hit");
            near(h, p.getHealth(), oldHealth, "Perfect axe damage");
            near(h, front.getZ() - originalZ, 2, "Perfect axe attacker displacement");
            near(h, StunManager.remainingTicks(front), 80, "Perfect axe attacker stun");
            near(h, AxeDefense.snapshot(p).cooldownRemaining(), 200, "Perfect axe cooldown");
            near(h, p.getAttributeValue(Attributes.MOVEMENT_SPEED), oldSpeed * .5, "Held axe speed");
            var nextAttacker = f.mob(0, 0, 2.5);
            p.invulnerableTime = 0;
            h.assertTrue(p.hurt(p.damageSources().mobAttack(nextAttacker), 20), "Held front should still take damage");
            near(h, p.getHealth(), oldHealth - 2, "Held axe front reduction");
            p.invulnerableTime = 0;
            h.assertTrue(p.hurt(p.damageSources().mobAttack(rear), 3), "Held axe rear hit");
            near(h, p.getHealth(), oldHealth - 5, "Held axe reduced a rear hit");
            near(h, AxeDefense.snapshot(p).points(), 9, "Effective raw points");
            axe(p, 1, AxeDefenseInputPayload.RELEASE);
            near(h, AxeDefense.snapshot(p).level(), 9, "Released axe level");
            near(h, p.getAttributeValue(Attributes.MOVEMENT_SPEED), oldSpeed, "Held speed leaked");
            var fresh = f.mob(1.5, 0, 1.5);
            p.attack(fresh);
            h.assertTrue(fresh.getHealth() < 100 && !StunManager.isStunned(fresh), "Level nine should damage without stun");
            p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            near(h, AxeDefense.attackBonus(p), 0, "Axe bonus leaked into sword");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "next_axe_block", timeoutTicks = 125)
    public static void tickFourBlocksProjectileAndHoldTimeoutGrantsFiftyOnce(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var p = f.player;
        var attacker = f.mob(0, 0, 3);
        var arrow = EntityType.ARROW.create(h.getLevel());
        arrow.setOwner(attacker);
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_AXE));
        axe(p, 1, AxeDefenseInputPayload.PRESS);
        h.runAfterDelay(4, () -> {
            try {
                double z = p.getZ();
                h.assertTrue(!p.hurt(p.damageSources().arrow(arrow, attacker), 200), "Tick four did not block the projectile");
                near(h, z - p.getZ(), .5, "Ordinary block recoil");
                near(h, AxeDefense.snapshot(p).cooldownRemaining(), 120, "Tick four chose perfect instead of ordinary block");
                near(h, AxeDefense.snapshot(p).points(), 50, "Axe points exceeded or missed cap");
                h.assertTrue(!StunManager.isStunned(attacker), "Projectile reflected stun to its owner");
            } catch (RuntimeException | Error e) { f.close(); throw e; }
        });
        h.runAfterDelay(105, () -> { try {
            near(h, AxeDefense.snapshot(p).level(), 50, "Hold did not time out into level 50");
            near(h, AxeDefense.snapshot(p).remaining(), 79, "Axe buff start deadline");
            var enemy = f.mob(1.5, 0, 1.5);
            enemy.getAttribute(Attributes.MAX_HEALTH).setBaseValue(500);
            enemy.setHealth(500);
            for (int i = 0; i < 25; i++) p.doTick();
            p.attack(enemy);
            h.assertTrue(enemy.getHealth() < 350 && StunManager.remainingTicks(enemy) == 40, "High-level axe did not add damage and the two-second stun");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "next_axe_threshold", timeoutTicks = 25)
    public static void axeStunBeginsAtExactlyLevelTen(GameTestHelper h) {
        try (var f = new StageEightPunchGameTests.Fixture(h)) {
            var p = f.player;
            p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_AXE));
            var attacker = f.mob(0, 0, 2.5);
            axe(p, 1, AxeDefenseInputPayload.PRESS);
            h.assertTrue(!p.hurt(p.damageSources().mobAttack(attacker), 36), "Axe threshold setup missed");
            axe(p, 1, AxeDefenseInputPayload.RELEASE);
            near(h, AxeDefense.snapshot(p).level(), 10, "Raw 36 maps to level 10");
            var enemy = f.mob(1, 0, 2);
            for (int i = 0; i < 25; i++) p.doTick();
            p.attack(enemy);
            near(h, StunManager.remainingTicks(enemy), 40, "Axe level ten stun");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "next_pacification", timeoutTicks = 30)
    public static void onlyARealSpareCreatesAnOwnedOneShotPacification(GameTestHelper h) {
        try (var f = new StageEightPunchGameTests.Fixture(h)) {
            var p = f.player;
            var target = f.mob(0, 0, 3);
            var origin = new SpareDamage.Origin(p, UUID.randomUUID(), 1, SpareDamage.Skill.FINISHER);
            var source = p.damageSources().playerAttack(p);
            target.setHealth(12);
            SpareDamage.hurt(target, target, source, 4, origin);
            h.assertTrue(SpareRecords.aimed(p) == null, "Nonlethal hit created a record");
            target.invulnerableTime = 0;
            SpareDamage.hurt(target, target, source, 20, origin);
            near(h, target.getHealth(), 1, "Spare did not retain half a heart");
            h.assertTrue(SpareRecords.aimed(p) != null, "Truncated damage did not create a record");
            target.setTarget(p);
            long nanos = System.nanoTime();
            edge(p, 1, DerivedSkillInputPayload.SNEAK, DerivedSkillInputPayload.PRESS, nanos);
            edge(p, 2, DerivedSkillInputPayload.SNEAK, DerivedSkillInputPayload.PRESS, nanos + 1);
            h.assertTrue(!Pacification.preventsTarget(target, p), "Long hold counted as a pair");
            edge(p, 1, DerivedSkillInputPayload.SNEAK, DerivedSkillInputPayload.RELEASE, nanos + 2);
            edge(p, 3, DerivedSkillInputPayload.SNEAK, DerivedSkillInputPayload.PRESS, nanos + WINDOW + 1);
            h.assertTrue(!Pacification.preventsTarget(target, p), "Late second press was accepted");
            edge(p, 3, DerivedSkillInputPayload.SNEAK, DerivedSkillInputPayload.RELEASE, nanos + WINDOW + 2);
            edge(p, 4, DerivedSkillInputPayload.SNEAK, DerivedSkillInputPayload.PRESS, nanos + 2 * WINDOW + 1);
            h.assertTrue(Pacification.preventsTarget(target, p) && target.getTarget() == null && SpareRecords.aimed(p) == null,
                    "Exact-boundary pacification did not consume the owned record");
            target.setTarget(p);
            h.assertTrue(target.getTarget() == null, "Pacified mob reacquired the caster");
            var other = f.mob(1, 0, 2);
            target.setTarget(other);
            h.assertTrue(target.getTarget() == other, "Pacification changed unrelated targets");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "next_void", timeoutTicks = 35)
    public static void voidIsSphericalAndDoesNotRefreshPhaseOrAddStun(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var inside = f.mob(0, 0, -2);
        var longer = f.mob(3, 0, 4);
        var outside = f.mob(0, 0, 12);
        var provider = startParry(f.player);
        h.runAfterDelay(3, () -> {
            parryHit(f.player, provider);
            StunManager.stun(longer, 150);
            pair(f.player, DerivedSkillInputPayload.BACK);
            h.assertTrue(DomainSkills.isCasting(f.player) && !StunManager.isStunned(inside), "Void skipped its four-tick windup");
        });
        h.runAfterDelay(8, () -> { try {
            h.assertTrue(StunManager.remainingTicks(inside) >= 99 && StunManager.remainingTicks(inside) <= 100, "Void did not stun a target behind the caster");
            h.assertTrue(StunManager.remainingTicks(longer) >= 144 && StunManager.remainingTicks(longer) <= 150,
                    "Void extended a longer stun by addition");
            h.assertTrue(!StunManager.isStunned(outside) && !StunManager.isStunned(f.player) && EvasiveEffects.isPhased(f.player), "Void affected the caster, radius or phase incorrectly");
            near(h, inside.getHealth(), 100, "Void dealt damage");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "next_spare_bound_sneak", timeoutTicks = 45)
    public static void grabSpareUsesBoundSneakAndClearsOnCancelEvenWhileCrouched(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var p = f.player;
        var channel = derivedChannel(p);
        f.target.setHealth(9);
        f.startTimeStop();
        f.doubleTap();
        p.setShiftKeyDown(true);
        byte sneak = DerivedSkillInputPayload.SNEAK;
        long t = System.nanoTime();
        h.assertTrue(!DerivedSkillInput.sneakHeld(p), "Toggle crouch alone armed the spare");
        edge(p, 1, sneak, DerivedSkillInputPayload.PRESS, t);
        f.after(15, () -> {
            near(h, f.target.getHealth(), 1, "Physical sneak did not spare the first lethal punch");
            edge(p, 1, sneak, DerivedSkillInputPayload.CANCEL, t + 1);
            h.assertTrue(!DerivedSkillInput.sneakHeld(p), "Cancel left the original hold active");
            edge(p, 2, sneak, DerivedSkillInputPayload.PRESS, t + 2);
            edge(p, 1, sneak, DerivedSkillInputPayload.CANCEL, t + 3);
            h.assertTrue(DerivedSkillInput.sneakHeld(p), "Stale cancel cleared a newer press");
            edge(p, 2, sneak, DerivedSkillInputPayload.RELEASE, t + 4);
            edge(p, 2, sneak, DerivedSkillInputPayload.PRESS, t + 5);
            h.assertTrue(!DerivedSkillInput.sneakHeld(p), "Replay rearmed a released press");
        });
        f.after(34, () -> { try {
            h.assertTrue(p.isShiftKeyDown() && !f.target.isAlive(), "The next punch still spared after release with crouch toggled");
            h.succeed();
        } finally { f.close(); channel.finishAndReleaseAll(); } });
    }

    @GameTest(template = ARENA, batch = "next_susanoo_wall", timeoutTicks = 40)
    public static void phaseSusanooPullsThenRequiresARealWall(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var target = f.mob(0, 0, 2.5);
        for (int z = 5; z < 10; z++) for (int y = 1; y <= 4; y++)
            h.setBlock(new BlockPos(7, y, z), Blocks.STONE);
        f.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        var provider = startParry(f.player);
        h.runAfterDelay(3, () -> {
            parryHit(f.player, provider);
            pair(f.player, DerivedSkillInputPayload.ATTACK);
            h.assertTrue(!EvasiveEffects.isPhased(f.player) && SusanooManager.isActorActive(f.player), "Phase Susanoo did not hand off");
            near(h, target.getZ() - f.player.getZ(), 4, "Susanoo grab anchor");
            near(h, target.getHealth(), 90, "Susanoo initial hit");
            h.assertTrue(StunManager.allowsLook(target), "Susanoo target cannot turn its view");
            f.player.setYRot(55);
        });
        h.runAfterDelay(5, () -> { try {
            near(h, target.getHealth(), 85, "Real wall did not settle the five-point slam");
            int remaining = StunManager.remainingTicks(target);
            h.assertTrue(!SusanooManager.isActorActive(f.player) && remaining >= 18 && remaining <= 20,
                    "Wall slam did not end hold with timed stun, remaining=" + remaining);
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "next_susanoo_amaterasu", timeoutTicks = 50)
    public static void timeStopSwordPairThawsThenUsesTenTickAmaterasu(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var p = f.player;
        var channel = derivedChannel(p);
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        f.startTimeStop();
        long t = System.nanoTime();
        ChargeManager.handle(p, new ChargeInputPayload(1, ChargeInputPayload.START, -1), t);
        ChargeManager.handle(p, new ChargeInputPayload(1, ChargeInputPayload.RELEASE, -1), t + 1);
        near(h, f.target.getHealth(), 100, "First sword press escaped the pair buffer");
        ChargeManager.handle(p, new ChargeInputPayload(2, ChargeInputPayload.START, -1), t + WINDOW);
        ChargeManager.handle(p, new ChargeInputPayload(2, ChargeInputPayload.RELEASE, -1), t + WINDOW + 1);
        h.assertTrue(!TimeStopManager.isOwnerActive(p) && SusanooManager.isActorActive(p), "Successful grab did not immediately end time stop");
        near(h, f.target.getHealth(), 90, "Time-stop Susanoo initial hit");
        edge(p, 1, DerivedSkillInputPayload.ATTACK, DerivedSkillInputPayload.PRESS, t + WINDOW + 2);
        f.after(9, () -> near(h, f.target.getHealth(), 90, "Amaterasu ignored the hold interval"));
        f.after(11, () -> { try {
            near(h, f.target.getHealth(), 30, "Amaterasu did not apply 40 ordinary plus 20 direct");
            h.assertTrue(!SusanooManager.isActorActive(p) && SusanooManager.shieldsKnockback(p), "Fire completion leaked control or removed the separate guard");
            h.succeed();
        } finally { f.close(); channel.finishAndReleaseAll(); } });
    }

    @GameTest(template = ARENA, batch = "next_susanoo_fireball", timeoutTicks = 80)
    public static void phaseFireballUsesNativeProjectileWithoutChangingBlocks(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var target = f.mob(0, 0, 2.5);
        var stone = new BlockPos(9, 1, 7);
        h.setBlock(stone, Blocks.STONE);
        f.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        var provider = startParry(f.player);
        h.runAfterDelay(3, () -> {
            parryHit(f.player, provider);
            pair(f.player, DerivedSkillInputPayload.ATTACK);
            long now = System.nanoTime();
            edge(f.player, 2, DerivedSkillInputPayload.ATTACK, DerivedSkillInputPayload.RELEASE, now);
            edge(f.player, 3, DerivedSkillInputPayload.ATTACK, DerivedSkillInputPayload.PRESS, now + 1);
        });
        h.runAfterDelay(50, () -> { try {
            near(h, target.getHealth(), 80, "Native fireball did not deal its ten-point explosion");
            h.assertTrue(!SusanooManager.isActorActive(f.player) && h.getBlockState(stone).is(Blocks.STONE),
                    "Fireball leaked grab control or changed real terrain");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "next_susanoo_guard", timeoutTicks = 145)
    public static void susanooGuardCountsOnlyThreeDirectHitsAndKeepsKnockbackImmunity(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var p = f.player;
        var attacker = f.mob(0, 0, -3);
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        var provider = startParry(p);
        h.runAfterDelay(3, () -> {
            parryHit(p, provider);
            pair(p, DerivedSkillInputPayload.ATTACK);
            h.assertTrue(!EvasiveEffects.isPhased(p) && !SusanooManager.isActorActive(p) && SusanooManager.shieldsKnockback(p),
                    "Miss did not consume phase into the separate guard");
            float hp = p.getHealth();
            p.invulnerableTime = 0;
            p.hurt(p.damageSources().onFire(), 2);
            near(h, p.getHealth(), hp - 2, "Guard modified burning damage");
            for (int i = 1; i <= 4; i++) {
                p.invulnerableTime = 0;
                h.assertTrue(p.hurt(p.damageSources().mobAttack(attacker), 4), "Guard made a direct hit completely immune");
                near(h, p.getHealth(), hp - 2 - (i <= 3 ? 2 * i : 10), "Guard reduction count at hit " + i);
            }
            p.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            p.knockback(2, 0, 1);
            near(h, p.getDeltaMovement().horizontalDistance(), 0, "Guard lost knockback immunity after its third hit");
        });
        h.runAfterDelay(124, () -> { try {
            h.assertTrue(!SusanooManager.shieldsKnockback(p), "Expired guard remained active");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "next_susanoo_post_guard_timeout", timeoutTicks = 355)
    public static void susanooRibGuardGetsTheFullTenSecondsAfterTheGrabEnds(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var p = f.player;
        var target = f.mob(0, 0, 2.5);
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        var provider = startParry(p);
        h.runAfterDelay(3, () -> {
            parryHit(p, provider);
            pair(p, DerivedSkillInputPayload.ATTACK);
            h.assertTrue(SusanooManager.isActorActive(p), "Test did not start a real Susanoo grab");
            long began = ParryManager.clock(p);

            h.runAfterDelay(121, () -> h.assertTrue(!SusanooManager.isActorActive(p) && SusanooManager.shieldsKnockback(p),
                    "Grab timeout failed to hand over to a separate rib guard"));
            h.runAfterDelay(319, () -> {
                near(h, ParryManager.clock(p) - began, 319, "Last guarded tick");
                h.assertTrue(SusanooManager.shieldsKnockback(p), "Rib guard was timed from the grab's start");
                float hp = p.getHealth();
                p.invulnerableTime = 0;
                p.hurt(p.damageSources().mobAttack(target), 4);
                near(h, p.getHealth(), hp - 2, "Last active tick did not halve damage");
            });
            h.runAfterDelay(320, () -> { try {
                near(h, ParryManager.clock(p) - began, 320, "First expired tick");
                h.assertTrue(!SusanooManager.shieldsKnockback(p), "Guard survived the 200-tick deadline");
                float hp = p.getHealth();
                p.invulnerableTime = 0;
                p.hurt(p.damageSources().mobAttack(target), 4);
                near(h, p.getHealth(), hp - 4, "Fade incorrectly granted damage reduction");
                h.succeed();
            } finally { f.close(); } });
        });
    }

    @GameTest(template = ARENA, batch = "next_susanoo_post_guard_hits", timeoutTicks = 40)
    public static void susanooRibGuardEndsOnItsThirdEffectiveDirectHit(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var p = f.player;
        var target = f.mob(0, 0, 2.5);
        var golem = f.mob(EntityType.IRON_GOLEM, -2, 0, -1);
        golem.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(0.8);
        for (int z = 5; z < 10; z++) for (int y = 1; y <= 4; y++)
            h.setBlock(new BlockPos(7, y, z), Blocks.STONE);
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        var provider = startParry(p);
        h.runAfterDelay(3, () -> {
            parryHit(p, provider);
            pair(p, DerivedSkillInputPayload.ATTACK);
            h.assertTrue(SusanooManager.isActorActive(p), "Expected to grab before testing the after-grab guard");
            float hp = p.getHealth();
            p.invulnerableTime = 0;
            p.hurt(p.damageSources().mobAttack(golem), 4);
            near(h, p.getHealth(), hp - 2, "Old grab guard was not active");
            p.setYRot(55);
        });
        h.runAfterDelay(5, () -> { try {
            h.assertTrue(!SusanooManager.isActorActive(p) && SusanooManager.shieldsKnockback(p),
                    "Wall release did not activate the rib guard");
            float hp = p.getHealth();
            p.invulnerableTime = 0;
            p.hurt(p.damageSources().onFire(), 2);
            near(h, p.getHealth(), hp - 2, "Burning spent or used a rib charge");
            p.getAbilities().invulnerable = true;
            try {
                p.invulnerableTime = 0;
                h.assertTrue(!p.hurt(p.damageSources().mobAttack(golem), 4), "Fixture did not reject the invulnerable hit");
                near(h, p.getHealth(), hp - 2, "Rejected hit changed health");
            } finally { p.getAbilities().invulnerable = false; }

            for (int i = 1; i <= 2; i++) {
                p.invulnerableTime = 0;
                p.hurt(p.damageSources().mobAttack(golem), 4);
                near(h, p.getHealth(), hp - 2 - i * 2, "Reduced post-grab hit " + i);
            }
            p.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            p.invulnerableTime = 0;
            h.assertTrue(golem.doHurtTarget(p), "Third hit did not enter the real iron golem attack");
            near(h, p.getHealth(), hp - 6.4, "Third hit was not halved");
            near(h, p.getDeltaMovement().length(), 0, "Third hit lost its own knockback protection");
            h.assertTrue(!SusanooManager.shieldsKnockback(p), "Third effective hit did not end the guard");

            p.invulnerableTime = 0;
            h.assertTrue(p.hurt(p.damageSources().mobAttack(golem), 4), "Fourth hit must come from an attacker that is not stunned");
            near(h, p.getHealth(), hp - 10.4, "Fourth hit still consumed a shield");
            p.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            p.knockback(2, 1, 0);
            h.assertTrue(p.getDeltaMovement().horizontalDistanceSqr() > 0, "Expired guard leaked knockback protection");
            h.succeed();
        } finally { f.close(); } });
    }


    @GameTest(template = ARENA, batch = "next_garden", timeoutTicks = 180)
    public static void gardenThawsAfterBuildAndOnlyItsWardenIsRemoved(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var p = f.player;
        f.target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(250);
        f.target.setHealth(250);
        float hp = p.getHealth();
        h.setBlock(new BlockPos(3, 1, 3), Blocks.CHEST);
        // Test fixture makes its region available before the cast. Production never adds chunk tickets.
        int x = p.chunkPosition().x, z = p.chunkPosition().z;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) h.getLevel().getChunk(x + dx, z + dz);
        f.startTimeStop();
        // The synthetic ServerPlayer is not ticked by the normal player list between test callbacks.
        p.invulnerableTime = 0;
        pair(p, DerivedSkillInputPayload.BACK);
        h.assertTrue(DomainSkills.isCasting(p) && TimeStopManager.isOwnerActive(p) && !DomainSkills.hidden(p), "Garden activated before construction");
        f.after(14, () -> {
            var wardens = h.getLevel().getEntitiesOfClass(Warden.class, p.getBoundingBox().inflate(15), DomainSkills::isGardenWarden);
            h.assertTrue(wardens.size() == 1 && !TimeStopManager.isOwnerActive(p) && DomainSkills.hidden(p), "Garden did not complete and thaw once");
            var warden = wardens.getFirst();
            h.assertTrue(warden.canTargetEntity(f.target) && !warden.canTargetEntity(p), "Warden target lock was not isolated");
            h.assertTrue(DomainSkills.gardenCooldown(p) >= 11990 && DomainSkills.gardenCooldown(p) <= 12000, "Garden cooldown was not based on activation");
            h.assertTrue(!p.hurt(p.damageSources().sonicBoom(warden), 10), "Warden attacked an unauthorized entity");
            h.assertTrue(p.getHealth() < hp, "Domain poison did not start on the caster");
            h.assertTrue(h.getBlockState(new BlockPos(3, 1, 3)).is(Blocks.CHEST), "Garden touched a real block");
        });
        f.after(35, () -> {
            var wardens = h.getLevel().getEntitiesOfClass(Warden.class, p.getBoundingBox().inflate(15), DomainSkills::isGardenWarden);
            h.assertTrue(wardens.size() == 1 && wardens.getFirst().hasPose(net.minecraft.world.entity.Pose.ROARING),
                    "Garden bypassed the native Warden roar");
        });
        f.after(150, () -> { try {
            var wardens = h.getLevel().getEntitiesOfClass(Warden.class, p.getBoundingBox().inflate(15), DomainSkills::isGardenWarden);
            h.assertTrue(wardens.size() == 1 && f.target.getHealth() < 250, "Warden did not actually fight its locked target");
            var warden = wardens.getFirst();
            f.target.invulnerableTime = 0;
            f.target.hurt(p.damageSources().genericKill(), 1000);
            h.assertTrue(!f.target.isAlive() && warden.isRemoved() && !DomainSkills.hidden(p), "Garden did not clean up on target death");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "next_garden_deadline", timeoutTicks = 205)
    public static void unfinishedGardenRollsBackAtOriginalTimeStopDeadline(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var p = f.player;
        int x = p.chunkPosition().x, z = p.chunkPosition().z;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) h.getLevel().getChunk(x + dx, z + dz);
        f.startTimeStop();
        f.after(177, () -> {
            pair(p, DerivedSkillInputPayload.BACK);
            h.assertTrue(DomainSkills.isCasting(p), "Late but valid source did not begin the build");
        });
        f.after(183, () -> { try {
            h.assertTrue(!DomainSkills.isCasting(p) && !DomainSkills.hidden(p) && !TimeStopManager.isOwnerActive(p),
                    "Incomplete Garden stretched time stop or left caster state");
            h.assertTrue(DomainSkills.gardenCooldown(p) == 0
                    && h.getLevel().getEntitiesOfClass(Warden.class, p.getBoundingBox().inflate(15), DomainSkills::isGardenWarden).isEmpty(),
                    "Incomplete Garden charged cooldown or spawned a Warden");
            h.succeed();
        } finally { f.close(); } });
    }
    private NextSkillGameTests() {}
}
