package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.client.aim.ClientCombatAim;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.dimensioncut.DimensionCutSession;
import dev.combatprototype.network.DimensionCutInputPayload;
import dev.combatprototype.network.DimensionCutStatePayload;
import dev.combatprototype.network.BodyslamInputPayload;
import dev.combatprototype.network.BodyslamStatePayload;
import dev.combatprototype.ultimate.BodyslamTimeline.Phase;
import dev.combatprototype.ultimate.UltimateCooldown.Kind;
import dev.combatprototype.state.ChargeKind;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Independent actual sneak binding. Vanilla crouch keeps both edges and ordinary attack owns its own key. */
@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class ClientDimensionCutInputHandler {
    private static boolean wasDown, holding;
    private static long nextToken, token;
    private static int heldTicks, slot;
    private static LocalPlayer owner;
    private static ClientLevel level;
    private static ClientPacketListener connection;
    private static ItemStack sword = ItemStack.EMPTY;
    private static Kind route;

    private static boolean playable(Minecraft mc) {
        return mc.player != null && mc.level != null && mc.getConnection() != null && mc.screen == null
                && mc.isWindowActive() && mc.player.isAlive() && !mc.player.isSpectator();
    }

    private static Kind canCharge(Minecraft mc) {
        if (!(playable(mc) && ClientParryState.isTimeStopped()
                && ChargeControl.validPosture(mc.player) && !StunManager.isStunned(mc.player)
                && !CombatStatus.blocksActions(mc.player) && !CombatInputHandler.isCharging()
                && !ClientFinisherState.isActive(mc.player) && !mc.options.keyAttack.isDown() && !mc.options.keyUse.isDown())) return null;
        var item = mc.player.getMainHandItem();
        if (item.isEmpty() && mc.getConnection().hasChannel(BodyslamInputPayload.TYPE)
                && mc.getConnection().hasChannel(BodyslamStatePayload.TYPE) && ClientUltimateState.remaining(Kind.BODYSLAM) == 0)
            return Kind.BODYSLAM;
        if (WeaponClassifier.classify(item) == ChargeKind.SWORD && mc.getConnection().hasChannel(DimensionCutInputPayload.TYPE)
                && mc.getConnection().hasChannel(DimensionCutStatePayload.TYPE) && ClientUltimateState.remaining(Kind.DIMENSION_CUT) == 0)
            return Kind.DIMENSION_CUT;
        return null;
    }

    private static void poll() {
        Minecraft mc = Minecraft.getInstance();
        boolean down = mc.options.keyShift.isDown();
        if (token != 0 && (!playable(mc) || mc.player != owner || mc.level != level || mc.getConnection() != connection
                || holding && (canCharge(mc) != route || owner.getInventory().selected != slot
                || !ItemStack.isSameItemSameComponents(sword, owner.getMainHandItem())))) cancel(true);
        if (token != 0 && holding && !down && wasDown) {
            send(DimensionCutInputPayload.RELEASE);
            holding = false;
        }
        Kind next = down && !wasDown ? canCharge(mc) : null;
        if (next != null && nextToken < Long.MAX_VALUE) {
            cancel(true);
            owner = mc.player;
            level = mc.level;
            connection = mc.getConnection();
            sword = owner.getMainHandItem().copy();
            route = next;
            slot = owner.getInventory().selected;
            token = ++nextToken;
            holding = true;
            heldTicks = 0;
            // A key event can precede vanilla's next movement tick. Order its real sneak edge before START.
            connection.send(new ServerboundPlayerCommandPacket(owner, ServerboundPlayerCommandPacket.Action.PRESS_SHIFT_KEY));
            send(DimensionCutInputPayload.START);
        }
        wasDown = down;
    }

    private static void syncAim() {
        connection.send(new ServerboundMovePlayerPacket.Rot(owner.getYRot(), owner.getXRot(), owner.onGround()));
    }

    private static void send(byte action) {
        var edge = new DimensionCutInputPayload(token, action, ClientParryClock.epoch(), ClientParryClock.inputTick());
        net.minecraft.network.protocol.common.custom.CustomPacketPayload input = route == Kind.BODYSLAM ? new BodyslamInputPayload(edge) : edge;
        if (action == DimensionCutInputPayload.START || action == DimensionCutInputPayload.RELEASE) {
            if (ClientCombatAim.sendAimed(input)) return;
            syncAim();
        }
        PacketDistributor.sendToServer(input);
    }

    private static void cancel(boolean notifyServer) {
        if (token == 0) return;
        if (notifyServer && connection != null && connection == Minecraft.getInstance().getConnection()) send(DimensionCutInputPayload.CANCEL);
        long cancelled = token;
        token = 0;
        holding = false;
        owner = null;
        level = null;
        connection = null;
        sword = ItemStack.EMPTY;
        if (route == Kind.DIMENSION_CUT) ClientDimensionCutState.closeOwnToken(cancelled);
        route = null;
    }

    static void cancelToken(long candidate) { if (route == Kind.DIMENSION_CUT && candidate == token) cancel(true); }

    static void receive(DimensionCutStatePayload payload) {
        if (route != Kind.DIMENSION_CUT || token != payload.token() || owner == null || owner.getId() != payload.ownerId()
                || !owner.getUUID().equals(payload.ownerUuid())) return;
        if (payload.stage() == DimensionCutStatePayload.CHARGE_CANCEL || payload.stage() == DimensionCutStatePayload.CUT_END
                || payload.stage() == DimensionCutStatePayload.CAMERA_STOP
                || payload.stage() == DimensionCutStatePayload.CUT_RESOLVE && payload.branch() == DimensionCutStatePayload.PERFECT
                    && payload.durationTicks() == DimensionCutSession.PERFECT_PERFORMANCE_TICKS) cancel(false);
    }
    static void receive(BodyslamStatePayload payload) {
        if (route == Kind.BODYSLAM && payload.phase() == Phase.END && token == payload.token()
                && owner != null && owner.getUUID().equals(payload.caster())) cancel(false);
    }

    @SubscribeEvent(priority = EventPriority.HIGH) public static void key(InputEvent.Key event) { poll(); }
    @SubscribeEvent(priority = EventPriority.HIGH) public static void mouse(InputEvent.MouseButton.Post event) { poll(); }
    @SubscribeEvent(priority = EventPriority.HIGH) public static void tick(ClientTickEvent.Pre event) {
        poll();
        if (holding && ++heldTicks % 10 == 0) send(DimensionCutInputPayload.KEEP_ALIVE);
    }
    @SubscribeEvent public static void screen(ScreenEvent.Opening event) { if (event.getNewScreen() != null) cancel(true); }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        cancel(false);
        wasDown = false;
        nextToken = 0;
    }
    @SubscribeEvent public static void clone(ClientPlayerNetworkEvent.Clone event) {
        cancel(true);
        wasDown = Minecraft.getInstance().options.keyShift.isDown();
    }
    private ClientDimensionCutInputHandler() {}
}
