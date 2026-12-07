package dev.combatprototype.gametest;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.ChargedAttackReleasedEvent;
import dev.combatprototype.attack.KnockbackWallCollision;
import dev.combatprototype.attack.SwordSlashHandler;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.state.ChargeKind;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real production release/ray/hurt paths. Does not claim native mouse or charge-duration coverage. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageSevenTargetGameTests {
    @GameTest(template = "stage_two_arena", timeoutTicks = 20)
    public static void wardenAttackMatrix(GameTestHelper h) { matrix(h, EntityType.WARDEN, false); }
    @GameTest(template = "stage_two_arena", timeoutTicks = 20)
    public static void ironGolemAttackMatrix(GameTestHelper h) { matrix(h, EntityType.IRON_GOLEM, false); }
    @GameTest(template = "stage_two_arena", timeoutTicks = 20)
    public static void zombieAttackMatrix(GameTestHelper h) { matrix(h, EntityType.ZOMBIE, false); }
    @GameTest(template = "stage_two_arena", timeoutTicks = 20)
    public static void highHealthZombieAttackMatrix(GameTestHelper h) { matrix(h, EntityType.ZOMBIE, true); }

    @GameTest(template = "stage_two_arena", timeoutTicks = 260)
    public static void wardenFullChargePunch(GameTestHelper h) { fullCharge(h, EntityType.WARDEN, false); }
    @GameTest(template = "stage_two_arena", timeoutTicks = 260)
    public static void wardenFullChargeSword(GameTestHelper h) { fullCharge(h, EntityType.WARDEN, true); }
    @GameTest(template = "stage_two_arena", timeoutTicks = 260)
    public static void golemFullChargePunch(GameTestHelper h) { fullCharge(h, EntityType.IRON_GOLEM, false); }
    @GameTest(template = "stage_two_arena", timeoutTicks = 260)
    public static void golemFullChargeSword(GameTestHelper h) { fullCharge(h, EntityType.IRON_GOLEM, true); }

    private static void fullCharge(GameTestHelper h, EntityType<? extends Mob> type, boolean sword) {
        ServerPlayer p = FakePlayerFactory.get(h.getLevel(), new GameProfile(UUID.randomUUID(), "ChargeMatrix"));
        Vec3 at = h.absoluteVec(new Vec3(8.5, 1, 4.5));
        p.moveTo(at.x, at.y, at.z, 0, 0); p.setGameMode(GameType.SURVIVAL);
        p.setItemSlot(EquipmentSlot.MAINHAND, sword ? new ItemStack(Items.IRON_SWORD) : ItemStack.EMPTY);
        Mob target = type.create(h.getLevel());
        target.setNoAi(true); target.setNoGravity(true); target.setPersistenceRequired();
        target.moveTo(at.x, at.y, at.z + 2.5, 0, 0);
        h.getLevel().addFreshEntity(target);
        int ticks = ChargeManager.threshold(sword ? ChargeKind.SWORD : ChargeKind.PUNCH);
        float before = target.getHealth();
        ChargeManager.handle(p, new ChargeInputPayload(1, ChargeInputPayload.START, -1));
        h.assertTrue(ChargeManager.isCharging(p), "Full charge did not start");
        for (int t = 10; t < ticks; t += 10)
            h.runAfterDelay(t, () -> ChargeManager.handle(p, new ChargeInputPayload(1, ChargeInputPayload.KEEP_ALIVE, -1)));
        h.runAfterDelay(ticks, () -> {
            h.assertTrue(ChargeManager.isCharging(p), "Charge was unexpectedly cancelled while holding");
            ChargeManager.handle(p, new ChargeInputPayload(1, ChargeInputPayload.RELEASE, target.getId()));
        });
        h.runAfterDelay(ticks + (sword ? 7 : 5), () -> {
            try {
                float expected = (float) Math.max(0, before - (sword ? CombatConfig.SLASH_HEALTH_LOSS.get() + 1
                        : CombatConfig.PUNCH_DAMAGE.get() * (CombatConfig.BLACK_FLASH_ENABLED.get() ? CombatConfig.BLACK_FLASH_MULTIPLIER.get() : 1)));
                LogUtils.getLogger().info("[target-full-charge] type={} sword={} ticks={} before={} after={} stun={}", type, sword, ticks, before, target.getHealth(), StunManager.remainingTicks(target));
                h.assertTrue(Math.abs(target.getHealth() - expected) < 0.001, "Full input damage mismatch: " + before + "->" + target.getHealth());
                if (sword && target.isAlive()) h.assertTrue(StunManager.remainingTicks(target) == CombatConfig.SLASH_STUN_TICKS.get() - 1, "Surviving slash target did not receive stun");
                h.succeed();
            } finally {
                StunManager.cancel(target); KnockbackWallCollision.clear(target); target.discard();
                SwordSlashHandler.cancel(p); ChargeManager.cancel(p);
                NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(p));
            }
        });
    }

    private static void matrix(GameTestHelper h, EntityType<? extends Mob> type, boolean highHealth) {
        Vec3 at = h.absoluteVec(new Vec3(8.5, 1, 4.5));
        // Each distance uses a fresh player. The first successful slash owns a real independent cooldown.
        for (double distance : new double[] {0.5, 2.5}) {
            ServerPlayer player = FakePlayerFactory.get(h.getLevel(), new GameProfile(UUID.randomUUID(), "TargetMatrix"));
            player.moveTo(at.x, at.y, at.z, 0, 0);
            player.setGameMode(GameType.SURVIVAL);
            player.setShiftKeyDown(false);
            try {
                for (int action = 0; action < 4; action++) {
                    Mob target = type.create(h.getLevel());
                    h.assertTrue(target != null, "Target creation failed");
                    target.setNoAi(true); target.setNoGravity(true); target.setPersistenceRequired();
                    if (highHealth) target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(500);
                    // Make the ordinary 1-point component deterministic for this reach/target matrix.
                    if (action == 3) target.getAttribute(Attributes.ARMOR).setBaseValue(0);
                    target.setHealth(target.getMaxHealth());
                    target.moveTo(at.x, at.y, at.z + distance, 0, 0);
                    h.getLevel().addFreshEntity(target);
                    player.setItemSlot(EquipmentSlot.MAINHAND, action == 1 || action == 3 ? new ItemStack(Items.IRON_SWORD) : ItemStack.EMPTY);
                    float before = target.getHealth();
                    double resistance = target.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE);
                    try {
                        if (action < 2) {
                            ChargeManager.ordinaryAttack(player, target.getId());
                        } else {
                            ChargeKind kind = action == 2 ? ChargeKind.PUNCH : ChargeKind.SWORD;
                            NeoForge.EVENT_BUS.post(new ChargedAttackReleasedEvent(player, kind, ChargeManager.threshold(kind), 100 + action));
                        }
                        float after = target.getHealth();
                        LogUtils.getLogger().info("[target-matrix] type={} highHealth={} action={} distance={} before={} after={} resistance={} velocity={}",
                                type, highHealth, action, distance, before, after, target.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE), target.getDeltaMovement());
                        h.assertTrue(after < before, "Legal attack did not reduce " + type + " action=" + action + " distance=" + distance + " HP=" + before + "->" + after);
                        if (action == 3) h.assertTrue(Math.abs(after - Math.max(0, before - CombatConfig.SLASH_HEALTH_LOSS.get() - 1)) < 0.001,
                                "Slash did not deliver 1 ordinary plus the configured direct component");
                        h.assertTrue(target.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE) == resistance, "Attack mutated the resistance attribute");
                        if (resistance >= 1 && action == 2)
                            h.assertTrue(target.getDeltaMovement().horizontalDistance() > 0.01, "Full punch did not move a fully resistant target");
                        if (resistance >= 1 && action < 2)
                            h.assertTrue(target.getDeltaMovement().horizontalDistance() < 1.0E-6, "Ordinary melee bypassed resistance");
                        if (resistance == 0 && action < 3)
                            h.assertTrue(target.getDeltaMovement().horizontalDistance() > 0.01, "Ordinary resistance or full-punch impulse was lost");
                    } finally {
                        StunManager.cancel(target); KnockbackWallCollision.clear(target); target.discard();
                        SwordSlashHandler.cancel(player); ChargeManager.cancel(player);
                    }
                }
            } finally { NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(player)); }
        }
        h.succeed();
    }
}
