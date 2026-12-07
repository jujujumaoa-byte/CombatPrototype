package dev.combatprototype.visuals.client;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

public final class Foley {
    private record Foot(Vec3 start, int tick) {}
    private static final Map<LivingEntity,Foot> steps = new WeakHashMap<>();
    public static void play(String name, Vec3 at, float gain, float pitch) {
        var level = Minecraft.getInstance().level;
        if (level == null || !VisualConfig.SOUNDS.get()) return;
        float volume = (float)(gain * VisualConfig.VOLUME.get() * VisualConfig.STRIKES.get());
        var id = ResourceLocation.fromNamespaceAndPath("combatprototype_cspr",name);
        level.playLocalSound(at.x,at.y,at.z,SoundEvent.createVariableRangeEvent(id),SoundSource.PLAYERS,volume,pitch,false);
    }
    static void step(LivingEntity actor, int kind) {
        if (kind != 2 && kind != 3) return;
        Vec3 feet = actor.position();
        play("cloth_step",feet,.29f,kind==2?1.05f:.96f);
        steps.put(actor,new Foot(feet,actor.tickCount));
    }
    static void tick() {
        var level = Minecraft.getInstance().level;
        steps.entrySet().removeIf(entry -> {
            var actor = entry.getKey(); var foot = entry.getValue();
            int age = actor.tickCount - foot.tick();
            if (actor.level()!=level || actor.isRemoved() || !actor.isAlive() || age<0 || age>5) return true;
            if (age<3) return false;
            if(actor.position().distanceToSqr(foot.start())>.01) play("sole_set",actor.position(),.25f,.94f);
            return true;
        });
    }
    static void clear(){ steps.clear(); }
    private Foley() {}
}
