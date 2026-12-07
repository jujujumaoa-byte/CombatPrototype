package dev.combatprototype.threat;

import com.mojang.logging.LogUtils;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.BStepManager;
import java.lang.reflect.Method;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import static dev.combatprototype.threat.ThreatEvent.*;
import static dev.combatprototype.threat.VanillaThreats.*;

public final class IgnisThreats {
    public static final String ENTITY_CLASS = "com.github.L_Ender.cataclysm.entity.AnimationMonster.BossMonsters.Ignis_Entity";
    public static final String CATACLYSM_VERSION = "3.33";
    public static final String CATACLYSM_SHA256 = "371956d0c2e3b56729ee93b955e936875d210e372fe734cdb74326d89ef79875";
    public static final String DISABLE_PROPERTY = "combatprototype.threat.disableIgnis";
    public static final String ADAPTER = "cataclysm/ignis";
    private static final Logger LOGGER = LogUtils.getLogger();

    private enum SweepFrame {
        HORIZONTAL("HORIZONTAL_SWING_ATTACK", 31),
        SOUL_HORIZONTAL("HORIZONTAL_SWING_ATTACK_SOUL", 27);

        final String field;
        final int impact;

        SweepFrame(String field, int impact) {
            this.field = field;
            this.impact = impact;
        }

        int commitment() { return impact - 3; }
    }

    private record NativeAccess(Method animation, Method animationTick, Method bossPhase, Object horizontal, Object soul) {
        Frame read(Mob boss) throws ReflectiveOperationException {
            Object clip = animation.invoke(boss);
            SweepFrame sweep = clip == horizontal ? SweepFrame.HORIZONTAL : clip == soul ? SweepFrame.SOUL_HORIZONTAL : null;
            return sweep == null ? null : new Frame(sweep, (int) animationTick.invoke(boss), (int) bossPhase.invoke(boss));
        }
    }

    private record Frame(SweepFrame sweep, int animationTick, int bossPhase) {}

    private static final ClassValue<Optional<NativeAccess>> NATIVE = new ClassValue<>() {
        @Override
        protected Optional<NativeAccess> computeValue(Class<?> type) {
            if (!type.getName().equals(ENTITY_CLASS)) return Optional.empty();
            try {
                return Optional.of(new NativeAccess(type.getMethod("getAnimation"), type.getMethod("getAnimationTick"),
                        type.getMethod("getBossPhase"), type.getField(SweepFrame.HORIZONTAL.field).get(null),
                        type.getField(SweepFrame.SOUL_HORIZONTAL.field).get(null)));
            } catch (ReflectiveOperationException | LinkageError exception) {
                LOGGER.warn("Ignis {} threat animation hooks unavailable", CATACLYSM_VERSION, exception);
                return Optional.empty();
            }
        }
    };

    private static final class Plan {
        final Key key;
        final Frame start;
        final long commitment;
        final long decision;
        final ServerPlayer player;
        final IgnisSweep geometry;
        final AABB startingBox;
        final float health;
        final float absorption;
        final boolean startedInside;
        int lastFrame;
        Obstruction obstruction = Obstruction.CLEAR;
        boolean vulnerable = true;

        Plan(Key key, Frame start, long now, ServerPlayer player, IgnisSweep geometry) {
            this.key = key;
            this.start = start;
            commitment = now;
            decision = now + start.sweep.impact - start.animationTick;
            this.player = player;
            this.geometry = geometry;
            startingBox = player.getBoundingBox();
            health = player.getHealth();
            absorption = player.getAbsorptionAmount();
            startedInside = geometry.intersects(startingBox);
            lastFrame = start.animationTick;
        }

        boolean continues(Frame frame, long now) {
            return frame != null && frame.sweep == start.sweep && frame.bossPhase == start.bossPhase
                    && frame.animationTick == lastFrame + 1 && now == commitment + frame.animationTick - start.animationTick
                    && now <= decision;
        }

        void observeSafety(Mob boss, ServerLevel level) {
            if (!startedInside) return;
            if (obstruction == Obstruction.CLEAR) {
                obstruction = player.isBlocking() ? Obstruction.SHIELD : obstruction(level, boss, player, startingBox, true);
            }
            if (vulnerable) {
                vulnerable = player.getHealth() == health && player.getAbsorptionAmount() == absorption
                        && BStepManager.protectionStarted(player) < 0
                        && canProveCounterfactual(player, boss.damageSources().mobAttack(boss));
            }
        }
    }

    public static final class Tracker {
        private Plan plan;

