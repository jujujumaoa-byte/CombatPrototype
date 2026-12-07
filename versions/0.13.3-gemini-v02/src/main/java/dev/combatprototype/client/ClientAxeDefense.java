package dev.combatprototype.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.AxeDefense;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.network.AxeDefenseInputPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/** The same physical press starts axe defense only if native use passed on both hands. */
public final class ClientAxeDefense {
    private static boolean candidate;
    private static long sequence, token;
    private static LocalPlayer owner;
    private static InputConstants.Key binding;
    private static int slot;
    private static ItemStack axe = ItemStack.EMPTY;

    static void poll(Minecraft mc, boolean right, boolean nativePress) {
        if (owner != null && (!eligible(mc) || mc.player != owner || !binding.equals(mc.options.keyUse.getKey())
                || slot != owner.getInventory().selected || axe != owner.getMainHandItem())) {
            finish(AxeDefenseInputPayload.CANCEL);
        }
        if (!right) {
            finish(AxeDefenseInputPayload.RELEASE);
        } else if (nativePress && eligible(mc)) {
            candidate = true;
            owner = mc.player;
            binding = mc.options.keyUse.getKey();
            slot = owner.getInventory().selected;
            axe = owner.getMainHandItem();
        }
    }

    public static void afterNativePass() {
        Minecraft mc = Minecraft.getInstance();
        if (!candidate || !eligible(mc) || !mc.options.keyUse.isDown() || sequence == Long.MAX_VALUE) return;
        candidate = false;
        token = ++sequence;
        mc.player.connection.send(new net.minecraft.network.protocol.game.ServerboundMovePlayerPacket.Rot(
                mc.player.getYRot(), mc.player.getXRot(), mc.player.onGround()));
        PacketDistributor.sendToServer(new AxeDefenseInputPayload(token, AxeDefenseInputPayload.PRESS));
    }

    public static void afterNativeAttempt() {
        if (candidate) reset();
    }

    static boolean ownsPress() {
        return token != 0;
    }

    static void cancel() {
        finish(AxeDefenseInputPayload.CANCEL);
    }

    static void logout() {
        reset();
        sequence = 0;
    }

    private static boolean eligible(Minecraft mc) {
        return mc.getConnection() != null && mc.getConnection().hasChannel(AxeDefenseInputPayload.TYPE)
                && mc.player != null && mc.level != null && mc.screen == null && mc.isWindowActive()
                && mc.player.isAlive() && !mc.player.isCreative() && !mc.player.isSpectator() && !mc.player.isHandsBusy()
                && !mc.player.isUsingItem() && !mc.player.isPassenger() && !mc.player.isSleeping()
                && !StunManager.isStunned(mc.player) && !CombatStatus.blocksActions(mc.player)
                && !ClientParryState.canCancelEffect() && AxeDefense.isAxe(mc.player.getMainHandItem());
    }

    private static void finish(byte action) {
        Minecraft mc = Minecraft.getInstance();
        if (token != 0 && mc.getConnection() != null && mc.getConnection().hasChannel(AxeDefenseInputPayload.TYPE))
            PacketDistributor.sendToServer(new AxeDefenseInputPayload(token, action));
        reset();
    }

    private static void reset() {
        candidate = false;
        token = 0;
        owner = null;
        axe = ItemStack.EMPTY;
    }

    private ClientAxeDefense() {}
}
