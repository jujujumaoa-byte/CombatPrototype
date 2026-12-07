package dev.combatprototype.visuals.domain.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.combatprototype.visuals.client.WeaponElbow;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.world.entity.EquipmentSlot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(HumanoidArmorLayer.class)
abstract class ElbowArmorLayerMixin {
    @ModifyReturnValue(method="getArmorModel",at=@At("RETURN"))
    private HumanoidModel<?> cspr$matchedArmor(HumanoidModel<?> model,EquipmentSlot slot){return WeaponElbow.armorModel(model,slot);}
}
