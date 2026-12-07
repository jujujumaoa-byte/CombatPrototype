package dev.combatprototype.defense;

import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.latency.DamageLedger;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.mixin.ExplosionSourceAccess;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import dev.combatprototype.network.MotionSourcePayload;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/** Captures only actual ordinary-health/absorption writes from this exact nested hurt call. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class ParryDamageHistory {
    public interface OwnedCompensation extends Runnable {
        void bind(DamageContext context);
        StunManager.ControlLease lease(ServerPlayer player);
    }
    private static final Logger LOGGER = LogUtils.getLogger();
    private static long motionSequence;
    public static final class DamageContext {
        private final DamageSource source;
        private final Object caller;
        private final ParryDamageRules.Kind kind;
        private final double absorptionLoss;
        private final Vec3 velocityBefore;
        private Vec3 velocityAfter;
        private final boolean qualifiedAtDamage;
        private Runnable compensationCleanup;
        private boolean compensationCompleted;
        private boolean velocityUndoable = true;
        private final java.util.List<DamageContext> related = new java.util.ArrayList<>();
        private long motionRevision,motionEpoch;
        private final long motionId=motionSequence==Long.MAX_VALUE?0:++motionSequence;
        private boolean motionTagged;
        private DamageContext(DamageSource source, Object caller, ParryDamageRules.Kind kind, double absorptionLoss,
                              Vec3 velocityBefore, Vec3 velocityAfter, boolean qualifiedAtDamage) {
            this.source = source;
            this.caller = caller;
            this.kind = kind;
            this.absorptionLoss = absorptionLoss;
            this.velocityBefore = velocityBefore;
            this.velocityAfter = velocityAfter;
            this.qualifiedAtDamage = qualifiedAtDamage;
        }
        public DamageSource source() { return source; }
        public Object caller() { return caller; }
        public ParryDamageRules.Kind kind() { return kind; }
        public double absorptionLoss() { return absorptionLoss; }
        public Vec3 velocityBefore() { return velocityBefore; }
        public Vec3 velocityAfter() { return velocityAfter; }
        public boolean qualifiedAtDamage() { return qualifiedAtDamage; }
    }
    private static final class Entry {
        final ServerPlayer player;
        final ResourceKey<Level> dimension;
        final DamageLedger<DamageContext> ledger;
        Entry(ServerPlayer player) {
            this.player = player;
            dimension = player.level().dimension();
            ledger = new DamageLedger<>(retentionTicks, capacity);
        }
    }
    public static final class Attempt {
        private final LivingEntity target;
        private final DamageSource source;
        private final Object caller;
        private final Entry entry;
        private final long tick;
        private final ParryDamageRules.Kind kind;
        private Vec3 ownVelocityDelta = Vec3.ZERO;
        private Vec3 lastOwnVelocityAfter;
        private final boolean qualified;
        private double healthLoss;
        private double absorptionLoss;
        private DamageLedger.Allocation<DamageContext> allocation;
        private boolean postObserved;
        private KnockbackFrame ownKnockbackFrame;
        private boolean velocityUndoable = true;
        private long lastOwnRevision;
        private Attempt(LivingEntity target, DamageSource source) {
            this.target = target;
            this.source = source;
            var explosion = ParryImpactGuard.currentExplosion();
            caller = explosion != null && ((ExplosionSourceAccess) explosion).combatprototype$damageSource() == source
                    ? explosion : source.getDirectEntity();
            if (target instanceof ServerPlayer player) {
                entry = entry(player);
                tick = ParryManager.clock(player);
                kind = ParryDamageRules.classify(target, source);
                qualified = ParryManager.eligibleForParry(player);
            } else {
                entry = null;
                tick = 0;
                kind = ParryDamageRules.Kind.EXCLUDED;
                qualified = false;
            }
        }
    }
    private static final Map<UUID, Entry> PLAYERS = new HashMap<>();
    private static final ThreadLocal<Deque<Attempt>> ATTEMPTS = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<MotionScopes> MOTION = new ThreadLocal<>();
    private static final class MotionScopes {
        final Deque<KnockbackFrame> frames = new ArrayDeque<>();
        final Deque<ExtraKnockback> extra = new ArrayDeque<>();
        int overflow;
    }
    private static final class ExtraKnockback {
        final ServerPlayer player;
        final DamageContext context;
        KnockbackFrame invocation;
        ExtraKnockback(ServerPlayer player, DamageContext context) { this.player = player; this.context = context; }
    }
    /** Identity binds the actual setter to one invocation, excluding nested knockback listeners. */
    public static final class KnockbackFrame {
        final LivingEntity target;
        final boolean tracked;
        Attempt attempt;
        ExtraKnockback extra;
        private KnockbackFrame(LivingEntity target, boolean tracked) { this.target = target; this.tracked = tracked; }
    }
    private static int retentionTicks = 100;
    private static int capacity = 256;

    /** Server-thread configuration. Changed limits invalidate old reservations/history. */
    public static void configure(int ticks, int entries) {
        if (ticks < 1 || entries < 1) throw new IllegalArgumentException("Positive history limits required");
        if (retentionTicks == ticks && capacity == entries) return;
        retentionTicks = ticks;
        capacity = entries;
        for (Entry entry : PLAYERS.values()) entry.ledger.clear();
        PLAYERS.clear();
    }
    private static Entry entry(ServerPlayer player) {
        configure(CombatConfig.PARRY_HISTORY_TICKS.get(), CombatConfig.PARRY_HISTORY_CAPACITY.get());
        Entry entry = PLAYERS.get(player.getUUID());
        if (entry == null || entry.player != player || entry.dimension != player.level().dimension()) {
            if (entry != null) entry.ledger.clear();
            entry = new Entry(player);
            PLAYERS.put(player.getUUID(), entry);
        }
        return entry;
    }
    public static DamageLedger<DamageContext> ledger(ServerPlayer player) { return entry(player).ledger; }

    /** Measure a post-hurt punch at its actual knockback setter, never around the whole eventful method. */
    public static void withExtraKnockback(ServerPlayer player, DamageSource source, Object caller, Runnable action) {
        DamageContext context = recentContext(player, source, caller);
        if (context == null || context.compensationCompleted) { action.run(); return; }
        MotionScopes scopes = motionScopes();
        if (scopes.extra.size() >= 16) {
            context.velocityUndoable = false;
            for (ExtraKnockback outer : scopes.extra) if (outer.player == player) outer.context.velocityUndoable = false;
            action.run(); return;
        }
        ExtraKnockback extra = new ExtraKnockback(player, context);
        scopes.extra.push(extra);
        try { action.run(); }
        catch (RuntimeException | Error error) { context.velocityUndoable = false; throw error; }
        finally {
            if (scopes.extra.peek() == extra) scopes.extra.pop(); else scopes.extra.remove(extra);
            discardMotionScopes(scopes);
        }
    }

    public static DamageContext recentContext(ServerPlayer player, DamageSource source, Object caller) {
        Entry entry = PLAYERS.get(player.getUUID());
        if (entry == null || entry.player != player || entry.dimension != player.level().dimension()) return null;
        var hits = entry.ledger.hits();
        long now = ParryManager.clock(player);
        for (int index = hits.size() - 1; index >= 0; index--) {
            var hit = hits.get(index);
            if (hit.tick() == now && hit.context().source == source && hit.context().caller == caller) return hit.context();
        }
        return null;
    }

    private static MotionScopes motionScopes() {
        MotionScopes scopes = MOTION.get();
        if (scopes == null) { scopes = new MotionScopes(); MOTION.set(scopes); }
        return scopes;
    }
    private static void discardMotionScopes(MotionScopes scopes) {
        if (scopes.frames.isEmpty() && scopes.extra.isEmpty() && scopes.overflow == 0) MOTION.remove();
    }

    public static KnockbackFrame enterKnockback(LivingEntity target) {
        MotionScopes scopes = motionScopes();
        KnockbackFrame frame = new KnockbackFrame(target, scopes.overflow == 0 && scopes.frames.size() < 64);
        if (!frame.tracked) {
            scopes.overflow++;
            for (ExtraKnockback extra : scopes.extra) if (extra.player == target) extra.context.velocityUndoable = false;
            for (Attempt attempt : ATTEMPTS.get()) if (attempt.target == target) attempt.velocityUndoable = false;
            return frame;
        }
        ExtraKnockback current = scopes.extra.peek();
        if (current != null && current.player == target && current.invocation == null) {
            current.invocation = frame;
            frame.extra = current;
        }
        for (ExtraKnockback extra : scopes.extra)
            if (extra.player == target && extra.invocation != frame) extra.context.velocityUndoable = false;
        Deque<Attempt> attempts = ATTEMPTS.get();
        Attempt attempt = attempts.peek();
        if (attempt == null) ATTEMPTS.remove();
        if (frame.extra == null && attempt != null && attempt.target == target && attempt.ownKnockbackFrame == null) {
            attempt.ownKnockbackFrame = frame;
            frame.attempt = attempt;
        }
        scopes.frames.push(frame);
        return frame;
    }

    public static void exitKnockback(KnockbackFrame frame) {
        MotionScopes scopes = MOTION.get();
        if (scopes == null) return;
        if (!frame.tracked) scopes.overflow--;
        else if (scopes.frames.peek() == frame) scopes.frames.pop(); else scopes.frames.remove(frame);
        discardMotionScopes(scopes);
    }

    /**
     * Narrow caller hooks may associate their extra arrow/explosion push with the last completed hit.
     * The exact source identity, tick and adjoining velocity must all match; position is never touched.
     */
    public static boolean appendVelocity(ServerPlayer player, DamageSource source, Vec3 before, Vec3 after) {
        return appendVelocity(player, source, source.getDirectEntity(), before, after);
    }
    public static boolean appendVelocity(ServerPlayer player, DamageSource source, Object caller, Vec3 before, Vec3 after) {
        Entry entry = PLAYERS.get(player.getUUID());
        if (entry == null || entry.player != player || entry.dimension != player.level().dimension()
                || !finite(before) || !finite(after)) return false;
        var hits = entry.ledger.hits();
        long now = ParryManager.clock(player);
        for (int index = hits.size() - 1; index >= 0; index--) {
            var hit = hits.get(index);
            DamageContext context = hit.context();
            if (hit.tick() != now || context.source != source || context.caller != caller) continue;
            if (!context.velocityAfter.equals(before)) return false;
            // Only this caller's measured addition belongs to the old hit. Never infer a tick-wide delta.
            context.velocityAfter = after;
            context.motionRevision=MotionWriteClock.current(player);
            return true;
        }
        return false;
    }

    /** Attach only state created by this completed hit, even if its velocity is no longer safely undoable. */
    public static boolean attachCompensationCleanup(ServerPlayer player, DamageSource source, Object caller, Runnable cleanup) {
        Entry entry = PLAYERS.get(player.getUUID());
        if (cleanup == null || entry == null || entry.player != player || entry.dimension != player.level().dimension()) return false;
        var hits = entry.ledger.hits();
        long now = ParryManager.clock(player);
        for (int index = hits.size() - 1; index >= 0; index--) {
            var hit = hits.get(index);
            DamageContext context = hit.context();
            if (hit.tick() != now || context.source != source || context.caller != caller) continue;
            if (context.compensationCompleted || context.compensationCleanup != null) return false;
            context.compensationCleanup = cleanup;
            if(cleanup instanceof OwnedCompensation owned)owned.bind(context);
            return true;
        }
        return false;
    }

    public static StunManager.ControlLease recoveryLease(ServerPlayer player,DamageContext context) {
        if(context==null||!(context.compensationCleanup instanceof OwnedCompensation owned))return null;
        var lease=owned.lease(player);return StunManager.onlyControl(player,lease)?lease:null;
    }
    public static boolean linkDerivedDamage(ServerPlayer player,DamageContext parent,DamageContext consequence) {
        Entry entry=PLAYERS.get(player.getUUID());
        if(entry==null||entry.player!=player||entry.dimension!=player.level().dimension()||parent==null||consequence==null
                ||parent==consequence||parent.compensationCompleted||parent.related.contains(consequence))return false;
        if(entry.ledger.hits().stream().noneMatch(h->h.context()==parent)
                ||entry.ledger.hits().stream().noneMatch(h->h.context()==consequence))return false;
        parent.related.add(consequence);return true;
    }

    /** Call only after the real effect and this hit's ledger claim have both committed successfully. */
    public static boolean completeCompensation(ServerPlayer player, DamageContext context) {
        Entry entry = PLAYERS.get(player.getUUID());
        if (entry == null || entry.player != player || entry.dimension != player.level().dimension()
                || context == null || context.compensationCompleted || !player.isAlive() || player.isRemoved()
                || entry.ledger.hits().stream().noneMatch(hit -> hit.context() == context && entry.ledger.isCommitted(hit))) return false;
        context.compensationCompleted = true;
        var owner=entry.ledger.hits().stream().filter(h->h.context()==context).findFirst().orElseThrow();
        for(var related:context.related){
            var hit=entry.ledger.hits().stream().filter(h->h.context()==related).findFirst().orElse(null);
            if(hit!=null&&entry.ledger.consumeRelated(owner,hit)){
                float health=player.getHealth(),max=player.getMaxHealth();
                if(player.isAlive()&&health>0&&Float.isFinite(health)&&Float.isFinite(max))
                    player.setHealth((float)Math.min(max,(double)health+hit.healthLoss()));
                related.compensationCompleted=true;
            }
        }
        Runnable cleanup = context.compensationCleanup;
        context.compensationCleanup = null;
        if (cleanup != null) {
            try { cleanup.run(); }
            catch (RuntimeException error) { LOGGER.error("Owned parry compensation cleanup failed for {}", player.getUUID(), error); }
        }
        return cancelOwnedMotion(player,context);
    }
    /** Mark only a proven last native write, never merely a matching tick/vector. */
    public static MotionSourcePayload motionSource(ServerPlayer player,ClientboundSetEntityMotionPacket packet){
        Entry entry=PLAYERS.get(player.getUUID());
        if(!player.server.isSameThread()||entry==null||entry.player!=player||entry.dimension!=player.level().dimension())return null;
        var hits=entry.ledger.hits();
        for(int i=hits.size()-1;i>=0;i--){
            var context=hits.get(i).context();
            if(context.compensationCompleted||!context.velocityUndoable||context.motionTagged||context.motionId<=0
                    ||context.motionRevision<=0||context.motionRevision!=MotionWriteClock.current(player)
                    ||!context.velocityAfter.equals(player.getDeltaMovement()))continue;
            var nativePacket=new ClientboundSetEntityMotionPacket(player.getId(),context.velocityAfter);
            if(nativePacket.getXa()!=packet.getXa()||nativePacket.getYa()!=packet.getYa()||nativePacket.getZa()!=packet.getZa())continue;
            context.motionTagged=true;context.motionEpoch=ParryClockSync.epoch(player);
            return new MotionSourcePayload(player.getUUID(),entry.dimension.location(),context.motionEpoch,context.motionId,false,packet.getXa(),packet.getYa(),packet.getZa());
        }
        return null;
    }
    private static boolean cancelOwnedMotion(ServerPlayer player,DamageContext context){
        boolean reset=false;
        if(context.velocityUndoable&&context.motionRevision>0&&context.motionRevision==MotionWriteClock.current(player)
                &&context.velocityAfter.equals(player.getDeltaMovement())){
            player.setDeltaMovement(context.velocityBefore);
            // This exact marked push has not been replaced. Do not send an absolute zero that
            // would erase newer client input/gravity; the source cancellation updates its own trace.
            player.hurtMarked=false;reset=true;
        }
        if(context.motionTagged){
            PacketDistributor.sendToPlayer(player,new MotionSourcePayload(player.getUUID(),player.level().dimension().location(),context.motionEpoch,context.motionId,true,0,0,0));
            return true;
        }
        return reset||context.velocityBefore.equals(context.velocityAfter)&&player.getDeltaMovement().equals(context.velocityAfter);
    }
    private static boolean finite(Vec3 vector) {
        return vector != null && Double.isFinite(vector.x) && Double.isFinite(vector.y) && Double.isFinite(vector.z);
    }

    /** Invoked only around the real velocity setter in LivingEntity.knockback, after its events. */
    public static void knockbackWrite(LivingEntity target, Vec3 before, Vec3 after) {
        if (!finite(before) || !finite(after)) return;
        MotionScopes scopes = MOTION.get();
        if (scopes == null || scopes.overflow != 0) return;
        KnockbackFrame frame = scopes.frames.peek();
        if (frame == null || frame.target != target) return;
        if (frame.extra != null) {
            DamageContext context = frame.extra.context;
            if (context.compensationCompleted || !context.velocityAfter.equals(before)) context.velocityUndoable = false;
            if (context.velocityUndoable) {context.velocityAfter = after;context.motionRevision=MotionWriteClock.current((ServerPlayer)target);}
            return;
        }
        Attempt attempt = frame.attempt;
        if (attempt == null || attempt != ATTEMPTS.get().peek() || attempt.entry == null) return;
        Vec3 delta = after.subtract(before);
        if (delta.lengthSqr() == 0) return;
        attempt.ownVelocityDelta = attempt.ownVelocityDelta.add(delta);
        attempt.lastOwnVelocityAfter = after;
        attempt.lastOwnRevision=MotionWriteClock.current(attempt.entry.player);
    }

    /** Restore this hit's velocity only while it is still exactly the latest measured write. */
    public static boolean undoVelocity(ServerPlayer player, DamageContext context) {
        Entry entry = PLAYERS.get(player.getUUID());
        if (entry == null || entry.player != player || entry.dimension != player.level().dimension()
                || !player.isAlive() || player.isRemoved() || context == null || !context.velocityUndoable || !finite(context.velocityBefore)
                || !finite(context.velocityAfter) || !player.getDeltaMovement().equals(context.velocityAfter)
                || entry.ledger.hits().stream().noneMatch(hit -> hit.context() == context)) return false;
        player.setDeltaMovement(context.velocityBefore);
        player.hurtMarked = true;
        player.connection.send(new ClientboundSetEntityMotionPacket(player));
        return true;
    }

    /** Always push a separate scope, including rejected/non-player nested attempts. */
    public static Attempt enter(LivingEntity target, DamageSource source) {
        Attempt attempt = new Attempt(target, source);
        ATTEMPTS.get().push(attempt);
        return attempt;
    }
    public static void exit(Attempt attempt, boolean completedNormally) {
        Deque<Attempt> stack = ATTEMPTS.get();
        boolean exact = stack.peek() == attempt;
        if (exact) stack.pop(); else stack.remove(attempt);
        if (stack.isEmpty()) ATTEMPTS.remove();
        if (!exact || !completedNormally || attempt.entry == null || !attempt.qualified || !attempt.postObserved
                || attempt.kind == ParryDamageRules.Kind.EXCLUDED || (attempt.healthLoss <= 0 && attempt.absorptionLoss <= 0)) return;
        ServerPlayer player = attempt.entry.player;
        // Death/clone/teleport/logout invalidates the entry even while a damage event is still on the stack.
        if (PLAYERS.get(player.getUUID()) != attempt.entry || !player.isAlive() || player.isRemoved()
                || player.level().dimension() != attempt.entry.dimension) return;
        // A nested hurt or another mod's Post push is not part of this scope's own knockback writes.
        // No owned write means a no-op velocity context, even if foreign motion changed during hurt.
        Vec3 after = attempt.lastOwnVelocityAfter == null ? player.getDeltaMovement() : attempt.lastOwnVelocityAfter;
        Vec3 before = after.subtract(attempt.ownVelocityDelta);
        DamageContext context = new DamageContext(attempt.source, attempt.caller, attempt.kind, attempt.absorptionLoss, before, after, attempt.qualified);
        context.velocityUndoable = attempt.velocityUndoable;
        context.motionRevision=attempt.lastOwnRevision;
        attempt.entry.ledger.recordAllocated(attempt.allocation, attempt.tick, attempt.healthLoss, attempt.kind == ParryDamageRules.Kind.FALL, context);
    }
    private static Attempt current(LivingEntity target, DamageSource source) {
        Attempt attempt = ATTEMPTS.get().peek();
        return attempt != null && attempt.target == target && attempt.source == source ? attempt : null;
    }
    /** Called immediately around the actual setHealth invocation inside actuallyHurt, not around hurt. */
    public static void healthWrite(LivingEntity target, DamageSource source, float before, float after) {
        Attempt attempt = current(target, source);
        if (attempt != null && Float.isFinite(before) && Float.isFinite(after) && before > after) {
            allocate(attempt);
            attempt.healthLoss += (double) before - after;
        }
    }
    /** Absorption is eligibility evidence only; it is never an ordinary-health refund. */
    public static void absorptionWrite(LivingEntity target, DamageSource source, float before, float after) {
        Attempt attempt = current(target, source);
        if (attempt != null && Float.isFinite(before) && Float.isFinite(after) && before > after) {
            allocate(attempt);
            attempt.absorptionLoss += (double) before - after;
        }
    }
    private static void allocate(Attempt attempt) {
        if (attempt.allocation == null && attempt.entry != null) attempt.allocation = attempt.entry.ledger.allocateId();
    }
    @SubscribeEvent public static void post(LivingDamageEvent.Post event) {
        Attempt attempt = current(event.getEntity(), event.getSource());
        // Post's reported damage is not a measured health delta, especially around other mods' healing.
        if (attempt != null) attempt.postObserved = true;
    }
    public static void clear(ServerPlayer player) {
        MotionWriteClock.clear(player);
        Entry entry = PLAYERS.get(player.getUUID());
        if (entry != null && entry.player == player) { entry.ledger.clear(); PLAYERS.remove(player.getUUID()); }
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        long now = event.getServer().overworld().getGameTime();
        PLAYERS.values().removeIf(entry -> {
            if (!entry.player.isAlive() || entry.player.isRemoved() || entry.player.isSpectator()
                    || entry.dimension != entry.player.level().dimension()) { entry.ledger.clear(); return true; }
            entry.ledger.prune(now);
            return false;
        });
    }
    @SubscribeEvent public static void death(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }
    @SubscribeEvent public static void teleport(EntityTeleportEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !EvasiveEffects.isInternalMovement(player)) clear(player);
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }
    @SubscribeEvent public static void clone(PlayerEvent.Clone event) {
        if (event.getOriginal() instanceof ServerPlayer player) clear(player);
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) {
        for (Entry entry : PLAYERS.values()) entry.ledger.clear();
        PLAYERS.clear();
        ATTEMPTS.remove();
        MOTION.remove();
        MotionWriteClock.clearAll();
    }
    private ParryDamageHistory() {}
}
