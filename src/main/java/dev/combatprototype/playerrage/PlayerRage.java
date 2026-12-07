package dev.combatprototype.playerrage;

import dev.combatprototype.CombatMod;
import dev.combatprototype.aim.AimGeometry;
import dev.combatprototype.aim.CombatAim;
import dev.combatprototype.attack.CombatHitScope;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.defense.BStepResolvedEvent;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.PerfectDodgeEvent;
import dev.combatprototype.defense.SusanooManager;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.playerrage.PlayerRageLedger.AttackKind;
import dev.combatprototype.playerrage.PlayerRageLedger.Candidate;
import dev.combatprototype.playerrage.PlayerRageLedger.Context;
import dev.combatprototype.threat.ThreatEvents;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.phases.EnderDragonPhase;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = CombatMod.ID)
public final class PlayerRage {
    private static final int COMBAT_PROOF_TICKS = 8 * 20;
    private static final AtomicLong IDS = new AtomicLong();
    private static final Map<UUID, Entry> ENTRIES = new HashMap<>();
    private static final ThreadLocal<Contact> CONTACT = new ThreadLocal<>();

    private static final class Entry {
        final ServerPlayer player;
        final PlayerRageLedger ledger = new PlayerRageLedger();
        final Map<UUID, Long> opponents = new HashMap<>();
        final Map<DamageSource, Boolean> hitSources = new WeakHashMap<>();
        final Map<DamageSource, Set<UUID>> pendingNativeLoss = new WeakHashMap<>();
        boolean available = true;
        long combatUntil = -1;
        long perfectDodgeWindow = -1;
        long bStepToken = -1;
        long epoch;
        long lastClaimTick = -1;

        Entry(ServerPlayer player) { this.player = player; }
    }

    public static long nextCauseId() { return IDS.incrementAndGet(); }

    public static boolean hostile(ServerPlayer player, Entity responsible) {
        return responsible instanceof LivingEntity living && !living.isRemoved()
                && CombatTargets.permitsCombatCredit(player, living)
                && (!(living instanceof Player other) || CombatConfig.PLAYER_RAGE_PVP.get() && other.canHarmPlayer(player));
    }

    static void damage(ServerPlayer player, long causeId, Entity opponent, double healthLost, double absorptionLost,
                       float postHealth, float maxHealth, boolean lethal, boolean landing, boolean rescued) {
        if (!available(player) || causeId <= 0 || !Double.isFinite(healthLost) || !Double.isFinite(absorptionLost)
                || !(healthLost > 0 || absorptionLost > 0)) return;
        var entry = entry(player);
        long now = tick(player);
        entry.combatUntil = now + COMBAT_PROOF_TICKS;
        AwakeningCues.combatObserved(player, now, entry.combatUntil);
        if (opponent != null) remember(entry, opponent, now);
        var context = new Context(postHealth, maxHealth, true, true);
        if (rescued) {
            entry.ledger.rescuedDamage(now, causeId, healthLost, absorptionLost, context, landing);
        } else if (landing) {
            entry.ledger.landingDamage(now, causeId, healthLost, absorptionLost, lethal, context);
        } else {
            entry.ledger.damage(now, causeId, healthLost, absorptionLost, lethal, context);
        }
    }

    static boolean tryLethal(ServerPlayer player, DamageSource source, long causeId, double healthLost,
                             double absorptionLost, float postHealth, float maxHealth) {
        var entry = available(player) ? find(player) : null;
        long now = tick(player);
        var context = new Context(postHealth, maxHealth, true, true);
        if (entry == null || entry.lastClaimTick == now || !entry.ledger.qualifiesLethal(now, causeId, healthLost,
                absorptionLost, context)) return false;
        CombatHitScope.flushRatingHealthLoss(player, source);
        long generation = nextCauseId();
        if (!TimeStopManager.startEmergency(player, generation, true)) return false;
        entry.ledger.damage(now, causeId, healthLost, absorptionLost, true, context);
        spend(entry, now);
        if (postHealth <= 0) AwakeningCues.rescued(player, generation);
        return true;
    }

    private static void spend(Entry entry, long now) {
        entry.lastClaimTick = now;
        entry.epoch++;
        entry.ledger.spend();
    }

