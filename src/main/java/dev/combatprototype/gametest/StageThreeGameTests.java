package dev.combatprototype.gametest;

import com.mojang.authlib.GameProfile;
import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.ChargedAttackReleasedEvent;
import dev.combatprototype.attack.ForcedHealthDamage;
import dev.combatprototype.attack.SwordSlashHandler;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.SlashAimPayload;
import dev.combatprototype.state.ChargeKind;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Server mechanics and actual mixin paths; these fixtures do not prove native mouse or real multiplayer. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageThreeGameTests {
    private static final String ARENA = "stage_two_arena";
    private static final String DAMAGE_TEMPLATE_NAMESPACE = "combatprototype_23a";
    private static ServerPlayer player(GameTestHelper helper) {
        ServerPlayer player = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "SlashTest"));
        Vec3 at = helper.absoluteVec(new Vec3(8.5, 1, 4.5));
        player.moveTo(at.x, at.y, at.z, 0, 0);
        player.setGameMode(GameType.SURVIVAL);
        player.setShiftKeyDown(false);
        player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
        return player;
    }
    private static Zombie target(GameTestHelper helper, double x, double y, double z) {
        Zombie zombie = new Zombie(EntityType.ZOMBIE, helper.getLevel());
        zombie.setNoAi(true); zombie.setNoGravity(true); zombie.setPersistenceRequired();
        zombie.getAttribute(Attributes.MAX_HEALTH).setBaseValue(300);
        zombie.getAttribute(Attributes.ARMOR).setBaseValue(0); // Geometry tests use an unarmored target; armor coverage has its own fixture.
        zombie.setHealth(300);
        Vec3 at = helper.absoluteVec(new Vec3(x, y, z));
        zombie.moveTo(at.x, at.y, at.z, 0, 0);
        helper.getLevel().addFreshEntity(zombie);
        return zombie;
    }
    private static void cleanup(ServerPlayer player, Zombie... targets) {
        SwordSlashHandler.cancel(player); ChargeManager.cancel(player);
        NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(player));
        for (Zombie target : targets) { StunManager.cancel(target); target.discard(); }
    }
    private static void near(GameTestHelper h, double actual, double expected, String message) {
        h.assertTrue(Math.abs(actual - expected) < 1.0E-3, message + ": " + actual + " expected " + expected);
    }

    @GameTest(template = ARENA, templateNamespace = DAMAGE_TEMPLATE_NAMESPACE, timeoutTicks = 20)
    public static void ordinarySlashCannotBypassNativeInvulnerability(GameTestHelper h) {
        ServerPlayer p = player(h); Zombie z = target(h, 8.5, 1, 7.5);
        z.getAttribute(Attributes.ARMOR).setBaseValue(100);
        z.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 100, 4));
        z.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(40);
        z.setAbsorptionAmount(40); z.setInvulnerable(true); z.invulnerableTime = 100;
        try {
            near(h, z.getAbsorptionAmount(), 40, "Absorption fixture was not initialized");
            h.assertTrue(SwordSlashHandler.start(p, 1), "Slash did not start");
            near(h, z.getHealth(), 300, "Ordinary slash bypassed invulnerability");
            near(h, z.getAbsorptionAmount(), 40, "Absorption was consumed");
            h.assertTrue(!StunManager.isStunned(z), "A rejected hit applied stun");
            h.assertTrue(z.getKillCredit() == null, "A rejected hit assigned kill credit");
            h.succeed();
        } finally { cleanup(p, z); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void slashHitsThroughStoneAndUsesFeetHeight(GameTestHelper h) {
        ServerPlayer p = player(h);
        Zombie hit = target(h, 8.5, 1, 8.5), below = target(h, 8.5, -2, 8.5), above = target(h, 8.5, 5.1, 8.5), rear = target(h, 8.5, 1, 3);
        BlockPos stone = h.absolutePos(new BlockPos(8, 2, 6)); h.getLevel().setBlockAndUpdate(stone, Blocks.STONE.defaultBlockState());
        p.setXRot(-90);
        try {
            SwordSlashHandler.start(p, 2);
            near(h, hit.getHealth(), 240, "Wall or pitch incorrectly prevented hit");
            near(h, below.getHealth(), 300, "Below-feet target hit");
            near(h, above.getHealth(), 300, "Above height target hit");
            near(h, rear.getHealth(), 300, "Rear broad-phase box was treated as damage");
            h.assertTrue(h.getLevel().getBlockState(stone).is(Blocks.STONE), "Stone hardness boundary was broken");
            h.succeed();
        } finally { cleanup(p, hit, below, above, rear); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void cumulativeRotationClampsReversalAndLeavesPitchFree(GameTestHelper h) {
        ServerPlayer p = player(h);
        try {
            SwordSlashHandler.start(p, 3);
            p.setYRot(30); p.setYRot(0); p.setXRot(80);
            near(h, p.getYRot(), 15, "Reversal refunded budget");
            near(h, SwordSlashHandler.consumedDegrees(p), 45, "Cumulative budget");
            near(h, p.getXRot(), 80, "Pitch was limited");
            p.setYRot(-100); near(h, p.getYRot(), 15, "Exhausted yaw changed");
            SwordSlashHandler.cancel(p); p.setYRot(-100); near(h, p.getYRot(), -100, "Session cleanup left yaw locked");
            h.succeed();
        } finally { cleanup(p); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void continuousRotationHitsIntermediateTargetAndDeduplicates(GameTestHelper h) {
        ServerPlayer p = player(h);
        // Small slime-sized bounding box at r=6.7 and yaw22.5: endpoints yaw0 and45 both miss.
        double angle = Math.toRadians(22.5);
        Zombie z = target(h, 8.5 - Math.sin(angle) * 6.7, 1, 4.5 + Math.cos(angle) * 6.7);
        z.setBoundingBox(z.getBoundingBox().deflate(0.25, 0, 0.25));
        try {
            SwordSlashHandler.start(p, 4); near(h, z.getHealth(), 300, "Initial endpoint should miss");
            p.setYRot(45); near(h, z.getHealth(), 240, "Intermediate sweep was skipped");
            p.setYRot(0); near(h, z.getHealth(), 240, "Same slash dealt health loss twice");
            h.succeed();
        } finally { cleanup(p, z); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void malformedAndReplayedAimCannotRefundOrRestartSlash(GameTestHelper h) {
        ServerPlayer p = player(h);
        try {
            SwordSlashHandler.start(p, 5);
            SwordSlashHandler.acceptAim(p, new SlashAimPayload(5, 1, 30, 30));
            near(h, p.getYRot(), 30, "Valid aim rejected");
            SwordSlashHandler.acceptAim(p, new SlashAimPayload(5, 1, 0, 45));
            SwordSlashHandler.acceptAim(p, new SlashAimPayload(999, 2, 0, 45));
            SwordSlashHandler.acceptAim(p, new SlashAimPayload(5, 2, Float.NaN, 40));
            SwordSlashHandler.acceptAim(p, new SlashAimPayload(5, 2, 0, Double.POSITIVE_INFINITY));
            SwordSlashHandler.acceptAim(p, new SlashAimPayload(5, 2, 0, 0));
            near(h, p.getYRot(), 30, "Malformed/replayed aim changed yaw");
            SwordSlashHandler.acceptAim(p, new SlashAimPayload(5, 2, 15, 45));
            near(h, p.getYRot(), 15, "Valid remaining budget rejected");
            SwordSlashHandler.cancel(p);
            SwordSlashHandler.acceptAim(p, new SlashAimPayload(5, 3, 45, 45));
            h.assertTrue(!SwordSlashHandler.isSlashing(p), "Aim restarted retired slash");
            h.succeed();
        } finally { cleanup(p); }
    }

    @GameTest(template = ARENA, templateNamespace = DAMAGE_TEMPLATE_NAMESPACE, timeoutTicks = 30)
    public static void windowEndsAfterTwoTicksAndNeverHitsLateEntrant(GameTestHelper h) {
        ServerPlayer p = player(h); Zombie z = target(h, 8.5, 1, 8.5);
        SwordSlashHandler.start(p, 6);
        h.runAfterDelay(4, () -> {
            Zombie late = target(h, 8.5, 1, 6.5);
            try {
                h.assertTrue(!SwordSlashHandler.isSlashing(p), "Slash lasted beyond two ticks");
                near(h, z.getHealth(), 240, "Repeated ticks dealt multiple losses");
                p.setYRot(15); near(h, late.getHealth(), 300, "Late target hit after window");
                h.succeed();
            } finally { cleanup(p, z, late); }
        });
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void weaponSwitchAndLogoutReleaseTheYawGate(GameTestHelper h) {
        ServerPlayer p = player(h);
        try {
            SwordSlashHandler.start(p, 7);
            p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_PICKAXE));
            p.setYRot(100); near(h, p.getYRot(), 100, "Weapon switch/cancel retained gate");
            h.assertTrue(!SwordSlashHandler.isSlashing(p), "Weapon switch did not retire session");
            p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
            h.assertTrue(!SwordSlashHandler.start(p, 8), "Weapon switch bypassed the cooldown of a released slash");
            cleanup(p);
            p = player(h);
            h.assertTrue(SwordSlashHandler.start(p, 9), "Second player's slash fixture did not start");
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(p));
            h.assertTrue(!SwordSlashHandler.isSlashing(p), "Logout retained slash");
            h.succeed();
        } finally { cleanup(p); }
    }

    @GameTest(template = ARENA, templateNamespace = DAMAGE_TEMPLATE_NAMESPACE, timeoutTicks = 20)
    public static void lethalHealthLossUsesNormalDeathAndCannotDuplicate(GameTestHelper h) {
        ServerPlayer p = player(h); Zombie z = target(h, 8.5, 1, 7.5);
        z.setHealth(60);
        int[] deaths = {0};
        java.util.function.Consumer<LivingDeathEvent> listener = event -> { if (event.getEntity() == z) deaths[0]++; };
        NeoForge.EVENT_BUS.addListener(listener);
        try {
            SwordSlashHandler.start(p, 9);
            near(h, z.getHealth(), 0, "Lethal health should clamp to zero");
            h.assertTrue(z.isDeadOrDying() && z.getKillCredit() == p, "Lethal result/attribution wrong");
            h.assertTrue(!StunManager.isStunned(z), "Dead target should not retain stun");
            h.assertTrue(!ForcedHealthDamage.apply(p, ForcedHealthDamage.resolve(z), 100), "Dead target was damaged again");
            h.assertTrue(deaths[0] == 1, "Skill repeated/skipped the normal death event");
            h.succeed();
        } finally { NeoForge.EVENT_BUS.unregister(listener); cleanup(p, z); }
    }

    @GameTest(template = ARENA, templateNamespace = DAMAGE_TEMPLATE_NAMESPACE, timeoutTicks = 20)
    public static void dragonPartsNormalizeWithoutAuthorizingDirectCoreDamage(GameTestHelper h) {
        ServerPlayer p = player(h);
        EnderDragon dragon = new EnderDragon(EntityType.ENDER_DRAGON, h.getLevel());
        dragon.setHealth(200);
        try {
            var head = ForcedHealthDamage.resolve(dragon.getSubEntities()[0]);
            var other = ForcedHealthDamage.resolve(dragon.getSubEntities()[1]);
            h.assertTrue(head != null && head.core() == dragon && other != null && other.core() == dragon, "Dragon multipart normalization failed");
            h.assertTrue(!ForcedHealthDamage.apply(p, head, 60), "Legacy API bypassed dragon core protection");
            near(h, dragon.getHealth(), 200, "Dragon core lost health through legacy API");
            h.succeed();
        } finally { cleanup(p); StunManager.cancel(dragon); dragon.discard(); }
    }

    @GameTest(template = ARENA, templateNamespace = DAMAGE_TEMPLATE_NAMESPACE, timeoutTicks = 20)
    public static void registeredDragonPartsHitCoreOutsideSearchOnlyOnce(GameTestHelper h) {
        ServerPlayer p = player(h);
        EnderDragon dragon = new EnderDragon(EntityType.ENDER_DRAGON, h.getLevel());
        // Keep the remote core outside the sweep but inside the fixture's tracked chunk.
        dragon.moveTo(p.getX(), p.getY() + 30, p.getZ(), 0, 0);
        dragon.setNoAi(true); dragon.setHealth(200);
        h.getLevel().addFreshEntity(dragon);
        for (var part : dragon.getSubEntities()) part.moveTo(p.getX(), p.getY() + 30, p.getZ());
        dragon.getSubEntities()[0].moveTo(p.getX(), p.getY() + 1, p.getZ() + 3);
        dragon.getSubEntities()[1].moveTo(p.getX(), p.getY() + 1, p.getZ() + 4);
        try {
            h.assertTrue(h.getLevel().getPartEntities().contains(dragon.getSubEntities()[0]), "Multipart fixture was not registered");
            SwordSlashHandler.start(p, 11);
            h.assertTrue(dragon.getHealth() == 140f || dragon.getHealth() == 184f,
                    "Expected exactly one native part hit and no direct deduction, HP=" + dragon.getHealth());
            h.assertTrue(StunManager.remainingTicks(dragon) == 60, "Stun was not applied to core");
            h.succeed();
        } finally { cleanup(p); StunManager.cancel(dragon); dragon.discard(); }
    }

    @GameTest(template = ARENA, templateNamespace = DAMAGE_TEMPLATE_NAMESPACE, timeoutTicks = 250)
    public static void actualSixSecondChargeReleasesOnceAndConsumesToken(GameTestHelper h) {
        ServerPlayer p = player(h); Zombie z = target(h, 8.5, 1, 7.5);
        z.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.CARVED_PUMPKIN));
        ChargeManager.handle(p, new ChargeInputPayload(10, ChargeInputPayload.START, -1));
        for (int tick = 10; tick < 120; tick += 10)
            h.runAfterDelay(tick, () -> ChargeManager.handle(p, new ChargeInputPayload(10, ChargeInputPayload.KEEP_ALIVE, -1)));
        h.runAfterDelay(120, () -> {
            ChargeManager.handle(p, new ChargeInputPayload(10, ChargeInputPayload.RELEASE, z.getId()));
            ChargeManager.handle(p, new ChargeInputPayload(10, ChargeInputPayload.RELEASE, z.getId()));
            ChargeManager.handle(p, new ChargeInputPayload(10, ChargeInputPayload.START, -1));
        });
        h.runAfterDelay(127, () -> {
            try {
                near(h, z.getHealth(), 240, "Full sword charge did not produce exactly one slash");
                h.assertTrue(!ChargeManager.isCharging(p) && SwordSlashHandler.isSlashing(p), "Charge was not consumed into slash");
                h.succeed();
            } finally { cleanup(p, z); }
        });
    }
    private StageThreeGameTests() {}
}
