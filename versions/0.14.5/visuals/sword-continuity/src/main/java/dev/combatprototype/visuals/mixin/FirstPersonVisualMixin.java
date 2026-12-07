package dev.combatprototype.visuals.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.combatprototype.visuals.client.DimensionCutVisualListener;
import dev.combatprototype.visuals.client.FirstPersonPose;
import dev.combatprototype.visuals.domain.DomainPose;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(ItemInHandRenderer.class)
abstract class FirstPersonVisualMixin {
    @Shadow private void renderPlayerArm(PoseStack stack,MultiBufferSource buffer,int light,float equip,float swing,HumanoidArm arm){throw new AssertionError();}
    @Unique private float cpvisuals$partial;
    @Unique private boolean cpvisuals$grabPose;
    @WrapMethod(method="renderArmWithItem")
    private void cpvisuals$arms(AbstractClientPlayer player,float partial,float pitch,InteractionHand hand,float swing,ItemStack item,float equip,PoseStack stack,MultiBufferSource buffer,int light,Operation<Void> original){
        if (Minecraft.getInstance().gameRenderer.getMainCamera().isDetached()
                && DimensionCutVisualListener.returningFromCut(partial)) return;
        stack.pushPose();float previous=cpvisuals$partial;boolean previousGrab=cpvisuals$grabPose;cpvisuals$partial=partial;
        try{
            boolean sign = item.isEmpty() && DomainPose.firstPerson(player, hand, partial, stack);
            boolean active = sign || FirstPersonPose.apply(player,hand,partial,stack,false);
            cpvisuals$grabPose=!sign&&active&&dev.combatprototype.visuals.client.ExpansionEffects.grabArms(player.getUUID());
            if(active&&hand==InteractionHand.OFF_HAND&&item.isEmpty()&&!player.isInvisible())renderPlayerArm(stack,buffer,light,equip,0,player.getMainArm().getOpposite());
            else original.call(player,partial,pitch,hand,active?0:swing,item,equip,stack,buffer,light);
        }finally{cpvisuals$partial=previous;cpvisuals$grabPose=previousGrab;stack.popPose();}
    }
    @WrapMethod(method="renderPlayerArm")
    private void cpvisuals$countActualArm(PoseStack stack,MultiBufferSource buffer,int light,float equip,float swing,HumanoidArm arm,Operation<Void> original){
        original.call(stack,buffer,light,equip,swing,arm);
        if(cpvisuals$grabPose)FirstPersonPose.armDrawn(arm,cpvisuals$partial);
    }
    @WrapMethod(method="renderItem")
    private void cpvisuals$item(LivingEntity entity,ItemStack item,ItemDisplayContext context,boolean left,PoseStack stack,MultiBufferSource buffer,int light,Operation<Void> original){
        stack.pushPose();try{
            if (entity instanceof AbstractClientPlayer player &&
                    (context == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND || context == ItemDisplayContext.FIRST_PERSON_LEFT_HAND)) {
                boolean main = left == (player.getMainArm() == HumanoidArm.LEFT);
                FirstPersonPose.apply(player, main ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND, cpvisuals$partial, stack, true);
                if(main)dev.combatprototype.visuals.client.ViewBladeTrace.draw(player,item,context,left,stack,buffer,cpvisuals$partial);
            }
            if(entity instanceof AbstractClientPlayer player && left==(player.getMainArm()==HumanoidArm.LEFT)
                    && (context==ItemDisplayContext.THIRD_PERSON_RIGHT_HAND || context==ItemDisplayContext.THIRD_PERSON_LEFT_HAND))
                dev.combatprototype.visuals.client.CsprSockets.blade(player,item,context,left,stack,buffer);
            original.call(entity,item,context,left,stack,buffer,light);
        }finally{stack.popPose();}
    }
}