    public static void knockback(ServerPlayer player, long causeId, double cumulativeDistance) {
        if (!available(player) || !player.isAlive() || causeId <= 0 || !Double.isFinite(cumulativeDistance)
                || cumulativeDistance < 0.25) return;
        var entry = entry(player);
        long now = tick(player);
        entry.combatUntil = now + COMBAT_PROOF_TICKS;
        AwakeningCues.combatObserved(player, now, entry.combatUntil);
        entry.ledger.knockback(now, causeId, cumulativeDistance, context(entry, true));
    }

    public static double rage(ServerPlayer player) {
        var entry = available(player) ? find(player) : null;
        return entry == null ? 0 : entry.ledger.rage();
    }

    public static void setAvailable(ServerPlayer player, boolean available) {
        if (!usable(player)) return;
        var entry = entry(player);
        if (entry.available == available) return;
        entry.available = available;
        entry.epoch++;
        entry.ledger.advance(tick(player), context(entry, false));
    }

    public static boolean available(ServerPlayer player) {
        if (!usable(player) || !EmergencyHealth.cooldownReady(player)) return false;
        var entry = find(player);
        return entry == null || entry.available;
    }

    public static Optional<Candidate> takeCandidate(ServerPlayer player) {
        return player.isAlive() ? take(player, 0) : Optional.empty();
    }

    public static Optional<Candidate> takeLethalCandidate(ServerPlayer player, long causeId) {
        return causeId > 0 ? take(player, causeId) : Optional.empty();
    }

    private static Optional<Candidate> take(ServerPlayer player, long lethalCause) {
        var entry = available(player) ? find(player) : null;
        if (entry == null) return Optional.empty();
        long now = tick(player);
        if (entry.lastClaimTick == now) return Optional.empty();
        var candidate = entry.ledger.takeCandidate(now, lethalCause);
        if (candidate.isPresent()) entry.lastClaimTick = now;
        return candidate;
    }

    public static Attack commit(ServerPlayer player, AttackKind kind, List<CombatTargets.Target> candidates) {
        var entry = available(player) && player.isAlive() ? entry(player) : null;
        var targets = entry == null ? List.<CombatTargets.Target>of() : candidates.stream()
                .filter(target -> credible(entry, target, player.damageSources().playerAttack(player))).toList();
        return new Attack(player, entry, kind, targets);
    }

    public static final class Attack {
        private final ServerPlayer player;
        private final ServerLevel level;
        private final Entry entry;
        private final long causeId = nextCauseId();
        private final long epoch;
        private final AttackKind kind;
        private final List<CombatTargets.Target> targets;
        private final Set<UUID> blocked = new HashSet<>();
        private boolean contacted, rejected, hit, credited, finished;

        private Attack(ServerPlayer player, Entry entry, AttackKind kind, List<CombatTargets.Target> targets) {
            this.player = player;
            this.level = player.serverLevel();
            this.entry = entry;
            this.epoch = entry == null ? -1 : entry.epoch;
            this.kind = kind;
            this.targets = targets;
        }

        public void reject() { rejected = true; }

        public Contact contact(CombatTargets.Target target, DamageSource source) {
            contacted = true;
            return new Contact(this, target.core(), source);
        }

        private boolean current() {
            return entry != null && available(player) && player.isAlive() && level == player.level()
                    && find(player) == entry && entry.epoch == epoch;
        }

        private void hit(LivingEntity target, DamageSource source) {
            hit = true;
            if (!current() || !effectiveOpponent(entry, target)) return;
            boolean newSource = entry.hitSources.put(source, Boolean.TRUE) == null;
            if (!credited && newSource) {
                credited = true;
                effectiveHit(entry, target);
            } else remember(entry, target, tick(player));
        }

        public void finish(boolean complete) {
            if (finished) return;
            finished = true;
            if (!complete || hit || rejected || !current() || kind == null || contacted && blocked.isEmpty()) return;
            var source = player.damageSources().playerAttack(player);
            boolean qualified = targets.stream().anyMatch(target ->
                    (!contacted || blocked.contains(target.core().getUUID())) && credible(entry, target, source));
            if (!qualified || !current()) return;
            long now = tick(player);
            entry.combatUntil = now + COMBAT_PROOF_TICKS;
            AwakeningCues.combatObserved(player, now, entry.combatUntil);
            entry.ledger.failure(now, causeId, kind, contacted, context(entry, true));
        }
    }

    public static final class Contact implements AutoCloseable {
        private final Contact previous = CONTACT.get();
        private final Attack attack;
        private final LivingEntity target;
        private final DamageSource source;
        private boolean blocked, hit, nativeLoss;

