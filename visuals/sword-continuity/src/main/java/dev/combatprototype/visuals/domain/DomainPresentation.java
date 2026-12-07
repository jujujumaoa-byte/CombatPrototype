package dev.combatprototype.visuals.domain;

import dev.combatprototype.network.DomainVisualPayload;
import dev.combatprototype.network.DomainVisualPayload.Phase;
import dev.combatprototype.visuals.client.VisualConfig;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = DomainArt.MOD, value = Dist.CLIENT)
public final class DomainPresentation {
    static final int VOID_EXPANSION = 5, VOID_PEAK = 22, VOID_FADE = 14;
    static final int RISE_START = 7, RISE_DURATION = 34, WHEEL_MANIFEST = 30, WHEEL_CLANK = 80;
    private static final Map<UUID, Scene> SCENES = new LinkedHashMap<>();
    private static final Map<Mark, Scene> MARKS = new LinkedHashMap<>();
    private static ClientLevel connectedLevel;

    private record Mark(UUID cast, UUID target) {}
    record Scene(DomainVisualPayload state) {
        double age(double now) { return Math.max(0, now - state.started()); }
        double fraction(double now) { return clamp(age(now) / Math.max(1, state.ends() - state.started())); }
        double build(double now) { return Math.max(state.progress(), Math.min(.94, fraction(now))); }
        double voidStrength(double now) {
            double age = age(now);
            return .92 * (1 - smooth((age - VOID_EXPANSION - VOID_PEAK) / VOID_FADE));
        }
        double voidReach(double now) { return out(age(now) / VOID_EXPANSION) * state.radius(); }
        Phase phase() { return state.phase(); }
        Entity actor(ClientLevel level) {
            Entity entity = level.getEntity(state.entityId());
            return entity != null && entity.getUUID().equals(state.actor()) ? entity : null;
        }
        Vec3 actorPosition(ClientLevel level, float partial) {
            var entity = actor(level);
            return entity == null ? state.focus() : entity.getPosition(partial);
        }
    }

    static void receive(DomainVisualPayload state) {
        var mc = Minecraft.getInstance();
        checkLevel(mc);
        if (mc.level == null || !state.dimension().equals(mc.level.dimension().location())
                || state.radius() < 1 || state.radius() > 64 || state.ends() < state.started()
                || !finite(state.center()) || !finite(state.focus()) || !Float.isFinite(state.progress())) return;
        var scene = new Scene(state);
        double now = time(mc.level, 0);
        switch (state.phase()) {
            case VOID_TARGET -> MARKS.put(new Mark(state.instance(), state.actor()), scene);
            case VOID_TARGET_END -> {
                var key = new Mark(state.instance(), state.actor());
                if (MARKS.containsKey(key)) MARKS.put(key, scene);
            }
            case FORGET, VOID_CANCEL -> {
                SCENES.remove(state.instance());
                DomainAudio.forget(state.instance());
            }
            default -> {
                Scene previous = SCENES.put(state.instance(), scene);
                if (previous == null || previous.phase() != state.phase()) DomainAudio.enter(mc, scene, now);
            }
        }
    }

