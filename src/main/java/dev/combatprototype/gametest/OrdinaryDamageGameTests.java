package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.attack.ForcedHealthDamage;
import dev.combatprototype.attack.OrdinaryDamage;
import dev.combatprototype.attack.OrdinaryDamage.Receipt;
import dev.combatprototype.attack.OrdinaryMelee;
import dev.combatprototype.mixin.LivingEntityDamageAccess;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class OrdinaryDamageGameTests {
    private static final String ARENA = "stage_two_arena";

    @GameTest(template = ARENA, timeoutTicks = 24)
    public static void eng06PunchLandsTwiceWhileNativeCooldownRemains(GameTestHelper helper) {
        exerciseCooldown(helper, ItemStack.EMPTY);
    }

    @GameTest(template = ARENA, timeoutTicks = 24)
    public static void eng06SwordLandsTwiceWhileNativeCooldownRemains(GameTestHelper helper) {
        exerciseCooldown(helper, new ItemStack(Items.IRON_SWORD));
    }

    private static void exerciseCooldown(GameTestHelper helper, ItemStack weapon) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        boolean scheduled = false;
        try {
            equip(fixture, weapon);
            var victim = fixture.mob(0, 0, 2);
            var control = fixture.mob(5, 0, 2);
            var firstSource = victim.damageSources().mobAttack(fixture.mob(-3, 0, -2));
            var secondSource = victim.damageSources().mobAttack(fixture.mob(3, 0, -2));
            var targets = List.of(victim, control);
            for (var target : targets) {
                target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                helper.assertTrue(target.hurt(firstSource, 6), "Initial external wound was rejected");
                near(helper, target.getHealth(), 94, "Initial native damage");
                nativeEqualHitsRejected(helper, target, firstSource, secondSource);
            }
            int initialTimer = control.invulnerableTime;
            long start = helper.getLevel().getGameTime();
            Receipt first = swing(fixture, victim);
            assertEffective(helper, first);
            assertPlayerSource(helper, fixture.player, victim);
            assertExternalState(helper, victim, initialTimer, 6);

            for (int tick = 1; tick < 8; tick++) helper.runAfterDelay(tick, fixture.player::doTick);
            helper.runAfterDelay(8, () -> {
                try (fixture) {
                    fixture.player.doTick();
                    resetPosition(fixture);
                    helper.assertTrue(helper.getLevel().getGameTime() - start == 8, "Second release was not at T+8");
                    int timer = control.invulnerableTime;
                    helper.assertTrue(timer == initialTimer - 8 && timer > 10, "Native cooldown did not naturally tick for eight ticks");
                    assertExternalState(helper, victim, timer, 6);
                    for (var target : targets) nativeEqualHitsRejected(helper, target, firstSource, secondSource);

                    Receipt second = swing(fixture, victim);
                    assertEffective(helper, second);
                    helper.assertTrue(first.attackId() != second.attackId(), "Independent release reused an attack ID");
                    assertPlayerSource(helper, fixture.player, victim);
                    assertExternalState(helper, victim, timer, 6);

                    for (var target : targets) {
                        float before = target.getHealth();
                        helper.assertTrue(target.hurt(secondSource, 9), "Stronger second-source native hit was rejected");
                        near(helper, before - target.getHealth(), 3, "Native hit lost its amount-sensitive differential");
                        assertExternalState(helper, target, timer, 9);
                        helper.assertTrue(target.getLastDamageSource() == secondSource, "External source attribution changed");
                    }
                    helper.succeed();
                }
            });
            scheduled = true;
        } finally {
            if (!scheduled) fixture.close();
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void eng06MultipartCoreReservesBeforeReentryAndAllowsDistinctPhase(GameTestHelper helper) {
        try (var fixture = new StageEightPunchGameTests.Fixture(helper)) {
            var dragon = new EnderDragon(EntityType.ENDER_DRAGON, helper.getLevel());
            try {
                dragon.moveTo(fixture.at.x, fixture.at.y + 30, fixture.at.z, 0, 0);
                dragon.setNoAi(true);
                dragon.setHealth(dragon.getMaxHealth());
                helper.assertTrue(helper.getLevel().addFreshEntity(dragon), "Could not spawn multipart fixture");
                var parts = dragon.getSubEntities();
                var head = normalized(parts[0]);
                var neck = normalized(parts[1]);
                helper.assertTrue(head.core() == dragon && neck.core() == dragon, "Dragon parts did not normalize to one core");
                var source = fixture.player.damageSources().playerAttack(fixture.player);
                var ledger = new OrdinaryDamage.Ledger(2206);

                Receipt first = settle(helper, ledger, head, 0, source, () -> {
                    assertDuplicate(helper, replay(ledger, neck, 0, source));
                    return head.struck().hurt(source, 12);
                });
                assertEffective(helper, first);
                assertDuplicate(helper, replay(ledger, head, 0, source));
                assertDuplicate(helper, replay(ledger, neck, 0, source));

                Receipt phase = settle(helper, ledger, neck, 1, source, () -> neck.struck().hurt(source, 12));
                assertEffective(helper, phase);
                helper.assertTrue(first.attackId() == 2206 && phase.attackId() == first.attackId(), "Multipart receipts lost their action ID");
                assertDuplicate(helper, replay(ledger, head, 1, source));

                var other = normalized(fixture.mob(0, 0, 2));
                assertEffective(helper, settle(helper, ledger, other, 0, source, () -> other.struck().hurt(source, 12)));
                helper.succeed();
            } finally {
                dragon.discard();
            }
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void ordinarySwordReceiptsSeparateArmorEnchantmentsResistanceAndAbsorption(GameTestHelper helper) {
        try (var fixture = new StageEightPunchGameTests.Fixture(helper)) {
            equip(fixture, new ItemStack(Items.IRON_SWORD));
            var victim = fixture.mob(0, 0, 2);
            victim.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
            Receipt bare = swing(fixture, victim);
            assertEffective(helper, bare);

            var chestplate = new ItemStack(Items.DIAMOND_CHESTPLATE);
            victim.setItemSlot(EquipmentSlot.CHEST, chestplate);
            victim.tick();
            ready(fixture);
            Receipt armored = swing(fixture, victim);
            assertEffective(helper, armored);
            helper.assertTrue(armored.effectiveHealthLoss() < bare.effectiveHealthLoss(), "Ordinary sword bypassed armor");

            var protectedChestplate = chestplate.copy();
            protectedChestplate.enchant(helper.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                    .getOrThrow(Enchantments.PROTECTION), 4);
            victim.setItemSlot(EquipmentSlot.CHEST, protectedChestplate);
            victim.tick();
            ready(fixture);
            Receipt enchanted = swing(fixture, victim);
            assertEffective(helper, enchanted);
            helper.assertTrue(enchanted.effectiveHealthLoss() < armored.effectiveHealthLoss(), "Ordinary sword bypassed Protection");

            victim.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 100, 0));
            ready(fixture);
            Receipt resisted = swing(fixture, victim);
            assertEffective(helper, resisted);
            helper.assertTrue(resisted.effectiveHealthLoss() < enchanted.effectiveHealthLoss(), "Ordinary sword bypassed Resistance");

            victim.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(30);
            victim.setAbsorptionAmount(30);
            ready(fixture);
            Receipt absorbed = swing(fixture, victim);
            assertEffective(helper, absorbed);
            near(helper, absorbed.effectiveHealthLoss(), 0, "Absorbed hit removed health");
            near(helper, absorbed.absorption(), resisted.effectiveHealthLoss(), "Absorption did not take post-mitigation damage");
            assertPlayerSource(helper, fixture.player, victim);
            helper.succeed();
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 24)
    public static void ordinaryPunchDistinguishesShieldProtectionFromWallMiss(GameTestHelper helper) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        var victim = fixture.mob(0, 0, 2.5);
        victim.setYRot(180);
        victim.setYHeadRot(180);
        victim.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
        victim.startUsingItem(InteractionHand.OFF_HAND);
        helper.runAfterDelay(7, () -> {
            try (fixture) {
                equip(fixture, ItemStack.EMPTY);
                var source = fixture.player.damageSources().playerAttack(fixture.player);
                helper.assertTrue(((LivingEntityDamageAccess) victim).combatprototype$blocked(source), "Shield fixture was not actively blocking the attacker");
                assertProtected(helper, swing(fixture, victim));
                victim.stopUsingItem();

                setWall(helper, true);
                ready(fixture);
                assertNoAttempt(fixture, "Wall occlusion counted as contact");
                near(helper, victim.getHealth(), victim.getMaxHealth(), "Shield or wall allowed damage");

                setWall(helper, false);
                ready(fixture);
                assertEffective(helper, swing(fixture, victim));
                helper.succeed();
            }
        });
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void ordinaryDamagePreservesCreativeAndFullProtectionAndCommitsDeathOnce(GameTestHelper helper) {
        try (var fixture = new StageEightPunchGameTests.Fixture(helper)) {
            equip(fixture, ItemStack.EMPTY);
            var creative = StageFiveEvasionGameTests.player(helper);
            try {
                creative.setGameMode(GameType.CREATIVE);
                var source = fixture.player.damageSources().playerAttack(fixture.player);
                var target = normalized(creative);
                var ledger = new OrdinaryDamage.Ledger(2207);
                Receipt blocked = settle(helper, ledger, target, 0, source, () -> creative.hurt(source, 12));
                assertProtected(helper, blocked);
                helper.assertTrue(!blocked.accepted(), "Creative victim accepted ordinary native hurt");
                assertDuplicate(helper, replay(ledger, target, 0, source));
            } finally {
                StageFiveEvasionGameTests.cleanup(creative);
            }

            var victim = fixture.mob(0, 0, 2);
            victim.setInvulnerable(true);
            assertProtected(helper, swing(fixture, victim));
            victim.setInvulnerable(false);
            victim.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 100, 4));
            ready(fixture);
            assertProtected(helper, swing(fixture, victim));
            victim.removeEffect(MobEffects.DAMAGE_RESISTANCE);

            victim.setHealth(1);
            ready(fixture);
            Receipt lethal = swing(fixture, victim);
            assertEffective(helper, lethal);
            near(helper, lethal.effectiveHealthLoss(), 1, "Lethal receipt reported overkill rather than actual loss");
            near(helper, victim.getHealth(), 0, "Lethal receipt did not kill the victim");
            helper.assertTrue(((LivingEntityDamageAccess) victim).combatprototype$isDeathStarted(), "Native death transition did not run");
            ready(fixture);
            assertNoAttempt(fixture, "A later release attempted to damage an already dead target");
            helper.succeed();
        }
    }

    private static void setWall(GameTestHelper helper, boolean present) {
        for (int x = 7; x <= 9; x++) for (int y = 1; y <= 3; y++) {
            helper.getLevel().setBlockAndUpdate(helper.absolutePos(new BlockPos(x, y, 4)),
                    (present ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        }
    }

    private static void assertNoAttempt(StageEightPunchGameTests.Fixture fixture, String reason) {
        var receipts = new ArrayList<Receipt>();
        fixture.h.assertTrue(OrdinaryMelee.resolve(fixture.player, receipts::add) == OrdinaryMelee.Contact.EMPTY && receipts.isEmpty(),
                reason + ": " + receipts);
    }

    private static void equip(StageEightPunchGameTests.Fixture fixture, ItemStack weapon) {
        fixture.player.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(12);
        fixture.player.setItemInHand(InteractionHand.MAIN_HAND, weapon);
        ready(fixture);
    }

    private static void ready(StageEightPunchGameTests.Fixture fixture) {
        for (int tick = 0; tick < 25; tick++) fixture.player.doTick();
        resetPosition(fixture);
    }

    private static void resetPosition(StageEightPunchGameTests.Fixture fixture) {
        fixture.player.setPos(fixture.at);
        fixture.player.setDeltaMovement(Vec3.ZERO);
        fixture.player.setOnGround(true);
        fixture.player.fallDistance = 0;
    }

    private static Receipt swing(StageEightPunchGameTests.Fixture fixture, LivingEntity target) {
        var helper = fixture.h;
        var receipts = new ArrayList<Receipt>();
        float health = target.getHealth(), absorption = target.getAbsorptionAmount();
        helper.assertTrue(OrdinaryMelee.resolve(fixture.player, receipts::add) == OrdinaryMelee.Contact.CONTACT, "Ordinary swing missed the fixture");
        helper.assertTrue(receipts.size() == 1, "Expected one core receipt, got " + receipts);
        return assertLosses(helper, receipts.getFirst(), target, health, absorption);
    }

    private static Receipt settle(GameTestHelper helper, OrdinaryDamage.Ledger ledger, CombatTargets.Target target, int phase,
            DamageSource source, BooleanSupplier nativeHurt) {
        float health = target.core().getHealth(), absorption = target.core().getAbsorptionAmount();
        return assertLosses(helper, ledger.settle(target, phase, source, nativeHurt), target.core(), health, absorption);
    }

    private static CombatTargets.Target normalized(Entity struck) {
        return new CombatTargets.Target(struck, ForcedHealthDamage.resolve(struck).core());
    }

    private static Receipt replay(OrdinaryDamage.Ledger ledger, CombatTargets.Target target, int phase, DamageSource source) {
        return ledger.settle(target, phase, source, () -> { throw new AssertionError("Duplicate reached native hurt"); });
    }

    private static Receipt assertLosses(GameTestHelper helper, Receipt receipt, LivingEntity target, float health, float absorption) {
        near(helper, receipt.effectiveHealthLoss(), health - target.getHealth(), "Health loss did not match receipt");
        near(helper, receipt.absorption(), absorption - target.getAbsorptionAmount(), "Absorption loss did not match receipt");
        return receipt;
    }

    private static void assertEffective(GameTestHelper helper, Receipt receipt) {
        helper.assertTrue(receipt.attempted() && receipt.accepted() && receipt.effective() && !receipt.protectedHit() && !receipt.duplicate(),
                "Expected effective ordinary damage: " + receipt);
        helper.assertTrue(receipt.effectiveHealthLoss() > 0 || receipt.absorption() > 0, "Effective receipt had no native loss");
    }

    private static void assertProtected(GameTestHelper helper, Receipt receipt) {
        helper.assertTrue(receipt.attempted() && receipt.protectedHit() && !receipt.effective() && !receipt.duplicate(),
                "Expected a protected native attempt: " + receipt);
        near(helper, receipt.effectiveHealthLoss() + receipt.absorption(), 0, "Protected hit caused a loss");
    }

    private static void assertDuplicate(GameTestHelper helper, Receipt receipt) {
        helper.assertTrue(receipt.duplicate() && !receipt.attempted() && !receipt.accepted() && !receipt.effective() && !receipt.protectedHit(),
                "Duplicate reserved another attempt: " + receipt);
        near(helper, receipt.effectiveHealthLoss() + receipt.absorption(), 0, "Duplicate reported damage");
    }

    private static void assertPlayerSource(GameTestHelper helper, Entity attacker, LivingEntity target) {
        DamageSource source = target.getLastDamageSource();
        helper.assertTrue(source != null && source.is(DamageTypes.PLAYER_ATTACK) && source.getEntity() == attacker
                && source.getDirectEntity() == attacker, "Ordinary loss did not retain its native player attack attribution");
    }

    private static void nativeEqualHitsRejected(GameTestHelper helper, LivingEntity target, DamageSource first, DamageSource second) {
        float health = target.getHealth();
        helper.assertTrue(!target.hurt(first, 6), "Same-source equal hit bypassed native cooldown");
        helper.assertTrue(!target.hurt(second, 6), "Different-source equal hit bypassed native cooldown");
        near(helper, target.getHealth(), health, "Rejected native hits removed health");
    }

    private static void assertExternalState(GameTestHelper helper, LivingEntity target, int timer, float lastHurt) {
        helper.assertTrue(target.invulnerableTime == timer, "Ordinary attack changed native invulnerableTime: " + target.invulnerableTime);
        near(helper, ((LivingEntityDamageAccess) target).combatprototype$lastHurt(), lastHurt, "Ordinary attack changed native lastHurt");
    }

    private static void near(GameTestHelper helper, double actual, double expected, String message) {
        StageEightPunchGameTests.near(helper, actual, expected, message);
    }
}
