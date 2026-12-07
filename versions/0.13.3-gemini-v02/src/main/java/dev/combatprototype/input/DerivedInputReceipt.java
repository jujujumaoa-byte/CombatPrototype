package dev.combatprototype.input;

import java.util.function.LongConsumer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Captures real arrival before waiting for the server thread to advance a tick. */
public final class DerivedInputReceipt {
    private static final Object QUEUE_ORDER = new Object();

    public static void enqueue(IPayloadContext context, LongConsumer handler) {
        synchronized (QUEUE_ORDER) {
            long receivedNanos = System.nanoTime();
            context.enqueueWork(() -> {
                if (context.listener().isAcceptingMessages()) handler.accept(receivedNanos);
            });
        }
    }

    /** An expired grab may fall back only after any already-received second press was processed. */
    public static void enqueueExpiration(MinecraftServer server, LongConsumer handler) {
        synchronized (QUEUE_ORDER) {
            long receivedNanos = System.nanoTime();
            server.tell(new TickTask(server.getTickCount(), () -> handler.accept(receivedNanos)));
        }
    }

    private DerivedInputReceipt() {}
}
