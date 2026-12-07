package dev.combatprototype.config;

import com.electronwill.nightconfig.core.Config;

/** Applies the user's 64-block increment once without changing V0.7 balance or later custom settings. */
public final class CrossbowRangeMigration {
    public static boolean migrate(Config config) {
        Number revision=config.get("crossbowLock.rangeRevision");
        if(revision!=null&&revision.intValue()>=1)return false;
        for(String key:new String[]{"crossbowLock.searchRangeBlocks","crossbowLock.maximumTrackingRangeBlocks"}){
            Number range=config.get(key);
            if(range==null||!Double.isFinite(range.doubleValue())||range.doubleValue()<64)config.set(key,64.0);
        }
        config.set("crossbowLock.rangeRevision",1);return true;
    }
    private CrossbowRangeMigration(){}
}
