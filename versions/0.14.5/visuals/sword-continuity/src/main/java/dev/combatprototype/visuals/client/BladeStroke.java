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
        Foley.play(axe ? "axe_air" : "sword_air", p.getEyePosition(), axe ? .48f : .40f, 1f);
    }
    private BladeStroke() {}
}
