package dev.combatprototype.attack;

import dev.combatprototype.CombatMod;
import dev.combatprototype.aim.CombatAim;
import dev.combatprototype.aim.CombatFacing;
import dev.combatprototype.network.CombatFacingPayload;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.charge.SlashCooldown;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.PerfectDodgePunch;
import dev.combatprototype.defense.TimeStopOrdinaryAttack;
import dev.combatprototype.network.AttackWindupStatePayload;
import dev.combatprototype.network.CombatPresentationSync;
import dev.combatprototype.network.CombatPresentationSync.ActionPhase;
import dev.combatprototype.network.MeleeVisualPayload;
import dev.combatprototype.network.MeleeVisualPayload.Phase;
import dev.combatprototype.playerrage.PlayerRage;
import dev.combatprototype.state.ChargeKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToIntFunction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Authoritative delay between a consumed ordinary/charged release and its single attack execution. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class AttackWindup {
    static final String SWEEP_ACTION = "ux03_sword_sweep";
    private static final ResourceLocation SPEED = ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "attack_windup_speed");
    private static final Map<UUID, Attack> PENDING = new HashMap<>();
    private static final Map<UUID, Long> RECOVERY_FLOORS = new HashMap<>();
    public static ToIntFunction<Player> clientPhase = ignored -> AttackWindupStatePayload.IDLE;

    private static final class Attack {
        final ServerPlayer player;
        final ServerLevel level;
        final long token, started;
        final int targetId, slot, ticks;
        final ChargeKind kind;
        final ItemStack weapon;
        ItemStack components;
        final ChargedAttackReleasedEvent release;
        final boolean rewardedPunch;
        final float releaseYaw;
        final CombatAim.Direction aim;
        CombatFacingPayload facing;
        boolean lockSent;
        Prototype prototype;
        ActionPhase representative;

        Attack(ServerPlayer player, long token, int targetId, ChargeKind kind, ChargedAttackReleasedEvent release,
               boolean rewardedPunch) {
            this.player = player;
            this.token = token;
            this.targetId = targetId;
            this.kind = kind;
            this.release = release;
            this.rewardedPunch = rewardedPunch;
            aim = CombatAim.current(player);
            releaseYaw = CombatAim.yaw(player);
            level = player.serverLevel();
            started = ParryManager.clock(player);
            slot = player.getInventory().selected;
            weapon = player.getMainHandItem();
            components = weapon.copy();
            ticks = kind == ChargeKind.PUNCH ? 4 : 6;
        }

        void visual(Phase phase) {
            if (rewardedPunch || release != null && (kind == ChargeKind.SWORD || release.source() != ChargedAttackReleasedEvent.Source.CHARGED)) return;
            var move = release != null ? MeleeVisualPayload.Move.HEAVY : kind == ChargeKind.SWORD ? MeleeVisualPayload.Move.SWORD : MeleeVisualPayload.Move.JAB;
            MeleeVisualPayload.emit(player, token, move, phase);
        }

        long age() { return ParryManager.clock(player) - started; }
        boolean committed() {
            if (prototype == null) return age() >= ticks - 2;
            return prototype.timing.committed(age());
        }
        boolean equipmentMatches() {
            ItemStack current = player.getMainHandItem();
            return player.getInventory().selected == slot && (weapon.isEmpty() || current == weapon)
                    && ItemStack.matches(components, current) && WeaponClassifier.classify(current) == kind;
        }
        boolean valid() { return player.level() == level && eligible(player) && equipmentMatches(); }
    }

    private record Intent(long token, int target, PunchPrototype.Selection selection, PunchPrototype.Charge charge,
                          ChargedAttackReleasedEvent sword, boolean blackFlash, CombatAim.Direction aim, float yaw,
                          boolean grounded) {}

    private static final class Prototype {
        final Intent intent;
        final long id = dev.combatprototype.defense.PerfectCounterattack.nextActionId();
        final PunchPrototype.Timing timing;
        final PunchPrototype.InputBuffer<Intent> buffered = new PunchPrototype.InputBuffer<>();
        PlayerRage.Attack rage;

        Prototype(Intent intent) {
            this.intent = intent;
            timing = new PunchPrototype.Timing(intent.selection, intent.sword != null);
        }
    }

    public static boolean acceptsPress(ServerPlayer player) {
        var attack = current(player);
        return attack == null || attack.prototype != null && !attack.committed();
    }

    public static void redirect(ServerPlayer player, long token, int keys) {
        var attack = current(player);
        if (attack == null || attack.token != token || !attack.valid() || attack.committed()) return;
        var p = attack.prototype;
        if (p == null || !p.timing.redirect(attack.age(), PunchPrototype.select(keys, player.isSprinting()))) return;
        CombatFacing.end(player, attack.facing);
        attack.facing = CombatFacing.begin(player, p.intent.aim, (int) (p.timing.cycle + 1 - attack.age()));
        publishPrototypeWindup(attack, true);
        CombatDiagnostics.log("ordinary redirect attack={} route={} startup={}", p.id, p.timing.selection.move(), p.timing.startup);
    }

    public static boolean prototype(ServerPlayer player, long token, int target, ChargeKind kind, int keys,
                                    PunchPrototype.Charge charge, ChargedAttackReleasedEvent sword, boolean blackFlash) {
        if (kind != ChargeKind.PUNCH && kind != ChargeKind.SWORD || !eligible(player)
                || WeaponClassifier.classify(player.getMainHandItem()) != kind || SwordSlashHandler.isSlashing(player)) return false;
        var selection = kind == ChargeKind.SWORD ? null : charge != null
                ? new PunchPrototype.Selection(PunchPrototype.CHARGED, 0, 0)
                : PunchPrototype.select(keys, player.isSprinting());
        var aim = CombatAim.current(player);
        if (aim == null) aim = new CombatAim.Direction(player.getLookAngle(), player.getYRot(), player.getXRot());
        var intent = new Intent(token, target, selection, charge, sword, blackFlash, aim, aim.yaw(), player.onGround());
        var attack = current(player);
        if (attack == null) return beginPrototype(player, intent);
        if (attack.prototype == null || attack.kind != kind || !attack.valid() || attack.committed()) return false;
        long now = ParryManager.clock(player);
        if (attack.prototype.buffered.peek(now) != null) return false;
        if (attack.age() >= attack.prototype.timing.link()) {
            remove(attack, false);
            return beginPrototype(player, intent);
        }
        return attack.prototype.buffered.offer(intent, now);
    }

    private static boolean beginPrototype(ServerPlayer player, Intent intent) {
        var kind = intent.selection == null ? ChargeKind.SWORD : ChargeKind.PUNCH;
        if (!eligible(player) || pending(player) || ParryManager.clock(player) < RECOVERY_FLOORS.getOrDefault(player.getUUID(), 0L)
                || WeaponClassifier.classify(player.getMainHandItem()) != kind
                || SwordSlashHandler.isSlashing(player) || intent.sword != null && SlashCooldown.remaining(player) > 0) return false;
        var attack = new Attack(player, intent.token, intent.target, kind, intent.sword, false);
        attack.prototype = new Prototype(intent);
        PENDING.put(player.getUUID(), attack);
        attack.facing = CombatFacing.begin(player, intent.aim, attack.prototype.timing.cycle + 1);
        sync(player, AttackWindupStatePayload.PROTOTYPE);
        prototypeVisual(attack, Phase.SET);
        CombatDiagnostics.log("ordinary startup attack={} input={} move={} startup={} cycle={}", attack.prototype.id,
                intent.token, intent.selection == null ? kind : intent.selection.move(), attack.prototype.timing.startup, attack.prototype.timing.cycle);
        return true;
    }

    static ActionPhase prototypeWindup(long token, long started, PunchPrototype.Timing timing, PunchPrototype.Charge charge) {
        String actionId = timing.selection == null ? SWEEP_ACTION : switch (timing.selection.move()) {
            case NEUTRAL -> "ux03_punch_neutral";
            case FORWARD -> "ux03_punch_forward";
            case LEFT -> "ux03_punch_left";
            case RIGHT -> "ux03_punch_right";
            case BACK -> "ux03_punch_back";
            case SPRINT -> "ux03_punch_sprint";
            case CHARGED -> charge.full() ? "ux03_punch_full" : "ux03_punch_half";
        };
        return new ActionPhase(token, actionId, "windup", started, started + timing.startup);
    }

    static ActionPhase prototypeRecovery(ActionPhase windup, long now, long cycleEnd) {
        return now < cycleEnd ? new ActionPhase(windup.instanceId(), windup.actionId(), "recovery", now, cycleEnd) : null;
    }

    private static void publishPrototypeWindup(Attack attack, boolean redirected) {
        var prototype = attack.prototype;
        var next = prototypeWindup(attack.token, attack.started, prototype.timing, prototype.intent.charge);
        var previous = attack.representative;
        attack.representative = next;
        if (redirected) CombatPresentationSync.transitionAction(attack.player, previous, next, "redirected");
        else CombatPresentationSync.startAction(attack.player, next);
    }

    private static void prototypeVisual(Attack attack, Phase phase) {
        var p = attack.prototype;
        switch (phase) {
            case SET -> publishPrototypeWindup(attack, false);
            case STRIKE -> {
                var previous = attack.representative;
                if (previous != null && p.intent.sword == null) {
                    long now = ParryManager.clock(attack.player);
                    var next = prototypeRecovery(previous, now, attack.started + p.timing.cycle);
                    attack.representative = next;
                    CombatPresentationSync.transitionAction(attack.player, previous, next, next == null ? "expired" : "active");
                }
            }
            case CANCEL -> {
                CombatPresentationSync.transitionAction(attack.player, attack.representative, null, "interrupted");
                attack.representative = null;
            }
        }
        if (p.intent.sword != null) return;
        var timing = p.timing;
        var move = timing.selection == null ? MeleeVisualPayload.Move.SWORD : timing.heavy() ? MeleeVisualPayload.Move.HEAVY : MeleeVisualPayload.Move.JAB;
        int phaseTicks = phase == Phase.SET ? timing.startup : phase == Phase.STRIKE ? timing.cycle - timing.startup - 1 : 0;
        MeleeVisualPayload.emit(attack.player, attack.token, move, phase, phaseTicks);
    }

    private static void tickPrototype(Attack attack) {
        var p = attack.prototype;
        var player = attack.player;
        long age = attack.age();
        if (p.timing.beginStrike(age)) {
            sync(player, AttackWindupStatePayload.COMMITTED);
            attack.lockSent = true;
            try {
                CombatAim.run(player, p.intent.aim, () -> strikePrototype(attack));
            } finally {
                p.timing.endStrike();
            }
        } else if (attack.committed() && !attack.lockSent) {
            CombatAim.run(player, p.intent.aim, () -> p.rage = commitRage(p, player));
            attack.lockSent = true;
            sync(player, AttackWindupStatePayload.COMMITTED);
        } else if (!attack.committed() && attack.lockSent) {
            attack.lockSent = false;
            sync(player, AttackWindupStatePayload.PROTOTYPE);
        }
        var queued = p.buffered.peek(ParryManager.clock(player));
        if (current(player) != attack || age < p.timing.link()) return;
        remove(attack, false);
        if (queued != null && attack.valid()) beginPrototype(player, queued);
    }

    private static PlayerRage.Attack commitRage(Prototype prototype, ServerPlayer player) {
        var p = prototype.intent;
        if (p.sword != null) return SwordSlashHandler.commitRage(player, p.sword.releaseYaw());
        if (prototype.timing.selection == null) return OrdinaryMelee.commitRage(player, ChargeKind.SWORD);
        return PunchHandler.commitPrototypeRage(player, prototype.timing.selection.move(), p.charge);
    }

    private static void strikePrototype(Attack attack) {
        var player = attack.player;
        var p = attack.prototype;
        var timing = p.timing;
        var selection = timing.selection;
        var move = selection == null ? null : selection.move();
        var route = move == null ? (p.intent.sword == null ? OrdinaryActionEvent.Route.SWORD_COMPAT : OrdinaryActionEvent.Route.CHARGED_SWORD_COMPAT)
                : (p.intent.charge == null ? OrdinaryActionEvent.Route.FIST : OrdinaryActionEvent.Route.CHARGED_FIST);
        var action = new OrdinaryActionEvent.Action(player, p.id, attack.token, route, move,
                p.intent.sword != null ? 0 : p.intent.charge != null ? p.intent.charge.score() : move == null ? 30 : 25,
                p.intent.sword != null ? 0 : p.intent.charge != null ? p.intent.charge.rage() : 20);
        if (selection != null && (selection.forward() != 0 || selection.left() != 0)) {
            double yaw = Math.toRadians(p.intent.yaw);
            double factor = selection.stepScale(p.intent.grounded, player.onGround());
            double forward = selection.forward() * factor, left = selection.left() * factor;
            dev.combatprototype.defense.MicroDodgeManager.punchStep(player,
                    new net.minecraft.world.phys.Vec3(-Math.sin(yaw) * forward + Math.cos(yaw) * left, 0,
                            Math.cos(yaw) * forward + Math.sin(yaw) * left));
        }
        if (current(player) != attack || !attack.valid()) return;
        if (p.rage == null) p.rage = commitRage(p, player);
        var rage = p.rage;
        boolean ordinaryPressure = OrdinaryActionEvent.permitsPressure(player);
        NeoForge.EVENT_BUS.post(new OrdinaryActionEvent.Committed(action));
        if (current(player) != attack || !attack.valid()) {
            OrdinaryActionEvent.finished(action, false);
            return;
        }
        player.swing(InteractionHand.MAIN_HAND, true);
        ParryManager.attackExecuted(player);
        prototypeVisual(attack, Phase.STRIKE);
        if (p.intent.sword != null) {
            var windup = attack.representative;
            attack.representative = null;
            try {
                if (!SwordSlashHandler.compatibility(p.intent.sword, action, ordinaryPressure, rage, windup))
                    OrdinaryActionEvent.finished(action, false);
            } finally {
                CombatPresentationSync.transitionAction(player, windup, null, "interrupted");
            }
        } else if (p.intent.charge != null || !ChargeManager.tryNativeOrdinaryContact(player, attack.targetId)) {
            if (move != null) {
                timing.confirm(PunchHandler.prototype(action, p.intent.charge, p.intent.blackFlash, ordinaryPressure, rage));
                rage.finish(current(player) == attack && attack.valid());
            } else {
                var contact = OrdinaryMelee.resolve(action, ordinaryPressure, rage, receipt -> {
                    timing.confirm(receipt.effective());
                    OrdinaryActionEvent.publish(action, receipt);
                });
                rage.finish(contact != OrdinaryMelee.Contact.INTERRUPTED && contact != OrdinaryMelee.Contact.UNHANDLED
                        && current(player) == attack && player.isAlive() && player.level() == attack.level);
            }
        }
        if (attack.kind == ChargeKind.SWORD && player.getMainHandItem() == attack.weapon) attack.components = attack.weapon.copy();
        CombatDiagnostics.log("ordinary active attack={} input={} route={} move={} hit={} link={}", p.id, attack.token, route, move, timing.confirmed(), timing.link());
        if (p.intent.sword == null) OrdinaryActionEvent.finished(action, timing.confirmed());
    }

    public static boolean ordinary(ServerPlayer player, long token, int targetId) {
        return begin(player, token, targetId, WeaponClassifier.classify(player.getMainHandItem()), null, false);
    }

    public static boolean charged(ChargedAttackReleasedEvent event) {
        return begin(event.player(), event.token(), -1, event.kind(), event, false);
    }

    public static boolean rewardedPunch(ServerPlayer player, long token, int targetId, ChargedAttackReleasedEvent fallback) {
        return begin(player, token, targetId, ChargeKind.PUNCH, fallback, true);
    }

    /** The twenty-tick time-stop delay already accounts for the ordinary attack's startup. */
    public static void executeOrdinary(ServerPlayer player, int targetId) {
        if (!eligible(player)) return;
        CombatFacing.begin(player, CombatAim.current(player), 5);
        player.swing(InteractionHand.MAIN_HAND, true);
        ParryManager.attackExecuted(player);
        ChargeManager.resolveOrdinary(player, targetId, false);
    }

    private static boolean begin(ServerPlayer player, long token, int targetId, ChargeKind kind, ChargedAttackReleasedEvent release,
                                 boolean rewardedPunch) {
        if ((kind != ChargeKind.PUNCH && kind != ChargeKind.SWORD) || !eligible(player) || pending(player)
                || ParryManager.clock(player) < RECOVERY_FLOORS.getOrDefault(player.getUUID(), 0L)) return false;
        var attack = new Attack(player, token, targetId, kind, release, rewardedPunch);
        PENDING.put(player.getUUID(), attack);
        attack.facing = CombatFacing.begin(player, attack.aim, attack.ticks + 4);
        double speed = release != null && kind == ChargeKind.SWORD ? CombatConfig.CHARGE_SPEED_MULTIPLIER.get() : 0.5;
        player.setSprinting(false);
        var attribute = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (attribute != null) attribute.addOrUpdateTransientModifier(new AttributeModifier(SPEED, speed - 1, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        sync(player, AttackWindupStatePayload.CANCELABLE);
        CombatPresentationSync.endMeleeAttackAction(player, "replaced");
        attack.visual(Phase.SET);
        return true;
    }

    private static boolean eligible(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && !player.isSleeping()
                && !player.isPassenger() && !player.isFallFlying() && (!player.getAbilities().flying || dev.combatprototype.defense.TimeStopOwnerFlight.owns(player))
                && player.containerMenu == player.inventoryMenu && !StunManager.isStunned(player)
                && !CombatStatus.blocksActions(player);
    }

    private static Attack current(ServerPlayer player) {
        Attack attack = PENDING.get(player.getUUID());
        return attack != null && attack.player == player ? attack : null;
    }

    public static boolean pending(ServerPlayer player) { return current(player) != null; }

    public static boolean active(Player player) {
        return player.level().isClientSide ? clientPhase.applyAsInt(player) != AttackWindupStatePayload.IDLE
                : player instanceof ServerPlayer server && pending(server);
    }

    public static boolean restrictsSprint(Player player) {
        if (player.level().isClientSide) return clientPhase.applyAsInt(player) == AttackWindupStatePayload.CANCELABLE || committed(player);
        var attack = player instanceof ServerPlayer server ? current(server) : null;
        return attack != null && (attack.prototype == null || attack.committed());
    }

    public static boolean committed(Player player) {
        if (player.level().isClientSide) return clientPhase.applyAsInt(player) == AttackWindupStatePayload.COMMITTED;
        Attack attack = player instanceof ServerPlayer server ? current(server) : null;
        return attack != null && attack.committed();
    }

    /** A fresh right press can consume a cancelable windup or be rejected by the committed phase. */
    public static boolean beforeUse(ServerPlayer player) {
        Attack attack = current(player);
        if (attack == null) {
            CombatPresentationSync.endMeleeAttackAction(player, "defense");
            return true;
        }
        if (attack.committed()) return false;
        if (attack.prototype == null) remove(attack);
        else cancelPrototype(attack);
        return true;
    }

    private static void cancelPrototype(Attack attack) {
        var p = attack.prototype;
        p.buffered.clear();
        if (!p.timing.cancel(attack.age())) return;
        CombatFacing.end(attack.player, attack.facing);
        prototypeVisual(attack, Phase.CANCEL);
        CombatDiagnostics.log("ordinary cancel attack={} input={} age={} cycle={}", p.id, attack.token, attack.age(), p.timing.cycle);
    }

    public static void cancelForDerived(ServerPlayer player) {
        var attack = current(player);
        if (attack != null && attack.prototype != null && !attack.committed()) cancelPrototype(attack);
    }

    public static void invalidateInputsThrough(ServerPlayer player, long boundary) {
        var attack = current(player);
        if (attack == null || attack.prototype == null) return;
        attack.prototype.buffered.discardIf(intent -> intent.token <= boundary);
        if (attack.token <= boundary && !attack.committed()) cancelPrototype(attack);
    }

    public static void cancelPress(ServerPlayer player, long token) {
        Attack attack = current(player);
        if (attack != null) {
            if (attack.prototype != null) attack.prototype.buffered.discardIf(intent -> intent.token == token);
            if (attack.token == token && !attack.committed()) {
                if (attack.prototype == null) remove(attack);
                else cancelPrototype(attack);
            }
        }
    }

    public static void checkEquipment(ServerPlayer player) {
        Attack attack = current(player);
        if (attack != null && !attack.equipmentMatches()) remove(attack);
    }

    private static void remove(Attack attack) {
        remove(attack, true);
    }

    private static void remove(Attack attack, boolean interrupted) {
        if (!PENDING.remove(attack.player.getUUID(), attack)) return;
        if (interrupted && attack.prototype != null && attack.age() < attack.prototype.timing.cycle)
            RECOVERY_FLOORS.merge(attack.player.getUUID(), attack.started + attack.prototype.timing.cycle, Math::max);
        if (interrupted || attack.prototype != null) CombatFacing.end(attack.player, attack.facing);
        removeSpeed(attack.player);
        sync(attack.player, AttackWindupStatePayload.IDLE);
        if (interrupted) {
            if (attack.prototype == null) attack.visual(Phase.CANCEL);
            else if (!attack.prototype.timing.canceled()) prototypeVisual(attack, Phase.CANCEL);
        }
    }

    private static void removeSpeed(ServerPlayer player) {
        var attribute = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (attribute != null) attribute.removeModifier(SPEED);
    }

    private static void sync(ServerPlayer player, byte phase) {
        if (player.connection != null && player.connection.getConnection().channel() != null
                && player.connection.hasChannel(AttackWindupStatePayload.TYPE))
            PacketDistributor.sendToPlayer(player, new AttackWindupStatePayload(player.level().dimension().location(), phase));
    }

    private static void execute(Attack attack) {
        remove(attack, false); // The release has no owner in the pending map when an attack hook reenters.
        CombatAim.run(attack.player, attack.aim, () -> executeWithAim(attack));
    }

    private static void executeWithAim(Attack attack) {
        ServerPlayer player = attack.player;
        if (attack.release != null && attack.kind == ChargeKind.SWORD
                && (SlashCooldown.remaining(player) > 0 || SwordSlashHandler.isSlashing(player)) || !attack.valid()) {
            CombatFacing.end(player, attack.facing);
            attack.visual(Phase.CANCEL);
            return;
        }
        ChargedAttackReleasedEvent release = attack.release;
        if (attack.kind == ChargeKind.PUNCH && (attack.rewardedPunch || release != null) && PerfectDodgePunch.consume(player))
            release = ChargedAttackReleasedEvent.perfectDodgePunch(player, ChargeManager.threshold(ChargeKind.PUNCH), attack.token, attack.releaseYaw);
        if (attack.rewardedPunch && release == null
                && TimeStopOrdinaryAttack.defer(player, attack.token, attack.targetId, attack.started)) return;
        player.swing(InteractionHand.MAIN_HAND, true);
        ParryManager.attackExecuted(player);
        if (release == null) {
            attack.visual(Phase.STRIKE);
            var contact = ChargeManager.resolveOrdinary(player, attack.targetId, !attack.rewardedPunch);
            if (contact == OrdinaryMelee.Contact.EMPTY
                    && !attack.rewardedPunch && attack.valid() && !pending(player) && player.connection != null
                    && player.connection.getConnection().channel() != null && player.connection.hasChannel(dev.combatprototype.network.MissRecoveryPayload.TYPE))
                PacketDistributor.sendToPlayer(player, new dev.combatprototype.network.MissRecoveryPayload(player.level().dimension().location(), attack.token));
        }
        else {
            NeoForge.EVENT_BUS.post(release);
            attack.visual(release.isHandled() && release.source() == ChargedAttackReleasedEvent.Source.CHARGED ? Phase.STRIKE : Phase.CANCEL);
            if (!release.isHandled())
                player.displayClientMessage(Component.translatable("combatprototype.charge.released_pending"), true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void tick(ServerTickEvent.Post event) {
        long now = event.getServer().overworld().getGameTime();
        RECOVERY_FLOORS.values().removeIf(deadline -> deadline <= now);
        for (Attack attack : new ArrayList<>(PENDING.values())) {
            if (current(attack.player) != attack) continue;
            if (!attack.valid()) remove(attack);
            else if (attack.prototype != null) tickPrototype(attack);
            else if (attack.age() >= attack.ticks) execute(attack);
            else if (attack.committed() && !attack.lockSent) {
                attack.lockSent = true;
                sync(attack.player, AttackWindupStatePayload.COMMITTED);
            }
        }
    }

    private static void cancel(Player player) {
        if (player instanceof ServerPlayer server) {
            var attack = current(server);
            if (attack != null) remove(attack);
        }
    }

    @SubscribeEvent public static void death(LivingDeathEvent e) { if (e.getEntity() instanceof Player p) cancel(p); }
    @SubscribeEvent public static void teleport(EntityTeleportEvent e) {
        if (e.getEntity() instanceof Player p && !dev.combatprototype.defense.EvasiveEffects.isInternalMovement(p)) cancel(p);
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) { cancel(e.getEntity()); }
    @SubscribeEvent public static void clone(PlayerEvent.Clone e) { cancel(e.getOriginal()); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        cancel(e.getEntity());
        RECOVERY_FLOORS.remove(e.getEntity().getUUID());
    }
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent e) { cancel(e.getEntity()); }
    @SubscribeEvent public static void mount(EntityMountEvent e) {
        if (e.isMounting() && e.getEntityMounting() instanceof Player p && committed(p)) e.setCanceled(true);
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent e) {
        for (Attack attack : PENDING.values()) removeSpeed(attack.player);
        PENDING.clear();
        RECOVERY_FLOORS.clear();
    }

    private AttackWindup() {}
}
