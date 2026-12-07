package dev.combatprototype.attack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static dev.combatprototype.attack.PveDamage.Move.*;

import java.util.EnumSet;
import org.junit.jupiter.api.Test;

class PvePaperTableTest {
    record Row(PveDamage.Move move, double wood, double iron, double netherite, double ironTarget, double netheriteTarget) {}

    @Test void handbookAndDamageNodesMatchThePublishedBalanceTable() {
        var rows = new Row[] {
            new Row(CHARGED_PUNCH,10,16,18,13.68,6.19), new Row(BLACK_FLASH,15,24,27,23.76,11.23),
            new Row(PUNCH_WALL,5,8,9,5.22,2.45), new Row(HEAVY_SLASH,40,60,80,76,67.2),
            new Row(THRUST,14,20,22,18.48,8.27), new Row(TRIPLE_GRAB,24,39,44,33.12,15.01),
            new Row(PHASE_SWORD_DANCE,16,24,32,28.16,14.59), new Row(TIMESTOP_SWORD_DANCE,32,48,64,56.32,45.57),
            new Row(SUSANOO_GRAB,10,12,14,9.52,4.37), new Row(SUSANOO_WALL,5,6,7,3.78,1.79),
            new Row(SUSANOO_FIREBALL,16,21,26,17.2,7.92), new Row(SUSANOO_AMATERASU,34,48,62,53.68,34.96),
            new Row(WALLS_AMATERASU,44,60,76,61.24,38.54), new Row(DIMENSION_CUT,46,69,92,88.16,74.59),
            new Row(PERFECT_DIMENSION_CUT,77,115.5,154,146.32,135.57), new Row(BODYSLAM_MAIN,42,66,74,59.52,39.73),
            new Row(SUPER_BODYSLAM_MAIN,86,134,150,134.8,116.4), new Row(BODYSLAM_SPLASH,15,24,27,23.76,11.23),
            new Row(SUPER_BODYSLAM_SPLASH,26,44,50,44,30), new Row(DOMAIN_OPEN,0,0,0,0,0),
            new Row(DOMAIN_WARDEN_MELEE,30,36,38,33.44,19.15), new Row(DOMAIN_WARDEN_SONIC,10,13,14,14,14),
            new Row(GARDEN_EXAMPLE,70,85,90,80.88,52.3)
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
}
