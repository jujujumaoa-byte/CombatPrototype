package dev.combatprototype.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.combatprototype.CombatMod;
import dev.combatprototype.client.aim.ClientCombatAim;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.GardenShell;
import dev.combatprototype.network.DerivedSkillInputPayload;
import dev.combatprototype.network.DerivedSkillStatePayload;
import dev.combatprototype.state.ChargeKind;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class ClientDerivedSkills {
    private record Key(byte skill, UUID instance) {}
    private record Press(long sequence, LocalPlayer player, ClientLevel level, ClientPacketListener connection,
                         int slot, ItemStack hand, InputConstants.Key key, long defense) {}
    private static final Map<Key, DerivedSkillStatePayload> STATES = new HashMap<>();
    private static final Map<UUID, DerivedSkillStatePayload> SUSANOO_ARMS = new HashMap<>();
    public record SusanooArm(Vec3 endpoint, int targetId, float age, float retraction, float opacity, float gripWidth) {
        public SusanooArm(Vec3 endpoint,int targetId,float age,float retraction,float opacity){this(endpoint,targetId,age,retraction,opacity,targetId>0?.72f:0);}
    }
    private static final Map<Byte, Press> PRESSES = new HashMap<>();
    private static long sequence;
    private static boolean backDown, sneakDown;

    static boolean attackPress(Minecraft mc) {
        validatePresses(mc);
        if (!playable(mc) || mc.options.keyUse.isDown()) return false;
        if (active(DerivedSkillStatePayload.SUSANOO_GRAB, mc.player)
                || ClientParryState.isPhased() && WeaponClassifier.classify(mc.player.getMainHandItem()) == ChargeKind.SWORD) {
            return press(mc, DerivedSkillInputPayload.ATTACK, mc.options.keyAttack.getKey());
        }
        return false;
    }
    static void attackRelease() {
        validatePresses(Minecraft.getInstance());
        release(DerivedSkillInputPayload.ATTACK);
    }

    private static boolean playable(Minecraft mc) {
        return mc.getConnection() != null && mc.getConnection().hasChannel(DerivedSkillInputPayload.TYPE)
                && mc.player != null && mc.level != null && mc.player.isAlive() && !mc.player.isSpectator()
                && mc.screen == null && mc.isWindowActive() && !StunManager.isStunned(mc.player)
                && !EntityFreezeManager.isFrozen(mc.player);
    }
    private static boolean press(Minecraft mc, byte binding, InputConstants.Key key) {
        if (sequence == Long.MAX_VALUE) return false;
        var p = mc.player;
        var edge = new Press(++sequence, p, mc.level, p.connection, p.getInventory().selected,
                p.getMainHandItem(), key, ClientParryState.defenseInputToken());
        PRESSES.put(binding, edge);
        send(binding, edge, DerivedSkillInputPayload.PRESS);
        return true;
    }
    private static void release(byte binding) {
        var press = PRESSES.get(binding);
        if (press != null) send(binding, press, DerivedSkillInputPayload.RELEASE);
    }
    private static void send(byte binding, Press edge, byte action) {
        var connection = Minecraft.getInstance().getConnection();
        if (connection != null && connection == edge.connection && connection.hasChannel(DerivedSkillInputPayload.TYPE)) {
            var input = new DerivedSkillInputPayload(edge.sequence, binding, action);
            if (action == DerivedSkillInputPayload.PRESS) {
                if (ClientCombatAim.sendAimed(input)) return;
                var p = edge.player;
                connection.send(new ServerboundMovePlayerPacket.Rot(p.getYRot(), p.getXRot(), p.onGround()));
            }
            PacketDistributor.sendToServer(input);
        }
    }
    private static void pollBack() {
        var mc = Minecraft.getInstance();
        boolean down = mc.options.keyDown.isDown();
        if (!down && backDown) release(DerivedSkillInputPayload.BACK);
        if (down && !backDown && playable(mc) && !CombatStatus.hasActionSession(mc.player) && !mc.options.keyUse.isDown()
                && mc.player.getMainHandItem().isEmpty() && ClientParryState.canCancelEffect())
            press(mc, DerivedSkillInputPayload.BACK, mc.options.keyDown.getKey());
        backDown = down;
    }
    private static void sneak(int action) {
        var mc = Minecraft.getInstance();
        if (action == GLFW.GLFW_RELEASE) {
            if (sneakDown) release(DerivedSkillInputPayload.SNEAK);
            sneakDown = false;
        } else if (action == GLFW.GLFW_PRESS && !sneakDown && playable(mc)) {
            sneakDown = press(mc, DerivedSkillInputPayload.SNEAK, mc.options.keyShift.getKey());
        }
    }
    @SubscribeEvent public static void keyboard(InputEvent.Key e) {
        var mc = Minecraft.getInstance();
        validatePresses(mc);
        if (mc.options.keyShift.matches(e.getKey(), e.getScanCode())) sneak(e.getAction());
        pollBack();
    }
    @SubscribeEvent public static void mouse(InputEvent.MouseButton.Post e) {
        var mc = Minecraft.getInstance();
        validatePresses(mc);
        if (mc.options.keyShift.matchesMouse(e.getButton())) sneak(e.getAction());
        pollBack();
    }
    private static void validatePresses(Minecraft mc) {
        if (PRESSES.isEmpty()) return;
        boolean eligible = playable(mc);
        PRESSES.entrySet().removeIf(entry -> {
            var press = entry.getValue();
            var key = switch (entry.getKey()) {
                case DerivedSkillInputPayload.ATTACK -> mc.options.keyAttack.getKey();
                case DerivedSkillInputPayload.BACK -> mc.options.keyDown.getKey();
                default -> mc.options.keyShift.getKey();
            };
            boolean invalid = !eligible || mc.player != press.player || mc.level != press.level || !key.equals(press.key)
                    || mc.player.getMainHandItem() != press.hand || mc.player.getInventory().selected != press.slot
                    || entry.getKey() == DerivedSkillInputPayload.BACK && press.defense != ClientParryState.defenseInputToken();
            if (invalid) {
                send(entry.getKey(), press, DerivedSkillInputPayload.CANCEL);
                if (entry.getKey() == DerivedSkillInputPayload.SNEAK) sneakDown = false;
            }
            return invalid;
        });
    }
    public static void cancelPendingInputs() {
        if (!PRESSES.isEmpty()) PRESSES.forEach((binding, press) -> send(binding, press, DerivedSkillInputPayload.CANCEL));
        PRESSES.clear();
        sneakDown = false;
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Pre e) {
        var mc = Minecraft.getInstance();
        validatePresses(mc);
        STATES.values().removeIf(state -> mc.level == null || !state.dimension().equals(mc.level.dimension().location())
                || mc.level.getGameTime() >= state.ends());
        SUSANOO_ARMS.values().removeIf(arm -> mc.level == null || !arm.dimension().equals(mc.level.dimension().location())
                || mc.level.getGameTime() >= arm.ends());
        pollBack();
    }
    static void receive(DerivedSkillStatePayload data) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !data.dimension().equals(mc.level.dimension().location())) return;
        if (data.skill() == DerivedSkillStatePayload.SUSANOO_ARM_EXTEND || data.skill() == DerivedSkillStatePayload.SUSANOO_ARM_RETRACT) {
            var previous = SUSANOO_ARMS.get(data.subject());
            if (!data.active() || data.ends() <= mc.level.getGameTime() || previous != null
                    && (previous.started() > data.started() || previous.instance().equals(data.instance())
                    && previous.skill() == DerivedSkillStatePayload.SUSANOO_ARM_RETRACT))
                return;
            SUSANOO_ARMS.put(data.subject(), data);
            return;
        }
        var key = new Key(data.skill(), data.instance());
        if (data.active()) STATES.put(key, data); else STATES.remove(key);
    }
    public static boolean active(byte skill, Entity subject) {
        return subject != null && STATES.values().stream().anyMatch(state -> state.skill() == skill
                && state.subject().equals(subject.getUUID()) && state.dimension().equals(subject.level().dimension().location()));
    }
    static GardenShell gardenShell(Entity subject) {
        if (subject != Minecraft.getInstance().player) return null;
        for (var state : STATES.values()) {
            if (state.skill() == DerivedSkillStatePayload.GARDEN_CONTESTANT && state.subject().equals(subject.getUUID())
                    && state.ends() > subject.level().getGameTime() && state.dimension().equals(subject.level().dimension().location())) {
                return new GardenShell(state.center(), state.radius());
            }
        }
        return null;
    }
    public static DerivedSkillStatePayload susanooGrab(Entity subject) {
        var dimension = subject.level().dimension().location();
        long now = subject.level().getGameTime();
        DerivedSkillStatePayload newest = null;
        for (var state : STATES.values()) {
            if (state.skill() == DerivedSkillStatePayload.SUSANOO_GRAB && state.ends() > now
                    && state.subject().equals(subject.getUUID()) && state.dimension().equals(dimension)
                    && (newest == null || state.started() > newest.started())) newest = state;
        }
        return newest;
    }

    public static SusanooArm susanooArm(Entity player, float partialTick) {
        var grab = susanooGrab(player);
        var frame = SUSANOO_ARMS.get(player.getUUID());
        long now = player.level().getGameTime();
        if (frame == null || !frame.dimension().equals(player.level().dimension().location()) || frame.ends() <= now) {
            return grab == null ? null : new SusanooArm(grab.center(), grab.grabTargetId(), now - grab.started() + partialTick, 0, 1);
        }
        float age = Math.max(0, now - frame.started() + partialTick);
        if (frame.skill() == DerivedSkillStatePayload.SUSANOO_ARM_RETRACT) {
            int retract = DerivedSkillStatePayload.ARM_RETRACT_TICKS;
            int fade = DerivedSkillStatePayload.ARM_FADE_TICKS;
            float retreatAge = now - (frame.ends() - retract - fade) + partialTick;
            return new SusanooArm(frame.center(), 0, age, Mth.clamp(retreatAge / retract, 0, 1),
                    1 - Mth.clamp((retreatAge - retract) / fade, 0, 1), Math.clamp(frame.radius(),0,4096)/256f);
        }
        if (grab != null && frame.instance().equals(grab.instance()))
            return new SusanooArm(grab.center(), grab.grabTargetId(), age, 0, 1);
        return new SusanooArm(frame.center(), 0, age, 0, 1);
    }

    /** The arm uses SUSANOO_GRAB. The chest also stays visible for the guard and its fade. */
    public static float susanooRibsOpacity(Entity subject, float partialTick) {
        if (subject == null) return 0;
        if (active(DerivedSkillStatePayload.SUSANOO_GRAB, subject)
                || active(DerivedSkillStatePayload.SUSANOO_GUARD, subject)) return 1;
        long now = subject.level().getGameTime();
        float opacity = 0;
        for (var state : STATES.values()) {
            if (state.skill() != DerivedSkillStatePayload.SUSANOO_GUARD_FADE || !state.subject().equals(subject.getUUID())
                    || !state.dimension().equals(subject.level().dimension().location()) || state.ends() <= state.started()) continue;
            float left = (state.ends() - now - partialTick) / (state.ends() - state.started());
            float fade = Math.clamp(left, 0, 1);
            opacity = Math.max(opacity, fade * fade * (3 - 2 * fade));
        }
        return opacity;
    }

    /** Rendering consumers can re-read live domains when resources reload. */
    public static List<DerivedSkillStatePayload> gardens() {
        return STATES.values().stream().filter(state -> state.skill() == DerivedSkillStatePayload.GARDEN).toList();
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e) {
        STATES.clear(); SUSANOO_ARMS.clear(); PRESSES.clear(); sequence = 0; backDown = false; sneakDown = false;
    }
    @SubscribeEvent public static void clone(ClientPlayerNetworkEvent.Clone e) {
        cancelPendingInputs();
        STATES.clear();
        SUSANOO_ARMS.clear();
    }
    @SubscribeEvent(priority = EventPriority.LOWEST) public static void openScreen(ScreenEvent.Opening e) {
        if (e.getNewScreen() != null) cancelPendingInputs();
    }
    @SubscribeEvent public static void renderPlayer(net.neoforged.neoforge.client.event.RenderPlayerEvent.Pre e) {
        if (active(DerivedSkillStatePayload.GARDEN, e.getEntity())) e.setCanceled(true);
    }
    @SubscribeEvent public static void renderHand(net.neoforged.neoforge.client.event.RenderHandEvent e) {
        if (active(DerivedSkillStatePayload.GARDEN, Minecraft.getInstance().player)) e.setCanceled(true);
    }
    private ClientDerivedSkills() {}
}
