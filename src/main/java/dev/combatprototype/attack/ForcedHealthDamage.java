package dev.combatprototype.attack;

import com.mojang.logging.LogUtils;
import dev.combatprototype.ability.Ability;
import dev.combatprototype.ability.AbilityTransaction.Execution;
import dev.combatprototype.ability.AbilityTransactions;
import dev.combatprototype.compatibility.SlashTargetAdapter;
import dev.combatprototype.compatibility.SlashTargetAdapter.DirectHealthWindow;
import dev.combatprototype.mixin.LivingEntityDamageAccess;
import dev.combatprototype.defense.DefenseProtection;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.control.StunManager;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Chicken;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Skeleton;
import net.minecraft.world.entity.monster.Spider;
import net.minecraft.world.entity.monster.Zombie;
import net.neoforged.neoforge.entity.PartEntity;
import org.slf4j.Logger;

/** Direct server-side health mutation, with explicit kill credit and one normal death transition. */
public final class ForcedHealthDamage {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<ResourceLocation, SlashTargetAdapter> ADAPTERS = new LinkedHashMap<>();
    private static final DirectHealthWindow NO_PHASE_FLOOR = new DirectHealthWindow(0, true);
    private static final Set<Class<? extends LivingEntity>> VANILLA_DIRECT_CORES = Set.of(
            ServerPlayer.class, Cow.class, Pig.class, Sheep.class, Chicken.class,
            Zombie.class, Skeleton.class, Spider.class, Creeper.class);
    public record Target(LivingEntity core, SlashTargetAdapter adapter) {}

    public enum Reason {
        PERFECT_DIMENSION_CUT(Ability.DIMENSION_CUT, CombatDamageSources.DIMENSION_CUT),
        SUPER_BODYSLAM(Ability.BODYSLAM, CombatDamageSources.BODYSLAM);

        private final Ability ability;
        private final ResourceKey<DamageType> damageType;

        Reason(Ability ability, ResourceKey<DamageType> damageType) {
            this.ability = ability;
            this.damageType = damageType;
        }
    }

    public static final class DirectHit {
        private final Reason reason;
        private final Execution execution;
        private final ServerPlayer attacker;
        private final Entity struck;
        private final Target target;
        private final DamageSource source;
        private final CombatHitScope hit;
        private final DirectHealthWindow startingWindow;
        private boolean finished;

        private DirectHit(Reason reason, Execution execution, ServerPlayer attacker, Entity struck, Target target,
                          DamageSource source, CombatHitScope hit, DirectHealthWindow startingWindow) {
            this.reason = reason;
            this.execution = execution;
            this.attacker = attacker;
            this.struck = struck;
            this.target = target;
            this.source = source;
            this.hit = hit;
            this.startingWindow = startingWindow;
        }

        public float limitNative(float amount) {
            return CombatHitScope.limitProtectedHealthDamage(target.core(), source, amount);
        }

        public boolean finish(float amount) {
            var core = target.core();
            if (!attacker.server.isSameThread() || finished) return false;
            finished = true;
            if (!valid(attacker, core, amount) || !hit.observedNativeLoss(struck) || !hit.permitsDirect(core, source)
                    || !AbilityTransactions.ownsExecution(attacker, execution, reason.ability)) return false;
            var currentWindow = protectionWindow(attacker, struck, target, source);
            if (currentWindow == null || !hit.permitsDirect(core, source)
                    || !AbilityTransactions.ownsExecution(attacker, execution, reason.ability)) return false;
            float before = core.getHealth();
            float floor = Math.max(startingWindow.minimumHealth(), currentWindow.minimumHealth());
            float after = Math.max(floor, before - amount);
            if (after >= before || after == 0 && !(startingWindow.permitsLethal() && currentWindow.permitsLethal())) return false;
            return commit(attacker, core, before, after, source, hit);
        }
    }

    public static void registerAdapter(ResourceLocation id, SlashTargetAdapter adapter) {
        if (id == null || adapter == null || ADAPTERS.putIfAbsent(id, adapter) != null)
            throw new IllegalArgumentException("A unique adapter ID and implementation are required");
    }

