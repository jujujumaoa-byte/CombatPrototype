package dev.combatprototype.visuals.client;

import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

final class BladeStroke {
    static boolean cutting(AbstractClientPlayer player,float partial) {
        if (CsprMelee.cutting(player,partial) || CsprAxe.cutting(player,partial)) return true;
        var pose=ClientEffects.swordPose(player.getUUID(),partial);
        return pose!=null && pose.stage()==SwordChargePose.Stage.SLASH && pose.key()!=null
                && pose.key().fraction()<=.65;
    }
    static void whoosh(AbstractClientPlayer p,boolean axe) {
        if (VisualConfig.SOUNDS.get()) p.level().playLocalSound(p.getX(),p.getY()+1,p.getZ(),
                SoundEvents.PLAYER_ATTACK_SWEEP,SoundSource.PLAYERS,
                (float)(VisualConfig.VOLUME.get()*(axe?.38:.28)),axe?.79f:1.36f,false);
    }
    private BladeStroke() {}
}
