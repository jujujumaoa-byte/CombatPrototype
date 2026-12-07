package dev.combatprototype.input;

import java.util.UUID;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/** A candidate in one skill's input route, bound to the original hand and defense instance. */
public final class DerivedTap {
    public final ServerPlayer player;
    public final UUID source;
    public final long sequence;
    private final long receivedNanos;
    private final ResourceKey<Level> dimension;
    private final int slot;
    private final ItemStack hand, handSnapshot;
    private boolean released;

    public DerivedTap(ServerPlayer player, UUID source, long sequence, long receivedNanos) {
        this.player = player;
        this.source = source;
        this.sequence = sequence;
        this.receivedNanos = receivedNanos;
        dimension = player.level().dimension();
        slot = player.getInventory().selected;
        hand = player.getMainHandItem();
        handSnapshot = hand.copy();
    }

    public boolean matches(ServerPlayer actor, UUID source) {
        return player == actor && this.source.equals(source) && equipmentMatches(actor);
    }

    public boolean equipmentMatches(ServerPlayer actor) {
        ItemStack current = actor.getMainHandItem();
        return player == actor && dimension.equals(actor.level().dimension()) && slot == actor.getInventory().selected
                && (hand == current || handSnapshot.isEmpty() && current.isEmpty()) && ItemStack.matches(handSnapshot, current);
    }

    public boolean release(ServerPlayer actor, long sequence) {
        if (released || this.sequence != sequence || !equipmentMatches(actor)) return false;
        released = true;
        return true;
    }

    public boolean released() {
        return released;
    }

    public boolean inWindow(long receiptNanos) {
        return DoubleTapWindow.containsDerived(receivedNanos, receiptNanos);
    }

    public long elapsedNanos(long receiptNanos) {
        return receiptNanos - receivedNanos;
    }
}