        public void observe(Mob boss) {
            if (!(boss.level() instanceof ServerLevel level)) return;
            long now = tick(level);
            if (Boolean.getBoolean(DISABLE_PROPERTY) || !canContinue(boss)
                    || !(boss.getTarget() instanceof ServerPlayer player) || !targetAvailable(boss, level, player)) {
                expire(level, now);
                return;
            }
            Frame frame = frame(boss);
            if (plan != null) {
                if (!ledger(level).isAdapterEnabled(ADAPTER) || plan.player != player || !plan.continues(frame, now)) {
                    expire(level, now);
                    return;
                }
                plan.lastFrame = frame.animationTick;
                plan.observeSafety(boss, level);
                return;
            }
            if (frame == null || frame.animationTick != frame.sweep.commitment()) return;
            IgnisSweep geometry = geometry(boss);
            ThreatLedger ledger = ledger(level);
            Key key = ledger.candidate(new Source(ADAPTER, boss.getUUID(), boss.getUUID(), level.dimension()),
                    player.getUUID(), now);
            if (key == null) return;
            Plan observed = new Plan(key, frame, now, player, geometry);
            observed.observeSafety(boss, level);
            Relationship relationship = observed.startedInside && observed.obstruction == Obstruction.CLEAR && observed.vulnerable
                    ? Relationship.HOSTILE : Relationship.UNKNOWN;
            if (ledger.commit(key, now, observed.decision, geometry, relationship)) plan = observed;
        }

        public Impact beginImpact(Mob boss, float reach, float height, float angle, float attackScale, float healthScale,
                                  int shieldTicks, int fireSeconds, int brandTicks, int heal, boolean combo, float launch) {
            if (plan == null || !(boss.level() instanceof ServerLevel level) || Boolean.getBoolean(DISABLE_PROPERTY)
                    || plan.lastFrame != plan.start.sweep.impact || tick(level) != plan.decision
                    || !canContinue(boss) || boss.getTarget() != plan.player || !targetAvailable(boss, level, plan.player)
                    || !ledger(level).isAdapterEnabled(ADAPTER)
                    || reach != IgnisSweep.REACH || height != IgnisSweep.HEIGHT || angle != IgnisSweep.ANGLE
                    || attackScale != 1 || healthScale != .06F || shieldTicks != 120 || fireSeconds != 3
                    || brandTicks != (plan.start.bossPhase > 0 ? 240 : 200) || heal != 5 || combo || launch != 0) return null;
            Frame frame = frame(boss);
            if (frame == null || frame.sweep != plan.start.sweep || frame.animationTick != plan.lastFrame
                    || frame.bossPhase != plan.start.bossPhase) return null;
            Impact impact = new Impact(boss, level, plan);
            plan = null;
            return impact;
        }

        private void expire(ServerLevel level, long now) {
            if (plan == null) return;
            ledger(level).expire(plan.key, now);
            plan = null;
        }
    }

    public static final class Impact {
        private final Mob boss;
        private final ServerLevel level;
        private final Plan plan;
        private final IgnisSweep geometry;
        private final AABB actualBox;
        private Observation contact;
        private boolean nativeSelected;

        private Impact(Mob boss, ServerLevel level, Plan plan) {
            this.boss = boss;
            this.level = level;
            this.plan = plan;
            geometry = geometry(boss);
            actualBox = plan.player.getBoundingBox();
        }

        public boolean hurt(LivingEntity victim, DamageSource source, float amount, BooleanSupplier original) {
            if (victim != plan.player) return original.getAsBoolean();
            if (nativeSelected) {
                contact = outcome(plan.player, Obstruction.UNKNOWN, Outcome.PROTECTED, Evidence.UNCONFIRMED);
                return original.getAsBoolean();
            }
            nativeSelected = true;
            if (source.getDirectEntity() != boss || source.getEntity() != boss || !Float.isFinite(amount) || amount <= 0)
                return original.getAsBoolean();
            Obstruction path = obstruction(level, boss, plan.player, plan.player.getBoundingBox(), false);
            DamageResult result = nativeHurt(plan.player, source, path == Obstruction.CLEAR ? plan.key : null, original);
            contact = path == Obstruction.CLEAR ? result.observation()
                    : outcome(plan.player, path, result.observation().outcome() == Outcome.HIT ? Outcome.HIT : Outcome.BLOCKED,
                            Evidence.AUTHORITATIVE);
            return result.accepted();
        }

