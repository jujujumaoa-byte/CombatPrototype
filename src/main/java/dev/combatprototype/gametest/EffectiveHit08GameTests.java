package dev.combatprototype.gametest;

import dev.combatprototype.attack.CombatDamageSources;
import dev.combatprototype.attack.CombatHitScope;
import dev.combatprototype.attack.OrdinaryMelee;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.rage.MonsterRage;
import dev.combatprototype.rage.RedEyeRevolt;
import dev.combatprototype.threat.ThreatEvents;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("combatprototype_08")
@PrefixGameTestTemplate(false)
public final class EffectiveHit08GameTests {
    @GameTest(template = "stage_two_arena", templateNamespace = "combatprototype_23a", batch = "ticket_08_effective_hit", timeoutTicks = 30)
    public static void rg06ZeroNativeLossPreservesCounterbreak(GameTestHelper helper) {
        var arena = new StageEightPunchGameTests.Fixture(helper);
        try {
            var player = arena.player;
            var core = arena.mob(0, 0, 2);
            core.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
            core.setTarget(player);
            helper.getLevel().addNewPlayer(player);
            for (int hit = 0; hit < 4; hit++) {
                for (int tick = 0; tick < 25; tick++) player.doTick();
                player.setPos(arena.at);
                player.setDeltaMovement(Vec3.ZERO);
                player.setOnGround(true);
                player.fallDistance = 0;
                core.invulnerableTime = 0;
                OrdinaryMelee.resolve(player);
            }
            helper.runAfterDelay(3, () -> {
                try {
                    var warning = RedEyeRevolt.snapshot(core);
                    helper.assertTrue(warning != null && warning.phase() == RedEyeRevolt.Phase.WARNING, "Missing revolt warning");
                    long untilDecision = warning.decisionTick() - ThreatEvents.now(player.server);
                    helper.assertTrue(untilDecision > 0, "Warning decision must be pending");
                    helper.runAfterDelay(untilDecision, () -> {
                        player.setPos(arena.at.add(0, 0, .6));
                        press(player, 1);
                    });
                    helper.runAfterDelay(untilDecision + 1, () -> {
                        try (arena) {
                            verifyCounterbreak(helper, player, core);
                        }
                        helper.succeed();
                    });
                } catch (RuntimeException | Error failure) {
                    arena.close();
                    throw failure;
                }
            });
        } catch (RuntimeException | Error failure) {
            arena.close();
            throw failure;
        }
    }

    private static void verifyCounterbreak(GameTestHelper helper, ServerPlayer player, LivingEntity core) {
        helper.assertTrue(ParryManager.isOrdinaryPhased(player), "Basic parry did not defuse the red-eye control");
        press(player, 2);
        var source = CombatDamageSources.dimensionCut(player);
        Consumer<LivingIncomingDamageEvent> bypass = event -> {
            if (event.getEntity() == core && event.getSource() == source)
                event.addReductionModifier(DamageContainer.Reduction.ABSORPTION, (container, amount) -> container.getNewDamage());
        };
        Consumer<LivingDamageEvent.Pre> prepare = event -> {
            if (event.getEntity() == core && event.getSource() == source) event.setNewDamage(1);
        };
        float before = core.getHealth(), absorption = core.getAbsorptionAmount();
        NeoForge.EVENT_BUS.addListener(bypass);
        NeoForge.EVENT_BUS.addListener(prepare);
        try {
            hurt(helper, core, source);
        } finally {
            NeoForge.EVENT_BUS.unregister(prepare);
            NeoForge.EVENT_BUS.unregister(bypass);
        }
        helper.assertTrue(core.getHealth() == before && core.getAbsorptionAmount() == absorption, "Native hit changed health or absorption");
        helper.assertTrue(MonsterRage.snapshot(core).gate() == MonsterRage.PressureGate.SUPERARMOR, "Zero-loss hit spent the counterbreak");

        hurt(helper, core, CombatDamageSources.dimensionCut(player));
        helper.assertTrue(core.getHealth() < before, "Positive control did not damage the core");
        helper.assertTrue(MonsterRage.snapshot(core).gate() == MonsterRage.PressureGate.OPEN, "Effective hit did not spend the counterbreak");
    }

    private static void hurt(GameTestHelper helper, LivingEntity core, DamageSource source) {
        core.invulnerableTime = 0;
        try (var hit = CombatHitScope.open(core, source, false)) {
            helper.assertTrue(hit.hurtSkill(core, 4), "Native hurt was rejected before Post");
            helper.assertTrue(hit.countedNormal(), "Fixture did not report nominal damage or absorption at Post");
        }
    }

    private static void press(ServerPlayer player, long token) {
        ParryManager.handle(player, new ParryInputPayload(token, ParryInputPayload.PRESS, ParryManager.clock(player), 0, 0, 0));
    }

    private EffectiveHit08GameTests() {}
}
