package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ExplosionKnockbackEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real no-block explosions against an entity-indexed real ServerPlayer; no synthetic hurt/KB callbacks. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageFourExplosionGameTests {
    private static DamageSource blastSource(GameTestHelper h) {
        return new DamageSource(h.getLevel().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(DamageTypes.EXPLOSION));
    }
    private static Explosion explode(GameTestHelper h, StageFourParryGameTests.Fixture f, DamageSource source) {
        Vec3 center = f.player.position().add(0, 0.9, -1);
        return h.getLevel().explode(null, source, null, center, 1.0F, false, Level.ExplosionInteraction.NONE);
    }
    private static void removeIndexedPlayer(GameTestHelper h, StageFourParryGameTests.Fixture f) {
        h.getLevel().removePlayerImmediately(f.player, Entity.RemovalReason.DISCARDED);
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void actualParriedExplosionCancelsItsOwnDamageAndBlastImpulse(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            h.getLevel().addNewPlayer(f.player);
            List<Vec3> impulses = new ArrayList<>();
            Consumer<ExplosionKnockbackEvent> observer = event -> {
                if (event.getAffectedEntity() == f.player) impulses.add(event.getKnockbackVelocity());
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, observer);
            try {
                f.press(1);
                explode(h, f, blastSource(h));
                h.assertTrue(f.provider.starts == 1, "Real blast did not activate the fixture's parry provider");
                h.assertTrue(Math.abs(f.player.getHealth() - 100) < 1.0E-3, "Parried blast consumed health");
                h.assertTrue(impulses.size() == 1 && impulses.getFirst().lengthSqr() < 1.0E-12, "Actual blast impulse was not canceled");
                h.assertTrue(f.player.getDeltaMovement().lengthSqr() < 1.0E-12, "Parried blast still moved the player");
                h.succeed();
            } finally { NeoForge.EVENT_BUS.unregister(observer); removeIndexedPlayer(h, f); }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void distinctExplosionReusingTheSameDamageSourceCannotReuseEarlierImmunity(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            h.getLevel().addNewPlayer(f.player);
            List<Vec3> impulses = new ArrayList<>();
            List<Explosion> observed = new ArrayList<>();
            Consumer<ExplosionKnockbackEvent> observer = event -> {
                if (event.getAffectedEntity() == f.player) {
                    observed.add(event.getExplosion()); impulses.add(event.getKnockbackVelocity());
                }
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, observer);
            try {
                DamageSource sharedSource = blastSource(h);
                f.press(1);
                Explosion first = explode(h, f, sharedSource);
                h.assertTrue(Math.abs(f.player.getHealth() - 100) < 1.0E-3, "Initial blast did not really parry");
                f.player.invulnerableTime = 0;
                f.player.setDeltaMovement(Vec3.ZERO);
                Explosion second = explode(h, f, sharedSource);
                h.assertTrue(first != second && observed.size() == 2 && observed.get(0) == first && observed.get(1) == second,
                        "Expected two real distinct explosions sharing the exact same damage-source object");
                h.assertTrue(impulses.get(0).lengthSqr() < 1.0E-12 && impulses.get(1).lengthSqr() > 1.0E-6,
                        "Earlier parry incorrectly canceled another explosion's impulse");
                h.assertTrue(f.player.getHealth() < 100 && f.provider.starts == 1,
                        "Later blast got a reused parry or fixture effect accidentally grants generic immunity");
                h.succeed();
            } finally { NeoForge.EVENT_BUS.unregister(observer); removeIndexedPlayer(h, f); }
        }
    }
    private StageFourExplosionGameTests() {}
}
