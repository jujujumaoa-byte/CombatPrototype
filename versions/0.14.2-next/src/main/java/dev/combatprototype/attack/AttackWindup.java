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
import dev.combatprototype.network.MeleeVisualPayload;
import dev.combatprototype.network.MeleeVisualPayload.Phase;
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
    private static final ResourceLocation SPEED = ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "attack_windup_speed");
    private static final Map<UUID, Attack> PENDING = new HashMap<>();
    public static ToIntFunction<Player> clientPhase = ignored -> AttackWindupStatePayload.IDLE;

    private static final class Attack {
        final ServerPlayer player;
        final ServerLevel level;
        final long token, started;
        final int targetId, slot, ticks;
        final ChargeKind kind;
        final ItemStack weapon, components;
        final ChargedAttackReleasedEvent release;
        final boolean rewardedPunch;
        final float releaseYaw;
        final CombatAim.Direction aim;
        CombatFacingPayload facing;
        boolean lockSent;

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
        boolean committed() { return age() >= ticks - 2; }
        boolean equipmentMatches() {
            ItemStack current = player.getMainHandItem();
            return player.getInventory().selected == slot && (weapon.isEmpty() || current == weapon)
                    && ItemStack.matches(components, current) && WeaponClassifier.classify(current) == kind;
        }
        boolean valid() { return player.level() == level && eligible(player) && equipmentMatches(); }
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
        ChargeManager.ordinaryAttack(player, targetId);
    }

    private static boolean begin(ServerPlayer player, long token, int targetId, ChargeKind kind, ChargedAttackReleasedEvent release,
                                 boolean rewardedPunch) {
        if ((kind != ChargeKind.PUNCH && kind != ChargeKind.SWORD) || !eligible(player) || pending(player)) return false;
        var attack = new Attack(player, token, targetId, kind, release, rewardedPunch);
        PENDING.put(player.getUUID(), attack);
        attack.facing = CombatFacing.begin(player, attack.aim, attack.ticks + 4);
        double speed = release != null && kind == ChargeKind.SWORD ? CombatConfig.CHARGE_SPEED_MULTIPLIER.get() : 0.5;
        player.setSprinting(false);
        var attribute = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (attribute != null) attribute.addOrUpdateTransientModifier(new AttributeModifier(SPEED, speed - 1, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        sync(player, AttackWindupStatePayload.CANCELABLE);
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

    public static boolean committed(Player player) {
        if (player.level().isClientSide) return clientPhase.applyAsInt(player) == AttackWindupStatePayload.COMMITTED;
        Attack attack = player instanceof ServerPlayer server ? current(server) : null;
        return attack != null && attack.committed();
    }

    /** A fresh right press can consume a cancelable windup or be rejected by the committed phase. */
    public static boolean beforeUse(ServerPlayer player) {
        Attack attack = current(player);
        if (attack == null) return true;
        if (attack.committed()) return false;
        remove(attack);
        return true;
    }

    public static void cancelPress(ServerPlayer player, long token) {
        Attack attack = current(player);
        if (attack != null && attack.token == token && !attack.committed()) remove(attack);
    }

    public static void checkEquipment(ServerPlayer player) {
        Attack attack = current(player);
        if (attack != null && !attack.equipmentMatches()) remove(attack);
    }

    private static void remove(Attack attack) {
        remove(attack, true);
    }

    private static void remove(Attack attack, boolean endFacing) {
        if (!PENDING.remove(attack.player.getUUID(), attack)) return;
        if (endFacing) CombatFacing.end(attack.player, attack.facing);
        removeSpeed(attack.player);
        sync(attack.player, AttackWindupStatePayload.IDLE);
        if (endFacing) attack.visual(Phase.CANCEL);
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
            if (ChargeManager.resolveOrdinary(player, attack.targetId) == OrdinaryMelee.Contact.EMPTY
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
        for (Attack attack : new ArrayList<>(PENDING.values())) {
            if (current(attack.player) != attack) continue;
            if (!attack.valid()) remove(attack);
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
    @SubscribeEvent public static void teleport(EntityTeleportEvent e) { if (e.getEntity() instanceof Player p) cancel(p); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) { cancel(e.getEntity()); }
    @SubscribeEvent public static void clone(PlayerEvent.Clone e) { cancel(e.getOriginal()); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { cancel(e.getEntity()); }
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent e) { cancel(e.getEntity()); }
    @SubscribeEvent public static void mount(EntityMountEvent e) {
        if (e.isMounting() && e.getEntityMounting() instanceof Player p && committed(p)) e.setCanceled(true);
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent e) {
        for (Attack attack : PENDING.values()) removeSpeed(attack.player);
        PENDING.clear();
    }

    private AttackWindup() {}
}
