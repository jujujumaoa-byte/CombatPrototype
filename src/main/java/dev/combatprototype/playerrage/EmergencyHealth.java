package dev.combatprototype.playerrage;

import dev.combatprototype.CombatMod;
import dev.combatprototype.defense.ParryManager;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity.RemovalReason;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/** Server-thread health accounting for the committed emergency generation. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class EmergencyHealth {
    private static final String KEY = CombatMod.ID + ":emergency_health";
    private static final String VERSION = "Version";
    private static final String READY_AT = "ReadyAt";
    private static final String PENDING = "Pending";
    private static final String GENERATION = "Generation";
    private static final String OWNER = "Owner";
    private static final String VIRTUAL_HP = "VirtualHp";
    private static final int SCHEMA_VERSION = 1;
    private static final int COOLDOWN_TICKS = 6000;
    private static final float LOCKED_HP = 1.0F;

    // Only live commits can intercept health writes. Loading NBT never arms the lock.
    private static final Map<ServerPlayer, Long> ACTIVE = new WeakHashMap<>();

    /** Called only after the session has successfully committed its emergency. */
    public static void commit(ServerPlayer player, long generation, boolean lethal) {
        CompoundTag state = cooldownState(ParryManager.clock(player) + COOLDOWN_TICKS);
        if (lethal) {
            CompoundTag receipt = new CompoundTag();
            receipt.putLong(GENERATION, generation);
            receipt.putUUID(OWNER, player.getUUID());
            receipt.putFloat(VIRTUAL_HP, LOCKED_HP);
            state.put(PENDING, receipt);
            ACTIVE.put(player, generation);
        }
        player.getPersistentData().put(KEY, state);
        if (lethal) player.setHealth(LOCKED_HP);
    }

    /** Retires only the matching live receipt. Withdrawal without treatment still keeps the deadline. */
    public static void finish(ServerPlayer player, long generation, boolean allowHeal) {
        Long active = ACTIVE.get(player);
        if (active == null || active != generation) return;
        CompoundTag receipt = activeReceipt(player);
        discardReceipt(player);
        if (allowHeal && receipt != null && canSettle(player)) applyReceipt(player, receipt);
    }

    public static boolean cooldownReady(ServerPlayer player) {
        return remainingCooldown(player) == 0;
    }

    public static int remainingCooldown(ServerPlayer player) {
        long deadline = deadline(player);
        long now = ParryManager.clock(player);
        return deadline <= now ? 0 : (int) Math.min(Integer.MAX_VALUE, deadline - now);
    }

    public static long cooldownDeadline(ServerPlayer player) { return deadline(player); }

    /** Called only at the original health write in heal(), after NeoForge has finalized the amount. */
    public static boolean routeTreatment(ServerPlayer player, float amount) {
        CompoundTag receipt = activeReceipt(player);
        if (receipt == null) return false;
        if (Float.isFinite(amount) && amount > 0.0F) {
            float hp = Math.min(player.getMaxHealth(), receipt.getFloat(VIRTUAL_HP) + amount);
            receipt.putFloat(VIRTUAL_HP, hp);
        }
        return true;
    }

    /** Used by periodic treatment checks only. Damage, UI and vanilla saving keep observing real HP. */
    public static float healthForTreatment(ServerPlayer player, float actualHealth) {
        CompoundTag receipt = activeReceipt(player);
        if (receipt == null) return actualHealth;
        float virtualHp = receipt.getFloat(VIRTUAL_HP);
        float capped = Math.min(virtualHp, player.getMaxHealth());
        if (capped < virtualHp) receipt.putFloat(VIRTUAL_HP, capped);
        return capped;
    }

    public static float constrainHealthWrite(ServerPlayer player, float requested) {
        if (!ACTIVE.containsKey(player)) return requested;
        if (requested <= 0.0F) {
            // An excluded/bypass death must revoke the receipt before committing zero HP.
            discardReceipt(player);
            return requested;
        }
        return LOCKED_HP;
    }

    private static CompoundTag cooldownState(long deadline) {
        CompoundTag state = new CompoundTag();
        state.putInt(VERSION, SCHEMA_VERSION);
        state.putLong(READY_AT, deadline);
        return state;
    }

    private static CompoundTag state(ServerPlayer player) {
        if (player.getPersistentData().get(KEY) instanceof CompoundTag saved
                && saved.contains(VERSION, Tag.TAG_INT) && saved.getInt(VERSION) == SCHEMA_VERSION
                && saved.contains(READY_AT, Tag.TAG_LONG) && saved.getLong(READY_AT) > 0) return saved;
        return null;
    }

    private static long deadline(ServerPlayer player) {
        CompoundTag state = state(player);
        return state == null ? 0L : state.getLong(READY_AT);
    }

    private static CompoundTag savedReceipt(ServerPlayer player) {
        CompoundTag state = state(player);
        if (state == null || !(state.get(PENDING) instanceof CompoundTag receipt)
                || !receipt.contains(GENERATION, Tag.TAG_LONG)
                || !receipt.hasUUID(OWNER) || !player.getUUID().equals(receipt.getUUID(OWNER))
                || !receipt.contains(VIRTUAL_HP, Tag.TAG_FLOAT)) return null;
        float hp = receipt.getFloat(VIRTUAL_HP);
        return Float.isFinite(hp) && hp >= LOCKED_HP ? receipt : null;
    }

    private static CompoundTag activeReceipt(ServerPlayer player) {
        Long generation = ACTIVE.get(player);
        if (generation == null) return null;
        CompoundTag receipt = savedReceipt(player);
        return receipt != null && receipt.getLong(GENERATION) == generation ? receipt : null;
    }

    private static void discardReceipt(ServerPlayer player) {
        ACTIVE.remove(player);
        CompoundTag state = state(player);
        if (state != null) state.remove(PENDING);
    }

    private static boolean canSettle(ServerPlayer player) {
        // During dimension transfer the same living player can briefly have a removal reason.
        return player.getHealth() == LOCKED_HP && player.deathTime == 0
                && (!player.isRemoved() || player.getRemovalReason() == RemovalReason.CHANGED_DIMENSION);
    }

    private static void applyReceipt(ServerPlayer player, CompoundTag receipt) {
        player.setHealth(Math.min(player.getMaxHealth(), receipt.getFloat(VIRTUAL_HP)));
    }

    @SubscribeEvent
    public static void tick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player && ACTIVE.containsKey(player)) {
            healthForTreatment(player, player.getHealth());
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || ACTIVE.containsKey(player)) return;
        CompoundTag receipt = savedReceipt(player);
        discardReceipt(player);
        if (receipt != null && player.isAlive() && canSettle(player)) applyReceipt(player, receipt);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void clonePlayer(PlayerEvent.Clone event) {
        if (!(event.getOriginal() instanceof ServerPlayer original)
                || !(event.getEntity() instanceof ServerPlayer replacement)) return;
        long deadline = deadline(original);
        if (deadline > 0L) replacement.getPersistentData().put(KEY, cooldownState(deadline));

        CompoundTag receipt = activeReceipt(original);
        discardReceipt(original);
        // Vanilla copies real HP when it replaces a living player on return from the End.
        if (!event.isWasDeath() && receipt != null && original.getUUID().equals(replacement.getUUID())
                && canSettle(original) && canSettle(replacement)) applyReceipt(replacement, receipt);
    }

    private EmergencyHealth() {}
}
