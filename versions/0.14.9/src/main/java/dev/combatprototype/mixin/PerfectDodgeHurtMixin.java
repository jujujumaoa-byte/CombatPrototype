package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.combatprototype.defense.PerfectDodgeManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ServerPlayer.class)
abstract class PerfectDodgeHurtMixin {
    @WrapMethod(method="hurt")
    private boolean combatprototype$actualMicroAttempt(DamageSource source,float amount,Operation<Boolean> original){
        ServerPlayer player=(ServerPlayer)(Object)this;
        if(!PerfectDodgeManager.shouldEvaluate(player,source,amount))return original.call(source,amount);
        try(var ignored=PerfectDodgeManager.incoming(player,source)){return original.call(source,amount);}
    }
}
