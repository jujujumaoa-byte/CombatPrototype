package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import dev.combatprototype.attack.OrdinaryMelee;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Scopes only the existing buffered manual release. All other Player.attack callers stay native. */
@Mixin(Player.class)
abstract class OrdinaryMeleeMixin {
    @WrapMethod(method="attack")
    private void combatprototype$nativeReservation(Entity target,Operation<Void> original){
        var f=OrdinaryMelee.current((Player)(Object)this);
        if(f==null){original.call(target);return;}
        if(!f.enterNative(target))return;
        try{original.call(target);}finally{f.exitNative();}
    }
    @WrapOperation(method="attack",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/player/Player;getAttackStrengthScale(F)F"))
    private float combatprototype$strength(Player player,float partial,Operation<Float> original){var f=OrdinaryMelee.current(player);return f==null?original.call(player,partial):f.strength;}
    @WrapOperation(method="attack",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/player/Player;isSprinting()Z"))
    private boolean combatprototype$sprint(Player player,Operation<Boolean> original){var f=OrdinaryMelee.current(player);return f==null?original.call(player):f.sprinting;}
    @WrapOperation(method="attack",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/player/Player;resetAttackStrengthTicker()V"))
    private void combatprototype$reset(Player player,Operation<Void> original){if(OrdinaryMelee.current(player)==null)original.call(player);}
    @WrapOperation(method="attack",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/Entity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"))
    private boolean combatprototype$damage(Entity target,DamageSource source,float amount,Operation<Boolean> original){
        var f=OrdinaryMelee.current((Player)(Object)this);
        return f==null?original.call(target,source,amount):f.hurt(target,source,amount,(s,a)->original.call(target,s,a));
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
