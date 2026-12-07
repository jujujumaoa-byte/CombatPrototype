package dev.combatprototype.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.combatprototype.CombatMod;
import dev.combatprototype.client.aim.ClientCombatAim;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.network.AttackWindupStatePayload;
import dev.combatprototype.attack.CombatDiagnostics;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.input.UsePressLatch;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.ChargeStatePayload;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.network.PhaseDashInputPayload;
import dev.combatprototype.state.ChargeKind;
import dev.combatprototype.crossbow.CrossbowLock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Latches ownership for a whole physical press, including cancelled presses and quick clicks between ticks. */
@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class CombatInputHandler {
    private static boolean attackDown, ownedPress, charging, swordTap;
    private static byte windupPhase;
    private static LocalPlayer windupOwner;
    private static net.minecraft.client.multiplayer.ClientLevel windupLevel;
    private static boolean possibleBufferedTap, wasPursuing;
    private static long pursuitToken;
    private static boolean swordDerivedPress;
    private static final UsePressLatch USE_PRESS = new UsePressLatch();
    private static long nextToken, token, localTicks;
    private static long nextParryToken;
    private static long nextDashToken, dashToken;
    private static long dashDefense;
    private static boolean sentDashDown;
    private static int dashSlot;
    private static LocalPlayer dashOwner;
    private static InputConstants.Key attackBinding;
    private static int elapsed, required, slot;
    private static ChargeKind kind = ChargeKind.NONE;
    private static ItemStack weapon = ItemStack.EMPTY;
    private static LocalPlayer owner;
    private static ResourceKey<Level> dimension;

    public static boolean isCharging() { return charging; }

    static int windupPhase(net.minecraft.world.entity.player.Player player) {
        return player == windupOwner && player.level() == windupLevel ? windupPhase : AttackWindupStatePayload.IDLE;
    }

    static void receiveWindup(AttackWindupStatePayload state) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !mc.level.dimension().location().equals(state.dimension())
                || state.phase() < AttackWindupStatePayload.IDLE || state.phase() > AttackWindupStatePayload.COMMITTED) return;
        windupOwner = mc.player;
        windupLevel = mc.level;
        windupPhase = state.phase();
        if (windupPhase == AttackWindupStatePayload.COMMITTED) mc.player.setSprinting(false);
    }

    static void recoverMiss(dev.combatprototype.network.MissRecoveryPayload message) {
        Minecraft mc=Minecraft.getInstance(); var p=mc.player;
        if (message.token()!=pursuitToken || !wasPursuing) return;
        wasPursuing=false;
        if (owner!=p || p==null || p.level()!=windupLevel || !p.level().dimension().location().equals(message.dimension())
                || mc.screen!=null || !mc.isWindowActive() || charging || AttackWindup.active(p) || !mc.options.keyUp.isDown()
                || mc.options.keyDown.isDown() || mc.options.keyShift.isDown() || p.isShiftKeyDown() || p.horizontalCollision
                || p.isUsingItem() || !ChargeControl.validPosture(p) || StunManager.isStunned(p) || CombatStatus.blocksActions(p)
                || ClientActionLocks.dashing(p) || p.hasEffect(net.minecraft.world.effect.MobEffects.BLINDNESS)
                || !(p.getFoodData().getFoodLevel()>6 || p.mayFly())) return;
        p.setSprinting(true); // Vanilla validates continuing movement; no attack state/ticker is touched here.
    }

    private static void clearWindup() {
        wasPursuing=false;
        windupOwner = null;
        windupLevel = null;
        windupPhase = AttackWindupStatePayload.IDLE;
    }
    static boolean isCurrentSwordPress(long candidate) {
        return candidate == token && kind == ChargeKind.SWORD && owner != null && owner == Minecraft.getInstance().player
                && owner.level().dimension().equals(dimension);
    }
    public static void interrupt() { cancel(true, "external_interrupt"); }

    /** Read-only local state for diagnostics and opt-in integration tests; ticks are server acknowledgements. */
    public record Snapshot(long token, boolean charging, boolean attackDown, boolean ownedPress,
                           boolean bufferedTap, ChargeKind kind, int acknowledgedTicks, int requiredTicks) {}
    public static Snapshot snapshot() {
        return new Snapshot(token, charging, attackDown, ownedPress, possibleBufferedTap, kind, elapsed, required);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void mouse(InputEvent.MouseButton.Post event) { poll(); }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void key(InputEvent.Key event) { poll(); }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void tick(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        poll();
        if (!mc.options.keyUp.isDown() || mc.options.keyDown.isDown() || mc.options.keyShift.isDown()) wasPursuing=false;
        if (!charging && !swordTap) return;
        LocalPlayer player = mc.player;
        if (player != owner || player == null || !player.level().dimension().equals(dimension)
                || mc.screen != null || !mc.isWindowActive() || charging && !ChargeControl.validPosture(player)
                || kind == ChargeKind.CROSSBOW && (mc.options.keyShift.isDown() || !CrossbowLock.canStart(player))
                || player.getInventory().selected != slot
                || !ItemStack.isSameItemSameComponents(weapon, player.getMainHandItem())) {
            cancel(true, "owner_posture_equipment_or_focus_changed");
            return;
        }
        if (swordTap) return;
        localTicks++;
        // A render/client tick is not a server tick, especially at low TPS. Only server
        // charge acknowledgements may display a full charge or predict a full slash.
        player.setSprinting(false);
        ChargeControl.applySpeed(player, kind);
        if (localTicks % 10 == 0) send(ChargeInputPayload.KEEP_ALIVE, -1);
    }

    private static void poll() {
        Minecraft mc = Minecraft.getInstance();
        boolean down = mc.options.keyAttack.isDown();
        boolean right = mc.options.keyUse.isDown();
        if (mc.player == null || mc.level == null || mc.getConnection() == null) {
            clearWindup();
            cancel(false, "no_connection_or_player");
            cancelDashPress(false);
            ClientAxeDefense.cancel();
            ClientParryState.cancelPending(false);
            attackDown = down;
            USE_PRESS.reset(right);
            return;
        }
        var binding = mc.options.keyAttack.getKey();
        if (attackBinding != null && !attackBinding.equals(binding)) {
            cancel(true, "attack_rebound");
            cancelDashPress(true);
            if (ownedPress) while (mc.options.keyAttack.consumeClick()) { }
            attackDown = down;
            ownedPress = false;
        }
        attackBinding = binding;
        boolean focused = mc.screen == null && mc.isWindowActive() && mc.player.isAlive() && !mc.player.isSpectator();
        boolean playable = focused && !StunManager.isStunned(mc.player) && !CombatStatus.blocksActions(mc.player);
        if (!playable) { cancel(true, !focused ? "screen_focus_or_lifecycle" : "stunned_or_action_blocked"); ClientParryState.cancelPending(true); }
        if (possibleBufferedTap && (mc.player != owner || !mc.level.dimension().equals(dimension)
                || mc.player.getInventory().selected != slot || !ItemStack.matches(weapon, mc.player.getMainHandItem())))
            cancel(true, "buffered_tap_equipment_changed");
        if (CombatStatus.isPhased(mc.player)) cancel(true, "phased");
        ChargeKind selected = WeaponClassifier.classify(mc.player.getMainHandItem());
        if (charging && kind == ChargeKind.CROSSBOW && (right || mc.options.keyShift.isDown())) {
            cancel(true, "native_crossbow_use_or_sneak");
            // Sneak mining takes priority even when crouching starts during a held charge.
            // The cancelled press cannot release a shot; vanilla may now continue this held mining input.
            if (mc.options.keyShift.isDown()) ownedPress = false;
        }
        boolean windup = AttackWindup.active(mc.player);
        boolean committed = AttackWindup.committed(mc.player);
        boolean defenseItem = dev.combatprototype.defense.ParryManager.isParryUseItem(mc.player.getMainHandItem());
        boolean frozenCounter = focused && defenseItem && EntityFreezeManager.isFrozen(mc.player)
                && mc.getConnection().hasChannel(dev.combatprototype.network.CounterStopStatePayload.TYPE);
        var useEdge = USE_PRESS.update(right, focused && (committed || frozenCounter
                || ClientParryState.isPhased() || defenseItem && ClientParryState.canCancelEffect() || playable && selected != ChargeKind.NONE));
        ClientAxeDefense.poll(mc, right, useEdge == UsePressLatch.Edge.VANILLA_PRESS);
        boolean handledRightEdge = useEdge == UsePressLatch.Edge.OWNED_PRESS;
        if (handledRightEdge && !committed) {
            // The same polling pass must cancel an unissued left release before processing it.
            cancel(true, "use_press");
            if (nextParryToken < Long.MAX_VALUE) {
                long parryToken = ++nextParryToken;
                byte action = ClientParryState.isOnCooldown() ? ParryInputPayload.COOLDOWN_PRESS : ParryInputPayload.PRESS;
                float forward = (mc.options.keyUp.isDown() ? 1 : 0) - (mc.options.keyDown.isDown() ? 1 : 0);
                float left = (mc.options.keyLeft.isDown() ? 1 : 0) - (mc.options.keyRight.isDown() ? 1 : 0);
                // Capture bindings at this edge, before the next movement tick; order aim before the use packet.
                if (frozenCounter) ClientParryState.noteCounterPress(parryToken);
                else {
                    mc.player.connection.send(new ServerboundMovePlayerPacket.Rot(mc.player.getYRot(), mc.player.getXRot(), mc.player.onGround()));
                    ClientParryState.notePress(parryToken);
                }
                PacketDistributor.sendToServer(new ParryInputPayload(parryToken, action, ClientParryClock.inputTick(), ClientParryClock.epoch(), forward, left));
            }
        }
        boolean phase = CombatStatus.isPhased(mc.player);
        boolean dashUsable = focused && phase && selected == ChargeKind.PUNCH && !StunManager.isStunned(mc.player)
                && !EntityFreezeManager.isFrozen(mc.player) && !CombatStatus.hasActionSession(mc.player);
        if (dashToken != 0 && (!dashUsable || handledRightEdge || mc.player != dashOwner || mc.player.getInventory().selected != dashSlot
                || ClientParryState.defenseInputToken() != dashDefense))
            cancelDashPress(true);
        if (down && !attackDown) {
            if (focused && ClientParryState.cancelOnAttackPress()) {
                ownedPress = true;
            } else if (windup) {
                ownedPress = true;
            } else if (focused && !handledRightEdge && ClientDerivedSkills.attackPress(mc)) {
                ownedPress = true;
            } else if (focused && (phase || ClientActionLocks.dashing(mc.player))) {
                ownedPress = true; // Never let either edge spill into a vanilla attack or another charge.
                if (dashUsable && !handledRightEdge && nextDashToken < Long.MAX_VALUE) {
                    dashToken = ++nextDashToken;
                    dashOwner = mc.player;
                    dashSlot = mc.player.getInventory().selected;
                    dashDefense = ClientParryState.defenseInputToken();
                    sentDashDown = true;
                    sendDash(PhaseDashInputPayload.PRESS);
                }
            } else if (playable) {
                ChargeKind chargeSelected = !mc.options.keyShift.isDown() && !right ? WeaponClassifier.classifyCharge(mc.player) : selected;
                ownedPress = chargeSelected == ChargeKind.CROSSBOW || selected == ChargeKind.SWORD
                        || selected == ChargeKind.NONE && ordinaryTimeStopPress(mc)
                        || selected == ChargeKind.PUNCH && (!mc.player.isShiftKeyDown()
                        || ClientCombatAim.cursorEntity(mc) != null);
                if (ownedPress && !handledRightEdge) start(chargeSelected);
            }
        }
        if (!down && attackDown && ownedPress) {
            ClientDerivedSkills.attackRelease();
            if (sentDashDown) {
                sendDash(PhaseDashInputPayload.RELEASE);
                sentDashDown = false;
            }
            if (charging || swordTap) {
                var hit = kind == ChargeKind.CROSSBOW ? null : ClientCombatAim.cursorEntity(mc);
                int target = hit == null ? -1 : hit.getId();
                if (charging && kind == ChargeKind.SWORD) ClientSlashState.noteRelease(token, elapsed >= required);
                send(ChargeInputPayload.RELEASE, target);
                cancel(false, "release_consumed");
                // The server may already own a time stop while its effect acknowledgement is in flight.
                // Keep cancellation possible for any punch release; outside a matching server buffer
                // the token-scoped CANCEL is a no-op and cannot undo an already executed attack.
                possibleBufferedTap = kind == ChargeKind.PUNCH || kind == ChargeKind.SWORD || ClientParryState.isTimeStopped();
            } else if (swordDerivedPress) send(ChargeInputPayload.RELEASE, -1);
            swordDerivedPress = false;
            ownedPress = false;
        }
        attackDown = down;
        // Remove queued vanilla clicks even if a very short click begins and ends between client ticks.
        if (ownedPress) while (mc.options.keyAttack.consumeClick()) { }
        if (USE_PRESS.ownsPress() || useEdge == UsePressLatch.Edge.OWNED_RELEASE)
            while (mc.options.keyUse.consumeClick()) { }
    }

    private static void start(ChargeKind selected) {
        Minecraft mc = Minecraft.getInstance();
        ChargeHud.clear();
        owner = mc.player;
        dimension = mc.level.dimension();
        weapon = owner.getMainHandItem().copy();
        slot = owner.getInventory().selected;
        kind = selected;
        swordDerivedPress = kind == ChargeKind.SWORD && ClientParryState.isTimeStopped()
                && mc.getConnection().hasChannel(dev.combatprototype.network.DerivedSkillInputPayload.TYPE);
        required = ChargeManager.threshold(kind);
        elapsed = 0;
        token = ++nextToken;
        pursuitToken=token;
        wasPursuing=(kind==ChargeKind.PUNCH || kind==ChargeKind.SWORD) && owner.isSprinting() && mc.options.keyUp.isDown();
        possibleBufferedTap = false;
        boolean coolingSword = kind == ChargeKind.SWORD && ClientActionLocks.slashCooldown();
        swordTap = coolingSword || kind == ChargeKind.NONE && ordinaryTimeStopPress(mc);
        if (!swordTap) {
            if (!ChargeControl.prepare(owner)) return;
            charging = true;
            ChargeControl.applySpeed(owner, kind);
        }
        if (mc.gameMode != null && kind != ChargeKind.NONE) mc.gameMode.stopDestroyBlock();
        // A second START can select the grab target before vanilla's end-of-tick rotation packet.
        // Keep the current aim ordered before that authoritative check, just as on RELEASE.
        send(coolingSword ? ChargeInputPayload.SWORD_TAP_START : ChargeInputPayload.START, -1);
    }

    private static boolean ordinaryTimeStopPress(Minecraft mc) {
        return ClientParryState.isTimeStopped() && !mc.player.isUsingItem()
                && ChargeControl.validPosture(mc.player)
                && (mc.hitResult == null || mc.hitResult.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK);
    }

    private static void syncAim(LocalPlayer player) {
        player.connection.send(new ServerboundMovePlayerPacket.Rot(player.getYRot(), player.getXRot(), player.onGround()));
    }
    private static void sendDash(byte action) {
        var input = new PhaseDashInputPayload(dashToken, action, ClientParryClock.epoch(), ClientParryClock.inputTick());
        if (action == PhaseDashInputPayload.PRESS) {
            if (ClientCombatAim.sendAimed(input)) return;
            syncAim(dashOwner);
        }
        PacketDistributor.sendToServer(input);
    }
    private static void cancelDashPress(boolean notifyServer) {
        if (dashToken != 0 && notifyServer && Minecraft.getInstance().getConnection() != null) sendDash(PhaseDashInputPayload.CANCEL);
        dashToken = 0;
        dashOwner = null;
        sentDashDown = false;
    }

    private static void send(byte action, int target) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() != null) {
            if (action != ChargeInputPayload.KEEP_ALIVE) CombatDiagnostics.log(
                    "client charge action={} token={} kind={} ack={}/{} target={} binding={} yaw={} pitch={} screen={} active={}",
                    action, token, kind, elapsed, required, target, mc.options.keyAttack.getKey().getName(),
                    mc.player == null ? null : mc.player.getYRot(), mc.player == null ? null : mc.player.getXRot(),
                    mc.screen == null ? "none" : mc.screen.getClass().getSimpleName(), mc.isWindowActive());
            var input = new ChargeInputPayload(token, action, target);
            if (action == ChargeInputPayload.START || action == ChargeInputPayload.SWORD_TAP_START || action == ChargeInputPayload.RELEASE) {
                if (kind != ChargeKind.CROSSBOW && ClientCombatAim.sendAimed(input)) return;
                if (mc.player != null) syncAim(mc.player);
            }
            PacketDistributor.sendToServer(input);
        }
    }

    private static void cancel(boolean notifyServer, String reason) {
        ChargeHud.clear();
        if (notifyServer) wasPursuing=false;
        if (charging || possibleBufferedTap) CombatDiagnostics.log(
                "client charge end token={} reason={} notify={} charging={} buffered={} ack={}/{}", token, reason, notifyServer, charging, possibleBufferedTap, elapsed, required);
        if ((charging || swordTap || possibleBufferedTap || swordDerivedPress) && notifyServer) {
            send(ChargeInputPayload.CANCEL, -1);
            swordDerivedPress = false;
        }
        possibleBufferedTap = false;
        charging = false;
        swordTap = false;
        if (owner != null) ChargeControl.removeSpeed(owner);
    }

    public static void receive(ChargeStatePayload state) {
        if (state.token() != token || !charging && !swordTap) {
            if (state.token() != token) CombatDiagnostics.log("client ignored ack token={} current={} charging={}", state.token(), token, charging);
            return;
        }
        if (state.ordinaryPress() && (kind == ChargeKind.SWORD || kind == ChargeKind.NONE)) {
            ChargeHud.clear();
            charging = false;
            swordTap = true;
            if (owner != null) ChargeControl.removeSpeed(owner);
            return;
        }
        if (state.kind() == ChargeKind.NONE.ordinal()) {
            cancel(false, "server_inactive");
            possibleBufferedTap = kind == ChargeKind.PUNCH || kind == ChargeKind.SWORD;
            return;
        }
        if (state.kind() != kind.ordinal() || state.requiredTicks() <= 0) { cancel(true, "invalid_server_ack"); return; }
        if (elapsed < required && state.ticks() >= state.requiredTicks())
            CombatDiagnostics.log("client full charge acknowledged token={} ticks={} required={}", token, state.ticks(), state.requiredTicks());
        elapsed = Math.max(0, state.ticks());
        required = state.requiredTicks();
        ChargeHud.acknowledge(token,elapsed,required);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void interaction(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null || mc.player.isSpectator()) return;
        poll();
        if (StunManager.isStunned(mc.player) || CombatStatus.blocksActions(mc.player)) { event.setCanceled(true); event.setSwingHand(false); return; }
        ChargeKind selected = WeaponClassifier.classify(mc.player.getMainHandItem());
        boolean blockAttack = AttackWindup.active(mc.player) || ownedPress || charging || selected == ChargeKind.SWORD
                || selected == ChargeKind.PUNCH && (!mc.player.isShiftKeyDown() || ClientCombatAim.cursorEntity(mc) != null)
                || !mc.options.keyShift.isDown() && CrossbowLock.canStart(mc.player);
        if (event.isAttack() && blockAttack || event.isUseItem() && (AttackWindup.committed(mc.player)
                || USE_PRESS.ownsPress() || ClientAxeDefense.ownsPress() || selected != ChargeKind.NONE)) {
            event.setCanceled(true);
            event.setSwingHand(false);
        }
    }

    @SubscribeEvent
    public static void movement(MovementInputUpdateEvent event) {
        if (ClientActionLocks.dashing(event.getEntity()) || AttackWindup.committed(event.getEntity())) {
            var input = event.getInput();
            input.forwardImpulse = 0; input.leftImpulse = 0;
            input.up = false; input.down = false; input.left = false; input.right = false; input.jumping = false;
            event.getEntity().setSprinting(false);
        }
        if (charging) {
            event.getInput().jumping = false;
            event.getEntity().setSprinting(false);
        }
    }

    @SubscribeEvent
    public static void screen(ScreenEvent.Opening event) { if (event.getNewScreen() != null) { cancel(true, "screen_opening"); cancelDashPress(true); ClientAxeDefense.cancel(); ClientParryState.cancelPending(true); } }
    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        clearWindup();
        cancel(false, "logout"); ownedPress = false; attackDown = false; nextToken = 0; nextParryToken = 0; owner = null;
        cancelDashPress(false); nextDashToken = 0; ClientActionLocks.clear();
        ClientAxeDefense.logout();
        USE_PRESS.reset(Minecraft.getInstance().options.keyUse.isDown());
    }
    @SubscribeEvent
    public static void clone(ClientPlayerNetworkEvent.Clone event) { clearWindup(); cancel(true, "clone"); cancelDashPress(true); ClientAxeDefense.cancel(); ClientActionLocks.clear(); }

    @SubscribeEvent
    public static void hud(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!charging || mc.options.hideGui) return;
        ChargeHud.draw(event.getGuiGraphics(),kind,token,elapsed,required);
    }
    private CombatInputHandler() {}
}
