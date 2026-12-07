package dev.combatprototype.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.client.aim.ClientCombatAim;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.input.DerivedGesture;
import dev.combatprototype.input.DerivedGesture.Hand;
import dev.combatprototype.input.DoubleTapWindow;
import dev.combatprototype.network.DerivedSkillInputPayload;
import dev.combatprototype.state.ChargeKind;
import java.util.UUID;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

final class ClientDerivedInput {
    private enum Source { NEUTRAL, PHASE, TIME_STOP, SUSANOO }

    private record Route(byte binding, Source source, long defense, long modifier, UUID susanoo) {}

    private static final class Gesture {
        final ClientPhysicalPress press;
        final Route route;
        final boolean paired;
        boolean released, completed;

        Gesture(ClientPhysicalPress press, Route route, boolean paired) {
            this.press = press;
            this.route = route;
            this.paired = paired;
        }

        boolean awaitsPair() {
            return !paired && (route.binding() == DerivedSkillInputPayload.ATTACK && route.source() != Source.SUSANOO
                    || route.binding() == DerivedSkillInputPayload.BACK || route.binding() == DerivedSkillInputPayload.DIRECT_BACK
                    || route.binding() == DerivedSkillInputPayload.SNEAK
                    || route.binding() == DerivedSkillInputPayload.ULTIMATE_SNEAK && route.modifier() == 0);
        }
    }

    private static Gesture modifier, attack, back, sneak;

    static boolean modifierHeld(KeyMapping binding) {
        return modifier != null && modifier.press.binding().equals(binding.getKey());
    }

    static void modifierPress(Minecraft mc, KeyMapping binding) {
        if (modifier != null || !available(mc)) return;
        if (attack != null && attack.released) attackCancel();
        if (back != null && back.awaitsPair()) back = cancel(back, "modifier_pressed");
        if (sneak != null && !sneak.completed) sneak = cancel(sneak, "modifier_pressed");
        modifier = begin(mc, ClientPhysicalPress.capture(mc, binding, CombatInputHandler.nextPhysicalInput()),
                new Route(DerivedSkillInputPayload.MODIFIER, Source.NEUTRAL, 0, 0, null), null);
    }

    static void modifierRelease() {
        endModifier(false, "modifier_released");
    }

    private static void endModifier(boolean invalid, String reason) {
        if (modifier == null) return;
        if (usesModifier(back)) back = cancel(back, reason);
        if (usesModifier(sneak) && !sneak.completed) sneak = cancel(sneak, reason);
        if (invalid) cancel(modifier, reason);
        else release(modifier);
        modifier = null;
    }

    static void attackStarted() {
        sneak = cancel(sneak, "attack_pressed");
        if (back != null && back.awaitsPair()) back = cancel(back, "attack_pressed");
    }

    static boolean attackPress(Minecraft mc, ClientPhysicalPress press, boolean useConflict) {
        if (!available(mc)) return false;
        Route route = useConflict ? null : attackRoute(mc, press.mainHand(), press.modifier());
        if (route == null) {
            attackCancel();
            return press.modifier() && WeaponClassifier.classifyCharge(mc.player) != ChargeKind.NONE;
        }
        if (route.binding() == DerivedSkillInputPayload.DIRECT_ATTACK) ClientParryState.cancelOnAttackPress();
        attack = begin(mc, press, route, attack);
        return true;
    }

    static void attackRelease(long sequence) {
        if (attack != null && attack.press.id() == sequence) attack = release(attack);
    }

    static void attackCancel() {
        attack = cancel(attack, "attack_cancelled");
    }

    static void backPress(Minecraft mc, boolean conflict) {
        if (conflict || !available(mc) || back != null && !back.released
                || isBinding(sneak, DerivedSkillInputPayload.ULTIMATE_SNEAK) && !sneak.released) return;
        Route route = backRoute(mc);
        if (route != null) back = begin(mc,
                ClientPhysicalPress.capture(mc, mc.options.keyDown, CombatInputHandler.nextPhysicalInput()), route, back);
    }

    static void backRelease() {
        back = release(back);
    }

    static void sneakPress(Minecraft mc, boolean conflict) {
        if (conflict || !available(mc) || sneak != null && !sneak.released) return;
        Route route = sneakRoute(mc);
        if (route == null) return;
        sneak = begin(mc, ClientPhysicalPress.capture(mc, mc.options.keyShift, CombatInputHandler.nextPhysicalInput()), route, sneak);
        if (route.binding() == DerivedSkillInputPayload.ULTIMATE_SNEAK) {
            if (back != null && back.awaitsPair()) back = cancel(back, "ultimate_confirmation_started");
            if (attack != null && attack.released) attackCancel();
        }
    }

    static void sneakRelease() {
        sneak = release(sneak);
    }

