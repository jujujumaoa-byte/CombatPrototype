package dev.combatprototype.attack;

import com.mojang.logging.LogUtils;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.mixin.LivingEntityDamageAccess;
import dev.combatprototype.playerrage.PlayerRageIncoming;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.slf4j.Logger;

/** Shared handoff after a lethal health write and before the normal death transition. */
public final class LethalDamage {
    public enum Channel { NATIVE_HURT, DIRECT_HEALTH }
    public enum Phase { BEFORE_TOTEM, AFTER_TOTEM_FAILURE }

    public record Context(LivingEntity target, DamageSource source, Channel channel) {}

    private static final class Death {
        final Context context;
        boolean dispatched;

        Death(Context context) { this.context = context; }
    }

    @FunctionalInterface
    public interface Rescue {
        /** Act only in the configured phase. The handler must restore health for a rescue to succeed. */
        void tryRescue(Context context, Phase phase);
    }

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ThreadLocal<Set<LivingEntity>> ACTIVE = new ThreadLocal<>();
    private static final ThreadLocal<Death> DEATH = new ThreadLocal<>();
    private static volatile Rescue rescue;

    /** Bind the server-owned rescue handler once during setup. Until then both paths use the native totem. */
    public static synchronized void registerRescue(Rescue handler) {
        if (rescue != null) throw new IllegalStateException("A lethal rescue handler is already registered");
        rescue = Objects.requireNonNull(handler);
    }

    public static boolean tryNativeProtection(LivingEntity target, DamageSource source, BooleanSupplier totem) {
        return tryProtection(new Context(target, source, Channel.NATIVE_HURT), totem);
    }

    private static boolean tryProtection(Context context, BooleanSupplier totem) {
        var target = context.target();
        CombatHitScope.onLethal(target, context.source());
        if (!enter(target)) return true; // The active call owns the resolution for this target.
        try {
            return adjudicate(context, totem);
        } finally {
            exit(target);
        }
    }

    /** Run the death transition once, even if a callback reenters lethal adjudication. */
    public static void commitDeath(LivingEntity target, Runnable death) {
        if (!enter(target)) return;
        try {
            death.run();
        } finally {
            exit(target);
        }
    }

    public static void commitNativeDeath(LivingEntity target, DamageSource source, Runnable death) {
        commitDeath(new Context(target, source, Channel.NATIVE_HURT), death);
    }

    private static void commitDeath(Context context, Runnable death) {
        commitDeath(context.target(), () -> {
            Death previous = DEATH.get();
            DEATH.set(new Death(context));
            try {
                death.run();
            } finally {
                if (previous == null) DEATH.remove();
                else DEATH.set(previous);
            }
        });
    }

    public static boolean tryPlayerDeath(ServerPlayer player, DamageSource source, BooleanSupplier externalDeath) {
        var death = DEATH.get();
        if (death == null || death.context.target() != player || death.context.source() != source || !player.server.isSameThread())
            return externalDeath.getAsBoolean();
        if (death.dispatched) return true;
        death.dispatched = true;
        boolean canceled = externalDeath.getAsBoolean();
        boolean direct = death.context.channel() == Channel.DIRECT_HEALTH;
        if (player.isAlive() && !((LivingEntityDamageAccess) player).combatprototype$isDeathStarted()) {
            PlayerRageIncoming.finishLethal(player, source, direct, true);
            return true;
        }
        if (canceled) return true;
        if (tryEmergency(death.context)) return true;
        PlayerRageIncoming.finishLethal(player, source, direct, false);
        return false;
    }

    static void finishDirect(LivingEntity target, DamageSource source, PlayerRageIncoming.Attempt nativeDamage,
                             float before, float after, float maxHealth) {
        if (!(target instanceof ServerPlayer player)) {
            finishDirect(target, source);
            return;
        }
        var attempt = PlayerRageIncoming.beginDirect(player, source, nativeDamage, before, after, maxHealth);
        try {
            finishDirect(target, source);
        } finally {
            PlayerRageIncoming.endHurt(attempt);
        }
    }

    /** Complete an authorized, attributed direct write that may have reduced health to zero. */
    public static void finishDirect(LivingEntity target, DamageSource source) {
        if (!(target.level() instanceof ServerLevel level) || !level.getServer().isSameThread()
                || !pendingDeath(target)) return;
        var access = (LivingEntityDamageAccess) target;
        var context = new Context(target, source, Channel.DIRECT_HEALTH);
        if (tryProtection(context, () -> access.combatprototype$checkTotemDeathProtection(source))) return;
        commitDeath(context, () -> {
            if (pendingDeath(target)) target.die(source);
        });
    }

    private static boolean adjudicate(Context context, BooleanSupplier totem) {
        var handler = rescue;
        if (!(context.target().level() instanceof ServerLevel level) || !level.getServer().isSameThread())
            return totem.getAsBoolean();
        if (context.target() instanceof ServerPlayer && CombatConfig.EMERGENCY_RAGE_FIRST.get() && tryEmergency(context))
            return true;
        boolean protectedByOther = adjudicate(() -> totem.getAsBoolean() || context.target().isAlive(),
                phase -> handler != null && tryRescue(handler, context, phase));
        if (protectedByOther && context.target() instanceof ServerPlayer player && player.isAlive())
            PlayerRageIncoming.finishLethal(player, context.source(), context.channel() == Channel.DIRECT_HEALTH, true);
        return protectedByOther;
    }

    private static boolean tryEmergency(Context context) {
        return context.target() instanceof ServerPlayer player && pendingDeath(player)
                && PlayerRageIncoming.tryEmergency(player, context.source(), context.channel() == Channel.DIRECT_HEALTH);
    }

    static boolean adjudicate(BooleanSupplier totem, Predicate<Phase> rescue) {
        return rescue.test(Phase.BEFORE_TOTEM) || totem.getAsBoolean() || rescue.test(Phase.AFTER_TOTEM_FAILURE);
    }

    private static boolean tryRescue(Rescue handler, Context context, Phase phase) {
        var target = context.target();
        if (!pendingDeath(target)) return false;
        try {
            handler.tryRescue(context, phase);
        } catch (RuntimeException e) {
            LOGGER.error("Lethal rescue failed at {} for {}", phase, target.getUUID(), e);
        }
        return target.isAlive() && !((LivingEntityDamageAccess) target).combatprototype$isDeathStarted();
    }

    private static boolean pendingDeath(LivingEntity target) {
        return target.isDeadOrDying() && !target.isRemoved()
                && !((LivingEntityDamageAccess) target).combatprototype$isDeathStarted();
    }

    private static boolean enter(LivingEntity target) {
        var active = ACTIVE.get();
        if (active == null) {
            active = Collections.newSetFromMap(new IdentityHashMap<>());
            ACTIVE.set(active);
        }
        return active.add(target);
    }

    private static void exit(LivingEntity target) {
        var active = ACTIVE.get();
        active.remove(target);
        if (active.isEmpty()) ACTIVE.remove();
    }

    private LethalDamage() {}
}
