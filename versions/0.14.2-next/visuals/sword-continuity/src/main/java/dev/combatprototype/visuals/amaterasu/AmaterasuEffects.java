package dev.combatprototype.visuals.amaterasu;

import dev.combatprototype.network.AmaterasuVisualPayload;
import dev.combatprototype.network.AmaterasuVisualPayload.Phase;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

@EventBusSubscriber(modid = AmaterasuEffects.MOD, value = Dist.CLIENT)
final class AmaterasuEffects {
    static final String MOD = "combatprototype_visuals";
    static final String ASSETS = "combatprototype_amaterasu";
    private static final Map<UUID, Scene> SCENES = new HashMap<>();
    private static ClientLevel level;

    @EventBusSubscriber(modid = MOD, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class Setup {
        @SubscribeEvent public static void client(FMLClientSetupEvent event) {
            AmaterasuVisualPayload.clientReceiver = AmaterasuEffects::receive;
        }
    }

    static final class Scene {
        final AmaterasuVisualPayload cue;
        final long started;
        Vec3 feet;
        float width, height;
        float abortStrength;
        SimpleSoundInstance hum;
        boolean fadeCue;

        Scene(AmaterasuVisualPayload cue, long started) {
            this.cue = cue;
            this.started = started;
            feet = cue.feet();
            width = cue.width();
            height = cue.height();
        }

        LivingEntity target() {
            var entity = level.getEntity(cue.entityId());
            return entity instanceof LivingEntity living && living.isAlive() && living.getUUID().equals(cue.target())
                    && living.position().distanceToSqr(feet) < 64 ? living : null;
        }

        Vec3 position(float partial) {
            var target = target();
            return target == null ? feet : target.getPosition(partial);
        }

        Vec3 chest() { return feet.add(0, height * .60, 0); }

        float chargeStrength(double now) {
            return .20f + .8f * AmaterasuFlames.smooth((now - started) / cue.duration());
        }

        void stopHum(Minecraft mc) {
            if (hum == null) return;
            mc.getSoundManager().stop(hum);
            hum = null;
        }
    }

    private static void receive(AmaterasuVisualPayload cue) {
        var mc = Minecraft.getInstance();
        useLevel(mc);
        if (level == null || !level.dimension().location().equals(cue.dimension())) return;
        var previous = SCENES.remove(cue.cast());
        if (previous != null) previous.stopHum(mc);
        if (cue.phase() == Phase.ABORT && (previous == null || previous.cue.phase() != Phase.CHARGE)) return;
        var scene = new Scene(cue, level.getGameTime());
        SCENES.put(cue.cast(), scene);
        switch (cue.phase()) {
            case CHARGE -> scene.hum = play(mc, "charge_hum", scene.chest(), .72f);
            case IGNITE -> {
                play(mc, "ignite_sear", scene.chest(), .82f);
                play(mc, "impact_thud", scene.chest(), .94f);
            }
            case ABORT -> {
                scene.feet = previous.feet;
                scene.abortStrength = previous.chargeStrength(scene.started);
                play(mc, "abort_dissipate", scene.chest(), .55f);
            }
        }
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        useLevel(mc);
        if (level == null) return;
        var iterator = SCENES.values().iterator();
        while (iterator.hasNext()) {
            var scene = iterator.next();
            long age = level.getGameTime() - scene.started;
            int grace = scene.cue.phase() == Phase.CHARGE ? 2 : 0;
            if (age >= scene.cue.duration() + grace || age < 0) {
                scene.stopHum(mc);
                iterator.remove();
                continue;
            }
            var target = scene.target();
            if (target != null) {
                scene.feet = target.position();
                scene.width = target.getBbWidth();
                scene.height = target.getBbHeight();
            }
            if (scene.cue.phase() == Phase.IGNITE && age >= 4 && !scene.fadeCue) {
                scene.fadeCue = true;
                play(mc, "fade_sizzle", scene.chest(), .54f);
            }
        }
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || SCENES.isEmpty()
                || level == null || level != Minecraft.getInstance().level) return;
        AmaterasuFlames.draw(event, SCENES.values(), level.getGameTime());
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        clear(Minecraft.getInstance());
        level = null;
    }

    private static void useLevel(Minecraft mc) {
        if (level == mc.level) return;
        clear(mc);
        level = mc.level;
    }

    private static void clear(Minecraft mc) {
        SCENES.values().forEach(scene -> scene.stopHum(mc));
        SCENES.clear();
    }

    private static SimpleSoundInstance play(Minecraft mc, String name, Vec3 point, float volume) {
        var sound = new SimpleSoundInstance(ResourceLocation.fromNamespaceAndPath(ASSETS, name), SoundSource.PLAYERS,
                volume, 1, SoundInstance.createUnseededRandom(), false, 0, SoundInstance.Attenuation.LINEAR,
                point.x, point.y, point.z, false);
        mc.getSoundManager().play(sound);
        return sound;
    }
}
