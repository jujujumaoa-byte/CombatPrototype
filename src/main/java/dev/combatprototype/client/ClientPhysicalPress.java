package dev.combatprototype.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.combatprototype.attack.CombatDiagnostics;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;

/** Snapshot at the physical edge. Aim may change before the owner handles release. */
record ClientPhysicalPress(long id, long startedNanos, LocalPlayer player, ClientLevel level,
                           ClientPacketListener connection, InputConstants.Key binding, int slot,
                           ItemStack mainHand, ItemStack offHand, HitResult hit, boolean modifier) {
    static ClientPhysicalPress capture(Minecraft mc, KeyMapping binding, long id) {
        LocalPlayer player = mc.player;
        return new ClientPhysicalPress(id, System.nanoTime(), player, mc.level, mc.getConnection(), binding.getKey(),
                player.getInventory().selected, player.getMainHandItem().copy(), player.getOffhandItem().copy(),
                mc.hitResult, CombatInputHandler.modifierHeld());
    }

    boolean matches(Minecraft mc, KeyMapping currentBinding) {
        return player == mc.player && level == mc.level && connection == mc.getConnection()
                && binding.equals(currentBinding.getKey()) && slot == player.getInventory().selected
                && ItemStack.matches(mainHand, player.getMainHandItem()) && ItemStack.matches(offHand, player.getOffhandItem());
    }

    void log(String edge, String route) {
        Object target = hit instanceof EntityHitResult entity ? entity.getEntity().getId()
                : hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK ? block.getBlockPos() : "miss";
        CombatDiagnostics.log("physical input={} edge={} elapsed_ns={} owner={} binding={} slot={} main={} off={} target={} modifier={}",
                id, edge, System.nanoTime() - startedNanos, route, binding.getName(), slot, mainHand, offHand, target, modifier);
    }
}
