package dev.combatprototype.attack;

import com.mojang.logging.LogUtils;
import dev.combatprototype.compatibility.SlashTargetAdapter;
import dev.combatprototype.mixin.LivingEntityDamageAccess;
import dev.combatprototype.defense.DefenseProtection;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.control.StunManager;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.entity.PartEntity;
import org.slf4j.Logger;

/** Direct server-side health mutation, with explicit kill credit and one normal death transition. */
public final class ForcedHealthDamage {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<ResourceLocation, SlashTargetAdapter> ADAPTERS = new LinkedHashMap<>();
    public record Target(LivingEntity core, SlashTargetAdapter adapter) {}

    public static void registerAdapter(ResourceLocation id, SlashTargetAdapter adapter) {
        if (id == null || adapter == null || ADAPTERS.putIfAbsent(id, adapter) != null)
            throw new IllegalArgumentException("A unique adapter ID and implementation are required");
    }

    public static Target resolve(Entity struck) {
        for (var entry : ADAPTERS.entrySet()) {
            try {
                if (entry.getValue().supports(struck)) {
                    LivingEntity core = entry.getValue().healthCore(struck);
                    return core == null ? null : new Target(core, entry.getValue());
                }
            } catch (RuntimeException error) {
                LOGGER.error("Slash adapter {} failed to resolve {}", entry.getKey(), struck.getType(), error);
                return null;
            }
        }
        // NeoForge makes vanilla EnderDragonPart a PartEntity too. Detect cycles in custom nesting.
        Set<Entity> visited = new HashSet<>();
        Entity core = struck;
        while (core instanceof PartEntity<?> part) {
            if (!visited.add(core) || visited.size() > 32) return null;
            core = part.getParent();
            if (core == null) return null;
        }
        return core instanceof LivingEntity living ? new Target(living, null) : null;
    }

    public static boolean apply(ServerPlayer attacker, Target target, float amount) {
        if (CombatStatus.blocksActions(attacker) || StunManager.isStunned(attacker)) return false;
        return subtract(attacker, target, amount);
    }
    public static boolean applyAmaterasu(ServerPlayer attacker, Target target) {
        return dev.combatprototype.defense.SusanooManager.permitsAmaterasu(attacker, target.core()) && subtract(attacker, target, 20);
    }
    private static boolean subtract(ServerPlayer attacker, Target target, float amount) {
        LivingEntity core = target.core();
        if (core.level().isClientSide || core.level() != attacker.level() || !core.isAlive() || core.isRemoved()
                || !Float.isFinite(amount) || amount <= 0) return false;
        float before = core.getHealth();
        DamageSource source = attacker.damageSources().playerAttack(attacker);
        if (DefenseProtection.immuneTo(core, source)) {dev.combatprototype.defense.PerfectDodgeManager.forcedIntercept(core,source,amount);return false;}
        // Establish attribution before a custom health setter can trigger its own death path.
        core.setLastHurtByPlayer(attacker);
        core.setLastHurtByMob(attacker);
        attacker.setLastHurtMob(core);
        var access = (LivingEntityDamageAccess) core;
        access.combatprototype$lastHurtByPlayerTime(100);
        access.combatprototype$lastDamageSource(source);
        access.combatprototype$lastDamageStamp(core.level().getGameTime());
        core.getCombatTracker().recordDamage(source, Math.min(before, amount));
        try {
            if (target.adapter() == null) core.setHealth(Math.max(0.0F, before - amount));
            else target.adapter().subtractHealth(attacker, core, amount);
        } catch (RuntimeException error) {
            LOGGER.error("Slash health adapter failed for {}", core.getType(), error);
            return false;
        }
        if (core.getHealth() >= before) return false;
        // Direct slash health mutation deliberately bypasses the vanilla LivingDamageEvent pipeline.
        if (target.adapter() == null && core instanceof ServerPlayer player)
            dev.combatprototype.charge.ChargeManager.effectiveDirectHit(player, source);
        TimeStopManager.effectiveAttack(attacker, core);
        // Calling hurt, even with zero damage, would re-enter protection/armor/totem callbacks.
        if (core.getHealth() <= 0 && !core.isRemoved() && !access.combatprototype$isDeathStarted()) core.die(source);
        return true;
    }
    private ForcedHealthDamage() {}
}
