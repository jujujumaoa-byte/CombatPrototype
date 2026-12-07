package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import dev.combatprototype.aim.CombatAim;
import dev.combatprototype.attack.BlackFlashReward;
import dev.combatprototype.attack.OrdinaryMelee;
import dev.combatprototype.defense.AxeDefense;
import dev.combatprototype.defense.AxeImpact;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Scopes only the existing buffered manual release. All other Player.attack callers stay native. */
@Mixin(Player.class)
abstract class OrdinaryMeleeMixin {
    @WrapOperation(method = "attack", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;knockback(DDD)V", ordinal = 0))
    private void combatprototype$filterPrimaryFollowup(LivingEntity target, double strength, double x, double z,
                   Operation<Void> original, @Local DamageSource source) {
        AxeImpact.knockback(target, source, () -> original.call(target, strength, x, z));
    }

    // Vanilla sweeps apply a separate knockback immediately BEFORE hurt. For axe users in
    // a guard window, delay only that invocation until the same sweep target has a verdict.
    @WrapOperation(method = "attack", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;knockback(DDD)V", ordinal = 1))
    private void combatprototype$awaitSweepDefense(LivingEntity target, double strength, double x, double z,
                              Operation<Void> original, @Share("sweepImpulse") LocalRef<Runnable> deferred) {
        if (AxeDefense.awaitingContact(target)) {
            deferred.set(() -> original.call(target, strength, x, z));
        } else {
            original.call(target, strength, x, z);
        }
    }

    @WrapMethod(method="attack")
    private void combatprototype$nativeReservation(Entity target,Operation<Void> original){
        var f=OrdinaryMelee.current((Player)(Object)this);
        if(f==null){original.call(target);return;}
        if(!f.enterNative(target))return;
        try{original.call(target);}finally{f.exitNative();}
    }
    @WrapOperation(method="attack",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/player/Player;getAttackStrengthScale(F)F"))
    private float combatprototype$strength(Player player,float partial,Operation<Float> original){var f=OrdinaryMelee.current(player);return f==null?dev.combatprototype.defense.AxeWindup.strength(player,original.call(player,partial)):f.strength;}
    @WrapOperation(method="attack",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/player/Player;isSprinting()Z"))
    private boolean combatprototype$sprint(Player player,Operation<Boolean> original){var f=OrdinaryMelee.current(player);return f==null?original.call(player):f.sprinting;}
    @WrapOperation(method = "attack", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;getYRot()F"))
    private float combatprototype$meleeFacing(Player player, Operation<Float> original) {
        if (player instanceof ServerPlayer server && OrdinaryMelee.current(player) != null) {
            var aim = CombatAim.current(server);
            if (aim != null) return aim.yaw();
        }
        return original.call(player);
    }
    @WrapOperation(method="attack",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/player/Player;resetAttackStrengthTicker()V"))
    private void combatprototype$reset(Player player,Operation<Void> original){if(OrdinaryMelee.current(player)==null)original.call(player);}
    @WrapOperation(method = "attack", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Player;getAttributeValue(Lnet/minecraft/core/Holder;)D"))
    private double combatprototype$axeAttackDamage(Player player, Holder<Attribute> attribute, Operation<Double> original) {
        double nativeValue = original.call(player, attribute);
        return attribute.equals(Attributes.ATTACK_DAMAGE) && player instanceof ServerPlayer server
                ? nativeValue + AxeDefense.attackBonus(server) : nativeValue;
    }
    @WrapOperation(method="attack",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/Entity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"))
    private boolean combatprototype$damage(Entity target, DamageSource source, float amount, Operation<Boolean> original,
            @Share("flashAction") LocalRef<BlackFlashReward.Attack> flashAction) {
        Player player = (Player) (Object) this;
        var frame = OrdinaryMelee.current(player);
        if (frame != null) return frame.hurt(target, source, amount, (s, a) -> original.call(target, s, a));
        if (!(player instanceof ServerPlayer server)) return original.call(target, source, amount);
        var body=dev.combatprototype.attack.ForcedHealthDamage.resolve(target);
        if (body==null || player.isAutoSpinAttack()) return AxeDefense.attack(server,target,() -> original.call(target,source,amount));
        var followup=new BlackFlashReward.Attack(server);
        flashAction.set(followup);
        return AxeDefense.attack(server,target,() -> followup.contact(body.core(),m -> original.call(target,source,amount*m)));
    }

    @WrapOperation(method = "attack", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"))
    private boolean combatprototype$nativeSweepDamage(LivingEntity target, DamageSource source, float amount, Operation<Boolean> original,
                                                       @Share("sweepImpulse") LocalRef<Runnable> deferred,
                                                       @Share("flashAction") LocalRef<BlackFlashReward.Attack> flashAction) {
        Player player = (Player) (Object) this;
        var followup=flashAction.get();
        Runnable impulse = deferred.get();
        deferred.set(null);
        boolean result = followup==null ? original.call(target,source,amount) : followup.contact(target,m -> original.call(target,source,amount*m));
        if (impulse != null && !target.isRemoved()) AxeImpact.knockback(target, source, impulse);
        return result;
    }

    @WrapOperation(method="attack",at=@At(value="INVOKE",target="Lnet/minecraft/server/network/ServerGamePacketListenerImpl;send(Lnet/minecraft/network/protocol/Packet;)V"))
    private void combatprototype$motion(ServerGamePacketListenerImpl connection,Packet<?> packet,Operation<Void> original){
        var f=OrdinaryMelee.current((Player)(Object)this);
        if(f!=null&&f.damaged()&&f.struck()==connection.player&&packet instanceof ClientboundSetEntityMotionPacket){
            f.finishTarget();packet=new ClientboundSetEntityMotionPacket(connection.player);
        }
        original.call(connection,packet);
    }
    @WrapOperation(method="attack",at=@At(value="INVOKE",target="Lnet/minecraft/world/item/ItemStack;postHurtEnemy(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/player/Player;)V"))
    private void combatprototype$wear(ItemStack stack,LivingEntity target,Player player,Operation<Void> original){
        var f=OrdinaryMelee.current(player);if(f==null)original.call(stack,target,player);else f.deferWear(stack,()->original.call(stack,target,player));
    }
    @WrapOperation(method="attack",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/player/Player;causeFoodExhaustion(F)V"))
    private void combatprototype$exhaustion(Player player,float amount,Operation<Void> original){var f=OrdinaryMelee.current(player);if(f==null||f.exhaustionOnce())original.call(player,amount);}
}