    public static Target resolve(Entity struck) {
        if (struck == null) return null;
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
        if (target == null || !valid(attacker, target.core(), amount) || CombatStatus.blocksActions(attacker)
                || StunManager.isStunned(attacker) || !CombatTargets.legal(attacker, target.core(), target.core())) return false;
        return target.core().hurt(attacker.damageSources().playerAttack(attacker), amount);
    }

    public static DirectHit prepare(Reason reason, Execution execution, ServerPlayer attacker, Entity struck,
                                    DamageSource source, CombatHitScope hit) {
        if (reason == null || source == null || source.getEntity() != attacker || source.getDirectEntity() != attacker
                || !source.is(reason.damageType) || hit == null
                || !AbilityTransactions.ownsExecution(attacker, execution, reason.ability)) return null;
        var target = resolve(struck);
        if (target == null || !hit.permitsDirect(target.core(), source) || hit.countedNormal()
                || !CombatTargets.legal(attacker, struck, target.core())
                || !AbilityTransactions.claimDirectDamage(attacker, execution, reason.ability, target.core().getUUID())) return null;
        var window = protectionWindow(attacker, struck, target, source);
        if (window == null) return null;
        hit.protectFloor(window.minimumHealth());
        hit.authorizeDirectRage();
        return new DirectHit(reason, execution, attacker, struck, target, source, hit, window);
    }

    static boolean valid(ServerPlayer attacker, LivingEntity core, float amount) {
        return attacker.server.isSameThread() && attacker.isAlive() && !attacker.isRemoved() && !attacker.isSpectator()
                && core != null && core.level() == attacker.level() && core.isAlive() && !core.isRemoved()
                && Float.isFinite(amount) && amount > 0;
    }
    static boolean immune(LivingEntity core, DamageSource source, float amount) {
        if (!DefenseProtection.immuneTo(core, source)) return false;
        dev.combatprototype.defense.PerfectDodgeManager.forcedIntercept(core, source, amount);
        return true;
    }
    private static DirectHealthWindow protectionWindow(ServerPlayer attacker, Entity struck, Target target,
                                                        DamageSource source) {
        var core = target.core();
        var current = resolve(struck);
        if (!valid(attacker, core, 1) || !CombatTargets.legal(attacker, struck, core)
                || current == null || current.core() != core || current.adapter() != target.adapter()
                || struck.isInvulnerableTo(source) || struck != core && core.isInvulnerableTo(source)
                || DefenseProtection.immuneTo(core, source) || ((LivingEntityDamageAccess) core).combatprototype$blocked(source)) return null;
        if (target.adapter() == null)
            return struck == core && VANILLA_DIRECT_CORES.contains(core.getClass()) ? NO_PHASE_FLOOR : null;
        try {
            var window = target.adapter().directHealthWindow(attacker, struck, core, source);
            return window != null && Float.isFinite(window.minimumHealth()) && window.minimumHealth() >= 0
                    && window.minimumHealth() <= core.getMaxHealth() ? window : null;
        } catch (RuntimeException error) {
            LOGGER.error("Direct-health protection adapter failed for {}", core.getType(), error);
            return null;
        }
    }

    private static boolean commit(ServerPlayer attacker, LivingEntity core, float before, float requestedHealth,
                                  DamageSource source, CombatHitScope hit) {
        float maxHealth = core.getMaxHealth();
        core.setHealth(requestedHealth);
        float after = core.getHealth();
        if (after >= before) return false;
        core.setLastHurtByPlayer(attacker);
        core.setLastHurtByMob(attacker);
        attacker.setLastHurtMob(core);
        var access = (LivingEntityDamageAccess) core;
        access.combatprototype$lastHurtByPlayerTime(100);
        access.combatprototype$lastDamageSource(source);
        access.combatprototype$lastDamageStamp(core.level().getGameTime());
        core.getCombatTracker().recordDamage(source, before - after);
        CombatHitScope.ratingHealthWrite(core, source, before, after, maxHealth);
        LethalDamage.finishDirect(core, source, hit.takeIncomingRage(), before, after, maxHealth);
        return true;
    }
    private ForcedHealthDamage() {}
}
