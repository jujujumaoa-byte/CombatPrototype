package dev.combatprototype.control;

import dev.combatprototype.CombatMod;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.state.ChargeKind;
import java.util.function.Predicate;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;

public final class ChargeControl {
    public static final ResourceLocation SPEED_ID = ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "charge_speed");
    public static Predicate<Player> clientCharging = ignored -> false;
    public static boolean isCharging(Player player) {
        return player.level().isClientSide ? clientCharging.test(player) : ChargeManager.isCharging(player);
    }
    public static void applySpeed(Player player, ChargeKind kind) {
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        double amount = (kind == ChargeKind.PUNCH ? CombatConfig.PUNCH_CHARGE_SPEED_MULTIPLIER.get()
                : CombatConfig.CHARGE_SPEED_MULTIPLIER.get()) - 1.0;
        if (speed != null && (speed.getModifier(SPEED_ID) == null || speed.getModifier(SPEED_ID).amount() != amount)) {
            speed.removeModifier(SPEED_ID);
            speed.addTransientModifier(new AttributeModifier(SPEED_ID, amount, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
    }
    public static void removeSpeed(Player player) {
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) speed.removeModifier(SPEED_ID);
    }
    /** Never rewrite velocity: gravity and incoming knockback remain intact. */
    public static boolean prepare(Player player) {
        player.setSprinting(false);
        if (player.isPassenger()) player.stopRiding();
        if (player.isFallFlying()) player.stopFallFlying();
        if (player.getAbilities().flying && !dev.combatprototype.defense.TimeStopOwnerFlight.owns(player)) {
            player.getAbilities().flying = false;
            player.onUpdateAbilities();
        }
        if (player.isSwimming()) player.setSwimming(false);
        Pose walkingPose = player.isShiftKeyDown() ? Pose.CROUCHING : Pose.STANDING;
        if (player.getPose() != walkingPose) {
            if (!player.level().noCollision(player, player.getDimensions(walkingPose).makeBoundingBox(player.position()))) return false;
            player.setPose(walkingPose);
        }
        return validPosture(player);
    }
    public static boolean validPosture(Player player) {
        return player.isAlive() && !player.isSpectator() && !player.isSleeping() && !player.isPassenger()
                && !player.isSwimming() && !player.isFallFlying() && (!player.getAbilities().flying || dev.combatprototype.defense.TimeStopOwnerFlight.owns(player))
                && !player.onClimbable() && !player.isUsingItem()
                && (player.getPose() == Pose.STANDING || player.getPose() == Pose.CROUCHING);
    }
    private ChargeControl() {}
}
