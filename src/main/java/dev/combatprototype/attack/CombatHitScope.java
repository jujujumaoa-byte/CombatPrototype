package dev.combatprototype.attack;

import dev.combatprototype.playerrage.PlayerRage;
import dev.combatprototype.playerrage.PlayerRageIncoming;
import dev.combatprototype.rating.ServerRating;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/** Server call-scoped identity for one attack against one health core. Nested hits restore the outer scope. */
public final class CombatHitScope implements AutoCloseable {
    private static final ThreadLocal<CombatHitScope> ACTIVE = new ThreadLocal<>();
    private final CombatHitScope previous;
    private final LivingEntity target;
    private final DamageSource source;
    private final boolean compound;
    private boolean defended, lethal, feedback, post, nativeLoss, nativeHealthLoss, revoltRejected;
    private float minimumHealth;
    private boolean directRage;
    private PlayerRageIncoming.Attempt incomingRage;
    private Entity skillBody;
    private double lostHealth, maxHealthAtLoss;
    private CombatHitScope(LivingEntity target, DamageSource source, boolean compound) {
        this.previous = ACTIVE.get(); this.target = target; this.source = source; this.compound = compound; ACTIVE.set(this);
    }
    public static CombatHitScope open(LivingEntity target, DamageSource source, boolean compound) { return new CombatHitScope(target, source, compound); }
    private static CombatHitScope find(LivingEntity target, DamageSource source) {
        var h = ACTIVE.get(); return h != null && h.target == target && h.source == source ? h : null;
    }
    public static boolean compound(LivingEntity target, DamageSource source) { var h=find(target,source); return h!=null && h.compound; }
    public static void onDefense(LivingEntity target, DamageSource source) {
        var hit = find(target, source);
        if (hit != null) hit.defended = true;
        PlayerRage.defended(target, source);
    }
    public static void onLethal(LivingEntity target, DamageSource source) { var h=find(target,source); if(h!=null) h.lethal=true; }
    public static void onVanillaFeedback(LivingEntity target, DamageSource source) { var h=find(target,source); if(h!=null) h.feedback=true; }
    public static void onDamagePost(LivingEntity target, DamageSource source) {
        var hit = find(target, source);
        if (hit != null) hit.post = true;
        RevoltAttackResult.damagePost(target, source, hit);
    }
    static void onNativeLoss(LivingEntity target, DamageSource source) {
        var hit = find(target, source);
        if (hit != null) hit.nativeLoss = true;
    }

    static void onNativeHealthLoss(LivingEntity target, DamageSource source) {
        var hit = find(target, source);
        if (hit != null) hit.nativeHealthLoss = hit.nativeLoss = true;
    }

    void protectFloor(float floor) { minimumHealth = floor; }

    void authorizeDirectRage() { directRage = true; }

    public static boolean deferIncomingRage(ServerPlayer player, DamageSource source, PlayerRageIncoming.Attempt attempt) {
        var hit = find(player, source);
        if (hit == null || !hit.directRage || hit.incomingRage != null) return false;
        hit.incomingRage = attempt;
        return true;
    }

    PlayerRageIncoming.Attempt takeIncomingRage() {
        var attempt = incomingRage;
        incomingRage = null;
        return attempt;
    }

    public static float limitProtectedHealthDamage(LivingEntity target, DamageSource source, float damage) {
        var hit = find(target, source);
        if (hit == null || hit.minimumHealth <= 0) return damage;
        float healthBudget = target.getHealth() - hit.minimumHealth;
        return healthBudget <= 0 ? 0 : Math.min(damage, healthBudget + target.getAbsorptionAmount());
    }

    /** Runs an authorized skill's native component against its selected body. */
    public boolean hurtSkill(Entity struck, float amount) {
        skillBody = struck;
        boolean accepted = struck.hurt(source, amount);
        if (effectiveNative(accepted)) RevoltAttackResult.skillContact(struck, target, source);
        return accepted;
    }

    boolean effectiveNative(boolean accepted) {
        return accepted && post && nativeLoss && permitsRevolt() && matches(target, source);
    }

    static void rejectRevolt(LivingEntity target, DamageSource source) {
        var hit = find(target, source);
        if (hit != null) hit.revoltRejected = true;
    }
    public static void ratingHealthWrite(LivingEntity target, DamageSource source, float before, float after, float maxHealth) {
        if (!(target instanceof ServerPlayer player) || !(before > after)) return;
        double loss = (double) before - after;
        var scope = find(target, source);
        if (scope == null || !scope.compound) ServerRating.healthLost(player, source, loss, maxHealth);
        else {
            if (scope.lostHealth == 0) scope.maxHealthAtLoss = maxHealth;
            scope.lostHealth += loss;
        }
    }
    public boolean matches(LivingEntity target, DamageSource source) { return this == find(target, source); }
    boolean permitsDirect(LivingEntity target, DamageSource source) {
        return matches(target, source) && compound && !defended && !lethal;
    }
    boolean observedNativeLoss(Entity struck) { return skillBody == struck && post && nativeHealthLoss; }
    public boolean wasDefended() { return defended; }
    public boolean wasLethal() { return lethal; }
    public boolean sentFeedback() { return feedback; }
    public boolean countedNormal() { return post; }
    boolean permitsRevolt() { return !defended && !lethal && !revoltRejected; }

    public static void flushRatingHealthLoss(ServerPlayer player, DamageSource source) {
        var scope = find(player, source);
        if (scope != null) scope.flushRatingHealthLoss();
    }

    private void flushRatingHealthLoss() {
        if (lostHealth <= 0 || !(target instanceof ServerPlayer player)) return;
        double loss = lostHealth;
        lostHealth = 0;
        ServerRating.healthLost(player, source, loss, maxHealthAtLoss);
    }

    @Override public void close() {
        if (previous == null) ACTIVE.remove(); else ACTIVE.set(previous);
        PlayerRageIncoming.finishDeferred(takeIncomingRage());
        flushRatingHealthLoss();
    }
}
