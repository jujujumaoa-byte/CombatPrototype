package dev.combatprototype.client.aim;

import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.aim.AimGeometry;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import org.joml.Quaternionf;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/** Only the public Perspective API modifier is optional. No Leawind internals appear in the classpath. */
public final class OptionalPerspectiveCamera {
    private static final String PACKAGE = "io.github.leawind.perspectiveapi.api.";

    static boolean present() { return ModList.get().isLoaded("perspective_api") || ModList.get().isLoaded("leawind_third_person"); }

    public static void setup(FMLClientSetupEvent event) { event.enqueueWork(OptionalPerspectiveCamera::connect); }

    private static void connect() {
        if (!ModList.get().isLoaded("perspective_api")) return;
        try {
            Class<?> api = Class.forName(PACKAGE + "PerspectiveAPI");
            Class<?> chain = Class.forName(PACKAGE + "PerspectiveModifierChain");
            Class<?> modifier = Class.forName(PACKAGE + "PerspectiveModifier");
            Class<?> state = Class.forName(PACKAGE + "PerspectiveState$Mutable");
            Method position = state.getMethod("position"), rotation = state.getMethod("rotation"), fov = state.getMethod("getFovDeg");
            Object adapter = Proxy.newProxyInstance(modifier.getClassLoader(), new Class<?>[]{modifier}, (proxy, method, args) -> {
                return switch (method.getName()) {
                    case "isAvailable" -> SoftAimCamera.working();
                    case "apply" -> {
                        var point = (Vector3dc) position.invoke(args[0]);
                        var pose = (Quaternionf) rotation.invoke(args[0]);
                        float fieldOfView = ((Number) fov.invoke(args[0])).floatValue();
                        // The public API uses +Z forward even though Minecraft 1.21's Camera uses -Z.
                        var forward = pose.transform(new Vector3f(0, 0, 1));
                        Vec3 direction = new Vec3(forward.x, forward.y, forward.z);
                        float partial = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(true);
                        var turn = SoftAimCamera.compute(new Vec3(point.x(), point.y(), point.z()), AimGeometry.yaw(direction),
                                AimGeometry.pitch(direction), partial, fieldOfView);
                        if (turn.yaw() != 0 || turn.pitch() != 0)
                            pose.rotateLocalY((float) -turn.yaw() * Mth.DEG_TO_RAD).rotateX((float) turn.pitch() * Mth.DEG_TO_RAD).normalize();
                        yield null;
                    }
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "CombatPrototype camera modifier";
                    default -> throw new UnsupportedOperationException(method.getName());
                };
            });
            Method getChain = api.getMethod("getModifierChain");
            Method register = chain.getMethod("register", String.class, int.class, modifier);
            api.getMethod("runWhenReady", String.class, Runnable.class).invoke(null, CombatMod.ID, (Runnable) () -> {
                try {
                    register.invoke(getChain.invoke(null), "combatprototype:target_tracking", 100, adapter);
                    LogUtils.getLogger().info("CombatPrototype registered its optional Perspective API camera modifier");
                } catch (ReflectiveOperationException | LinkageError e) { unavailable(e); }
            });
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) { unavailable(e); }
    }

    private static void unavailable(Throwable e) {
        LogUtils.getLogger().warn("Perspective API camera tracking is unavailable. Combat aim and target lock remain available.", e);
    }
    private OptionalPerspectiveCamera() {}
}
