package dev.combatprototype.attack;

import dev.combatprototype.CombatMod;
import dev.combatprototype.rage.RedEyeRevolt;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityInvulnerabilityCheckEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;

/** Delivers one effective contact to red-eye settlement before any ordinary pressure. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class RevoltAttackResult {
    private static final ThreadLocal<NativeContact> NATIVE = new ThreadLocal<>();

    static boolean settle(ServerPlayer player, Entity struck, LivingEntity core, boolean fullCharge) {
        return CombatTargets.legal(player, struck, core) && settleCore(player, core, fullCharge);
    }

    private static boolean settleCore(ServerPlayer player, LivingEntity core, boolean fullCharge) {
        return player.server.isSameThread() && player.isAlive() && !player.isRemoved() && !player.isSpectator()
                && core.isAlive() && !core.isRemoved() && CombatTargets.permitsCombatCredit(player, core)
                && RedEyeRevolt.onEffectiveHit(player, core, fullCharge);
    }

    /** The enclosing attack supplies the canonical core. Some native callers create the source themselves. */
    static boolean observeNative(ServerPlayer player, LivingEntity core, DamageSource source, BooleanSupplier hurt) {
        var previous = NATIVE.get();
        var contact = new NativeContact(player, core, source);
        float health = core.getHealth(), absorption = core.getAbsorptionAmount();
        NATIVE.set(contact);
        boolean accepted;
        try {
            accepted = hurt.getAsBoolean();
        } finally {
            if (previous == null) NATIVE.remove(); else NATIVE.set(previous);
        }
        if (accepted && contact.effective && (core.getHealth() < health || core.getAbsorptionAmount() < absorption))
            settleCore(player, core, false);
        return accepted;
    }

    static void skillContact(Entity struck, LivingEntity core, DamageSource source) {
        if (!(source.getEntity() instanceof ServerPlayer player) || source.getDirectEntity() != player
                || !(source.is(CombatDamageSources.BODYSLAM) || source.is(CombatDamageSources.DIMENSION_CUT)
                    || source.is(CombatDamageSources.SUSANOO))) return;
        var canonical = ForcedHealthDamage.resolve(struck);
        if (canonical != null && canonical.core() == core) settle(player, struck, core, false);
    }

    static void damagePost(LivingEntity target, DamageSource source, CombatHitScope hit) {
        if (!(source.getEntity() instanceof ServerPlayer player) || source.getDirectEntity() != player) return;
        var contact = NATIVE.get();
        if (contact != null && contact.player == player && contact.core == target
                && (contact.source == source || contact.source == null && hit == null
                    && source.is(DamageTypes.PLAYER_ATTACK) && !OrdinaryDamage.bypassesCooldown(target, source))) {
            contact.effective = true;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void incoming(LivingIncomingDamageEvent event) {
        if (event.isCanceled() || event.getOriginalAmount() > 0 && event.getAmount() <= 0)
            CombatHitScope.rejectRevolt(event.getEntity(), event.getSource());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void invulnerability(EntityInvulnerabilityCheckEvent event) {
        if (event.isInvulnerable() && event.getEntity() instanceof LivingEntity target)
            CombatHitScope.rejectRevolt(target, event.getSource());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void shield(LivingShieldBlockEvent event) {
        if (event.getBlocked() && event.getBlockedDamage() >= event.getDamageContainer().getNewDamage())
            CombatHitScope.rejectRevolt(event.getEntity(), event.getDamageSource());
    }

    private static final class NativeContact {
        final ServerPlayer player;
        final LivingEntity core;
        final DamageSource source;
        boolean effective;

        NativeContact(ServerPlayer player, LivingEntity core, DamageSource source) {
            this.player = player;
            this.core = core;
            this.source = source;
        }
    }

    private RevoltAttackResult() {}
}
