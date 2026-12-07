package dev.combatprototype.threat;

import dev.combatprototype.CombatMod;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Server-thread entry point for threat providers and consumers. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class ThreatEvents {
    private static final Map<MinecraftServer, ThreatLedger> LEDGERS = new HashMap<>();

    private ThreatEvents() {}

    public static ThreatLedger ledger(MinecraftServer server) {
        if (!server.isSameThread()) throw new IllegalStateException("Threat ledger requires the server thread");
        return LEDGERS.computeIfAbsent(server, owner ->
                new ThreatLedger(snapshot -> NeoForge.EVENT_BUS.post(new Lifecycle(owner, snapshot))));
    }

    public static long now(MinecraftServer server) {
        return server.overworld().getGameTime();
    }

    /** Observation only. Defer gameplay settlement to the end of the same server tick. */
    public static final class Lifecycle extends Event {
        private final MinecraftServer server;
        private final ThreatEvent snapshot;

        private Lifecycle(MinecraftServer server, ThreatEvent snapshot) {
            this.server = server;
            this.snapshot = snapshot;
        }

        public MinecraftServer server() { return server; }
        public ThreatEvent snapshot() { return snapshot; }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void advance(ServerTickEvent.Post event) {
        ThreatLedger ledger = LEDGERS.get(event.getServer());
        if (ledger != null) ledger.advance(now(event.getServer()));
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        LEDGERS.remove(event.getServer());
    }
}
