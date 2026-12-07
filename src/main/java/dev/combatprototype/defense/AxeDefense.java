package dev.combatprototype.defense;

import dev.combatprototype.attack.ContactCue;
import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.attack.ForcedHealthDamage;
import dev.combatprototype.attack.OrdinaryDamage;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.input.DerivedActions;
import dev.combatprototype.mixin.LivingEntityDamageAccess;
import dev.combatprototype.network.AxeDefenseInputPayload;
import dev.combatprototype.network.AxeVisualPayload;
import dev.combatprototype.network.OwnerPresentationReceipts;
import dev.combatprototype.network.AxeVisualPayload.Phase;
import dev.combatprototype.network.CombatPresentationSync;
import dev.combatprototype.network.CombatPresentationSync.ActionPhase;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** The use press, accumulated points, post-guard strength and cooldown have separate lifetimes. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class AxeDefense {
    public static final int MAX_LEVEL = 50;
    public static final int STUN_LEVEL = 10;
    private static final ResourceLocation SPEED = ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "axe_guard_speed");
    private static final TagKey<DamageType> MELEE = TagKey.create(Registries.DAMAGE_TYPE,
            ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "axe_melee"));
    private static final Map<UUID, Use> USES = new HashMap<>();
    private static final Map<UUID, Strength> STRENGTH = new HashMap<>();
    private static final Map<UUID, Long> READY_AT = new HashMap<>();
    private static final Map<UUID, Long> LAST = new HashMap<>();
    private static final ThreadLocal<LivingEntity> RECOIL = new ThreadLocal<>();

    public enum Stage { IDLE, WINDOW, HELD }
    public record Snapshot(Stage stage, int points, int level, long remaining, long cooldownRemaining) {}

    private record Hand(ServerPlayer player, ResourceKey<Level> dimension, int slot, ItemStack stack) {
        Hand(ServerPlayer player) {
            this(player, player.level().dimension(), player.getInventory().selected, player.getMainHandItem());
        }
        boolean valid(ServerPlayer actor) {
            return player == actor && dimension.equals(actor.level().dimension()) && slot == actor.getInventory().selected
                    && stack == actor.getMainHandItem() && isAxe(stack);
        }
    }
    private static final class Use {
        final Hand hand;
        final long token, started;
        long heldUntil, nextContactCue;
        int points;
        Stage stage = Stage.WINDOW;
        ActionPhase presentation;
        Use(ServerPlayer player, long token, long now) {
            hand = new Hand(player);
            this.token = token;
            started = now;
        }
        void credit(float raw) {
            points = Math.min(MAX_LEVEL, points + pointsFor(raw));
        }
    }
    private record Strength(Hand hand, int level, long until) {}

    public static boolean isAxe(ItemStack stack) {
        return !stack.isEmpty() && (stack.getItem() instanceof AxeItem || stack.is(ItemTags.AXES));
    }

    static int pointsFor(float raw) {
        if (!Float.isFinite(raw) || raw <= 0) return 0;
        return raw >= (MAX_LEVEL - 1) * 4 ? MAX_LEVEL : 1 + (int) (raw / 4);
    }

    public static void handle(ServerPlayer player, AxeDefenseInputPayload input) {
        if (input.sequence() <= 0 || input.action() < AxeDefenseInputPayload.PRESS
                || input.action() > AxeDefenseInputPayload.CANCEL) return;
        UUID id = player.getUUID();
        long now = ParryManager.clock(player);
        Use use = advance(player, now);
        if (input.action() != AxeDefenseInputPayload.PRESS) {
            if (use != null && use.token == input.sequence()) end(use, input.action() == AxeDefenseInputPayload.RELEASE, now);
            return;
        }
        if (input.sequence() <= LAST.getOrDefault(id, 0L)) return;
        LAST.put(id, input.sequence());
        if (!AxeWindup.guardPress(player)) return;
        if (!isAxe(player.getMainHandItem())) return;
        if (dev.combatprototype.control.EntityFreezeManager.isFrozen(player)) {
            boolean opened = TimeStopManager.openCounter(player, now);
            ParryManager.freezeChanged(player);
            if (opened) OwnerPresentationReceipts.accepted(player, "counter_time_stop");
            return;
        }
        if (ParryManager.cancelOwnedEffectForUse(player)) return;
        if (use != null) {
            OwnerPresentationReceipts.rejected(player, "axe_defense", "already_active");
            return;
        }
        long readyAt = READY_AT.getOrDefault(id, 0L);
        if (readyAt > now) {
            OwnerPresentationReceipts.rejected(player, "axe_defense", "cooldown", readyAt);
            return;
        }
        if (!canDefend(player)) return;
        var started = new Use(player, input.sequence(), now);
        int window = CombatConfig.AXE_WINDOW_TICKS.get();
        started.presentation = new ActionPhase(started.token, "ux03_axe_defense", "guard", now, now + window);
        USES.put(id, started);
        CombatPresentationSync.startAction(player, started.presentation);
        AxeVisualPayload.emit(player,input.sequence(),Phase.READY,window,null);
        OwnerPresentationReceipts.accepted(player, "axe_defense");
    }

    public static boolean awaitingContact(LivingEntity target) {
        if (!(target instanceof ServerPlayer player)) return false;
        Use use = USES.get(player.getUUID());
        return use != null && use.hand.valid(player);
    }

    private static boolean canDefend(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && !player.isCreative()
                && !player.isUsingItem() && !player.isSleeping() && !player.isPassenger()
                && player.containerMenu == player.inventoryMenu && !StunManager.isStunned(player)
                && !CombatStatus.blocksActions(player) && !DerivedActions.preparing(player)
                && !TimeStopManager.isOwnerActive(player);
    }

    private static Use advance(ServerPlayer player, long now) {
        Use use = USES.get(player.getUUID());
        if (use == null || use.hand.player != player) return null;
        if (!use.hand.valid(player) || !canDefend(player)) {
            end(use, false, now);
            return null;
        }
        long until = use.stage == Stage.HELD ? use.heldUntil : use.started + CombatConfig.AXE_WINDOW_TICKS.get();
        if (now >= until) {
            end(use, use.stage == Stage.HELD, until);
            return null;
        }
        return use;
    }

    /** After the actual incoming event has accepted the attack, before armor or health is written. */
    public static boolean defendFirst(ServerPlayer player, DamageContainer damage) {
        long now = ParryManager.clock(player);
        Use use = advance(player, now);
        DamageSource source = damage.getSource();
        if (use == null || use.stage != Stage.WINDOW || !qualifyingAttack(player, damage)) return false;
        var access = (LivingEntityDamageAccess) player;
        if (access.combatprototype$blocked(source) || player.invulnerableTime > 10
                && !OrdinaryDamage.bypassesCooldown(player, source) && !source.is(DamageTypeTags.BYPASSES_COOLDOWN)
                && damage.getNewDamage() <= access.combatprototype$lastHurt()) return false;

        boolean perfect = now - use.started < CombatConfig.AXE_PERFECT_TICKS.get();
        use.stage = Stage.HELD;
        use.heldUntil = now + CombatConfig.AXE_HOLD_TICKS.get();
        use.credit(damage.getOriginalDamage());
        READY_AT.put(player.getUUID(), now + (perfect ? CombatConfig.AXE_PARRY_COOLDOWN_TICKS.get()
                : CombatConfig.AXE_BLOCK_COOLDOWN_TICKS.get()));
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        speed.removeModifier(SPEED);
        speed.addTransientModifier(new AttributeModifier(SPEED, CombatConfig.AXE_HELD_SPEED.get() - 1.0,
                AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        var guard = use.presentation;
        use.presentation = new ActionPhase(use.token, "ux03_axe_defense", "held", now, use.heldUntil);
        CombatPresentationSync.transitionAction(player, guard, use.presentation, "confirmed");
        AxeImpact.blocked(player, source, perfect);
        if (perfect) {
            if (melee(source) && source.getEntity() instanceof LivingEntity attacker && CombatTargets.legal(player, attacker, attacker)
                    && CommonHooks.onPlayerAttackTarget(player, attacker) && CombatTargets.legal(player, attacker, attacker)) {
                Vec3 away = attacker.position().subtract(player.position()).multiply(1, 0, 1).normalize();
                recoil(attacker, away.scale(CombatConfig.AXE_PARRY_RECOIL.get()));
                StunManager.holdForKeepingImpulse(attacker, CombatConfig.AXE_PARRY_STUN_TICKS.get());
            }
        } else {
            // This first contact cancels hurt before its usual 0.4 knockback. Reproduce that
            // call alone, with the same direction, damage tags, resistance and knockback events.
            if (!source.is(DamageTypeTags.NO_KNOCKBACK)
                    && (player.invulnerableTime <= 10 || OrdinaryDamage.bypassesCooldown(player, source)
                    || source.is(DamageTypeTags.BYPASSES_COOLDOWN))) {
                Vec3 from = source.getSourcePosition();
                double x = from == null ? 0 : from.x - player.getX();
                double z = from == null ? 0 : from.z - player.getZ();
                if (source.getDirectEntity() instanceof Projectile projectile) {
                    var direction = projectile.calculateHorizontalHurtKnockbackDirection(player, source);
                    x = -direction.leftDouble();
                    z = -direction.rightDouble();
                }
                double ratioX = x, ratioZ = z;
                Vec3 before = player.getDeltaMovement();
                AxeImpact.knockback(player, source, () -> player.knockback(0.4F, ratioX, ratioZ));
                if (!before.equals(player.getDeltaMovement())) player.hurtMarked = true;
            }
        }
        AxeVisualPayload.emit(player,use.token,perfect ? Phase.PERFECT : Phase.BLOCK,CombatConfig.AXE_HOLD_TICKS.get(),source.getSourcePosition());
        ContactCue.guard(player,source,perfect);
        return true;
    }

    /** Follows the final NeoForge Pre listeners and leaves the normal absorption/health path in control. */
    public static float reduceHeld(ServerPlayer player, DamageContainer damage, float amount) {
        if (!Float.isFinite(amount) || amount <= 0) return amount;
        Use use = advance(player, ParryManager.clock(player));
        if (use == null || use.stage != Stage.HELD || !qualifyingAttack(player, damage)
                || !front(player, damage.getSource())) return amount;
        use.credit(damage.getOriginalDamage());
        AxeImpact.blocked(player, damage.getSource(), false);
        float reduced = (float) (amount * (1.0 - CombatConfig.AXE_HELD_REDUCTION.get()));
        damage.setNewDamage(reduced);
        long now=ParryManager.clock(player);
        if(now>=use.nextContactCue){ // Only throttle presentation; every valid hit still earns its points.
            use.nextContactCue=now+3;
            AxeVisualPayload.emit(player,use.token,Phase.HOLD_CONTACT,0,damage.getSource().getSourcePosition());
            ContactCue.guard(player,damage.getSource(),false);
        }
        return reduced;
    }

    private static boolean qualifyingAttack(ServerPlayer player, DamageContainer damage) {
        DamageSource source = damage.getSource();
        if (pointsFor(damage.getOriginalDamage()) == 0 || !Float.isFinite(damage.getNewDamage()) || damage.getNewDamage() <= 0
                || ParryDamageRules.classify(player, source) != ParryDamageRules.Kind.DIRECT) return false;
        if (source.getEntity() == player || source.getEntity() instanceof ServerPlayer other
                && (!player.server.isPvpAllowed() || !other.canHarmPlayer(player))) return false;
        return melee(source) || source.getDirectEntity() instanceof Projectile || source.is(DamageTypeTags.IS_PROJECTILE)
                || source.is(DamageTypes.SONIC_BOOM);
    }

    private static boolean melee(DamageSource source) {
        return source.getDirectEntity() instanceof LivingEntity && source.getDirectEntity() == source.getEntity() && source.is(MELEE);
    }

    private static boolean front(ServerPlayer player, DamageSource source) {
        Vec3 from = source.getSourcePosition();
        if (from == null) return false;
        Vec3 offset = from.subtract(player.position());
        if (offset.horizontalDistanceSqr() < 1.0E-10 && source.getDirectEntity() instanceof Projectile projectile)
            offset = projectile.getDeltaMovement().scale(-1);
        double yaw = Math.toRadians(player.getYRot());
        return offset.horizontalDistanceSqr() > 1.0E-10 && -Math.sin(yaw) * offset.x + Math.cos(yaw) * offset.z >= -1.0E-8;
    }

    private static void recoil(LivingEntity entity, Vec3 requested) {
        if (entity.isPassenger() || entity.isVehicle() || EntityFreezeManager.isFrozen(entity)
                || !Double.isFinite(requested.horizontalDistanceSqr()) || requested.horizontalDistanceSqr() < 1.0E-10) return;
        Vec3 from = entity.position();
        Vec3 to = SafeDodge.destination(entity, from, requested);
        if (to.distanceToSqr(from) < 1.0E-10) return;
        var event = new EntityTeleportEvent(entity, to.x, to.y, to.z);
        var previous = RECOIL.get();
        RECOIL.set(entity);
        try {
            if (NeoForge.EVENT_BUS.post(event).isCanceled() || !entity.position().equals(from) || entity.isRemoved()) return;
            Vec3 redirect = event.getTarget().subtract(from);
            if (!Double.isFinite(redirect.lengthSqr()) || Math.abs(redirect.y) > 1.0E-8
                    || redirect.horizontalDistanceSqr() > requested.horizontalDistanceSqr() + 1.0E-8) return;
            Vec3 safe = SafeDodge.destination(entity, from, redirect);
            if (entity instanceof ServerPlayer player) EvasiveEffects.moveInternally(player, safe, true);
            else entity.move(MoverType.SELF, safe.subtract(from));
        } finally {
            if (previous == null) RECOIL.remove();
            else RECOIL.set(previous);
        }
    }

    private static void end(Use use, boolean grant, long now) {
        ServerPlayer player = use.hand.player;
        if (!USES.remove(player.getUUID(), use)) return;
        CombatPresentationSync.transitionAction(player, use.presentation, null,
                now >= use.presentation.endTickExclusive() ? "expired" : grant ? "released" : "interrupted");
        player.getAttribute(Attributes.MOVEMENT_SPEED).removeModifier(SPEED);
        if (grant && use.stage == Stage.HELD && use.points > 0 && use.hand.valid(player)) {
            STRENGTH.put(player.getUUID(), new Strength(use.hand, use.points, now + CombatConfig.AXE_STRENGTH_TICKS.get()));
            AxeVisualPayload.emit(player,use.token,Phase.POWER,CombatConfig.AXE_STRENGTH_TICKS.get(),null);
        } else AxeVisualPayload.emit(player,use.token,Phase.END,0,null);
    }

    private static Strength strength(ServerPlayer player, long now) {
        var strength = STRENGTH.get(player.getUUID());
        if (strength != null && (!strength.hand.valid(player) || now >= strength.until || !player.isAlive())) {
            STRENGTH.remove(player.getUUID(), strength);
            return null;
        }
        return strength;
    }

    public static Snapshot snapshot(ServerPlayer player) {
        long now = ParryManager.clock(player);
        var use = advance(player, now);
        var strength = strength(player, now);
        return new Snapshot(use == null ? Stage.IDLE : use.stage, use == null ? 0 : use.points,
                strength == null ? 0 : strength.level, strength == null ? 0 : strength.until - now,
                Math.max(0, READY_AT.getOrDefault(player.getUUID(), 0L) - now));
    }

    static void clearCooldown(ServerPlayer player) { READY_AT.remove(player.getUUID()); }

    public static boolean counterCleaveReady(ServerPlayer player) {
        var value=strength(player,ParryManager.clock(player));
        return value!=null && value.level>=STUN_LEVEL && isAxe(player.getMainHandItem());
    }

    public static double attackBonus(ServerPlayer player) {
        var strength = strength(player, ParryManager.clock(player));
        return strength == null ? 0 : 3.0 * strength.level;
    }

    public static boolean attack(ServerPlayer player, Entity struck, BooleanSupplier hurt) {
        if (isAxe(player.getMainHandItem()) && !player.isAutoSpinAttack() && !AxeWindup.executing(player))
            AxeVisualPayload.emit(player,player.level().getGameTime(),counterCleaveReady(player)?Phase.COUNTER_CLEAVE:Phase.CHOP,23,null); // Motion only. Never claims a hit.
        var strength = strength(player, ParryManager.clock(player));
        if (strength == null || strength.level < STUN_LEVEL || player.isAutoSpinAttack()) return hurt.getAsBoolean();
        var target = ForcedHealthDamage.resolve(struck);
        if (target == null || !CombatTargets.legal(player, struck, target.core())) return hurt.getAsBoolean();
        LivingEntity core = target.core();
        float health = core.getHealth(), absorption = core.getAbsorptionAmount();
        boolean accepted = hurt.getAsBoolean();
        if (accepted && CombatTargets.legal(player, struck, core)
                && (core.getHealth() < health || core.getAbsorptionAmount() < absorption)) {
            StunManager.holdForKeepingImpulse(core, CombatConfig.AXE_HIT_STUN_TICKS.get());
            ContactCue.emit(player,core,ContactCue.Kind.CLEAVE,ContactCue.surface(core,player),player.getYRot(),false);
        }
        return accepted;
    }

    public static void checkEquipment(ServerPlayer player) {
        Use use = USES.get(player.getUUID());
        if (use != null && use.hand.player == player && !use.hand.valid(player)) end(use, false, 0);
        Strength strength = STRENGTH.get(player.getUUID());
        if (strength != null && strength.hand.player == player && !strength.hand.valid(player)) STRENGTH.remove(player.getUUID(), strength);
    }

    private static void clear(Entity entity) {
        if (entity instanceof ServerPlayer owner) AxeWindup.cancel(owner);
        if (!(entity instanceof ServerPlayer player)) return;
        Use use = USES.get(player.getUUID());
        if (use != null && use.hand.player == player) end(use, false, 0);
        Strength strength = STRENGTH.get(player.getUUID());
        if (strength != null && strength.hand.player == player) STRENGTH.remove(player.getUUID(), strength);
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        AxeWindup.tick();
        long now = event.getServer().overworld().getGameTime();
        for (var use : new ArrayList<>(USES.values())) advance(use.hand.player, now);
        for (var strength : new ArrayList<>(STRENGTH.values())) strength(strength.hand.player, now);
        READY_AT.values().removeIf(until -> until <= now);
    }
    @SubscribeEvent(priority = EventPriority.LOWEST) public static void death(LivingDeathEvent e) { if (!e.isCanceled()) clear(e.getEntity()); }
    @SubscribeEvent public static void left(EntityLeaveLevelEvent e) { clear(e.getEntity()); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) { clear(e.getEntity()); }
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent e) { clear(e.getEntity()); }
    @SubscribeEvent public static void clone(PlayerEvent.Clone e) { clear(e.getOriginal()); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        clear(e.getEntity());
        LAST.remove(e.getEntity().getUUID());
    }
    @SubscribeEvent(priority = EventPriority.LOWEST) public static void teleport(EntityTeleportEvent e) {
        if (!e.isCanceled() && RECOIL.get() != e.getEntity()) clear(e.getEntity());
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent e) {
        AxeWindup.clear();
        for (var use : new ArrayList<>(USES.values())) end(use, false, 0);
        STRENGTH.clear();
        READY_AT.clear();
        LAST.clear();
    }

    private AxeDefense() {}
}
