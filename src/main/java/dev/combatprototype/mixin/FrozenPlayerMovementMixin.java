package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.BodyslamManager;
import dev.combatprototype.defense.DomainSkills;
import dev.combatprototype.defense.PhaseDashManager;
import dev.combatprototype.defense.RetreatMovement;
import dev.combatprototype.finisher.FinisherManager;
import dev.combatprototype.threat.VanillaThreats;
import java.util.Set;
import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Ignore only frozen movement packets; keep acknowledgements, keep-alives and all connection ticks alive. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class FrozenPlayerMovementMixin implements RetreatMovement {
    @Shadow public ServerPlayer player;
    @Shadow private boolean clientIsFloating;
    @Shadow private int aboveGroundTickCount;
    @Shadow private boolean clientVehicleIsFloating;
    @Shadow private int aboveGroundVehicleTickCount;
    @Unique private long combatprototype$lastFreezeCorrection = Long.MIN_VALUE;
    @Unique private long combatprototype$lastWindupCorrection = Long.MIN_VALUE;
    @Unique private Vec3 combatprototype$retreatMotion;
    @Unique private long combatprototype$retreatAt;

    @Override
    public Vec3 combatprototype$lastHorizontalMovement(long tick) {
        return combatprototype$retreatAt <= tick && tick - combatprototype$retreatAt <= 2 ? combatprototype$retreatMotion : null;
    }

    @Inject(method = "teleport(DDDFFLjava/util/Set;)V", at = @At("HEAD"))
    private void combatprototype$forgetRetreatMovement(double x, double y, double z, float yaw, float pitch,
                                                      Set<RelativeMovement> flags, CallbackInfo ci) {
        combatprototype$retreatMotion = null;
        VanillaThreats.forgetWalk(player);
    }

    @WrapOperation(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;setKnownMovement(Lnet/minecraft/world/phys/Vec3;)V"))
    private void combatprototype$rememberRetreatMovement(ServerPlayer player, Vec3 motion, Operation<Void> original,
                                                        ServerboundMovePlayerPacket packet, @Local(ordinal = 0) AABB before) {
        original.call(player, motion);
        if (packet.hasPosition()) {
            combatprototype$retreatMotion = new Vec3(motion.x, 0, motion.z);
            combatprototype$retreatAt = ParryManager.clock(player);
            VanillaThreats.acceptedWalk(player, motion, before, packet.isOnGround());
        }
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void combatprototype$clearFrozenFloatingEvidence(CallbackInfo ci) {
        boolean playerFrozen = EntityFreezeManager.isFrozen(player);
        if (playerFrozen || AttackWindup.committed(player) || BodyslamManager.controlsMotion(player)) {
            // Movement packets are deliberately ignored while frozen. Their last pre-freeze
            // floating verdict must not accumulate into a flying kick during connection upkeep.
            clientIsFloating = false;
            aboveGroundTickCount = 0;
        }
        if (playerFrozen || EntityFreezeManager.isFrozen(player.getRootVehicle())) {
            clientVehicleIsFloating = false;
            aboveGroundVehicleTickCount = 0;
        }
    }
    @WrapMethod(method = "handleMoveVehicle")
    private void combatprototype$frozenVehicleMovement(ServerboundMoveVehiclePacket packet, Operation<Void> original) {
        ServerGamePacketListenerImpl listener = (ServerGamePacketListenerImpl) (Object) this;
        PacketUtils.ensureRunningOnSameThread(packet, listener, player.serverLevel());
        if (EntityFreezeManager.isFrozen(player) || EntityFreezeManager.isFrozen(player.getRootVehicle())) return;
        original.call(packet);
    }
    @WrapMethod(method = "handleMovePlayer")
    private void combatprototype$frozenMovement(ServerboundMovePlayerPacket packet, Operation<Void> original) {
        ServerGamePacketListenerImpl listener = (ServerGamePacketListenerImpl) (Object) this;
        PacketUtils.ensureRunningOnSameThread(packet, listener, player.serverLevel());
        if (BodyslamManager.controlsMotion(player)) return;
        if (!EntityFreezeManager.isFrozen(player)) {
            if (AttackWindup.committed(player)) {
                original.call(new ServerboundMovePlayerPacket.Rot(packet.getYRot(player.getYRot()), packet.getXRot(player.getXRot()), player.onGround()));
                long now = ParryManager.clock(player);
                double x = packet.getX(player.getX()) - player.getX();
                double y = packet.getY(player.getY()) - player.getY();
                double z = packet.getZ(player.getZ()) - player.getZ();
                if (x * x + y * y + z * z > 1.0E-6 && combatprototype$lastWindupCorrection != now) {
                    combatprototype$lastWindupCorrection = now;
                    listener.teleport(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
                    if (player.getDeltaMovement().lengthSqr() > 1.0E-8)
                        listener.send(new ClientboundSetEntityMotionPacket(player));
                }
            } else if(FinisherManager.isTravelling(player) || PhaseDashManager.isTravelling(player)) {
                // Autopath owns horizontal motion; vanilla still checks vertical gravity/collisions
                // and current camera rotation. Connection/teleport acknowledgements keep running.
                original.call(new ServerboundMovePlayerPacket.PosRot(player.getX(),packet.getY(player.getY()),player.getZ(),
                        packet.getYRot(player.getYRot()),packet.getXRot(player.getXRot()),packet.isOnGround()));
            } else original.call(packet);
            return;
        }
        long now = ParryManager.clock(player);
        if (combatprototype$lastFreezeCorrection == Long.MIN_VALUE || now - combatprototype$lastFreezeCorrection >= 10) {
            combatprototype$lastFreezeCorrection = now;
            listener.teleport(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
        }
    }

    // Vanilla accepts small discrepancies after Player.move and then commits the client's
    // coordinates directly. Keep the collision-resolved result when that commit would exit.
    @WrapOperation(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;absMoveTo(DDDFF)V"))
    private void combatprototype$gardenPacketCommit(ServerPlayer subject, double x, double y, double z,
                                                    float yaw, float pitch, Operation<Void> original) {
        var shell = DomainSkills.gardenShell(subject);
        if (shell != null) {
            Vec3 difference = new Vec3(x, y, z).subtract(subject.position());
            if (shell.travelFraction(subject.getBoundingBox(), difference) < 1) {
                if (difference.lengthSqr() > 1e-10)
                    subject.connection.teleport(subject.getX(), subject.getY(), subject.getZ(), yaw, pitch);
                else original.call(subject, subject.getX(), subject.getY(), subject.getZ(), yaw, pitch);
                return;
            }
        }
        original.call(subject, x, y, z, yaw, pitch);
    }
}