    static void useStarted() {
        back = cancel(back, "use_pressed");
        sneak = cancel(sneak, "use_pressed");
        attackCancel();
    }

    static void validate(Minecraft mc, KeyMapping modifierBinding, boolean useConflict, boolean attackConflict) {
        boolean playable = available(mc);
        if (modifier != null && (!playable || !modifier.press.matches(mc, modifierBinding)
                || !modifierBinding.isConflictContextAndModifierActive())) {
            endModifier(true, "modifier_context_changed");
        }
        if (attack != null && (!playable || !attack.press.matches(mc, mc.options.keyAttack) || useConflict
                || !mc.options.keyAttack.isConflictContextAndModifierActive())) {
            attackCancel();
        } else if (attack != null && (attack.awaitsPair() || attack.route.source() == Source.SUSANOO)) {
            if (!attack.route.equals(attackRoute(mc, attack.press.mainHand(), false)) || expired(attack)) attackCancel();
        }
        if (back != null && (!playable || !back.press.matches(mc, mc.options.keyDown) || useConflict
                || !mc.options.keyDown.isConflictContextAndModifierActive()
                || back.awaitsPair() && (!back.route.equals(backRoute(mc)) || expired(back)))) {
            back = cancel(back, "back_context_changed_or_expired");
        }
        if (sneak != null && (!playable || !sneak.press.matches(mc, mc.options.keyShift) || useConflict || attackConflict
                || !mc.options.keyShift.isConflictContextAndModifierActive()
                || (sneak.released || !sneak.completed) && (!sneak.route.equals(sneakRoute(mc)) || expired(sneak)))) {
            sneak = cancel(sneak, "sneak_context_changed_or_expired");
        }
    }

    static void tickHolds(Minecraft mc) {
        if (modifier != null && !physicallyDown(mc, modifier.press.binding())) {
            endModifier(true, "modifier_release_not_observed");
        }
        if (back != null && !back.released && !physicallyDown(mc, back.press.binding())) {
            back = cancel(back, "back_release_not_observed");
        }
        if (sneak != null && !sneak.released && !physicallyDown(mc, sneak.press.binding())) {
            sneak = cancel(sneak, "sneak_release_not_observed");
        }
        if (isBinding(sneak, DerivedSkillInputPayload.ULTIMATE_SNEAK) && !sneak.released && !sneak.completed
                && System.nanoTime() - sneak.press.startedNanos() >= DerivedGesture.ULTIMATE_HOLD_NANOS) {
            sneak.completed = true;
            send(sneak, DerivedSkillInputPayload.COMPLETE, "hold_confirmed");
        }
    }

    private static boolean physicallyDown(Minecraft mc, InputConstants.Key key) {
        long window = mc.getWindow().getWindow();
        return switch (key.getType()) {
            case KEYSYM -> InputConstants.isKeyDown(window, key.getValue());
            case MOUSE -> GLFW.glfwGetMouseButton(window, key.getValue()) == GLFW.GLFW_PRESS;
            case SCANCODE -> true;
        };
    }

    static void cancelPendingInputs() {
        attack = cancel(attack, "input_context_changed");
        back = cancel(back, "input_context_changed");
        sneak = cancel(sneak, "input_context_changed");
        endModifier(true, "input_context_changed");
    }

    static void reset() {
        modifier = attack = back = sneak = null;
    }

    private static boolean available(Minecraft mc) {
        return mc.player != null && mc.level != null && mc.getConnection() != null && mc.screen == null
                && mc.getOverlay() == null && mc.isWindowActive() && mc.player.isAlive() && !mc.player.isSpectator()
                && !StunManager.isStunned(mc.player) && !EntityFreezeManager.isFrozen(mc.player)
                && mc.getConnection().hasChannel(DerivedSkillInputPayload.TYPE);
    }

    private static boolean canDerive(Minecraft mc) {
        return ChargeControl.validPosture(mc.player) && !CombatStatus.isOrdinaryPhased(mc.player)
                && (!CombatStatus.isPhased(mc.player) || CombatStatus.isIntangible(mc.player))
                && !CombatStatus.hasActionSession(mc.player) && !AttackWindup.committed(mc.player)
                && !ClientActionLocks.dashing(mc.player);
    }

    private static Source source(Minecraft mc) {
        if (ClientParryState.isTimeStopped()) return Source.TIME_STOP;
        return CombatStatus.isPhased(mc.player) && CombatStatus.isIntangible(mc.player) ? Source.PHASE : Source.NEUTRAL;
    }

    private static Hand hand(ItemStack item) {
        if (item.isEmpty()) return Hand.EMPTY;
        return WeaponClassifier.classify(item) == ChargeKind.SWORD ? Hand.SWORD : Hand.OTHER;
    }

