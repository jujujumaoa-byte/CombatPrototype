package dev.combatprototype.gametest;

import dev.combatprototype.attack.KnockbackWallCollision;
import dev.combatprototype.attack.SwordSlashHandler;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.charge.SlashCooldown;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.BuiltinDefenseEffects;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.MicroDodgeManager;
import dev.combatprototype.defense.ParryEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.defense.PhaseDashManager;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.finisher.FinisherManager;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.ChargeStatePayload;
import dev.combatprototype.network.FinisherInputPayload;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.network.PhaseDashInputPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Final-only tests using the actual packaged NeoForge handlers, hurt pipeline and collision shapes. */
@GameTestHolder("combatprototype_v10") @PrefixGameTestTemplate(false)
public final class V10FinalGameTests {
    private static final String ARENA = "stage_two_arena";

    private static void near(GameTestHelper h, double actual, double expected, String message) {
        StageEightPunchGameTests.near(h, actual, expected, message);
    }
    private static void charge(ServerPlayer player, long token, byte edge) {
        ChargeManager.handle(player, new ChargeInputPayload(token, edge, -1));
    }
    private static void keepHeld(GameTestHelper h, ServerPlayer player, long token, int until) {
        for (int t = 10; t < until; t += 10) h.runAfterDelay(t, () -> charge(player, token, ChargeInputPayload.KEEP_ALIVE));
    }
    private static void sword(ServerPlayer player) { player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD)); }
    private static void chargeTick(ServerPlayer player) { NeoForge.EVENT_BUS.post(new PlayerTickEvent.Pre(player)); }
    private static void beginDefense(ServerPlayer player) {
        ParryManager.handle(player, new ParryInputPayload(1, ParryInputPayload.PRESS, ParryManager.clock(player)));
    }
    private static void triggerDefense(ServerPlayer player) {
        // Production registers the same provider for players on the live player list.
        // An isolated test actor is not on that list, so bind it for the actual hurt attempt.
        var id = ResourceLocation.parse("combatprototype:test/v10/" + player.getUUID());
        ParryEffects.register(id, new ParryEffects.Provider() {
            @Override public boolean supports(ServerPlayer p, ParryOutcome outcome) { return player == p; }
            @Override public ParryEffects.RunningEffect start(ServerPlayer p, ParryOutcome outcome) {
                return BuiltinDefenseEffects.activate(p, outcome);
            }
        });
        try {
            player.invulnerableTime = 0;
            player.hurt(player.damageSources().magic(), 4);
        } finally { ParryEffects.unregister(id); }
    }
    private static void phase(GameTestHelper h, ServerPlayer player, Runnable action) {
        beginDefense(player);
        h.runAfterDelay(3, () -> {
            triggerDefense(player);
            h.assertTrue(EvasiveEffects.isPhased(player), "The real three-tick parry did not activate phase");
            action.run();
        });
    }
    private static void dash(ServerPlayer player, long token, byte action) {
        PhaseDashManager.handle(player, new PhaseDashInputPayload(token, action, 0, ParryManager.clock(player)));
    }
    private static void doubleDash(ServerPlayer player, long first) {
        dash(player, first, PhaseDashInputPayload.PRESS);
        dash(player, first, PhaseDashInputPayload.RELEASE);
        dash(player, first + 1, PhaseDashInputPayload.PRESS);
    }
    private static void finisher(ServerPlayer player, long token, byte action) {
        FinisherManager.handle(player, new FinisherInputPayload(token, action, 0, ParryManager.clock(player)));
    }
    private static List<ChargeStatePayload> chargeAcks(ServerPlayer player) {
        List<ChargeStatePayload> acks = new ArrayList<>();
        new ServerGamePacketListenerImpl(player.server, new Connection(PacketFlow.SERVERBOUND), player,
                CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof ChargeStatePayload charge)
                    acks.add(charge);
            }
            @Override public void send(Packet<?> packet, PacketSendListener listener) { send(packet); }
        };
        return acks;
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void chargeSpeedMultipliesOtherModifiersAndRemovesOnlyItsOwn(GameTestHelper h) {
        try (var f = new StageEightPunchGameTests.Fixture(h)) {
            var speed = f.player.getAttribute(Attributes.MOVEMENT_SPEED);
            speed.addTransientModifier(new AttributeModifier(ResourceLocation.parse("combatprototype:test_speed"), .25,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            double base = speed.getValue();
            charge(f.player, 1, ChargeInputPayload.START);
            near(h, speed.getValue(), base * .90, "Punch charge movement");
            charge(f.player, 1, ChargeInputPayload.CANCEL);
            near(h, speed.getValue(), base, "Punch cancellation left a modifier");
            sword(f.player);
            charge(f.player, 2, ChargeInputPayload.START);
            near(h, speed.getValue(), base * .40, "Sword charge movement");
            f.player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            chargeTick(f.player);
            near(h, speed.getValue(), base, "Weapon swap left a modifier");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "v10_accelerated_punch", timeoutTicks = 90)
    public static void absorptionHitFillsPunchAndReleaseAtFiftyNineStillFlashesOnce(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var player = f.player;
        var a = f.mob(-1, 0, 2); var b = f.mob(1, 0, 2.5); var attacker = f.mob(3, 0, -2);
        var acks = chargeAcks(player);
        player.setHealth(40);
        player.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(10);
        player.setAbsorptionAmount(7);
        f.cooldown();
        charge(player, 1, ChargeInputPayload.START);
        keepHeld(h, player, 1, 59);
        h.runAfterDelay(54, () -> {
            int before = acks.size();
            Consumer<LivingIncomingDamageEvent> cancel = e -> { if (e.getEntity() == player) e.setCanceled(true); };
            NeoForge.EVENT_BUS.addListener(cancel);
            try {
                h.assertTrue(!player.hurt(player.damageSources().mobAttack(attacker), 2), "Vetoed hit was accepted");
            } finally { NeoForge.EVENT_BUS.unregister(cancel); }
            player.invulnerableTime = 0;
            player.hurt(player.damageSources().onFire(), 1);
            h.assertTrue(acks.size() == before, "Canceled or burning hit granted punch charge");
            player.setAbsorptionAmount(7);
        });
        h.runAfterDelay(55, () -> {
            player.invulnerableTime = 0;
            player.hurt(player.damageSources().mobAttack(attacker), 4);
            near(h, player.getHealth(), 40, "Expected absorption-only hit");
            near(h, player.getAbsorptionAmount(), 3, "Absorption was not spent");
            near(h, acks.getLast().ticks(), 60, "One effective hit did not cap progress");
        });
        h.runAfterDelay(59, () -> {
            charge(player, 1, ChargeInputPayload.RELEASE);
            charge(player, 1, ChargeInputPayload.RELEASE);
        });
        h.runAfterDelay(64, () -> {
            try {
                near(h, a.getHealth(), 85, "Accelerated black flash first victim");
                near(h, b.getHealth(), 85, "Accelerated black flash second victim");
                near(h, player.getHealth(), 45, "Black flash group reward repeated or missing");
                near(h, ParryManager.timeline(player).cooldownRemaining(ParryManager.clock(player)), 186, "Black flash changed the shared cooldown");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, batch = "v10_sword_setback", timeoutTicks = 130)
    public static void swordSetbacksUseFinalDamageAndStopAtZero(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var player = f.player;
        var attacker = f.mob(3, 0, -2);
        var acks = chargeAcks(player);
        sword(player);
        charge(player, 1, ChargeInputPayload.START);
        keepHeld(h, player, 1, 100);
        h.runAfterDelay(100, () -> {
            try {
                for (int expected : new int[]{60, 20, 0}) {
                    player.invulnerableTime = 0;
                    h.assertTrue(player.hurt(player.damageSources().mobAttack(attacker), 4), "Independent hit was not accepted");
                    near(h, acks.getLast().ticks(), expected, "Sword setback");
                }
                charge(player, 1, ChargeInputPayload.CANCEL);
                near(h, SlashCooldown.remaining(player), 0, "Canceled charge created a slash cooldown");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, batch = "v10_hold_cooldown", timeoutTicks = 400)
    public static void holdDeadlineReleasesOnceAndCooldownPreservesOrdinarySword(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var player = f.player;
        var first = f.mob(0, 0, 2); var attacker = f.mob(3, 0, -2);
        var acks = chargeAcks(player);
        sword(player);
        charge(player, 1, ChargeInputPayload.START);
        keepHeld(h, player, 1, 180);
        h.runAfterDelay(120, () -> {
            // Pick a tick where the periodic ACK is due or advance via the effective-hit route.
            int before = acks.size();
            player.invulnerableTime = 0;
            player.hurt(player.damageSources().mobAttack(attacker), 4);
            h.assertTrue(acks.size() == before, "A full sword charge retreated after a direct hit");
            near(h, first.getHealth(), 100, "Sword released on entering its hold");
        });
        h.runAfterDelay(179, () -> {
            chargeTick(player);
            h.assertTrue(ChargeManager.isCharging(player), "Hold expired a tick early");
            near(h, first.getHealth(), 100, "Sword released before 60 hold ticks");
        });
        h.runAfterDelay(180, () -> {
            chargeTick(player);
            charge(player, 1, ChargeInputPayload.RELEASE);
            near(h, first.getHealth(), 100, "Automatic slash bypassed windup");
            near(h, SlashCooldown.remaining(player), 0, "Independent cooldown began at windup");
            h.assertTrue(!ChargeManager.isCharging(player), "Automatic slash did not consume the charge");
        });
        h.runAfterDelay(187, () -> {
            near(h, first.getHealth(), 40, "Automatic/manual race duplicated or lost the slash");
            near(h, SlashCooldown.remaining(player), 199, "Independent cooldown started at wrong tick");
            h.assertTrue(!SwordSlashHandler.start(player, 88), "Automatic slash was reentrant");
            first.discard();
        });
        h.runAfterDelay(205, () -> {
            for (int i = 0; i < 25; i++) player.doTick();
            player.setPos(f.at); player.setOnGround(true); player.setDeltaMovement(Vec3.ZERO);
            var left = f.mob(-1, 0, 2); var right = f.mob(1, 0, 3.9); var beyond = f.mob(0, 0, 4.9);
            var speed = player.getAttributeValue(Attributes.MOVEMENT_SPEED);
            charge(player, 2, ChargeInputPayload.START); // Even if the client's cooldown ACK was late.
            h.assertTrue(!ChargeManager.isCharging(player) && acks.getLast().swordTap(), "Cooldown captured an actual charge");
            near(h, player.getAttributeValue(Attributes.MOVEMENT_SPEED), speed, "Ordinary cooldown press slowed movement");
            charge(player, 2, ChargeInputPayload.RELEASE);
            h.runAfterDelay(7, () -> {
                near(h, left.getHealth(), 94, "Cooldown disabled native sword damage");
                near(h, right.getHealth(), 94, "Cooldown disabled 4-block ordinary group");
                near(h, beyond.getHealth(), 100, "Ordinary cooldown swing gained slash range");
            });
        });
        h.runAfterDelay(385, () -> {
            near(h, SlashCooldown.remaining(player), 1, "Cooldown expired before 200 ticks");
            charge(player, 3, ChargeInputPayload.START);
        });
        h.runAfterDelay(386, () -> {
            chargeTick(player);
            near(h, SlashCooldown.remaining(player), 0, "Cooldown did not expire at 200 ticks");
            h.assertTrue(!ChargeManager.isCharging(player), "Press held across cooldown became a stored charge");
            charge(player, 3, ChargeInputPayload.RELEASE);
        });
        h.runAfterDelay(393, () -> {
            try {
                near(h, SlashCooldown.remaining(player), 0, "Ordinary release restarted cooldown");
                charge(player, 4, ChargeInputPayload.START);
                h.assertTrue(ChargeManager.isCharging(player), "Fresh press after cooldown was refused");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, batch = "v10_stop_edge", timeoutTicks = 210)
    public static void naturalTimeStopDeadlineDoesNotLoseOrExtendQueuedSlash(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var player = f.player;
        var target = f.mob(0, 0, 3);
        sword(player);
        beginDefense(player);
        triggerDefense(player);
        h.assertTrue(TimeStopManager.isOwnerActive(player), "Real time stop did not start");
        charge(player, 1, ChargeInputPayload.START);
        keepHeld(h, player, 1, 180);
        h.runAfterDelay(179, () -> h.assertTrue(TimeStopManager.isOwnerActive(player), "Time stop ended early"));
        h.runAfterDelay(180, () -> {
            chargeTick(player);
            charge(player, 1, ChargeInputPayload.RELEASE);
            near(h, target.getHealth(), 100, "Queued slash damaged before its windup");
            near(h, SlashCooldown.remaining(player), 0, "Queued slash started cooldown before execution");
        });
        h.runAfterDelay(181, () -> h.assertTrue(!TimeStopManager.isOwnerActive(player), "Slash extended natural time stop"));
        h.runAfterDelay(187, () -> {
            try {
                near(h, target.getHealth(), 40, "Slash was lost or doubled on the shared deadline");
                near(h, SlashCooldown.remaining(player), 199, "Deadline did not start one slash cooldown");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, batch = "v10_dash_group", timeoutTicks = 25)
    public static void dashRequiresReleaseEndsPhaseAtFirstStepThenStopsAtFirstBody(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var player = f.player;
        var first = f.mob(0, 0, 4.9); var side = f.mob(1.1, 0, 6); var far = f.mob(0, 0, 8.9);
        var attacker = f.mob(3, 0, -1);
        double contact = first.getBoundingBox().minZ - player.getBoundingBox().maxZ;
        int[] impulses = {0};
        Consumer<LivingKnockBackEvent> count = e -> { if (e.getEntity() == first || e.getEntity() == side) impulses[0]++; };
        NeoForge.EVENT_BUS.addListener(count);
        phase(h, player, () -> {
            dash(player, 1, PhaseDashInputPayload.PRESS);
            dash(player, 2, PhaseDashInputPayload.PRESS);
            h.assertTrue(EvasiveEffects.isPhased(player) && !PhaseDashManager.isActorActive(player), "Two presses without release started a dash");
            near(h, player.getZ(), f.at.z, "First press or repeat moved the player");
            dash(player, 1, PhaseDashInputPayload.RELEASE);
            dash(player, 3, PhaseDashInputPayload.PRESS);
            h.assertTrue(!EvasiveEffects.isPhased(player) && PhaseDashManager.isActorActive(player), "First segment kept phase immunity");
            near(h, player.getZ() - f.at.z, 2, "Dash did not move in bounded steps");
            near(h, ParryManager.timeline(player).cooldownRemaining(ParryManager.clock(player)), 300, "Phase success cooldown did not start on step one");
            player.invulnerableTime = 0;
            h.assertTrue(player.hurt(player.damageSources().mobAttack(attacker), 3), "Dash still granted invulnerability");
            near(h, player.getHealth(), 97, "In-flight damage did not settle");
            ParryManager.handle(player, new ParryInputPayload(2, ParryInputPayload.COOLDOWN_PRESS, ParryManager.clock(player), 0, 1, 0));
            near(h, MicroDodgeManager.protectionRemaining(player), 0, "Dash allowed a simultaneous micro dodge");
            charge(player, 1, ChargeInputPayload.START);
            charge(player, 1, ChargeInputPayload.RELEASE);
            near(h, first.getHealth(), 100, "Ordinary attack leaked through the dash lock");
            h.runAfterDelay(4, () -> {
                try {
                    h.assertTrue(!PhaseDashManager.isActorActive(player), "Dash did not finish after contact");
                    near(h, player.getZ() - f.at.z, contact, "Stopped past or short of the first body's face");
                    near(h, first.getHealth(), 85, "First body did not receive 15");
                    near(h, side.getHealth(), 85, "No 3-by-3-by-3 group at the stopping point");
                    near(h, far.getHealth(), 100, "Damage was applied along the full path");
                    h.assertTrue(impulses[0] == 2 && !KnockbackWallCollision.isTracked(first) && !StunManager.isStunned(first),
                            "Dash applied a duplicate impulse, wall bonus or unsolicited stun");
                    doubleDash(player, 4);
                    near(h, first.getHealth(), 85, "A replay used the consumed phase");
                    h.succeed();
                } finally { NeoForge.EVENT_BUS.unregister(count); f.close(); }
            });
        });
    }

    @GameTest(template = ARENA, batch = "v10_dash_wall", timeoutTicks = 20)
    public static void aFlushWallPreservesPhaseAndANearWallStopsBeforeEnemy(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var player = f.player;
        for (int y = 1; y < 4; y++) h.getLevel().setBlockAndUpdate(h.absolutePos(new BlockPos(8, y, 5)), Blocks.STONE.defaultBlockState());
        var enemy = f.mob(0, 0, 3.5);
        double wall = h.absoluteVec(new Vec3(8.5, 1, 5)).z;
        phase(h, player, () -> {
            try {
                player.setPos(f.at.x, f.at.y, wall - player.getBbWidth() / 2.0);
                doubleDash(player, 1);
                h.assertTrue(EvasiveEffects.isPhased(player), "A dash with no effective movement consumed phase");
                player.setPos(f.at);
                doubleDash(player, 3);
                h.assertTrue(!EvasiveEffects.isPhased(player) && !PhaseDashManager.isActorActive(player), "Wall did not stop the actual dash");
                near(h, player.getBoundingBox().maxZ, wall, "Dash penetrated or missed the wall boundary");
                near(h, enemy.getHealth(), 100, "Dash punched an enemy behind the wall");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, batch = "v10_dash_max", timeoutTicks = 20)
    public static void emptyDashReachesTenWithoutHittingAnOffPathEnemy(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var enemy = f.mob(1.2, 0, 11.5);
        phase(h, f.player, () -> {
            doubleDash(f.player, 1);
            h.runAfterDelay(6, () -> {
                try {
                    near(h, f.player.getZ() - f.at.z, 10, "Empty dash distance");
                    near(h, enemy.getHealth(), 100, "A miss still produced an area hit");
                    h.assertTrue(!PhaseDashManager.isActorActive(f.player), "Empty dash did not restore input");
                    h.succeed();
                } finally { f.close(); }
            });
        });
    }

    @GameTest(template = ARENA, batch = "v10_finisher_boundary", timeoutTicks = 80)
    public static void finisherAcceptsReleasedBackKeyAtTwentyWithoutChangingSettlement(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var target = f.mob(0, 0, 2);
        target.setYRot(180);
        sword(f.player);
        phase(h, f.player, () -> {
            finisher(f.player, 1, FinisherInputPayload.PRESS);
            finisher(f.player, 2, FinisherInputPayload.PRESS);
            h.assertTrue(!FinisherManager.isActorActive(f.player), "Repeated back press without release began a finisher");
            finisher(f.player, 1, FinisherInputPayload.RELEASE);
            h.runAfterDelay(20, () -> {
                finisher(f.player, 3, FinisherInputPayload.PRESS);
                h.assertTrue(FinisherManager.isActorActive(f.player), "Released second press at 20 ticks did not start a finisher");
                h.runAfterDelay(37, () -> {
                    try { near(h, target.getHealth(), 52, "Original single 8×6 finisher settlement"); h.succeed(); }
                    finally { f.close(); }
                });
            });
        });
    }
    private V10FinalGameTests() {}
}
