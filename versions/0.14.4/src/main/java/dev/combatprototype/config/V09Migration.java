package dev.combatprototype.config;

import com.electronwill.nightconfig.core.Config;

/** Applies only the explicit V0.9 overrides once; the accepted grab and all defense timings remain. */
public final class V09Migration {
    public static boolean migrate(Config c) {
        Number revision=c.getOrElse("v09Revision",0);if(revision.intValue()>=1)return false;
        c.set("blackFlash.perfectWindowTicks",5);c.set("blackFlash.healHealthPoints",3.0);
        c.set("ordinaryMelee.widthBlocks",3.0);c.set("ordinaryMelee.heightBlocks",3.0);
        c.set("ordinaryMelee.unarmedForwardDepth",3.0);c.set("ordinaryMelee.swordForwardDepth",4.0);
        c.set("perfectDodge.buffTicks",70);c.set("perfectDodge.bonusDamage",3.0);c.set("perfectDodge.stunTicks",20);
        c.set("v09Revision",1);return true;
    }
    private V09Migration(){}
}
