package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.network.ParryStatePayload;
import dev.combatprototype.network.CounterStopStatePayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Server-confirmed feedback only. Missing skill providers must never look like successful parries. */
@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class ClientParryState {
    private static long latestToken, receivedAt;
    private static LocalPlayer owner;
    private static ResourceLocation dimension;
    private static byte state = ParryStatePayload.IDLE, outcome = ParryStatePayload.NONE;
    private static int receivedRemaining;
    private static long microReceivedAt;
    private static int microCooldown, microProtection;
    private static boolean pendingWindow, cancelledWindow;
    private static CounterStopStatePayload counter;
    private static long counterReceivedAt;
    private static LocalPlayer counterOwner;

    static void noteCounterPress(long token) {
        latestToken = token;
        pendingWindow = false;
        cancelledWindow = false;
    }

    public static void receiveCounter(CounterStopStatePayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !payload.dimension().equals(mc.level.dimension().location())
                || payload.stage() < CounterStopStatePayload.NONE || payload.stage() > CounterStopStatePayload.FAILED
                || payload.windowTicks() < 0 || payload.cooldownTicks() < 0) return;
        counter = payload;
        counterOwner = mc.player;
        counterReceivedAt = ClientParryClock.inputTick();
    }

    private static boolean validCounter() {
        Minecraft mc = Minecraft.getInstance();
        return counter != null && counterOwner == mc.player && mc.level != null && mc.getConnection() != null
                && counter.dimension().equals(mc.level.dimension().location());
    }

    public static int counterCooldownRemaining() {
        if (!validCounter()) return 0;
        return counter.clocksPaused() ? counter.cooldownTicks()
                : (int) Math.max(0L, counter.cooldownTicks() - Math.max(0L, ClientParryClock.inputTick() - counterReceivedAt));
    }

    public static void notePress(long token) {
        Minecraft mc = Minecraft.getInstance();
        boolean confirmedEffect = validOwner() && state == ParryStatePayload.EFFECT;
        boolean confirmedCooldown = isOnCooldown();
        latestToken = token;
        owner = mc.player;
        dimension = mc.level == null ? null : mc.level.dimension().location();
        if (confirmedEffect) {
            // A local countdown or an in-flight cancel request cannot prove the server effect ended.
            // Retain its right-click ownership until the authoritative reply for this new token.
            pendingWindow = false;
            cancelledWindow = true;
            return;
        }
        if (confirmedCooldown) {
            // Keep the last authoritative route while this use edge is in flight. Rapid fresh
            // edges must not forget a known cooldown merely because the previous ack is pending.
            pendingWindow = false; cancelledWindow = false;
            return;
        }
        pendingWindow = true; cancelledWindow = false;
        // No client-side success/window prediction: wait for the authoritative reply.
        state = ParryStatePayload.IDLE; outcome = ParryStatePayload.NONE; receivedRemaining = 0;
    }

    public static void receive(ParryStatePayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (payload.token() != latestToken || mc.player == null || mc.level == null
                || !payload.dimension().equals(mc.level.dimension().location())
                || payload.state() < ParryStatePayload.IDLE || payload.state() > ParryStatePayload.COOLDOWN
                || payload.outcome() < ParryStatePayload.NONE || payload.outcome() > ParryStatePayload.DODGE
                || payload.remainingTicks() < 0 || payload.microCooldownTicks() < 0 || payload.microProtectionTicks() < 0) return;
        if (cancelledWindow && payload.state() == ParryStatePayload.WINDOW) return;
        owner = mc.player;
        dimension = payload.dimension();
        state = payload.state(); outcome = payload.outcome();
        receivedAt = ClientParryClock.inputTick(); receivedRemaining = payload.remainingTicks();
        microReceivedAt = receivedAt; microCooldown = payload.microCooldownTicks(); microProtection = payload.microProtectionTicks();
        pendingWindow = state == ParryStatePayload.WINDOW && !cancelledWindow;
    }

    public static boolean canCancelEffect() {
        return validOwner() && state == ParryStatePayload.EFFECT
                && (outcome == ParryStatePayload.TIME_STOP || outcome == ParryStatePayload.PHASE);
    }
    public static boolean isPhased() {
        return validOwner() && state == ParryStatePayload.EFFECT && outcome == ParryStatePayload.PHASE;
    }
    public static boolean isTimeStopped() {
        return validOwner() && state == ParryStatePayload.EFFECT && outcome == ParryStatePayload.TIME_STOP;
    }
    static long defenseInputToken() {
        return canCancelEffect() ? latestToken : 0;
    }
    /** Read-only server feedback for integrations; this client never predicts skill immunity. */
    public static int microCooldownRemaining() { return microRemaining(microCooldown); }
    public static int microProtectionRemaining() { return microRemaining(microProtection); }
    public static boolean isOnCooldown() {
        return validOwner() && state == ParryStatePayload.COOLDOWN && remainingTicks() > 0;
    }
    private static int microRemaining(int ticks) {
        long elapsed = ClientParryClock.inputTick() - microReceivedAt;
        return !validOwner() || elapsed < 0 ? 0 : (int)Math.max(0L, ticks - elapsed);
    }

    static boolean cancelOnAttackPress() {
        if (!validOwner() || !pendingWindow) return false;
        if (state == ParryStatePayload.WINDOW && ClientParryClock.inputTick() - receivedAt > receivedRemaining) return false;
        cancelPending(true);
        return true;
    }

    /** CANCEL retracts only a pending window. Active effects require a separate physical PRESS. */
    public static void cancelPending(boolean notifyServer) {
        if (!pendingWindow) return;
        pendingWindow = false; cancelledWindow = true;
        Minecraft mc = Minecraft.getInstance();
        if (notifyServer && mc.getConnection() != null && mc.level != null)
            PacketDistributor.sendToServer(new ParryInputPayload(latestToken, ParryInputPayload.CANCEL, ClientParryClock.inputTick(), ClientParryClock.epoch()));
        if (state == ParryStatePayload.WINDOW) {
            state = ParryStatePayload.IDLE; outcome = ParryStatePayload.NONE; receivedRemaining = 0;
        }
    }

    private static boolean validOwner() {
        Minecraft mc = Minecraft.getInstance();
        return owner != null && owner == mc.player && mc.level != null && mc.getConnection() != null
                && dimension != null && dimension.equals(mc.level.dimension().location());
    }
    private static int remainingTicks() {
        Minecraft mc = Minecraft.getInstance();
        if (!validOwner()) return 0;
        if (state == ParryStatePayload.COOLDOWN && validCounter() && counter.clocksPaused()) return receivedRemaining;
        long elapsed = ClientParryClock.inputTick() - receivedAt;
        return elapsed < 0 ? 0 : (int)Math.max(0L, (long)receivedRemaining - elapsed);
    }
    private static void clear() {
        owner = null; dimension = null; pendingWindow = false; cancelledWindow = true;
        state = ParryStatePayload.IDLE; outcome = ParryStatePayload.NONE; receivedRemaining = 0;
        microCooldown = 0; microProtection = 0; microReceivedAt = 0;
        counter = null; counterOwner = null;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void tick(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (owner == null) return;
        if (!validOwner()) { clear(); return; }
        if (!owner.isAlive() || owner.isSpectator() || StunManager.isStunned(owner)
                || mc.screen != null || !mc.isWindowActive()) cancelPending(true);
    }
    @SubscribeEvent public static void screen(ScreenEvent.Opening event) { if (event.getNewScreen() != null) cancelPending(true); }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { clear(); latestToken = 0; }
    @SubscribeEvent public static void clone(ClientPlayerNetworkEvent.Clone event) { cancelPending(true); clear(); }

    @SubscribeEvent public static void hud(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.screen != null) return;
        if (validCounter()) {
            int counterCooldown = counterCooldownRemaining();
            int window = (int) Math.max(0L, counter.windowTicks() - Math.max(0L, ClientParryClock.inputTick() - counterReceivedAt));
            Component feedback = switch (counter.stage()) {
                case CounterStopStatePayload.OFFERED -> Component.translatable("combatprototype.parry.counter_offer", mc.options.keyUse.getTranslatedKeyMessage());
                case CounterStopStatePayload.WINDOW -> Component.translatable("combatprototype.parry.counter_window", window);
                case CounterStopStatePayload.FAILED -> Component.translatable("combatprototype.parry.counter_failed");
                default -> counterCooldown == 0 ? null : Component.translatable("combatprototype.parry.counter_cooldown", counterCooldown);
            };
            if (feedback != null) event.getGuiGraphics().drawCenteredString(mc.font, feedback,
                    event.getGuiGraphics().guiWidth() / 2, event.getGuiGraphics().guiHeight() / 2 + 56, 0xD8C4FF);
        }
        if (!validOwner() || remainingTicks() <= 0) return;
        Component label = switch (state) {
            case ParryStatePayload.WINDOW -> Component.translatable("combatprototype.parry.window", remainingTicks());
            case ParryStatePayload.COOLDOWN -> Component.translatable("combatprototype.parry.cooldown", remainingTicks());
            case ParryStatePayload.EFFECT -> {
                String key = switch (outcome) {
                    case ParryStatePayload.TIME_STOP -> "combatprototype.parry.time_stop";
                    case ParryStatePayload.PHASE -> "combatprototype.parry.phase";
                    case ParryStatePayload.DODGE -> "combatprototype.parry.dodge";
                    default -> null;
                };
                yield key == null ? null : Component.translatable(key, remainingTicks());
            }
            default -> null;
        };
        if (label != null) event.getGuiGraphics().drawCenteredString(mc.font, label,
                event.getGuiGraphics().guiWidth() / 2, event.getGuiGraphics().guiHeight() / 2 + 44, 0xB9DAFF);
    }
    private ClientParryState() {}
}
