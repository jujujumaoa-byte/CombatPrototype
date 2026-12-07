package dev.combatprototype.config;

import com.electronwill.nightconfig.core.Config;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class V09MigrationTest {
    @Test void explicitOverridesPreserveAcceptedGrabAndDefense(){
        Config c=Config.inMemory();c.set("blackFlash.perfectWindowTicks",1);c.set("blackFlash.healHealthPoints",10.0);
        c.set("timeStopGrab.reach",5.0);c.set("timeStopGrab.secondHitTick",32);c.set("parry.timeStopSuccessCooldownTicks",100);
        assertTrue(V09Migration.migrate(c));assertEquals(5,c.<Integer>get("blackFlash.perfectWindowTicks"));assertEquals(3,c.<Double>get("blackFlash.healHealthPoints"));
        assertEquals(4,c.<Double>get("ordinaryMelee.swordForwardDepth"));assertEquals(70,c.<Integer>get("perfectDodge.buffTicks"));
        assertEquals(5,c.<Double>get("timeStopGrab.reach"));assertEquals(32,c.<Integer>get("timeStopGrab.secondHitTick"));assertEquals(100,c.<Integer>get("parry.timeStopSuccessCooldownTicks"));
    }
    @Test void laterCustomValuesAreNotOverwrittenOnReload(){
        Config c=Config.inMemory();V09Migration.migrate(c);c.set("perfectDodge.buffTicks",81);c.set("blackFlash.healHealthPoints",4.0);
        assertFalse(V09Migration.migrate(c));assertEquals(81,c.<Integer>get("perfectDodge.buffTicks"));assertEquals(4,c.<Double>get("blackFlash.healHealthPoints"));
    }
}
