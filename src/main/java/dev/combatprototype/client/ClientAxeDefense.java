package dev.combatprototype.client;

import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.AxeDefense;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.network.AxeDefenseInputPayload;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.network.PacketDistributor;

/** Keeps the release/cancel token for an axe press proposed after native use. */
public final class ClientAxeDefense {
    private static long token;

    static void propose(long id) { token = id; }

    static boolean ownsPress() {
        return token != 0;
    }

    static void cancel() {
        finish(AxeDefenseInputPayload.CANCEL);
    }

    static void release() { finish(AxeDefenseInputPayload.RELEASE); }

    static void logout() {
        token = 0;
    }

    static boolean eligible(Minecraft mc) {
        return mc.getConnection() != null && mc.getConnection().hasChannel(AxeDefenseInputPayload.TYPE)
                && mc.player != null && mc.level != null && mc.screen == null && mc.isWindowActive()
                && mc.player.isAlive() && !mc.player.isCreative() && !mc.player.isSpectator() && !mc.player.isHandsBusy()
                && !mc.player.isUsingItem() && !mc.player.isPassenger() && !mc.player.isSleeping()
                && !StunManager.isStunned(mc.player) && !CombatStatus.blocksActions(mc.player)
                && !ClientParryState.canCancelEffect() && !ClientParryState.isOrdinaryPhased() && AxeDefense.isAxe(mc.player.getMainHandItem());
    }

    private static void finish(byte action) {
        Minecraft mc = Minecraft.getInstance();
        if (token != 0 && mc.getConnection() != null && mc.getConnection().hasChannel(AxeDefenseInputPayload.TYPE))
            PacketDistributor.sendToServer(new AxeDefenseInputPayload(token, action));
        token = 0;
    }

    private ClientAxeDefense() {}
}
