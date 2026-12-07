package dev.combatprototype.attack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static dev.combatprototype.attack.PveDamage.Move.*;

import java.util.EnumSet;
import org.junit.jupiter.api.Test;

class PvePaperTableTest {
    record Row(PveDamage.Move move, double wood, double iron, double netherite, double ironTarget, double netheriteTarget) {}

    @Test void damageNodesMatchTheProvisionalPaperTable() {
        var rows = new Row[] {
            new Row(CHARGED_PUNCH,10,10,10,6,2.8), new Row(BLACK_FLASH,15,15,15,10.5,4.8),
            new Row(PUNCH_WALL,5,5,5,2.5,1.2), new Row(HEAVY_SLASH,40,60,80,70.4,67.2),
            new Row(THRUST,14,17,18,13.68,6.19), new Row(TRIPLE_GRAB,24,31.5,34,22.64,10.42),
            new Row(PHASE_SWORD_DANCE,16,24,32,28.16,14.59), new Row(TIMESTOP_SWORD_DANCE,32,48,64,56.32,45.57),
            new Row(SUSANOO_GRAB,10,12,14,9.52,4.37), new Row(SUSANOO_WALL,5,6,7,3.78,1.79),
            new Row(SUSANOO_FIREBALL,16,21,26,17.2,7.92), new Row(SUSANOO_AMATERASU,34,48,62,51.76,32.4),
            new Row(WALLS_AMATERASU,44,60,76,59.32,35.98), new Row(DIMENSION_CUT,46,69,92,80.96,77.28),
            new Row(PERFECT_DIMENSION_CUT,77,115.5,154,146.32,135.57), new Row(BODYSLAM_MAIN,42,54,58,45.92,26.74),
            new Row(SUPER_BODYSLAM_MAIN,86,110,118,105.2,86.26), new Row(BODYSLAM_SPLASH,15,19.5,21,17.22,7.73),
            new Row(SUPER_BODYSLAM_SPLASH,26,35,38,33.44,19.15), new Row(DOMAIN_OPEN,0,0,0,0,0),
            new Row(DOMAIN_WARDEN_MELEE,30,33,34,29.92,16.05), new Row(DOMAIN_WARDEN_SONIC,10,11.5,12,12,12),
            new Row(GARDEN_EXAMPLE,70,77.5,80,71.84,44.1)
        };
        var wood = new PveDamage.Snapshot(1,0,4);
        var iron = new PveDamage.Snapshot(1,15,6);
        var netherite = new PveDamage.Snapshot(1,20,8);
        var verified = EnumSet.noneOf(PveDamage.Move.class);
        for (var row : rows) {
            verified.add(row.move);
            assertEquals(row.wood, PveDamage.damage(row.move, wood), 0.0051, row.move.name());
            assertEquals(row.iron, PveDamage.damage(row.move, iron), 0.0051, row.move.name());
            assertEquals(row.netherite, PveDamage.damage(row.move, netherite), 0.0051, row.move.name());
            assertEquals(row.ironTarget, PveDamage.against(row.move, netherite, 15, 0), 0.0051, row.move.name());
            assertEquals(row.netheriteTarget, PveDamage.against(row.move, netherite, 20, 12), 0.0051, row.move.name());
        }
        assertEquals(EnumSet.allOf(PveDamage.Move.class), verified);
    }

    @Test void advancedFistBaseUsesClampedArmorAtOneTenth() {
        assertEquals(1.0, new PveDamage.Snapshot(1,0,4).fist());
        assertEquals(2.5, new PveDamage.Snapshot(1,15,4).fist());
        assertEquals(3.0, new PveDamage.Snapshot(1,20,4).fist());
        assertEquals(1.0, new PveDamage.Snapshot(1,-5,4).fist());
        assertEquals(3.0, new PveDamage.Snapshot(1,25,4).fist());
    }

    @Test void ordinaryPunchAndWallUseOnlyUnarmedAttack() {
        var unarmored = new PveDamage.Snapshot(1,0,4);
        var armored = new PveDamage.Snapshot(1,20,4);
        var stronger = new PveDamage.Snapshot(3,20,4);
        assertEquals(unarmored.punch(), armored.punch());
        assertEquals(unarmored.wall(), armored.wall());
        assertEquals(14.0F, stronger.punch());
        assertEquals(7.0F, stronger.wall());
    }
}
