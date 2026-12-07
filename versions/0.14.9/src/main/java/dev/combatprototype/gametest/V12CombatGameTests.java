package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.attack.BlackFlashReward;
import dev.combatprototype.attack.PunchHandler;
import dev.combatprototype.attack.SwordSlashHandler;
import dev.combatprototype.charge.SlashCooldown;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.defense.MicroDodgeManager;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryTimeline;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.defense.PerfectDodgeManager;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.ParryInputPayload;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class V12CombatGameTests {
    private static final String ARENA = "stage_two_arena";

    private static void input(ServerPlayer player, long token, byte action) {
        ChargeManager.handle(player, new ChargeInputPayload(token, action, -1));
    }

    private static void use(ServerPlayer player, long token, byte action) {
        ParryManager.handle(player, new ParryInputPayload(token, action, ParryManager.clock(player), 0, 1, 0));
    }

    private static int mainCd(ServerPlayer player) {
        return ParryManager.timeline(player).cooldownRemaining(ParryManager.clock(player));
    }

    private static void near(GameTestHelper h, double actual, double expected, String message) {
        StageEightPunchGameTests.near(h, actual, expected, message);
    }

    @GameTest(template = ARENA, timeoutTicks = 30)
    public static void v12FistWindupRejectsNativeSwingSlotMovementAndRightDuringLastTwoTicks(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var p = f.player;
        var target = f.mob(0, 0, 2);
        p.getInventory().setItem(1, new ItemStack(Items.IRON_SWORD));
        double speed = p.getAttributeValue(Attributes.MOVEMENT_SPEED);
        h.getLevel().addNewPlayer(p);
        p.connection.resetPosition();
        input(p, 1, ChargeInputPayload.START);
        input(p, 1, ChargeInputPayload.RELEASE);
        p.connection.handleInteract(ServerboundInteractPacket.createAttackPacket(target, false));
        near(h, target.getHealth(), 100, "A native swing bypassed the fist windup");
        near(h, p.getAttributeValue(Attributes.MOVEMENT_SPEED), speed * 0.5, "Wrong fist windup speed");
        h.assertTrue(AttackWindup.pending(p) && !AttackWindup.committed(p) && mainCd(p) == 0, "Windup began in the wrong phase");
        h.runAfterDelay(1, () -> h.assertTrue(!AttackWindup.committed(p), "Fist locked on Tick 1"));
        h.runAfterDelay(2, () -> {
            h.assertTrue(AttackWindup.committed(p), "Fist did not commit on Tick 2");
            p.connection.handleSetCarriedItem(new ServerboundSetCarriedItemPacket(1));
            h.assertTrue(p.getInventory().selected == 0 && p.getMainHandItem().isEmpty(), "Locked slot was changed");
            var at = p.position();
            p.connection.handleMovePlayer(new ServerboundMovePlayerPacket.PosRot(at.x + 0.4, at.y + 0.3, at.z, 20, 0, true));
            near(h, p.position().distanceTo(at), 0, "Committed movement packet changed the position");
            near(h, p.getYRot(), 20, "Committed phase prevented free look");
            use(p, 1, ParryInputPayload.PRESS);
            input(p, 1, ChargeInputPayload.CANCEL);
            input(p, 2, ChargeInputPayload.START);
            input(p, 2, ChargeInputPayload.RELEASE);
            h.assertTrue(AttackWindup.committed(p) && ParryManager.timeline(p).state() == ParryTimeline.State.IDLE,
                    "Committed right/cancel/repeated attack disturbed the reserved swing");
        });
        h.runAfterDelay(3, () -> near(h, target.getHealth(), 100, "Fist damaged a target before Tick 4"));
        h.runAfterDelay(5, () -> {
            try {
                near(h, target.getHealth(), 99, "Fist did not resolve once on Tick 4");
                near(h, mainCd(p), 19, "The attack floor started at the wrong tick");
                near(h, p.getAttributeValue(Attributes.MOVEMENT_SPEED), speed, "Fist speed modifier leaked");
                use(p, 1, ParryInputPayload.PRESS);
                h.assertTrue(!AttackWindup.pending(p) && MicroDodgeManager.cooldownRemaining(p) == 0, "Locked right edge was replayable");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, timeoutTicks = 30)
    public static void v12SwordSlotCancelAndAnExecutedMissUseDifferentCooldownPaths(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var p = f.player;
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        p.getInventory().setItem(1, new ItemStack(Items.IRON_PICKAXE));
        double speed = p.getAttributeValue(Attributes.MOVEMENT_SPEED);
        input(p, 1, ChargeInputPayload.START);
        input(p, 1, ChargeInputPayload.RELEASE);
        h.runAfterDelay(3, () -> {
            near(h, p.getAttributeValue(Attributes.MOVEMENT_SPEED), speed * 0.5, "Wrong ordinary sword windup speed");
            h.assertTrue(!AttackWindup.committed(p), "Sword locked before Tick 4");
            p.connection.handleSetCarriedItem(new ServerboundSetCarriedItemPacket(1));
            h.assertTrue(!AttackWindup.pending(p) && mainCd(p) == 0, "Slot cancel imposed an attack floor");
            near(h, p.getAttributeValue(Attributes.MOVEMENT_SPEED), speed, "Slot cancel retained the slowdown");
            p.connection.handleSetCarriedItem(new ServerboundSetCarriedItemPacket(0));
            input(p, 2, ChargeInputPayload.START);
            input(p, 2, ChargeInputPayload.RELEASE);
        });
        h.runAfterDelay(7, () -> h.assertTrue(AttackWindup.committed(p) && mainCd(p) == 0, "Sword did not lock on Tick 4"));
        h.runAfterDelay(10, () -> {
            try {
                h.assertTrue(!AttackWindup.pending(p) && mainCd(p) == 19, "A sword miss did not impose the floor on Tick 6");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, timeoutTicks = 85)
    public static void v12BlackFlashReleaseKeepsItsWindowAndExistingMainCooldown(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var p = f.player;
        p.setHealth(5);
        f.cooldown();
        var first = f.mob(0, 0, 2);
        input(p, 1, ChargeInputPayload.START);
        h.runAfterDelay(40, () -> input(p, 1, ChargeInputPayload.KEEP_ALIVE));
        h.runAfterDelay(60, () -> {
            input(p, 1, ChargeInputPayload.RELEASE);
            input(p, 1, ChargeInputPayload.RELEASE);
            near(h, first.getHealth(), 100, "Black flash hit before its windup");
            near(h, p.getHealth(), 5, "Black flash healed at release");
        });
        h.runAfterDelay(63, () -> near(h, first.getHealth(), 100, "Black flash hit before Tick 4"));
        h.runAfterDelay(65, () -> {
            try {
                near(h, first.getHealth(), 85, "Black flash window was resampled at attack execution");
                near(h, p.getHealth(), 10, "Black flash heal differs from 5 HP");
                near(h, mainCd(p), 185, "Black flash changed a longer main CD");
                near(h, BlackFlashReward.remaining(p), BlackFlashReward.duration()-1, "Black flash buff did not begin at the actual hit");
                first.discard();
                var second = f.mob(0, 0, 2);
                PunchHandler.punch(p);
                near(h, second.getHealth(), dev.combatprototype.config.TrialProfiles.singleBlackFollowup() ? 80 : 85,
                        "Later ordinary heavy punch must use the selected follow-up multiplier once");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, timeoutTicks = 440)
    public static void v12PerfectDodgeBlocksDuringIndependentCooldownThenRearmsAtFourHundred(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var p = f.player;
        var enemy = f.mob(2, 0, -2);
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        h.assertTrue(SwordSlashHandler.start(p, 90), "Slash cooldown fixture did not start");
        ParryManager.attackExecuted(p);
        use(p, 1, ParryInputPayload.COOLDOWN_PRESS);
        h.assertTrue(mainCd(p) == 20 && PerfectDodgeManager.cooldownRemaining(p) == 0, "Moving alone gave a reward");
        p.hurt(p.damageSources().mobAttack(enemy), 4);
        p.hurt(p.damageSources().mobAttack(enemy), 6);
        h.assertTrue(mainCd(p) == 0 && PerfectCounterattack.remaining(p) == 70
                && PerfectDodgeManager.cooldownRemaining(p) == 400 && MicroDodgeManager.cooldownRemaining(p) == 40,
                "Confirmed perfect dodge did not settle once");
        h.assertTrue(SlashCooldown.remaining(p) == 200, "Perfect dodge cleared the independent slash cooldown");
        h.runAfterDelay(40, () -> {
            ParryManager.attackExecuted(p);
            use(p, 2, ParryInputPayload.COOLDOWN_PRESS);
            h.assertTrue(!p.hurt(p.damageSources().mobAttack(enemy), 5) && MicroDodgeManager.protectionRemaining(p) == 2,
                    "Independent perfect cooldown disabled ordinary micro protection");
            h.assertTrue(mainCd(p) == 20 && PerfectCounterattack.remaining(p) == 30
                    && PerfectDodgeManager.cooldownRemaining(p) == 360, "Blocked perfect dodge refreshed its reward");
        });
        h.runAfterDelay(400, () -> {
            try {
                ParryManager.attackExecuted(p);
                use(p, 3, ParryInputPayload.COOLDOWN_PRESS);
                p.hurt(p.damageSources().mobAttack(enemy), 5);
                h.assertTrue(mainCd(p) == 0 && PerfectCounterattack.remaining(p) == 70
                        && PerfectDodgeManager.cooldownRemaining(p) == 400, "Perfect dodge did not rearm exactly at Tick 400");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, timeoutTicks = 30)
    public static void v12RightCancelsBeforeCommitAndDimensionCleanupAbortsCommittedAttack(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var p = f.player;
        var target = f.mob(0, 0, 2);
        double speed = p.getAttributeValue(Attributes.MOVEMENT_SPEED);
        input(p, 1, ChargeInputPayload.START);
        input(p, 1, ChargeInputPayload.RELEASE);
        h.runAfterDelay(1, () -> {
            p.jumpFromGround();
            h.assertTrue(p.getDeltaMovement().y > 0 && AttackWindup.pending(p), "A cancelable windup rejected a jump");
            use(p, 1, ParryInputPayload.PRESS);
            h.assertTrue(!AttackWindup.pending(p) && ParryManager.timeline(p).state() == ParryTimeline.State.WINDOW,
                    "Cancelable right press did not open exactly one defense window");
            use(p, 1, ParryInputPayload.CANCEL);
        });
        h.runAfterDelay(5, () -> {
            near(h, target.getHealth(), 100, "Right-canceled attack still executed");
            near(h, mainCd(p), 0, "Right-canceled attack started a cooldown");
            input(p, 2, ChargeInputPayload.START);
            input(p, 2, ChargeInputPayload.RELEASE);
        });
        h.runAfterDelay(7, () -> {
            h.assertTrue(AttackWindup.committed(p), "Lifecycle fixture did not reach its locked phase");
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerChangedDimensionEvent(p, Level.OVERWORLD, Level.NETHER));
            h.assertTrue(!AttackWindup.pending(p), "Dimension cleanup retained a committed attack");
            near(h, p.getAttributeValue(Attributes.MOVEMENT_SPEED), speed, "Dimension cleanup leaked a speed modifier");
        });
        h.runAfterDelay(10, () -> {
            try {
                near(h, target.getHealth(), 100, "A dimension-aborted attack hit");
                near(h, mainCd(p), 0, "A dimension-aborted attack added a cooldown");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void v12BlackFlashWhiffHasNoHealBuffOrCooldownChange(GameTestHelper h) {
        try (var f = new StageEightPunchGameTests.Fixture(h)) {
            f.player.setHealth(5);
            f.cooldown();
            f.flash();
            near(h, f.player.getHealth(), 5, "A whiff healed");
            h.assertTrue(BlackFlashReward.remaining(f.player) == 0 && mainCd(f.player) == 250,
                    "A whiff changed the buff or shared cooldown");
            h.succeed();
        }
    }

    private V12CombatGameTests() {}
}