        public void finish() {
            long now = tick(level);
            ThreatLedger ledger = ledger(level);
            if (!canContinue(boss) || Boolean.getBoolean(DISABLE_PROPERTY) || boss.getTarget() != plan.player
                    || boss.isRemoved() || boss.level() != level) {
                ledger.expire(plan.key, now);
                return;
            }
            Observation result = contact != null ? contact : nativeSelected
                    ? outcome(plan.player, Obstruction.UNKNOWN, Outcome.PROTECTED, Evidence.UNCONFIRMED)
                    : noContact();
            ledger.resolve(plan.key, now, geometry, result);
        }

        private Observation noContact() {
            ServerPlayer player = plan.player;
            if (!targetAvailable(boss, level, player) || !actualBox.equals(player.getBoundingBox())
                    || geometry.nativeSelects(actualBox)) {
                return outcome(player, Obstruction.UNKNOWN, Outcome.PROTECTED, Evidence.UNCONFIRMED);
            }
            Movement movement = exit(player, geometry, plan.commitment + 1);
            if (movement == null || movement.bStepStartedTick() != UNKNOWN_TICK || !plan.startedInside
                    || !plan.geometry.intersects(movement.before()) || !geometry.intersects(plan.startingBox)
                    || plan.geometry.origin().distanceToSqr(geometry.origin()) > .25 * .25) {
                return outcome(player, Obstruction.CLEAR, Outcome.MISS, Evidence.AUTHORITATIVE);
            }
            Obstruction path = plan.obstruction == Obstruction.CLEAR
                    ? obstruction(level, boss, player, movement.before(), true) : plan.obstruction;
            if (path != Obstruction.CLEAR) return outcome(player, path, Outcome.BLOCKED, Evidence.AUTHORITATIVE);
            if (!plan.vulnerable || player.getHealth() != plan.health || player.getAbsorptionAmount() != plan.absorption
                    || BStepManager.protectionStarted(player) >= 0
                    || !canProveCounterfactual(player, boss.damageSources().mobAttack(boss))) {
                return outcome(player, Obstruction.UNKNOWN, Outcome.PROTECTED, Evidence.UNCONFIRMED);
            }
            return avoided(player, movement);
        }
    }

    private static Frame frame(Mob boss) {
        var access = NATIVE.get(boss.getClass()).orElse(null);
        if (access == null) return null;
        try {
            return access.read(boss);
        } catch (ReflectiveOperationException | LinkageError exception) {
            LOGGER.warn("Ignis {} threat animation frame unavailable", CATACLYSM_VERSION, exception);
            return null;
        }
    }

    private static boolean canContinue(Mob boss) {
        return boss.isAlive() && !boss.isRemoved() && !boss.isNoAi() && !EntityFreezeManager.isFrozen(boss)
                && StunManager.remainingTicks(boss) == 0 && boss.getAttributeValue(Attributes.ATTACK_DAMAGE) > 0;
    }

    private static boolean targetAvailable(Mob boss, ServerLevel level, ServerPlayer player) {
        return vulnerableTarget(player) && player.level() == level && level.getEntity(player.getUUID()) == player
                && !player.isPassenger() && !player.isSleeping() && !friendly(boss, player);
    }

    private static IgnisSweep geometry(Mob boss) {
        return new IgnisSweep(boss.position(), boss.getBoundingBox(), boss.yBodyRot);
    }

    private static Obstruction obstruction(ServerLevel level, Mob boss, ServerPlayer player, AABB box, boolean checkBodies) {
        Vec3 from = boss.getEyePosition();
        Vec3 center = box.getCenter();
        Vec3 eyes = center.with(net.minecraft.core.Direction.Axis.Y, box.minY + player.getEyeHeight());
        if (blocked(level, boss, from, center) || blocked(level, boss, from, eyes)) return Obstruction.BLOCK;
        if (!checkBodies) return Obstruction.CLEAR;
        AABB query = new AABB(from, center).inflate(.1);
        boolean occupied = !level.getEntitiesOfClass(LivingEntity.class, query, body -> body != boss && body != player
                && body.isAlive() && !body.isSpectator()
                && (body.getBoundingBox().contains(from) || body.getBoundingBox().clip(from, center).isPresent())).isEmpty();
        return occupied ? Obstruction.OTHER_ENTITY : Obstruction.CLEAR;
    }

    private static boolean blocked(ServerLevel level, Mob boss, Vec3 from, Vec3 to) {
        return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, boss))
                .getType() != HitResult.Type.MISS;
    }

    private IgnisThreats() {}
}
