package dev.combatprototype.charge;

import dev.combatprototype.defense.SusanooManager;
import dev.combatprototype.defense.TimeStopSwordTap;
import dev.combatprototype.defense.TimeStopOrdinaryAttack;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.CombatMod;
import dev.combatprototype.aim.CombatAim;
import dev.combatprototype.attack.ChargedAttackReleasedEvent;
import dev.combatprototype.attack.CombatDiagnostics;
import dev.combatprototype.attack.TimeStopGrabManager;
import dev.combatprototype.attack.BlackFlashWindow;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.attack.PunchPrototype;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryDamageRules;
import dev.combatprototype.defense.PerfectDodgePunch;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.ChargeStatePayload;
import dev.combatprototype.network.CombatPresentationSync;
import dev.combatprototype.network.CombatPresentationSync.ActionPhase;
import dev.combatprototype.state.ChargeKind;
import dev.combatprototype.state.ChargeProgress;
import dev.combatprototype.state.ChargeSession;
import dev.combatprototype.crossbow.CrossbowLock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Server-authoritative charge state. Every mutation runs on the server's main thread. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class ChargeManager {
    private static final Map<UUID, ActiveCharge> ACTIVE = new HashMap<>();
    private static final Map<UUID, OrdinaryPress> ORDINARY_PRESSES = new HashMap<>();
    private static final ThreadLocal<NativeAttack> ORDINARY_TARGET = new ThreadLocal<>();
    // Kept after release/cancel to reject a replayed START; removed only at disconnect/server stop.
    private static final Map<UUID, Long> LAST_TOKENS = new HashMap<>();
    private static final long HEARTBEAT_TIMEOUT_TICKS = 60;
    private record NativeAttack(ServerPlayer player, Entity target) {}

    private record OrdinaryPress(ServerPlayer player, long token, int slot, ItemStack weapon, ResourceKey<Level> dimension,
                                 ChargeKind kind, UUID timeStopSource, boolean physical, long receivedNanos) {
        OrdinaryPress(ServerPlayer player, long token, ChargeKind kind, UUID timeStopSource, boolean physical, long receivedNanos) {
            this(player, token, player.getInventory().selected, player.getMainHandItem().copy(), player.level().dimension(), kind,
                    timeStopSource, physical, receivedNanos);
        }
        boolean eligible(ServerPlayer current) {
            return current == player && validInputActor(current) && dimension.equals(current.level().dimension())
                    && current.getInventory().selected == slot
                    && WeaponClassifier.classify(current.getMainHandItem()) == kind
                    && (timeStopSource == null || timeStopSource.equals(TimeStopManager.sourceId(current)))
                    && ItemStack.isSameItemSameComponents(weapon, current.getMainHandItem());
        }
    }

    private static final class ActiveCharge {
        final ServerPlayer player;
        final ChargeSession session;
        final int slot;
        final ItemStack weapon;
        final ResourceKey<Level> dimension;
        final boolean crouchTapOnly;
        final ChargeProgress progress;
        final boolean physical;
        final long receivedNanos;
        boolean shown;
        ActionPhase presentation;
        CrossbowLock crossbow;
        long lastHeartbeat;
        int lastHudPhase;
        net.minecraft.world.phys.Vec3 step;
        long stepStart=-1, lastStep;
        CombatAim.Direction swordAim;
        long swordAimTick;

        ActiveCharge(ServerPlayer player, ChargeSession session, boolean physical, long receivedNanos) {
            this.player = player;
            this.session = session;
            this.physical = physical && session.kind() != ChargeKind.CROSSBOW;
            this.receivedNanos = receivedNanos;
            shown = !this.physical;
            slot = player.getInventory().selected;
            weapon = player.getMainHandItem().copy();
            dimension = player.level().dimension();
            lastHeartbeat = session.startedTick();
            crouchTapOnly = session.kind() == ChargeKind.PUNCH && player.isShiftKeyDown();
            progress = session.kind() == ChargeKind.CROSSBOW ? null
                    : new ChargeProgress(this.physical && session.kind() == ChargeKind.PUNCH
                            ? PunchPrototype.FULL_TICKS : threshold(session.kind()), session.startedTick());
            if (session.kind() == ChargeKind.CROSSBOW) crossbow = new CrossbowLock(player, session.token());
        }
    }

    public static int threshold(ChargeKind kind) {
        return switch (kind) {
            case PUNCH -> CombatConfig.PUNCH_CHARGE_TICKS.get();
            case SWORD -> CombatConfig.SWORD_CHARGE_TICKS.get();
            case CROSSBOW -> dev.combatprototype.config.TrialProfiles.earlyCrossbow() ? 100 : CombatConfig.CROSSBOW_CHARGE_TICKS.get();
            case NONE -> 0;
        };
    }

    public static boolean routePunchStep(ServerPlayer player,float left) {
        var charge=ACTIVE.get(player.getUUID());
        if (charge==null || charge.player!=player || charge.physical || !charge.shown || charge.session.kind()!=ChargeKind.PUNCH || charge.crouchTapOnly || !Float.isFinite(left) || left==0 || Math.abs(left)>1) return false;
        long now=player.level().getGameTime();
        if (!stillEligible(player,charge) || charge.stepStart>=0 || charge.progress.advance(now)>=charge.progress.required()
            || !CombatConfig.MICRO_DODGE_ENABLED.get() || dev.combatprototype.defense.MicroDodgeManager.cooldownRemaining(player)>0
            || player.isPassenger() || dev.combatprototype.defense.TimeStopManager.isOwnerActive(player) || dev.combatprototype.defense.EvasiveEffects.isPhased(player)) return true;
        var direction=dev.combatprototype.defense.DirectionalDodge.request(0,Math.signum(left),player.getYRot(),.25);
        if(direction==null)return true;
        var motion=new net.minecraft.world.phys.Vec3(direction.x(),0,direction.z());
        if(dev.combatprototype.defense.MicroDodgeManager.punchStep(player,motion)>0) {
            charge.stepStart=charge.lastStep=now; charge.step=motion;
            charge.progress.pause(now,4);
            dev.combatprototype.network.TrialPose.send(player,left>0?2:3);
            dev.combatprototype.defense.MicroDodgeManager.spendStep(player);
            sync(player,charge);
        }
        return true;
    }

    public static boolean isCharging(Player player) {
        ActiveCharge charge = ACTIVE.get(player.getUUID());
        return charge != null && charge.shown;
    }

    public static void rememberSwordAim(ServerPlayer player, long token, CombatAim.Direction aim) {
        ActiveCharge charge = ACTIVE.get(player.getUUID());
        if (charge == null || charge.player != player || charge.session.token() != token
                || charge.session.kind() != ChargeKind.SWORD || !stillEligible(player, charge)) return;
        charge.swordAim = aim;
        charge.swordAimTick = player.level().getGameTime();
    }

    private static CombatAim.Direction recentSwordAim(ServerPlayer player, ActiveCharge charge) {
        long age = player.level().getGameTime() - charge.swordAimTick;
        return CombatConfig.COMBAT_AIM_ENABLED.get() && age >= 0 && age <= 2 ? charge.swordAim : null;
    }

    public static void handle(ServerPlayer player, ChargeInputPayload input) {
        handle(player, input, System.nanoTime());
    }

    public static void handle(ServerPlayer player, ChargeInputPayload input, long receivedNanos) {
        if (input.token() <= 0 || input.action() < ChargeInputPayload.START || input.action() > ChargeInputPayload.ADJUST) return;
        if (input.action() == ChargeInputPayload.ADJUST) {
            AttackWindup.redirect(player, input.token(), input.directions());
            return;
        }
        if (input.action() == ChargeInputPayload.RELEASE || input.action() == ChargeInputPayload.CANCEL)
            SusanooManager.chargeRelease(player, input.token());
        if (input.action() == ChargeInputPayload.CANCEL) {
            TimeStopSwordTap.cancel(player, input.token());
            TimeStopOrdinaryAttack.cancel(player, input.token());
            AttackWindup.cancelPress(player, input.token());
        }
        if (input.action() != ChargeInputPayload.KEEP_ALIVE) CombatDiagnostics.log(
                "server charge input player={} action={} token={} target={} yaw={} pitch={} hand={}",
                player.getUUID(), input.action(), input.token(), input.targetId(), player.getYRot(), player.getXRot(), player.getMainHandItem());
        if (input.action() == ChargeInputPayload.START || input.action() == ChargeInputPayload.SWORD_TAP_START) {
            start(player, input.token(), input.action() == ChargeInputPayload.SWORD_TAP_START, receivedNanos, input.heldNanos() == 0);
            return;
        }
        OrdinaryPress tap = ORDINARY_PRESSES.get(player.getUUID());
        if (tap != null && tap.token() == input.token()) {
            if (input.action() == ChargeInputPayload.RELEASE || input.action() == ChargeInputPayload.CANCEL) {
                ORDINARY_PRESSES.remove(player.getUUID(), tap);
                sendInactive(player, tap.token());
                long held = tap.physical() && tap.kind() == ChargeKind.SWORD
                        ? PunchPrototype.verifiedHold(input.heldNanos(), receivedNanos - tap.receivedNanos()) : 0;
                if (input.action() == ChargeInputPayload.RELEASE && tap.eligible(player) && held >= 0 && !PunchPrototype.isLong(held)) {
                    ordinaryRelease(player, tap.kind(), input.token(), input.targetId(), tap.physical(), input.directions());
                }
            }
            return;
        }
        ActiveCharge charge = ACTIVE.get(player.getUUID());
        if (charge == null || charge.session.token() != input.token()) {
            if (input.action() == ChargeInputPayload.CANCEL) TimeStopGrabManager.cancelPending(player, input.token());
            return;
        }
        switch (input.action()) {
            case ChargeInputPayload.RELEASE -> {
                var aim = CombatAim.current(player);
                CombatAim.run(player, aim == null ? recentSwordAim(player, charge) : aim,
                        () -> release(player, charge, input.targetId(), receivedNanos, input.heldNanos(), input.directions()));
            }
            case ChargeInputPayload.CANCEL -> { TimeStopGrabManager.cancelPending(player); clearCharge(player, "client_cancel"); }
            case ChargeInputPayload.KEEP_ALIVE -> charge.lastHeartbeat = player.level().getGameTime();
            default -> { }
        }
    }

    private static boolean validInputActor(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && !StunManager.isStunned(player)
                && !CombatStatus.blocksActions(player) && player.containerMenu == player.inventoryMenu;
    }

    private static void start(ServerPlayer player, long token, boolean tapRequested, long receivedNanos, boolean physical) {
        if (token <= LAST_TOKENS.getOrDefault(player.getUUID(), 0L)) {
            CombatDiagnostics.log("server rejected replay player={} token={}", player.getUUID(), token); return;
        }
        LAST_TOKENS.put(player.getUUID(), token);
        if (ParryManager.cancelWindowForAttack(player) || (physical ? !AttackWindup.acceptsPress(player) : AttackWindup.pending(player)) || ORDINARY_PRESSES.containsKey(player.getUUID())
                || TimeStopGrabManager.waitingForRelease(player) || TimeStopSwordTap.waitingForRelease(player)) {
            sendInactive(player, token);
            return;
        }
        clearCharge(player, "replaced_by_start");
        ChargeKind kind = WeaponClassifier.classifyCharge(player);
        if (kind == ChargeKind.SWORD && validInputActor(player)
                && (TimeStopSwordTap.press(player, token, receivedNanos) || !physical && AttackWindup.pending(player))) {
            sendInactive(player, token);
            return;
        }
        if (tapRequested || kind == ChargeKind.SWORD && SlashCooldown.remaining(player) > 0) {
            TimeStopGrabManager.cancelPending(player);
            // This latch owns only the ordinary release. It never accumulates charge or applies a speed modifier.
            if (kind == ChargeKind.SWORD && validInputActor(player)) {
                ORDINARY_PRESSES.put(player.getUUID(), new OrdinaryPress(player, token, kind, TimeStopManager.sourceId(player), physical, receivedNanos));
                PacketDistributor.sendToPlayer(player, new ChargeStatePayload(token, ChargeKind.NONE.ordinal(), 0, 0, true));
            } else sendInactive(player, token);
            return;
        }
        if (kind == ChargeKind.NONE && validInputActor(player) && !player.isUsingItem() && ChargeControl.validPosture(player)) {
            UUID source = TimeStopManager.sourceId(player);
            if (source != null) {
                ORDINARY_PRESSES.put(player.getUUID(), new OrdinaryPress(player, token, kind, source, physical, receivedNanos));
                PacketDistributor.sendToPlayer(player, new ChargeStatePayload(token, ChargeKind.NONE.ordinal(), 0, 0, true));
                return;
            }
        }
        CombatDiagnostics.log("start player={} token={} kind={} posture={} stunned={} blocked={} menu={}", player.getUUID(), token, kind,
                player.getPose(), StunManager.isStunned(player), CombatStatus.blocksActions(player), player.containerMenu == player.inventoryMenu);
        boolean crouchEntityTap = kind == ChargeKind.PUNCH && player.isShiftKeyDown()
                && dev.combatprototype.attack.PunchHandler.targetOnRay(player, player.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE), e -> true) != null;
        if (kind == ChargeKind.NONE || (kind == ChargeKind.PUNCH && player.isShiftKeyDown() && !crouchEntityTap)
                || !validInputActor(player) || !(physical && kind != ChargeKind.CROSSBOW
                    ? ChargeControl.validPosture(player) : ChargeControl.prepare(player))) {
            TimeStopGrabManager.cancelPending(player);
            sendInactive(player, token);
            return;
        }
        if (TimeStopGrabManager.onAttackPress(player, token, receivedNanos) || !physical && AttackWindup.pending(player)) {
            sendInactive(player, token); return;
        }
        ActiveCharge charge = new ActiveCharge(player, new ChargeSession(token, kind, player.level().getGameTime()), physical, receivedNanos);
        ACTIVE.put(player.getUUID(), charge);
        if (charge.shown) {
            ChargeControl.applySpeed(player, kind);
            sync(player, charge);
        }
    }

    private static boolean stillEligible(ServerPlayer player, ActiveCharge charge) {
        return eligibilityFailure(player, charge) == null;
    }

    private static String eligibilityFailure(ServerPlayer player, ActiveCharge charge) {
        if (charge.player != player) return "player_instance_changed";
        if (!ChargeControl.validPosture(player)) return "invalid_posture_or_lifecycle";
        if (StunManager.isStunned(player)) return "stunned";
        if (CombatStatus.blocksActions(player)) return "action_blocked";
        if (player.containerMenu != player.inventoryMenu) return "menu_open";
        if (!player.level().dimension().equals(charge.dimension)) return "dimension_changed";
        if (player.getInventory().selected != charge.slot) return "slot_changed";
        if (!ItemStack.isSameItemSameComponents(charge.weapon, player.getMainHandItem())) return "weapon_components_changed";
        if (WeaponClassifier.classifyCharge(player) != charge.session.kind()) return "weapon_kind_changed";
        if (charge.session.kind() == ChargeKind.SWORD && SlashCooldown.remaining(player) > 0) return "slash_cooldown";
        return null;
    }

    private static void release(ServerPlayer player, ActiveCharge charge, int targetId, long receivedNanos, long heldNanos, int directions) {
        String failure = eligibilityFailure(player, charge);
        long serverHeld = receivedNanos - charge.receivedNanos;
        long verifiedHold = PunchPrototype.verifiedHold(heldNanos, serverHeld);
        if (failure == null && charge.physical) {
            if (verifiedHold < 0) failure = "hold_outside_receive_window";
            else if (charge.crouchTapOnly && PunchPrototype.isLong(verifiedHold)) failure = "crouched_punch_tap_only";
        }
        boolean eligible = failure == null;
        long now = player.level().getGameTime();
        int chargedTicks = progress(charge, now);
        if (charge.crossbow != null) {
            CrossbowLock crossbow = charge.crossbow;
            if (eligible) crossbow.advance(chargedTicks); // Include the exact 100-tick release opportunity.
            if (ACTIVE.get(player.getUUID()) != charge) return; // A lock hook may cancel/replace this press.
            charge.crossbow = null;
            clearCharge(player, eligible ? "crossbow_release" : "crossbow_rejected:" + failure);
            if (eligible) crossbow.release(); else crossbow.cancel();
            return;
        }
        double confirmedTicks = PunchPrototype.confirmedChargeTicks(chargedTicks, heldNanos, serverHeld);
        boolean longPress = !charge.crouchTapOnly && PunchPrototype.isLong(verifiedHold);
        boolean blackFlash = charge.session.kind() == ChargeKind.PUNCH && !charge.crouchTapOnly && CombatConfig.BLACK_FLASH_ENABLED.get()
                && BlackFlashWindow.contains(charge.progress.fullAt(), now, CombatConfig.BLACK_FLASH_WINDOW.get());
        boolean full = charge.progress.full() && !charge.crouchTapOnly;
        if (charge.physical) CombatDiagnostics.log("ordinary release token={} kind={} clientNanos={} serverNanos={} confirmedTicks={} long={} directions={}",
                charge.session.token(), charge.session.kind(), heldNanos, serverHeld, confirmedTicks, longPress, directions);
        CombatDiagnostics.log("release player={} token={} kind={} elapsed={} required={} eligible={} full={} requestedTarget={}",
                player.getUUID(), charge.session.token(), charge.session.kind(), chargedTicks, charge.progress.required(), eligible, full, targetId);
        // Consume before invoking attack/event code. Reentrant callbacks and repeated RELEASE cannot fire twice.
        clearCharge(player, eligible ? "release_consumed" : "release_rejected:" + failure);
        if (!eligible) { TimeStopGrabManager.cancelPending(player); return; }
        ChargeKind kind = charge.session.kind();
        if (kind == ChargeKind.PUNCH && !charge.crouchTapOnly && PerfectDodgePunch.remaining(player) > 0) {
            TimeStopGrabManager.cancelPending(player);
            TimeStopSwordTap.cancel(player);
            var fallback = (charge.physical ? longPress && confirmedTicks >= PunchPrototype.FULL_TICKS : full)
                    ? new ChargedAttackReleasedEvent(player, kind, chargedTicks, charge.session.token(), blackFlash) : null;
            AttackWindup.rewardedPunch(player, charge.session.token(), targetId, fallback);
            return;
        }
        if (charge.physical) {
            if (!longPress) {
                ordinaryRelease(player, kind, charge.session.token(), targetId, true, directions);
            } else {
                TimeStopGrabManager.cancelPending(player);
                TimeStopSwordTap.cancel(player);
                var punch = kind == ChargeKind.PUNCH ? PunchPrototype.charge(confirmedTicks) : null;
                var sword = kind == ChargeKind.SWORD ? new ChargedAttackReleasedEvent(player, kind,
                        (int) confirmedTicks, charge.session.token(), false) : null;
                AttackWindup.prototype(player, charge.session.token(), targetId, kind, directions, punch, sword,
                        punch != null && punch.full() && blackFlash);
            }
            return;
        }
        if (full) {
            TimeStopGrabManager.cancelPending(player);
            TimeStopSwordTap.cancel(player);
            var release = new ChargedAttackReleasedEvent(player, kind, chargedTicks, charge.session.token(), blackFlash);
            AttackWindup.charged(release);
            return;
        }
        ordinaryRelease(player, kind, charge.session.token(), targetId, false, directions);
    }

    private static void ordinaryRelease(ServerPlayer player, ChargeKind kind, long token, int target, boolean physical, int directions) {
        if (TimeStopOrdinaryAttack.defer(player, token, target)) {
            if (kind == ChargeKind.PUNCH) TimeStopGrabManager.releaseTap(player, token);
            else if (kind == ChargeKind.SWORD) TimeStopSwordTap.releaseTap(player, token);
            return;
        }
        if (physical) AttackWindup.prototype(player, token, target, kind, directions, null, null, false);
        else AttackWindup.ordinary(player, token, target);
    }

    /** Executes a committed ordinary attack through the authoritative target gate. */
    public static void ordinaryAttack(ServerPlayer player, int targetId) { resolveOrdinary(player, targetId); }

    public static dev.combatprototype.attack.OrdinaryMelee.Contact resolveOrdinary(ServerPlayer player, int targetId) {
        return resolveOrdinary(player, targetId, true);
    }

    public static dev.combatprototype.attack.OrdinaryMelee.Contact resolveOrdinary(ServerPlayer player, int targetId, boolean allowPressure) {
        if (!player.isAlive() || player.isRemoved() || player.isSpectator() || StunManager.isStunned(player) || CombatStatus.blocksActions(player)) return dev.combatprototype.attack.OrdinaryMelee.Contact.INTERRUPTED;
        if (tryNativeOrdinaryContact(player, targetId)) return dev.combatprototype.attack.OrdinaryMelee.Contact.CONTACT;
        var result = dev.combatprototype.attack.OrdinaryMelee.resolve(player, allowPressure);
        if (result != dev.combatprototype.attack.OrdinaryMelee.Contact.UNHANDLED) return result;
        Entity target = player.level().getEntity(targetId);
        if (validOrdinaryTarget(player, target)) {
            ordinaryNativeAttack(player, target);
            return dev.combatprototype.attack.OrdinaryMelee.Contact.CONTACT;
        } else {
            // Match vanilla's missed swing: an attempted attack consumes the attack-strength ticker.
            player.resetAttackStrengthTicker();
            return dev.combatprototype.attack.OrdinaryMelee.Contact.UNHANDLED;
        }
    }

    public static boolean tryNativeOrdinaryContact(ServerPlayer player, int targetId) {
        Entity target = player.level().getEntity(targetId);
        if (!validOrdinaryTarget(player, target) || dev.combatprototype.attack.ForcedHealthDamage.resolve(target) != null) return false;
        ordinaryNativeAttack(player, target);
        return true;
    }

    private static void ordinaryNativeAttack(ServerPlayer player, Entity target) {
        NativeAttack outer = ORDINARY_TARGET.get();
        if (outer != null && outer.player == player) return;
        ORDINARY_TARGET.set(new NativeAttack(player, target));
        try { player.attack(target); }
        finally {
            if (outer == null) ORDINARY_TARGET.remove();
            else ORDINARY_TARGET.set(outer);
        }
    }

    private static boolean validOrdinaryTarget(ServerPlayer player, Entity target) {
        if (target == null || target == player || !target.isAlive() || !target.isPickable() || !player.hasLineOfSight(target)) return false;
        double reach = player.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE);
        Vec3 from = player.getEyePosition();
        Vec3 to = from.add(CombatAim.look(player).scale(reach));
        // Require the requested target to intersect the server's current aim, within ordinary entity reach.
        return target.getBoundingBox().inflate(target.getPickRadius()).clip(from, to).isPresent()
                || target.getBoundingBox().contains(from);
    }

    public static void cancel(ServerPlayer player) {
        TimeStopOrdinaryAttack.cancel(player);
        TimeStopSwordTap.cancel(player);
        TimeStopGrabManager.cancelPending(player);
        clearCharge(player, "external_cancel");
    }

    private static void clearCharge(ServerPlayer player, String reason) {
        OrdinaryPress tap = ORDINARY_PRESSES.remove(player.getUUID());
        if (tap != null) sendInactive(player, tap.token());
        ActiveCharge charge = ACTIVE.remove(player.getUUID());
        if (charge != null) CombatPresentationSync.transitionAction(player, charge.presentation, null, reason);
        if (charge != null && charge.crossbow != null) charge.crossbow.cancel();
        if (charge != null) CombatDiagnostics.log("server charge end player={} token={} reason={} elapsed={}", player.getUUID(), charge.session.token(), reason, progress(charge, player.level().getGameTime()));
        ChargeControl.removeSpeed(player);
        if (charge != null) sendInactive(player, charge.session.token());
    }

    private static void sendInactive(ServerPlayer player, long token) {
        PacketDistributor.sendToPlayer(player, new ChargeStatePayload(token, ChargeKind.NONE.ordinal(), 0, 0));
    }

    private static void sync(ServerPlayer player, ActiveCharge charge) {
        long now=player.level().getGameTime();int amount=progress(charge,now);
        int required=charge.progress==null ? threshold(charge.session.kind()) : charge.progress.required();
        PacketDistributor.sendToPlayer(player, new ChargeStatePayload(charge.session.token(),charge.session.kind().ordinal(),amount,required));
        int phase=hudPhase(charge,now,amount);
        if(phase>charge.lastHudPhase){
            charge.lastHudPhase=phase;
            if(player.connection!=null && player.connection.getConnection().channel()!=null && player.connection.hasChannel(dev.combatprototype.network.ChargeHudCue.TYPE)){
                long full=charge.progress==null?charge.session.startedTick()+required:charge.progress.fullAt();
                PacketDistributor.sendToPlayer(player,new dev.combatprototype.network.ChargeHudCue(charge.session.token(),player.level().dimension().location(),full,
                    charge.session.kind()==ChargeKind.PUNCH && CombatConfig.BLACK_FLASH_ENABLED.get()?CombatConfig.BLACK_FLASH_WINDOW.get():0,
                    charge.session.kind()==ChargeKind.SWORD?CombatConfig.SLASH_FULL_HOLD_TICKS.get():0,now));
            }
        }
    }

    private static int hudPhase(ActiveCharge c,long now,int amount){
        if(c.crouchTapOnly || amount<(c.progress==null?threshold(c.session.kind()):c.progress.required()))return 0;
        return c.session.kind()==ChargeKind.PUNCH && CombatConfig.BLACK_FLASH_ENABLED.get()
                && BlackFlashWindow.contains(c.progress.fullAt(),now,CombatConfig.BLACK_FLASH_WINDOW.get())?1:2;
    }

    private static int progress(ActiveCharge charge, long now) {
        return charge.progress == null ? charge.session.elapsed(now) : charge.progress.advance(now);
    }

    static ActionPhase heldPunchPhase(long token, long shownAt, long now, long heartbeatAge) {
        return new ActionPhase(token, "ux03_punch_charge", "charge", shownAt, now + HEARTBEAT_TIMEOUT_TICKS + 1 - heartbeatAge);
    }

    private static void publishHeldPunch(ServerPlayer player, ActiveCharge charge, long levelTick, boolean opening) {
        var previous = charge.presentation;
        if (!opening && previous == null) return;
        long now = ParryManager.clock(player);
        long shownAt = opening ? now : previous.startTick();
        var next = heldPunchPhase(charge.session.token(), shownAt, now, levelTick - charge.lastHeartbeat);
        if (next.equals(previous)) return;
        charge.presentation = next;
        if (opening) CombatPresentationSync.startAction(player, next);
        else CombatPresentationSync.transitionAction(player, previous, next, "held");
    }

    @SubscribeEvent
    public static void damaged(LivingDamageEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player
                && (event.getNewDamage() > 0 || event.getReduction(DamageContainer.Reduction.ABSORPTION) > 0))
            effectiveDirectHit(player, event.getSource());
    }

    /** Also reached by our direct health subtraction, which never posts a vanilla damage event. */
    public static void effectiveDirectHit(ServerPlayer player, DamageSource source) {
        ActiveCharge charge = ACTIVE.get(player.getUUID());
        if (charge == null || charge.progress == null || charge.session.kind() != ChargeKind.SWORD || !charge.shown || !stillEligible(player, charge)
                || ParryDamageRules.classify(player, source) != ParryDamageRules.Kind.DIRECT
                || ACTIVE.get(player.getUUID()) != charge || !stillEligible(player, charge)) return;
        int delta = -CombatConfig.SWORD_DAMAGE_LOSS_TICKS.get();
        if (charge.progress.adjustOnHit(player.level().getGameTime(), delta)) sync(player, charge);
    }

    @SubscribeEvent
    public static void tick(PlayerTickEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        ActiveCharge charge = ACTIVE.get(player.getUUID());
        if (charge == null) {
            OrdinaryPress tap = ORDINARY_PRESSES.get(player.getUUID());
            if (tap != null && !tap.eligible(player)) clearCharge(player, "ordinary_sword_press_invalid");
            // Also repairs an old saved modifier left by a previous interrupted session.
            ChargeControl.removeSpeed(player);
            return;
        }
        long now = player.level().getGameTime();
        String failure = eligibilityFailure(player, charge);
        if (failure != null || now - charge.lastHeartbeat > HEARTBEAT_TIMEOUT_TICKS) {
            TimeStopGrabManager.cancelPending(player);
            clearCharge(player, failure == null ? "heartbeat_timeout" : failure);
            return;
        }
        long nanos = System.nanoTime();
        if (!charge.shown) {
            if (charge.crouchTapOnly || !PunchPrototype.isLong(nanos - charge.receivedNanos)) return;
            charge.shown = true;
            sync(player, charge);
            if (charge.physical && charge.session.kind() == ChargeKind.PUNCH) publishHeldPunch(player, charge, now, true);
        } else if (charge.presentation != null) publishHeldPunch(player, charge, now, false);
        player.setSprinting(false);
        if (!charge.physical || charge.session.kind() != ChargeKind.PUNCH) ChargeControl.applySpeed(player, charge.session.kind());
        if(charge.step!=null && now>charge.lastStep) {
            charge.lastStep=now;
            if(now-charge.stepStart>=4 || dev.combatprototype.defense.MicroDodgeManager.punchStep(player,charge.step)<.2499) charge.step=null;
        }
        int progress = progress(charge, now);
        if (charge.crossbow != null) charge.crossbow.advance(progress);
        if (charge.session.kind() == ChargeKind.SWORD && charge.progress.holdExpired(now, CombatConfig.SLASH_FULL_HOLD_TICKS.get())) {
            // Player ticks run before natural time-stop cleanup in ServerTick.Post. Both this and
            // the manual release consume the same session before starting the slash.
            CombatAim.run(player, recentSwordAim(player, charge),
                    () -> release(player, charge, -1, nanos, nanos - charge.receivedNanos, 0));
            return;
        }
        if (ACTIVE.get(player.getUUID()) == charge && ((now & 3L) == 0 || hudPhase(charge,now,progress)>charge.lastHudPhase)) sync(player, charge);
    }

    @SubscribeEvent
    public static void attack(AttackEntityEvent event) {
        var nativeAttack = ORDINARY_TARGET.get();
        if (event.getEntity() instanceof ServerPlayer player
                && (nativeAttack == null || nativeAttack.player != player || nativeAttack.target != event.getTarget())
                && (dev.combatprototype.attack.OrdinaryMelee.current(player) == null
                    || !dev.combatprototype.attack.OrdinaryMelee.current(player).owns(event.getTarget()))
                && (ACTIVE.containsKey(player.getUUID()) || ORDINARY_PRESSES.containsKey(player.getUUID()) || CrossbowLock.canStart(player))) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void nativeUse(PlayerInteractEvent.RightClickItem event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ActiveCharge charge = ACTIVE.get(player.getUUID());
            if (charge != null && charge.crossbow != null) cancel(player);
        }
    }

    public static java.util.List<UUID> crossbowTargets(Player player) {
        ActiveCharge charge = ACTIVE.get(player.getUUID());
        return charge != null && charge.player == player && charge.crossbow != null ? charge.crossbow.targets() : java.util.List.of();
    }

    @SubscribeEvent
    public static void mount(EntityMountEvent event) {
        if (event.isMounting() && event.getEntityMounting() instanceof Player player && ChargeControl.isCharging(player)) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void teleport(EntityTeleportEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !dev.combatprototype.defense.EvasiveEffects.isInternalMovement(player)) cancel(player);
    }

    @SubscribeEvent
    public static void died(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) cancel(player);
    }

    @SubscribeEvent
    public static void changedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) cancel(player);
    }

    @SubscribeEvent
    public static void changedMode(PlayerEvent.PlayerChangeGameModeEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) cancel(player);
    }

    @SubscribeEvent
    public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) cancel(player);
    }

    @SubscribeEvent
    public static void cloned(PlayerEvent.Clone event) {
        if (event.getOriginal() instanceof ServerPlayer original) cancel(original);
        if (event.getEntity() instanceof ServerPlayer player) ChargeControl.removeSpeed(player);
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            cancel(player);
            ChargeControl.removeSpeed(player);
            LAST_TOKENS.remove(player.getUUID());
        }
    }

    public static void cleanup(MinecraftServer server) {
        for (ActiveCharge charge : java.util.List.copyOf(ACTIVE.values())) clearCharge(charge.player, "server_stop");
        for (OrdinaryPress tap : java.util.List.copyOf(ORDINARY_PRESSES.values())) clearCharge(tap.player(), "server_stop");
        for (ServerPlayer player : server.getPlayerList().getPlayers()) ChargeControl.removeSpeed(player);
        ACTIVE.clear();
        LAST_TOKENS.clear();
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) { cleanup(event.getServer()); }

    private ChargeManager() { }
}