    private static Route attackRoute(Minecraft mc, ItemStack item, boolean modified) {
        var grab = ClientDerivedSkills.susanooGrab(mc.player);
        if (grab != null) return new Route(DerivedSkillInputPayload.ATTACK, Source.SUSANOO, 0, 0, grab.instance());
        Hand hand = hand(item);
        if (!canDerive(mc) || hand == Hand.OTHER) return null;
        Source source = source(mc);
        if (modified) return route(DerivedSkillInputPayload.DIRECT_ATTACK, source, true);
        if (source == Source.PHASE) return route(DerivedSkillInputPayload.ATTACK, source, false);
        return null;
    }

    private static Route backRoute(Minecraft mc) {
        if (!canDerive(mc) || hand(mc.player.getMainHandItem()) == Hand.OTHER) return null;
        Source source = source(mc);
        if (modifier != null) return route(DerivedSkillInputPayload.DIRECT_BACK, source, true);
        return source == Source.NEUTRAL ? null : route(DerivedSkillInputPayload.BACK, source, false);
    }

    private static Route sneakRoute(Minecraft mc) {
        Source source = source(mc);
        boolean modified = modifier != null;
        if (canDerive(mc) && (source == Source.TIME_STOP || modified && source == Source.NEUTRAL)
                && hand(mc.player.getMainHandItem()) != Hand.OTHER) {
            return route(DerivedSkillInputPayload.ULTIMATE_SNEAK, source, modified);
        }
        if (modified) return null;
        return route(DerivedSkillInputPayload.SNEAK, source, false);
    }

    private static Route route(byte binding, Source source, boolean modified) {
        return new Route(binding, source, ClientParryState.defenseInputToken(), modified ? modifier.press.id() : 0, null);
    }

    private static boolean isBinding(Gesture gesture, byte binding) {
        return gesture != null && gesture.route.binding() == binding;
    }

    private static boolean usesModifier(Gesture gesture) {
        return gesture != null && gesture.route.modifier() == modifier.press.id();
    }

    private static boolean inWindow(Route route, long first, long second) {
        return route.binding() == DerivedSkillInputPayload.BACK || route.binding() == DerivedSkillInputPayload.DIRECT_BACK
                ? DerivedGesture.withinBackWindow(second - first, CombatConfig.DERIVED_BACK_DOUBLE_TAP_TICKS.get())
                : DoubleTapWindow.containsDerived(first, second);
    }

    private static boolean expired(Gesture gesture) {
        return gesture.released && gesture.awaitsPair()
                && !inWindow(gesture.route, gesture.press.startedNanos(), System.nanoTime());
    }

    private static Gesture begin(Minecraft mc, ClientPhysicalPress press, Route route, Gesture previous) {
        boolean paired = previous != null && previous.released && previous.awaitsPair() && route.equals(previous.route)
                && inWindow(route, previous.press.startedNanos(), press.startedNanos());
        if (!paired) cancel(previous, "new_gesture");
        var gesture = new Gesture(press, route, paired);
        CombatInputHandler.syncCarriedSlot(mc);
        send(gesture, DerivedSkillInputPayload.PRESS, paired ? "second_press" : "first_press");
        return gesture;
    }

    private static Gesture release(Gesture gesture) {
        if (gesture == null || gesture.released) return gesture;
        gesture.released = true;
        send(gesture, DerivedSkillInputPayload.RELEASE, "physical_release");
        return gesture.awaitsPair() ? gesture : null;
    }

    private static Gesture cancel(Gesture gesture, String reason) {
        if (gesture != null) send(gesture, DerivedSkillInputPayload.CANCEL, reason);
        return null;
    }

    private static void send(Gesture gesture, byte action, String reason) {
        var press = gesture.press;
        var route = gesture.route;
        press.log(switch (action) {
            case DerivedSkillInputPayload.PRESS -> "down";
            case DerivedSkillInputPayload.RELEASE -> "up";
            case DerivedSkillInputPayload.COMPLETE -> "complete";
            default -> "cancel";
        }, "derived:" + route.binding() + ":" + route.source() + ":" + reason);
        var connection = Minecraft.getInstance().getConnection();
        if (connection == null || connection != press.connection() || !connection.hasChannel(DerivedSkillInputPayload.TYPE)) return;
        var input = new DerivedSkillInputPayload(press.id(), route.binding(), action);
        if (route.binding() != DerivedSkillInputPayload.MODIFIER
                && (action == DerivedSkillInputPayload.PRESS || action == DerivedSkillInputPayload.COMPLETE)) {
            if (ClientCombatAim.sendAimed(input)) return;
            var player = press.player();
            connection.send(new ServerboundMovePlayerPacket.Rot(player.getYRot(), player.getXRot(), player.onGround()));
        }
        PacketDistributor.sendToServer(input);
    }

    private ClientDerivedInput() {}
}
