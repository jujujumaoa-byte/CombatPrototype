package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.client.aim.ClientCombatAim;
import dev.combatprototype.aim.AimGeometry;
import dev.combatprototype.attack.YawRotationBudget;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.network.SlashAimPayload;
import dev.combatprototype.network.SlashStatePayload;
import dev.combatprototype.state.ChargeKind;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Immediate local prediction, bounded by game ticks and never renewed by a delayed server ACK. */
@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class ClientSlashState {
    private static long releasedToken;
    private static boolean predictedRelease;
    private static LocalPlayer owner;
    private static ResourceLocation dimension;
    private static ItemStack weapon = ItemStack.EMPTY;
    private static int slot, sequence;
    private static long expires;
    private static YawRotationBudget budget;
    private static boolean sendAfterTurn;
    private static long cameraToken, cameraUntil, lastCameraAt;
    private static int cameraSequence;
    private static AimGeometry.View lastView;

    /** Called before RELEASE goes on the connection, using the charge's existing press token. */
    public static void noteRelease(long token, boolean predictedFull) {
        clearActive();
        releasedToken = token;
        predictedRelease = predictedFull;
        cameraUntil = predictedFull ? System.nanoTime() + 750_000_000L : 0;
        if (predictedFull) start(CombatConfig.SLASH_WINDOW_TICKS.get(), CombatConfig.SLASH_MAX_YAW_DEGREES.get());
    }

    private static void start(int remainingTicks, double maximumDegrees) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.getConnection() == null) return;
        owner = mc.player;
        dimension = mc.level.dimension().location();
        weapon = withoutDamage(owner.getMainHandItem());
        slot = owner.getInventory().selected;
        expires = mc.level.getGameTime() + remainingTicks;
        budget = new YawRotationBudget(owner.getYRot(), maximumDegrees);
        sequence = 0;
    }

    public static void receive(SlashStatePayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !payload.dimension().equals(mc.level.dimension().location())) return;
        boolean automatic = payload.token() != releasedToken;
        if (automatic && (payload.remainingTicks() <= 0 || !CombatInputHandler.isCurrentSwordPress(payload.token()))) return;
        if (payload.remainingTicks() <= 0) { clearActive(); cameraUntil = 0; return; }
        if (payload.remainingTicks() > CombatConfig.SLASH_WINDOW_TICKS.get()
                || !Float.isFinite(payload.yaw()) || !Double.isFinite(payload.maximumDegrees())
                || payload.maximumDegrees() < 0 || payload.maximumDegrees() > 180) return;
        if (automatic) {
            clearActive();
            releasedToken = payload.token();
            predictedRelease = false;
        }
        cameraUntil = System.nanoTime() + 220_000_000L;
        if (budget != null) {
            // An ACK confirms this release. It cannot refund consumed rotation or extend its deadline.
            expires = Math.min(expires, mc.level.getGameTime() + payload.remainingTicks());
            return;
        }
        // If local prediction expired or was cancelled, a delayed ACK must never restart it.
        // A server-full/local-not-full edge may start once, using only the latest released token.
        if (!predictedRelease) {
            predictedRelease = true;
            start(payload.remainingTicks(), payload.maximumDegrees());
        }
    }

    private static boolean valid() {
        Minecraft mc = Minecraft.getInstance();
        return budget != null && owner != null && owner == mc.player && mc.level != null
                && mc.getConnection() != null && mc.screen == null && mc.isWindowActive()
                && owner.isAlive() && !owner.isSpectator() && !StunManager.isStunned(owner)
                && dimension.equals(mc.level.dimension().location()) && mc.level.getGameTime() < expires
                && owner.getInventory().selected == slot
                && ItemStack.isSameItemSameComponents(weapon, withoutDamage(owner.getMainHandItem()))
                && WeaponClassifier.classify(owner.getMainHandItem()) == ChargeKind.SWORD;
    }

    private static ItemStack withoutDamage(ItemStack stack) {
        if (stack.isEmpty()) return ItemStack.EMPTY;
        ItemStack copy = stack.copy();
        copy.remove(DataComponents.DAMAGE);
        return copy;
    }

    /** Entity.turn receives sensitivity-adjusted raw units, then vanilla multiplies by 0.15F. */
    public static double clampRawYaw(Entity entity, double rawYaw) {
        if (ClientCombatAim.usesCameraAim(Minecraft.getInstance())) return rawYaw;
        if (entity != Minecraft.getInstance().player || budget == null) return rawYaw;
        if (!valid()) { clearActive(); return rawYaw; }
        if (!Double.isFinite(rawYaw)) return 0;
        double requestedDegrees = (float) rawYaw * 0.15F;
        if (!Double.isFinite(requestedDegrees)) return 0;
        double consumedBefore = budget.consumedDegrees();
        budget.applyDelta(requestedDegrees);
        double applied = Math.copySign(budget.consumedDegrees() - consumedBefore, requestedDegrees);
        sendAfterTurn |= applied != 0;
        return applied / 0.15F;
    }

    /** The rendered camera can turn independently of Entity.turn, especially in Leawind free movement. */
    public static void sampleCamera(AimGeometry.View view) {
        var mc = Minecraft.getInstance();
        if (mc.screen != null || !mc.isWindowActive() || !ClientCombatAim.usesCameraAim(mc)) return;
        var charge = CombatInputHandler.snapshot();
        boolean duringCharge = charge.charging() && charge.kind() == ChargeKind.SWORD;
        long now = System.nanoTime();
        long token = duringCharge ? charge.token() : now <= cameraUntil ? releasedToken : 0;
        if (token <= 0) return;
        if (cameraToken != token) {
            cameraToken = token;
            cameraSequence = 0;
            lastCameraAt = 0;
            lastView = null;
        }
        if (now - lastCameraAt < (duringCharge || view.equals(lastView) ? 45_000_000L : 15_000_000L)) return;
        if (ClientCombatAim.sendAimed(new SlashAimPayload(token, ++cameraSequence, view.yaw(), 0))) {
            lastCameraAt = now;
            lastView = view;
        }
    }

    /** Runs after vanilla has applied pitch and yaw, so the packet describes the effective direction. */
    public static void afterTurn(Entity entity) {
        if (entity != Minecraft.getInstance().player || !sendAfterTurn) return;
        sendAfterTurn = false;
        if (!valid()) { clearActive(); return; }
        PacketDistributor.sendToServer(new SlashAimPayload(releasedToken, ++sequence, (float) budget.yawDegrees(), budget.consumedDegrees()));
    }

    private static void clearActive() {
        budget = null;
        owner = null;
        weapon = ItemStack.EMPTY;
        sendAfterTurn = false;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void tick(ClientTickEvent.Pre event) { if (budget != null && !valid()) clearActive(); }
    @SubscribeEvent public static void screen(ScreenEvent.Opening event) { if (event.getNewScreen() != null) { clearActive(); cameraUntil = 0; } }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { clearActive(); releasedToken = 0; predictedRelease = false; cameraToken = 0; cameraUntil = 0; }
    @SubscribeEvent public static void clone(ClientPlayerNetworkEvent.Clone event) { clearActive(); predictedRelease = true; cameraUntil = 0; }
    private ClientSlashState() {}
}
