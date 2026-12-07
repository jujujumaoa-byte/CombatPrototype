package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.ParryOutcome;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Arrow;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Fresh-spawn integration plus join-event classification; does not simulate saving/loading a world. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageFiveProjectileRestrictionGameTests {
    private static final String ARENA = "stage_two_arena";

    private static Arrow arrow(GameTestHelper h, ServerPlayer owner) {
        Arrow arrow = new Arrow(EntityType.ARROW, h.getLevel());
        arrow.setPos(owner.position()); arrow.setOwner(owner); arrow.setNoGravity(true);
        return arrow;
    }

    private static void block(GameTestHelper h, ServerPlayer owner, boolean phase) {
        if (phase) h.assertTrue(EvasiveEffects.start(owner, ParryOutcome.PHASE) != null, "Phase fixture failed");
        else h.assertTrue(EntityFreezeManager.addSource(owner, UUID.randomUUID()), "Freeze fixture failed");
    }

    private static void unblock(ServerPlayer owner) {
        EvasiveEffects.cancel(owner); EntityFreezeManager.clear(owner);
    }

    private static void cleanup(ServerPlayer owner) {
        unblock(owner); StageFiveEvasionGameTests.cleanup(owner);
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void newArrowSpawnsAreDeniedForFrozenAndPhasedOwnersThenRecover(GameTestHelper h) {
        for (boolean phase : new boolean[]{false, true}) {
            ServerPlayer owner = StageFiveEvasionGameTests.player(h);
            Arrow denied = arrow(h, owner), allowed = arrow(h, owner);
            try {
                block(h, owner, phase);
                h.assertTrue(!h.getLevel().addFreshEntity(denied) && h.getLevel().getEntity(denied.getId()) == null,
                        "Blocked owner spawned a new arrow into the actual world");
                unblock(owner);
                h.assertTrue(h.getLevel().addFreshEntity(allowed) && h.getLevel().getEntity(allowed.getId()) == allowed,
                        "Arrow spawning did not recover after the owner's effect ended");
            } finally { denied.discard(); allowed.discard(); cleanup(owner); }
        }
        h.succeed();
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void diskRestorationJoinDoesNotDiscardArrowsOwnedByFrozenOrPhasedPlayer(GameTestHelper h) {
        for (boolean phase : new boolean[]{false, true}) {
            ServerPlayer owner = StageFiveEvasionGameTests.player(h); Arrow restored = arrow(h, owner);
            try {
                block(h, owner, phase);
                // Explicitly exercise NeoForge's loadedFromDisk contract, not an actual disk reload.
                var event = NeoForge.EVENT_BUS.post(new EntityJoinLevelEvent(restored, h.getLevel(), true));
                h.assertTrue(!event.isCanceled() && !restored.isRemoved(), "Disk-restoration join discarded an existing arrow");
            } finally { restored.discard(); cleanup(owner); }
        }
        h.succeed();
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void previouslyTickedArrowsMayRejoinWhileTheirOwnerIsFrozenOrPhased(GameTestHelper h) {
        for (boolean phase : new boolean[]{false, true}) {
            ServerPlayer owner = StageFiveEvasionGameTests.player(h); Arrow existing = arrow(h, owner);
            try {
                // Existing entities can rejoin without loadedFromDisk, for example after a transfer.
                existing.tickCount = 1;
                block(h, owner, phase);
                h.assertTrue(h.getLevel().addFreshEntity(existing) && h.getLevel().getEntity(existing.getId()) == existing,
                        "Previously ticked arrow was treated as a new firing attempt");
            } finally { existing.discard(); cleanup(owner); }
        }
        h.succeed();
    }

    private StageFiveProjectileRestrictionGameTests() {}
}
