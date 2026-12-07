package dev.combatprototype.attack;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

/** Server call-scoped identity for one attack against one health core. Nested hits restore the outer scope. */
public final class CombatHitScope implements AutoCloseable {
    private static final ThreadLocal<CombatHitScope> ACTIVE = new ThreadLocal<>();
    private final CombatHitScope previous;
    private final LivingEntity target;
    private final DamageSource source;
    private final boolean compound;
    private boolean defended, lethal, feedback, post;
    private CombatHitScope(LivingEntity target, DamageSource source, boolean compound) {
        this.previous = ACTIVE.get(); this.target = target; this.source = source; this.compound = compound; ACTIVE.set(this);
    }
    public static CombatHitScope open(LivingEntity target, DamageSource source, boolean compound) { return new CombatHitScope(target, source, compound); }
    private static CombatHitScope find(LivingEntity target, DamageSource source) {
        var h = ACTIVE.get(); return h != null && h.target == target && h.source == source ? h : null;
    }
    public static boolean compound(LivingEntity target, DamageSource source) { var h=find(target,source); return h!=null && h.compound; }
    public static void onDefense(LivingEntity target, DamageSource source) { var h=find(target,source); if(h!=null) h.defended=true; }
    public static void onLethal(LivingEntity target, DamageSource source) { var h=find(target,source); if(h!=null) h.lethal=true; }
    public static void onVanillaFeedback(LivingEntity target, DamageSource source) { var h=find(target,source); if(h!=null) h.feedback=true; }
    public static void onDamagePost(LivingEntity target, DamageSource source) { var h=find(target,source); if(h!=null) h.post=true; }
    public boolean matches(LivingEntity target, DamageSource source) { return this == find(target, source); }
    public boolean wasDefended() { return defended; }
    public boolean wasLethal() { return lethal; }
    public boolean sentFeedback() { return feedback; }
    public boolean countedNormal() { return post; }
    @Override public void close() { if (previous==null) ACTIVE.remove(); else ACTIVE.set(previous); }
}
