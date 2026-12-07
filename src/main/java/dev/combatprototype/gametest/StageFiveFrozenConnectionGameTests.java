package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.control.EntityFreezeManager;
import java.lang.reflect.Field;
import java.util.Queue;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.Boat;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real connection ticks; reflection only seeds/observes private vanilla anti-flight evidence. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageFiveFrozenConnectionGameTests {
    private static final String ARENA = "stage_two_arena";

    private static Field field(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException error) { throw new AssertionError("Missing verified vanilla test field: " + name, error); }
    }
    private static void seed(ServerGamePacketListenerImpl listener, String flag, String counter, int age) {
        try {
            field(ServerGamePacketListenerImpl.class, flag).setBoolean(listener, true);
            field(ServerGamePacketListenerImpl.class, counter).setInt(listener, age);
        } catch (IllegalAccessException error) { throw new AssertionError(error); }
    }
    private static int counter(ServerGamePacketListenerImpl listener, String name) {
        try { return field(ServerGamePacketListenerImpl.class, name).getInt(listener); }
        catch (IllegalAccessException error) { throw new AssertionError(error); }
    }
    private static int pendingTransportWrites(ServerGamePacketListenerImpl listener) {
        try { return ((Queue<?>)field(Connection.class, "pendingActions").get(listener.getConnection())).size(); }
        catch (IllegalAccessException error) { throw new AssertionError(error); }
    }

    private static void assertOriginalFlyingCheckResumes(GameTestHelper h, ServerGamePacketListenerImpl listener,
                                                        Entity entity, String flag, String counter) {
        final int maximum;
        try {
            var limit = ServerGamePacketListenerImpl.class.getDeclaredMethod("getMaximumFlyingTicks", Entity.class);
            limit.setAccessible(true);
            maximum = (Integer)limit.invoke(listener, entity);
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
        h.assertTrue(maximum > 0 && maximum < Integer.MAX_VALUE, "Fixture has no finite vanilla flying limit");
        seed(listener, flag, counter, maximum - 1);
        int before = pendingTransportWrites(listener);
        listener.tick();
        h.assertTrue(counter(listener, counter) == maximum && pendingTransportWrites(listener) == before,
                "Thaw changed the original anti-flight threshold before its limit");
        listener.tick();
        // The fixture's unconnected transport queues the actual vanilla disconnect packet. Its
        // ordinary listener.send is the only stub; tick/disconnect and their branch stay real.
        h.assertTrue(counter(listener, counter) == maximum + 1 && pendingTransportWrites(listener) == before + 1,
                "Thaw retained the exemption instead of restoring vanilla flying disconnect");
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void frozenPlayerKeepsTwoHundredConnectionTicksWithoutStaleFlyingKick(GameTestHelper h) {
        var player = StageFiveEvasionGameTests.player(h);
        var listener = player.connection;
        UUID source = UUID.randomUUID();
        try {
            EntityFreezeManager.addSource(player, source);
            seed(listener, "clientIsFloating", "aboveGroundTickCount", 79);
            int writes = pendingTransportWrites(listener), beforeTick = counter(listener, "tickCount");
            for (int tick = 0; tick < 200; tick++) {
                listener.tick();
                h.assertTrue(counter(listener, "aboveGroundTickCount") == 0, "Frozen connection accumulated stale player flight evidence");
                h.assertTrue(pendingTransportWrites(listener) == writes, "Frozen connection queued an unexpected disconnect");
            }
            h.assertTrue(counter(listener, "tickCount") == beforeTick + 200, "Connection upkeep was canceled during entity freeze");
            EntityFreezeManager.removeSource(player, source);
            assertOriginalFlyingCheckResumes(h, listener, player, "clientIsFloating", "aboveGroundTickCount");
            h.succeed();
        } finally { EntityFreezeManager.clear(player); StageFiveEvasionGameTests.cleanup(player); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void frozenVehicleClearsOnlyItsStaleFlyingEvidenceAndThawRestoresCheck(GameTestHelper h) {
        var player = StageFiveEvasionGameTests.player(h);
        var listener = player.connection;
        Boat boat = new Boat(EntityType.BOAT, h.getLevel());
        boat.moveTo(player.getX(), player.getY(), player.getZ());
        h.getLevel().addFreshEntity(boat);
        UUID source = UUID.randomUUID();
        try {
            h.assertTrue(player.startRiding(boat, true) && boat.getControllingPassenger() == player, "Fixture did not control its actual boat");
            EntityFreezeManager.addSource(boat, source);
            h.assertTrue(!EntityFreezeManager.isFrozen(player), "Vehicle-only fixture unexpectedly froze its driver");
            seed(listener, "clientVehicleIsFloating", "aboveGroundVehicleTickCount", 79);
            int writes = pendingTransportWrites(listener), beforeTick = counter(listener, "tickCount");
            for (int tick = 0; tick < 200; tick++) {
                listener.tick();
                h.assertTrue(counter(listener, "aboveGroundVehicleTickCount") == 0, "Frozen vehicle accumulated stale flight evidence");
                h.assertTrue(pendingTransportWrites(listener) == writes, "Frozen vehicle connection queued a disconnect");
            }
            h.assertTrue(counter(listener, "tickCount") == beforeTick + 200, "Vehicle freeze stopped connection upkeep");
            EntityFreezeManager.removeSource(boat, source);
            assertOriginalFlyingCheckResumes(h, listener, boat, "clientVehicleIsFloating", "aboveGroundVehicleTickCount");
            h.succeed();
        } finally {
            EntityFreezeManager.clear(boat); player.stopRiding(); boat.discard();
            StageFiveEvasionGameTests.cleanup(player);
        }
    }
    private StageFiveFrozenConnectionGameTests() {}
}