    private static boolean finite(Vec3 v) {
        return Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z);
    }

    static double time(ClientLevel level, float partial) { return level.getGameTime() + (double) partial; }
    static double clamp(double value) { return Mth.clamp(value, 0, 1); }
    static double smooth(double value) {
        double x = clamp(value);
        return x * x * (3 - 2 * x);
    }
    private static double out(double value) {
        double x = 1 - clamp(value);
        return 1 - x * x * x;
    }

    static Iterable<Scene> scenes() { return SCENES.values(); }
    static Iterable<Scene> marks() { return MARKS.values(); }
    static boolean visible() { return !SCENES.isEmpty() || !MARKS.isEmpty(); }

    static List<Scene> near(Vec3 camera, double range) {
        List<Scene> visible = new ArrayList<>();
        for (var scene : SCENES.values()) {
            double reach = range + scene.state.radius();
            if (scene.state.center().distanceToSqr(camera) <= reach * reach) visible.add(scene);
        }
        return visible;
    }

    public record Sign(boolean garden, float weight) {}

    public static Sign sign(Entity caster, float partial) {
        if (!VisualConfig.DOMAIN_VISUALS.get() || !(caster.level() instanceof ClientLevel level) || caster.isSpectator()) return null;
        double now = time(level, partial);
        Sign sign = null;
        for (var scene : SCENES.values()) {
            if (!scene.state.caster().equals(caster.getUUID())) continue;
            double age = scene.age(now);
            double weight = switch (scene.phase()) {
                case GARDEN_BUILD -> smooth(age / 2.5);
                case GARDEN_ABORT -> scene.state.progress() * (1 - smooth(scene.fraction(now) * 2));
                case VOID_WINDUP -> smooth((age + .35) / 2.7);
                case VOID_EXPAND -> 1 - smooth((age - 17) / 11);
                default -> 0;
            };
            if (weight > 0 && (sign == null || sign.weight < weight))
                sign = new Sign(scene.phase() == Phase.GARDEN_BUILD || scene.phase() == Phase.GARDEN_ABORT, (float) weight);
        }
        return sign;
    }

    public static int silhouette(Entity actor,float partial,int tint){
        if(!VisualConfig.DOMAIN_VISUALS.get() || !(actor.level() instanceof ClientLevel level) || SCENES.isEmpty())return tint;
        double now=time(level,partial),weight=0;
        for(var scene:SCENES.values()){
            var state=scene.state;
            if(scene.phase()==Phase.VOID_EXPAND && actor.position().distanceToSqr(state.center())<state.radius()*state.radius())
                weight=Math.max(weight,scene.voidStrength(now)*smooth((scene.age(now)-4)/9)*.92);
            if(scene.phase()==Phase.GARDEN_ACTIVE && actor.position().distanceToSqr(state.center())<state.radius()*state.radius())
                weight=Math.max(weight,actor==scene.actor(level)?.76:.81);
        }
        if(weight<=.001)return tint;
        return (tint&0xff000000) | ((int)(((tint>>16)&255)*(1-weight))<<16)
                | ((int)(((tint>>8)&255)*(1-weight*.97))<<8) | (int)((tint&255)*(1-weight*.91));
    }
    public record WardenPose(double offset) {}

    public static WardenPose wardenPose(Entity entity, float partial) {
        if (!VisualConfig.DOMAIN_VISUALS.get() || !(entity.level() instanceof ClientLevel level)) return null;
        double now = time(level, partial);
        for (var scene : SCENES.values()) {
            if (scene.phase() != Phase.GARDEN_ACTIVE || !scene.state.actor().equals(entity.getUUID())) continue;
            return new WardenPose(-2.05 * (1 - smooth((scene.age(now) - RISE_START) / RISE_DURATION)));
        }
        return null;
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        checkLevel(mc);
        if (mc.level == null) return;
        double now = time(mc.level, 0);
        SCENES.entrySet().removeIf(entry -> {
            var scene = entry.getValue();
            long expiration = switch (scene.phase()) {
                case VOID_WINDUP, GARDEN_BUILD -> scene.state.ends() + 12;
                case VOID_EXPAND -> scene.state.started() + VOID_EXPANSION + VOID_PEAK + VOID_FADE + 1;
                case GARDEN_ACTIVE -> scene.state.ends() + 8;
                default -> scene.state.ends();
            };
            if (now < expiration) return false;
            DomainAudio.forget(entry.getKey());
            return true;
        });
        MARKS.values().removeIf(scene -> scene.phase() == Phase.VOID_TARGET_END && now >= scene.state.ends());
        DomainAudio.tick(mc, now);
    }

    private static void checkLevel(Minecraft mc) {
        if (connectedLevel != mc.level) {
            reset();
            connectedLevel = mc.level;
        }
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { reset(); }
    @SubscribeEvent public static void clone(ClientPlayerNetworkEvent.Clone event) { reset(); }

    private static void reset() {
        SCENES.clear();
        MARKS.clear();
        DomainAudio.clear();
        DomainCompositor.release();
        connectedLevel = null;
    }

    private DomainPresentation() {}
}