        private Contact(Attack attack, LivingEntity target, DamageSource source) {
            this.attack = attack;
            this.target = target;
            this.source = source;
            CONTACT.set(this);
        }

        private boolean matches(LivingEntity target, DamageSource source) {
            return this.target == target && source.getEntity() == attack.player
                    && (this.source == source || this.source == null && source.getDirectEntity() == attack.player
                        && source.is(DamageTypes.PLAYER_ATTACK));
        }

        @Override public void close() {
            if (previous == null) CONTACT.remove(); else CONTACT.set(previous);
            if (hit) return;
            if (blocked) attack.blocked.add(target.getUUID());
            else attack.reject();
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void shield(LivingShieldBlockEvent event) {
        var contact = CONTACT.get();
        var source = event.getDamageSource();
        float damage = event.getDamageContainer().getNewDamage();
        if (contact != null && contact.matches(event.getEntity(), source) && !event.isCanceled() && event.getBlocked()
                && damage > 0 && event.getBlockedDamage() >= damage) contact.blocked = true;
    }

    /** Active combat defense has already resolved against this exact damage source. */
    public static void defended(LivingEntity target, DamageSource source) {
        var contact = CONTACT.get();
        if (contact != null && contact.matches(target, source)) contact.blocked = true;
    }

    public static void nativeLoss(LivingEntity target, DamageSource source) {
        if (!(source.getEntity() instanceof ServerPlayer player) || !available(player) || !player.isAlive()) return;
        var contact = CONTACT.get();
        if (contact != null && contact.attack.player == player) {
            if (contact.matches(target, source)) contact.nativeLoss = true;
            return;
        }
        var entry = entry(player);
        entry.pendingNativeLoss.computeIfAbsent(source, ignored -> new HashSet<>()).add(target.getUUID());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void hit(LivingDamageEvent.Post event) {
        var source = event.getSource();
        if (!(source.getEntity() instanceof ServerPlayer player) || !available(player) || !player.isAlive()) return;
        var target = event.getEntity();
        var contact = CONTACT.get();
        if (contact != null && contact.attack.player == player) {
            if (contact.matches(target, source) && contact.nativeLoss) {
                contact.nativeLoss = false;
                contact.hit = true;
                contact.attack.hit(target, source);
            }
            return;
        }
        var entry = find(player);
        if (entry == null) return;
        var losses = entry.pendingNativeLoss.get(source);
        if (losses == null || !losses.remove(target.getUUID())) return;
        if (losses.isEmpty()) entry.pendingNativeLoss.remove(source);
        SusanooManager.confirmFireballHit(player, source);
        if (effectiveOpponent(entry, target) && entry.hitSources.put(source, Boolean.TRUE) == null) effectiveHit(entry, target);
    }

    @SubscribeEvent
    public static void perfectDodge(PerfectDodgeEvent event) {
        var player = event.player;
        if (!available(player) || !player.isAlive() || !hostile(player, event.attacker)) return;
        var entry = entry(player);
        if (!entry.available || event.windowStarted <= entry.perfectDodgeWindow) return;
        entry.perfectDodgeWindow = event.windowStarted;
        effectiveDodge(entry, event.attacker);
    }

    @SubscribeEvent
    public static void bStep(BStepResolvedEvent event) {
        var player = event.player();
        if (!available(player) || !player.isAlive()) return;
        var phase = ThreatEvents.ledger(player.server).event(event.key()).orElse(null);
        if (phase == null || phase.source().attacker() == null || !phase.consumedPlayers().contains(player.getUUID())) return;
        var attacker = player.serverLevel().getEntity(phase.source().attacker());
        if (!hostile(player, attacker)) return;
        var entry = entry(player);
        if (!entry.available || event.stepToken() <= entry.bStepToken) return;
        entry.bStepToken = event.stepToken();
        effectiveDodge(entry, attacker);
    }

    private static boolean credible(Entry entry, CombatTargets.Target target, DamageSource source) {
        var player = entry.player;
        var core = target.core();
        var struck = target.struck();
        return hostile(player, core) && CombatTargets.legal(player, struck, core)
                && activeOpponent(entry, core)
                && !(core instanceof Player other && other.getAbilities().invulnerable)
                && !(core instanceof WitherBoss wither && wither.getInvulnerableTicks() > 0)
                && !(core instanceof EnderDragon dragon && (struck == core
                    || dragon.getPhaseManager().getCurrentPhase().getPhase() == EnderDragonPhase.DYING))
                && !struck.isInvulnerableTo(source) && (struck == core || !core.isInvulnerableTo(source))
                && AimGeometry.visiblePoint(player, struck.getBoundingBox(), player.getEyePosition(), CombatAim.look(player), -1.000001) != null;
    }

    private static boolean effectiveOpponent(Entry entry, LivingEntity target) {
        return hostile(entry.player, target) && (target instanceof Player || activeOpponent(entry, target));
    }

    private static boolean activeOpponent(Entry entry, LivingEntity target) {
        return target instanceof Enemy || target instanceof Mob mob && mob.getTarget() == entry.player
                || entry.opponents.getOrDefault(target.getUUID(), -1L) > tick(entry.player);
    }

    private static void effectiveHit(Entry entry, LivingEntity target) {
        long now = tick(entry.player);
        remember(entry, target, now);
        entry.ledger.hit(now, context(entry, true));
    }

    private static void effectiveDodge(Entry entry, Entity attacker) {
        long now = tick(entry.player);
        remember(entry, attacker, now);
        entry.ledger.dodge(now, context(entry, true));
    }

    private static void remember(Entry entry, Entity opponent, long now) {
        entry.combatUntil = now + COMBAT_PROOF_TICKS;
        entry.opponents.put(opponent.getUUID(), entry.combatUntil);
        AwakeningCues.combatObserved(entry.player, now, entry.combatUntil);
    }

    private static boolean usable(ServerPlayer player) {
        return player.server.isSameThread() && !player.isRemoved() && !player.isSpectator();
    }

    private static long tick(ServerPlayer player) { return ParryManager.clock(player); }

    private static Context context(Entry entry, boolean combat) {
        var player = entry.player;
        return new Context(player.getHealth(), player.getMaxHealth(), combat, available(player));
    }

    private static Entry find(ServerPlayer player) {
        var entry = ENTRIES.get(player.getUUID());
        return entry != null && entry.player == player ? entry : null;
    }

    private static Entry entry(ServerPlayer player) {
        var current = find(player);
        if (current != null) return current;
        var created = new Entry(player);
        ENTRIES.put(player.getUUID(), created);
        return created;
    }

    private static void consumeNonlethal(Iterable<Entry> entries, long now) {
        for (var entry : entries) {
            var candidate = entry.ledger.pending();
            if (candidate == null || candidate.lethal() || candidate.tick() > now) continue;
            var player = entry.player;
            if (available(player) && player.isAlive() && entry.lastClaimTick != now && entry.combatUntil > now) {
                long generation = nextCauseId();
                if (TimeStopManager.startEmergency(player, generation, false)) {
                    spend(entry, now);
                    AwakeningCues.started(player, generation, candidate, now);
                    continue;
                }
            }
            entry.ledger.cancelCandidate();
        }
    }

    private static List<Entry> orderedEntries(net.minecraft.server.MinecraftServer server) {
        return ENTRIES.values().stream().filter(entry -> entry.player.server == server)
                .sorted(Comparator.comparingLong(entry -> entry.ledger.pending() == null
                        ? Long.MAX_VALUE : entry.ledger.pending().causeId())).toList();
    }

    @SubscribeEvent
    public static void beforeTick(ServerTickEvent.Pre event) {
        consumeNonlethal(orderedEntries(event.getServer()), event.getServer().overworld().getGameTime());
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        long now = event.getServer().overworld().getGameTime();
        var entries = orderedEntries(event.getServer());
        consumeNonlethal(entries, now);
        for (var entry : entries) {
            entry.opponents.values().removeIf(until -> until <= now);
            entry.ledger.advance(now, context(entry, entry.combatUntil > now));
        }
    }

    private static void clear(Entity entity) {
        if (entity instanceof ServerPlayer player) {
            var entry = find(player);
            if (entry != null) ENTRIES.remove(player.getUUID(), entry);
        }
    }

    public static void deathCommitted(ServerPlayer player) { clear(player); }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) { clear(event.getEntity()); }

    @SubscribeEvent
    public static void clone(PlayerEvent.Clone event) { clear(event.getOriginal()); }

    @SubscribeEvent
    public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            var entry = find(player);
            if (entry != null) {
                entry.epoch++;
                entry.ledger.cancelCandidate();
                entry.opponents.clear();
                entry.combatUntil = -1;
            }
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        ENTRIES.values().removeIf(entry -> entry.player.server == event.getServer());
    }

    private PlayerRage() {}
}
