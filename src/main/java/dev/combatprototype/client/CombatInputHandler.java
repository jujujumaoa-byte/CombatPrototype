package dev.combatprototype.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.combatprototype.CombatMod;
import dev.combatprototype.client.aim.ClientCombatAim;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.network.AttackWindupStatePayload;
import dev.combatprototype.attack.CombatDiagnostics;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.attack.PunchPrototype;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.input.UsePressLatch;
import dev.combatprototype.mixin.ClientCarriedSlotAccess;
import dev.combatprototype.mixin.ClientUseInputAccess;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.ChargeStatePayload;
import dev.combatprototype.network.InputContextInvalidationPayload;
import dev.combatprototype.network.NativeUseInputPayload;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.state.ChargeKind;
import dev.combatprototype.crossbow.CrossbowLock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.common.ItemAbilities;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/** Latches ownership for a whole physical press, including cancelled presses and quick clicks between ticks. */
@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class CombatInputHandler {
    private enum UseRoute { VANILLA, BLOCKED, PARRY, SHIELD_NATIVE_FIRST, AXE_NATIVE_FIRST }
    private static final UsePressLatch USE_PRESS = new UsePressLatch();
    private static final KeyMapping DERIVED_MODIFIER = new KeyMapping("key.combatprototype.derived_modifier",
            KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_CAPS_LOCK, "key.categories.combatprototype");
    private static boolean attackDown, ownedPress, charging, swordTap;
    private static boolean suppressAttackUntilNewEdge, suppressUseUntilNewEdge;
    private static ClientPhysicalPress attackPress, usePress, bufferedPress, parryPress, slashPress;
    private static UseRoute useRoute = UseRoute.VANILLA;
    private static boolean nativeProbe, nativePassed;
    private static byte windupPhase;
    private static LocalPlayer windupOwner;
    private static net.minecraft.client.multiplayer.ClientLevel windupLevel;
    private static boolean possibleBufferedTap, wasPursuing;
    private static long pursuitToken;
    private static boolean swordDerivedPress;
    private static long nextInput, invalidatedThrough, token, localTicks;
    private static boolean reportedClientContextBlocked;
    private static int elapsed, required;
    private static ChargeKind kind = ChargeKind.NONE;
    private static LocalPlayer owner;

    private static int releasedDirections;
    private static int redirectReleasedTick = -1;
    private static boolean crouchTapOnly;

    private static boolean meleePress() { return kind == ChargeKind.PUNCH || kind == ChargeKind.SWORD; }

    public static boolean isCharging() {
        if (!charging || attackPress == null) return false;
        Minecraft mc = Minecraft.getInstance();
        return focused(mc) && attackPress.matches(mc, mc.options.keyAttack)
                && (!meleePress() || !crouchTapOnly && PunchPrototype.isLong(System.nanoTime() - attackPress.startedNanos()));
    }

    static int windupPhase(net.minecraft.world.entity.player.Player player) {
        return player == windupOwner && player.level() == windupLevel ? windupPhase : AttackWindupStatePayload.IDLE;
    }

    static void receiveWindup(AttackWindupStatePayload state) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !mc.level.dimension().location().equals(state.dimension())
                || state.phase() < AttackWindupStatePayload.IDLE || state.phase() > AttackWindupStatePayload.PROTOTYPE) return;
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
        Minecraft mc = Minecraft.getInstance();
        return slashPress != null && candidate == slashPress.id() && focused(mc)
                && slashPress.matches(mc, mc.options.keyAttack) && !StunManager.isStunned(mc.player)
                && !CombatStatus.blocksActions(mc.player);
    }
    public static void interrupt() { invalidate("external_interrupt"); }

    static long nextPhysicalInput() { return ++nextInput; }

    static void registerKeys(RegisterKeyMappingsEvent event) { event.register(DERIVED_MODIFIER); }

    static boolean modifierHeld() { return ClientDerivedInput.modifierHeld(DERIVED_MODIFIER); }

    /** Read-only local state for diagnostics and opt-in integration tests; ticks are server acknowledgements. */
    public record Snapshot(long token, boolean charging, boolean attackDown, boolean ownedPress,
                           boolean bufferedTap, ChargeKind kind, int acknowledgedTicks, int requiredTicks) {}
    public static Snapshot snapshot() {
        return new Snapshot(token, isCharging(), attackDown, ownedPress, possibleBufferedTap, kind, elapsed, required);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void mouse(InputEvent.MouseButton.Post event) {
        edge(event.getAction(), event.getButton(), 0, true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void key(InputEvent.Key event) {
        edge(event.getAction(), event.getKey(), event.getScanCode(), false);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void scroll(InputEvent.MouseScrollingEvent event) {
        if (Minecraft.getInstance().screen == null && (event.getScrollDeltaX() != 0 || event.getScrollDeltaY() != 0))
            invalidate("hotbar_scroll");
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void tick(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        validate(mc);
        ClientDerivedInput.tickHolds(mc);
        if (!mc.options.keyUp.isDown() || mc.options.keyDown.isDown() || mc.options.keyShift.isDown()) wasPursuing = false;
        int redirectAge = mc.player == null ? -1 : mc.player.tickCount - redirectReleasedTick;
        if (redirectReleasedTick >= 0 && redirectAge >= 1 && redirectAge <= 2 && !AttackWindup.committed(mc.player)) {
            int keys = movementKeys(mc);
            if (keys != releasedDirections) {
                releasedDirections = keys;
                send(ChargeInputPayload.ADJUST, -1, 0, keys);
            }
        }
        if (!charging) return;
        localTicks++;
        if (isCharging()) {
            owner.setSprinting(false);
            if (kind != ChargeKind.PUNCH) ChargeControl.applySpeed(owner, kind);
        }
        if (localTicks % 10 == 0) send(ChargeInputPayload.KEEP_ALIVE, -1);
    }

    private static boolean matches(KeyMapping mapping, int key, int scan, boolean mouse) {
        return mouse ? mapping.matchesMouse(key) : mapping.matches(key, scan);
    }

    private static void edge(int action, int key, int scan, boolean mouse) {
        Minecraft mc = Minecraft.getInstance();
        boolean attack = matches(mc.options.keyAttack, key, scan, mouse);
        boolean use = matches(mc.options.keyUse, key, scan, mouse);
        boolean back = matches(mc.options.keyDown, key, scan, mouse);
        boolean sneak = matches(mc.options.keyShift, key, scan, mouse);
        boolean modifier = matches(DERIVED_MODIFIER, key, scan, mouse);
        boolean releasingAttack = attack && action == GLFW.GLFW_RELEASE;
        long releasedAt = releasingAttack ? System.nanoTime() : 0;
        int directions = releasingAttack ? movementKeys(mc) : 0;
        validate(mc);
        if (action == GLFW.GLFW_REPEAT) {
            if (attack && (ownedPress || suppressAttackUntilNewEdge)) drain(mc.options.keyAttack);
            if (use && suppressUse()) drain(mc.options.keyUse);
            return;
        }
        if (action == GLFW.GLFW_RELEASE) {
            if (modifier) ClientDerivedInput.modifierRelease();
            if (use) releaseUse(mc);
            if (attack) releaseAttack(mc, releasedAt, directions);
            if (back) ClientDerivedInput.backRelease();
            if (sneak) ClientDerivedInput.sneakRelease();
            return;
        }
        if (action != GLFW.GLFW_PRESS || !focused(mc)) return;
        if (changesContext(mc, key, scan, mouse)) {
            invalidate("equipment_or_screen_binding");
            return;
        }
        attack &= mc.options.keyAttack.isConflictContextAndModifierActive();
        use &= mc.options.keyUse.isConflictContextAndModifierActive();
        back &= mc.options.keyDown.isConflictContextAndModifierActive();
        sneak &= mc.options.keyShift.isConflictContextAndModifierActive();
        modifier &= DERIVED_MODIFIER.isConflictContextAndModifierActive();
        if (modifier && !sharedModifierBinding(mc, key, scan, mouse)) {
            ClientDerivedInput.modifierPress(mc, DERIVED_MODIFIER);
        }
        // If controls share a physical binding, Use gets the edge before Attack can claim it.
        if (use && (mc.options.keyUse.isDown() || mc.options.keyAttack.isDown())) {
            if (attack) {
                suppressAttackUntilNewEdge = true;
                drain(mc.options.keyAttack);
            }
            if (!USE_PRESS.isDown()) pressUse(mc);
        } else if (attack && mc.options.keyAttack.isDown() && !attackDown) {
            pressAttack(mc);
        } else if (!use && !attack && !modifier && back != sneak && !otherMovementBinding(mc, key, scan, mouse)) {
            if (back && mc.options.keyDown.isDown()) ClientDerivedInput.backPress(mc, useConflict(mc) || attackConflict(mc));
            if (sneak) ClientDerivedInput.sneakPress(mc, useConflict(mc) || attackConflict(mc));
        }
    }

    private static boolean sharedModifierBinding(Minecraft mc, int key, int scan, boolean mouse) {
        for (KeyMapping mapping : mc.options.keyMappings) {
            if (mapping != DERIVED_MODIFIER && activeMatch(mapping, key, scan, mouse)) return true;
        }
        return false;
    }

    private static boolean otherMovementBinding(Minecraft mc, int key, int scan, boolean mouse) {
        return activeMatch(mc.options.keyUp, key, scan, mouse) || activeMatch(mc.options.keyLeft, key, scan, mouse)
                || activeMatch(mc.options.keyRight, key, scan, mouse) || activeMatch(mc.options.keyJump, key, scan, mouse)
                || activeMatch(mc.options.keySprint, key, scan, mouse);
    }

    private static boolean activeMatch(KeyMapping mapping, int key, int scan, boolean mouse) {
        return matches(mapping, key, scan, mouse) && mapping.isConflictContextAndModifierActive();
    }

    private static boolean useConflict(Minecraft mc) {
        return USE_PRESS.isDown() || mc.options.keyUse.isDown() || mc.player.isUsingItem();
    }

    private static boolean attackConflict(Minecraft mc) {
        return attackDown || mc.options.keyAttack.isDown();
    }

    private static boolean changesContext(Minecraft mc, int key, int scan, boolean mouse) {
        if (matches(mc.options.keySwapOffhand, key, scan, mouse) || matches(mc.options.keyInventory, key, scan, mouse)
                || matches(mc.options.keyChat, key, scan, mouse) || matches(mc.options.keyCommand, key, scan, mouse)) return true;
        for (int i = 0; i < mc.options.keyHotbarSlots.length; i++) {
            if (i != mc.player.getInventory().selected && matches(mc.options.keyHotbarSlots[i], key, scan, mouse)) return true;
        }
        return false;
    }

    private static boolean focused(Minecraft mc) {
        return mc.player != null && mc.level != null && mc.getConnection() != null && !clientContextBlocked(mc)
                && mc.player.isAlive() && !mc.player.isSpectator();
    }

    private static boolean clientContextBlocked(Minecraft mc) {
        return mc.screen != null || mc.getOverlay() != null || !mc.isWindowActive();
    }

    private static boolean sneaking(Minecraft mc) {
        return mc.options.keyShift.isDown() || mc.player.isShiftKeyDown();
    }

    private static void validate(Minecraft mc) {
        if (!focused(mc)) {
            invalidate("screen_focus_or_lifecycle");
            return;
        }
        clientContextChanged("gameplay_context_restored");
        ClientDerivedInput.validate(mc, DERIVED_MODIFIER, useConflict(mc), attackConflict(mc));
        boolean stunned = StunManager.isStunned(mc.player);
        if (ownedPress && attackPress != null && (!attackPress.matches(mc, mc.options.keyAttack) || stunned)
                || bufferedPress != null && (!bufferedPress.matches(mc, mc.options.keyAttack) || stunned)) {
            invalidateAttack("attack_context_changed");
        }
        if (suppressUse() && usePress != null && (!usePress.matches(mc, mc.options.keyUse) || stunned)
                || parryPress != null && (!parryPress.matches(mc, mc.options.keyUse) || stunned)) {
            invalidateUse("use_context_changed");
        }
        if ((charging || swordTap || swordDerivedPress || bufferedPress != null) && (CombatStatus.blocksActions(mc.player)
                || charging && !ChargeControl.validPosture(mc.player))) {
            invalidateAttack("attack_posture_changed");
        }
        if (slashPress != null && !isCurrentSwordPress(slashPress.id())) clearSlashPress();
        if (charging && kind == ChargeKind.CROSSBOW && (USE_PRESS.isDown() || sneaking(mc) || !CrossbowLock.canStart(mc.player))) {
            cancel(true, "native_crossbow_use_or_sneak");
            if (sneaking(mc)) ownedPress = false; // Allow the established sneak-mining handoff.
        }
        if (ClientAxeDefense.ownsPress() && !ClientAxeDefense.eligible(mc)) invalidateUse("axe_context_changed");
        if (parryPress != null && !ClientParryState.awaitingWindow(parryPress.id())) parryPress = null;
    }

    private static UseRoute useRoute(Minecraft mc, ClientPhysicalPress press, boolean frozenCounter, boolean committed) {
        LocalPlayer player = press.player();
        if (committed || StunManager.isStunned(player)) return UseRoute.BLOCKED;
        if (frozenCounter || ClientParryState.isPhased() || ClientParryState.isOrdinaryPhased()) return UseRoute.PARRY;
        if (CombatStatus.blocksActions(player)) return UseRoute.BLOCKED;
        ChargeKind selected = WeaponClassifier.classify(press.mainHand());
        boolean target = press.hit() != null && press.hit().getType() != HitResult.Type.MISS;
        boolean crouched = sneaking(mc);
        if (selected == ChargeKind.PUNCH)
            return !press.offHand().isEmpty() || crouched && target ? UseRoute.VANILLA : UseRoute.PARRY;
        if (selected != ChargeKind.SWORD) return ClientAxeDefense.eligible(mc) ? UseRoute.AXE_NATIVE_FIRST : UseRoute.VANILLA;
        if (press.offHand().canPerformAction(ItemAbilities.SHIELD_BLOCK)) {
            if (crouched || CombatConfig.SHIELD_PRIORITY.get()) return UseRoute.VANILLA;
            if (target) return UseRoute.SHIELD_NATIVE_FIRST;
        }
        if (crouched && target) return UseRoute.VANILLA;
        return UseRoute.PARRY;
    }

    private static void pressUse(Minecraft mc) {
        suppressUseUntilNewEdge = false;
        ClientDerivedInput.useStarted();
        usePress = ClientPhysicalPress.capture(mc, mc.options.keyUse, nextPhysicalInput());
        boolean frozenCounter = ParryManager.isParryUseItem(usePress.mainHand()) && EntityFreezeManager.isFrozen(mc.player)
                && mc.getConnection().hasChannel(dev.combatprototype.network.CounterStopStatePayload.TYPE);
        useRoute = useRoute(mc, usePress, frozenCounter, AttackWindup.committed(mc.player));
        USE_PRESS.update(true, useRoute != UseRoute.VANILLA);
        usePress.log("down", useRoute.name());
        if (useRoute == UseRoute.VANILLA) {
            if (charging && kind == ChargeKind.CROSSBOW) cancel(true, "native_crossbow_use");
            return;
        }
        drain(mc.options.keyUse);
        if (useRoute == UseRoute.PARRY) sendParry(usePress, frozenCounter);
        else if (useRoute == UseRoute.SHIELD_NATIVE_FIRST || useRoute == UseRoute.AXE_NATIVE_FIRST)
            probeNative(usePress, useRoute == UseRoute.AXE_NATIVE_FIRST);
    }

    private static ParryInputPayload parryInput(Minecraft mc, long id) {
        byte action = ClientParryState.isOnCooldown() ? ParryInputPayload.COOLDOWN_PRESS : ParryInputPayload.PRESS;
        float forward = (mc.options.keyUp.isDown() ? 1 : 0) - (mc.options.keyDown.isDown() ? 1 : 0);
        float left = (mc.options.keyLeft.isDown() ? 1 : 0) - (mc.options.keyRight.isDown() ? 1 : 0);
        return new ParryInputPayload(id, action, ClientParryClock.inputTick(), ClientParryClock.epoch(), forward, left);
    }

    private static void sendParry(ClientPhysicalPress press, boolean frozenCounter) {
        Minecraft mc = Minecraft.getInstance();
        ClientDerivedInput.attackCancel();
        syncCarriedSlot(mc);
        if (frozenCounter) ClientParryState.noteCounterPress(press.id());
        else {
            syncAim(mc.player);
            ClientParryState.notePress(press.id());
        }
        parryPress = press;
        PacketDistributor.sendToServer(parryInput(mc, press.id()));
    }

    private static void probeNative(ClientPhysicalPress press, boolean axe) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gameMode == null || mc.gameMode.isDestroying() || mc.player.isHandsBusy() || mc.player.isUsingItem()) return;
        int targetKind = NativeUseInputPayload.AIR;
        long target = 0;
        if (press.hit() instanceof BlockHitResult block && block.getType() == HitResult.Type.BLOCK) {
            targetKind = NativeUseInputPayload.BLOCK;
            target = block.getBlockPos().asLong();
        } else if (press.hit() instanceof EntityHitResult entity) {
            targetKind = NativeUseInputPayload.ENTITY;
            target = entity.getEntity().getId();
        }
        syncCarriedSlot(mc);
        syncAim(mc.player);
        PacketDistributor.sendToServer(new NativeUseInputPayload(press.id(), NativeUseInputPayload.BEGIN, targetKind, target, null));
        nativeProbe = true;
        nativePassed = false;
        try {
            ((ClientUseInputAccess) mc).combatprototype$startUseItem();
        } finally {
            nativeProbe = false;
            ParryInputPayload fallback = null;
            boolean useFallback = nativePassed && usePress == press && focused(mc) && press.matches(mc, mc.options.keyUse);
            if (useFallback && axe) ClientAxeDefense.propose(press.id());
            else if (useFallback) {
                fallback = parryInput(mc, press.id());
                ClientParryState.expectNativeFallback(press.id());
                parryPress = press;
            }
            PacketDistributor.sendToServer(new NativeUseInputPayload(press.id(), NativeUseInputPayload.END,
                    targetKind, target, fallback, useFallback && axe));
            if (axe && !useFallback && usePress == press) {
                useRoute = UseRoute.VANILLA;
                USE_PRESS.reset(true);
            }
        }
    }

    public static boolean probingShieldUse() { return nativeProbe && useRoute == UseRoute.SHIELD_NATIVE_FIRST; }

    public static void nativeProbePassed() { if (nativeProbe) nativePassed = true; }

    private static void releaseUse(Minecraft mc) {
        if (usePress != null) usePress.log("up", useRoute.name());
        if (suppressUse()) drain(mc.options.keyUse);
        ClientAxeDefense.release();
        USE_PRESS.update(false, false);
        usePress = null;
        useRoute = UseRoute.VANILLA;
        suppressUseUntilNewEdge = false;
    }

    private static boolean suppressUse() {
        return suppressUseUntilNewEdge || USE_PRESS.ownsPress() || ClientAxeDefense.ownsPress();
    }

    private static void pressAttack(Minecraft mc) {
        attackDown = true;
        ClientDerivedInput.attackStarted();
        redirectReleasedTick = -1;
        suppressAttackUntilNewEdge = false;
        attackPress = ClientPhysicalPress.capture(mc, mc.options.keyAttack, nextPhysicalInput());
        boolean phase = CombatStatus.isPhased(mc.player);
        ChargeKind selected = WeaponClassifier.classify(attackPress.mainHand());
        boolean block = attackPress.hit() instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK;
        boolean crouchMining = selected == ChargeKind.PUNCH && sneaking(mc) && block && !CombatStatus.blocksActions(mc.player);
        String route = "vanilla";
        ownedPress = true;
        if (CombatStatus.isOrdinaryPhased(mc.player) || StunManager.isStunned(mc.player) || AttackWindup.committed(mc.player)
                || windupPhase(mc.player) == AttackWindupStatePayload.CANCELABLE) {
            ClientDerivedInput.attackCancel();
            route = "blocked_or_cancel";
        } else if (attackPress.modifier() && ClientDerivedInput.attackPress(mc, attackPress, useConflict(mc))) {
            route = "derived";
        } else if (crouchMining) {
            ClientDerivedInput.attackCancel();
            ClientParryState.cancelOnAttackPress();
            ownedPress = false;
            route = "vanilla_mining";
        } else if (ClientParryState.cancelOnAttackPress()) {
            ClientDerivedInput.attackCancel();
            route = "cancel_parry";
        } else if (!attackPress.modifier() && ClientDerivedInput.attackPress(mc, attackPress, useConflict(mc))) {
            route = "derived";
        } else if (phase || ClientActionLocks.dashing(mc.player)) {
            route = "phase";
        } else if (!CombatStatus.blocksActions(mc.player)) {
            ChargeKind chargeSelected = !sneaking(mc) && !USE_PRESS.isDown() ? WeaponClassifier.classifyCharge(mc.player) : selected;
            ownedPress = chargeSelected == ChargeKind.CROSSBOW || selected == ChargeKind.SWORD
                    || selected == ChargeKind.NONE && !attackPress.modifier() && ordinaryTimeStopPress(mc)
                    || selected == ChargeKind.PUNCH && (!sneaking(mc) || !block && ClientCombatAim.cursorEntity(mc) != null);
            if (ownedPress) {
                route = "legacy_attack";
                start(chargeSelected);
            }
        }
        attackPress.log("down", route);
        if (ownedPress) drain(mc.options.keyAttack);
    }

    private static void releaseAttack(Minecraft mc, long releasedAt, int directions) {
        if (attackPress != null) attackPress.log("up", ownedPress ? "combat" : "vanilla");
        if (attackDown && ownedPress && attackPress != null) {
            ClientDerivedInput.attackRelease(attackPress.id());
            long held = Math.max(0, releasedAt - attackPress.startedNanos());
            if (charging || swordTap) {
                var hit = kind == ChargeKind.CROSSBOW ? null : ClientCombatAim.cursorEntity(mc);
                int target = hit == null ? -1 : hit.getId();
                boolean redirectable = kind == ChargeKind.PUNCH && !PunchPrototype.isLong(held);
                send(ChargeInputPayload.RELEASE, target, held, directions);
                cancel(false, "release_consumed");
                if (meleePress() || ClientParryState.isTimeStopped()) {
                    possibleBufferedTap = true;
                    bufferedPress = attackPress;
                }
                if (redirectable) {
                    releasedDirections = directions;
                    redirectReleasedTick = mc.player.tickCount;
                }
            } else if (swordDerivedPress) {
                send(ChargeInputPayload.RELEASE, -1, held, directions);
            }
            swordDerivedPress = false;
        }
        if (ownedPress || suppressAttackUntilNewEdge) drain(mc.options.keyAttack);
        attackPress = null;
        attackDown = false;
        ownedPress = false;
        suppressAttackUntilNewEdge = false;
    }

    public static void clientContextChanged(String reason) {
        if (clientContextBlocked(Minecraft.getInstance()) != reportedClientContextBlocked) invalidate(reason);
    }

    private static void invalidate(String reason) {
        Minecraft mc = Minecraft.getInstance();
        var connection = mc.getConnection();
        boolean blocked = clientContextBlocked(mc);
        boolean changed = blocked != reportedClientContextBlocked;
        if (mc.player != null && connection != null && connection.hasChannel(InputContextInvalidationPayload.TYPE)
                && (changed || nextInput > invalidatedThrough)) {
            if (changed) nextPhysicalInput();
            invalidatedThrough = nextInput;
            reportedClientContextBlocked = blocked;
            PacketDistributor.sendToServer(new InputContextInvalidationPayload(invalidatedThrough, blocked));
            CombatDiagnostics.log("client input invalidated_through={} blocked={} reason={}", invalidatedThrough, blocked, reason);
        }
        invalidateAttack(reason);
        invalidateUse(reason);
        ClientDerivedInput.cancelPendingInputs();
    }

    private static void invalidateAttack(String reason) {
        if (attackPress != null) attackPress.log("cancel", reason);
        if (attackDown && ownedPress) suppressAttackUntilNewEdge = true;
        cancel(true, reason);
        clearSlashPress();
        ClientDerivedInput.attackCancel();
        attackPress = null;
        attackDown = false;
        ownedPress = false;
    }

    private static void clearSlashPress() {
        if (slashPress == null) return;
        slashPress = null;
        ClientSlashState.noteRelease(0, false);
    }

    private static void invalidateUse(String reason) {
        if (usePress != null) usePress.log("cancel", reason);
        if (USE_PRESS.isDown() && suppressUse()) suppressUseUntilNewEdge = true;
        ClientAxeDefense.cancel();
        ClientParryState.cancelPending(true);
        usePress = null;
        parryPress = null;
        USE_PRESS.reset(false);
        useRoute = UseRoute.VANILLA;
    }

    private static void drain(KeyMapping binding) {
        while (binding.consumeClick()) { }
    }

    static void syncCarriedSlot(Minecraft mc) {
        if (mc.gameMode != null) ((ClientCarriedSlotAccess) mc.gameMode).combatprototype$syncCarriedSlot();
    }


    private static void start(ChargeKind selected) {
        Minecraft mc = Minecraft.getInstance();
        ChargeHud.clear();
        owner = mc.player;
        kind = selected;
        swordDerivedPress = kind == ChargeKind.SWORD && ClientParryState.isTimeStopped()
                && mc.getConnection().hasChannel(dev.combatprototype.network.DerivedSkillInputPayload.TYPE);
        required = kind == ChargeKind.PUNCH ? PunchPrototype.FULL_TICKS : ChargeManager.threshold(kind);
        elapsed = 0;
        token = attackPress.id();
        pursuitToken=token;
        wasPursuing=(kind==ChargeKind.PUNCH || kind==ChargeKind.SWORD) && owner.isSprinting() && mc.options.keyUp.isDown();
        possibleBufferedTap = false;
        bufferedPress = null;
        crouchTapOnly = kind == ChargeKind.PUNCH && sneaking(mc);
        boolean coolingSword = kind == ChargeKind.SWORD && ClientActionLocks.slashCooldown();
        swordTap = coolingSword || kind == ChargeKind.NONE && ordinaryTimeStopPress(mc);
        if (!swordTap) {
            if (!(meleePress() ? ChargeControl.validPosture(owner) : ChargeControl.prepare(owner))) return;
            charging = true;
            if (!meleePress()) ChargeControl.applySpeed(owner, kind);
        }
        if (mc.gameMode != null && kind != ChargeKind.NONE) mc.gameMode.stopDestroyBlock();
        // A second START can select the grab target before vanilla's end-of-tick rotation packet.
        // Keep the current aim ordered before that authoritative check, just as on RELEASE.
        syncCarriedSlot(mc);
        if (kind == ChargeKind.SWORD && !swordTap) slashPress = attackPress;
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
    private static void send(byte action, int target) {
        send(action, target, 0, 0);
    }

    private static void send(byte action, int target, long held, int directions) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() != null) {
            if (action != ChargeInputPayload.KEEP_ALIVE) CombatDiagnostics.log(
                    "client charge action={} token={} kind={} ack={}/{} target={} binding={} yaw={} pitch={} screen={} active={}",
                    action, token, kind, elapsed, required, target, mc.options.keyAttack.getKey().getName(),
                    mc.player == null ? null : mc.player.getYRot(), mc.player == null ? null : mc.player.getXRot(),
                    mc.screen == null ? "none" : mc.screen.getClass().getSimpleName(), mc.isWindowActive());
            var input = new ChargeInputPayload(token, action, target, held, directions);
            if (action == ChargeInputPayload.START || action == ChargeInputPayload.SWORD_TAP_START || action == ChargeInputPayload.RELEASE) {
                if (kind != ChargeKind.CROSSBOW && ClientCombatAim.sendAimed(input)) return;
                if (mc.player != null) syncAim(mc.player);
            }
            PacketDistributor.sendToServer(input);
        }
    }

    private static int movementKeys(Minecraft mc) {
        return (mc.options.keyUp.isDown() ? PunchPrototype.FORWARD_KEY : 0)
                | (mc.options.keyDown.isDown() ? PunchPrototype.BACK_KEY : 0)
                | (mc.options.keyLeft.isDown() ? PunchPrototype.LEFT_KEY : 0)
                | (mc.options.keyRight.isDown() ? PunchPrototype.RIGHT_KEY : 0);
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
        bufferedPress = null;
        redirectReleasedTick = -1;
        crouchTapOnly = false;
        charging = false;
        swordTap = false;
        elapsed = required = 0;
        if (owner != null) ChargeControl.removeSpeed(owner);
    }

    public static void receive(ChargeStatePayload state) {
        if (state.token() != token || !charging && !swordTap) {
            if (state.token() != token) CombatDiagnostics.log("client ignored ack token={} current={} charging={}", state.token(), token, charging);
            return;
        }
        validate(Minecraft.getInstance());
        if (!charging && !swordTap) return;
        if (state.ordinaryPress() && (kind == ChargeKind.SWORD || kind == ChargeKind.NONE)) {
            ChargeHud.clear();
            charging = false;
            swordTap = true;
            if (owner != null) ChargeControl.removeSpeed(owner);
            return;
        }
        if (state.kind() == ChargeKind.NONE.ordinal()) {
            cancel(false, "server_inactive");
            return;
        }
        if (state.kind() != kind.ordinal() || state.requiredTicks() <= 0) { cancel(true, "invalid_server_ack"); return; }
        if (!isCharging()) return;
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
        validate(mc);
        boolean blocked = !focused(mc) || StunManager.isStunned(mc.player) || CombatStatus.blocksActions(mc.player);
        if (blocked || event.isAttack() && (AttackWindup.active(mc.player) || ownedPress || suppressAttackUntilNewEdge)
                || event.isUseItem() && (AttackWindup.committed(mc.player) || suppressUse() && !nativeProbe)) {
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
        if (isCharging()) {
            event.getInput().jumping = false;
            event.getEntity().setSprinting(false);
        }
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        clearWindup();
        cancel(false, "logout");
        ClientActionLocks.clear();
        ClientAxeDefense.logout();
        attackPress = usePress = bufferedPress = parryPress = slashPress = null;
        attackDown = ownedPress = swordDerivedPress = nativeProbe = false;
        USE_PRESS.reset(false);
        suppressAttackUntilNewEdge = suppressUseUntilNewEdge = false;
        useRoute = UseRoute.VANILLA;
        nextInput = invalidatedThrough = 0;
        reportedClientContextBlocked = false;
        owner = null;
    }
    @SubscribeEvent
    public static void clone(ClientPlayerNetworkEvent.Clone event) { clearWindup(); invalidate("clone"); ClientActionLocks.clear(); }

    @SubscribeEvent
    public static void hud(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!isCharging() || mc.options.hideGui) return;
        ChargeHud.draw(event.getGuiGraphics(),kind,token,elapsed,required);
    }
    private CombatInputHandler() {}
}
