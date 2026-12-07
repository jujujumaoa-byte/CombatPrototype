package dev.combatprototype.input;

import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.attack.TimeStopGrabManager;
import dev.combatprototype.defense.AxeDefense;
import dev.combatprototype.defense.DerivedSkillInput;
import dev.combatprototype.defense.TimeStopSwordTap;
import dev.combatprototype.defense.TimeStopOrdinaryAttack;
import dev.combatprototype.defense.PhaseDashManager;
import dev.combatprototype.finisher.FinisherManager;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.server.level.ServerPlayer;

/** Holds the shared reservation while a derived skill calls external permission hooks. */
public final class DerivedActions {
    private static final Set<ServerPlayer> STARTING = new HashSet<>();

    public static boolean reserve(ServerPlayer player) {
        return STARTING.add(player);
    }

    public static boolean preparing(ServerPlayer player) {
        return STARTING.contains(player);
    }

    public static void release(ServerPlayer player) {
        STARTING.remove(player);
    }

    /** Called around native slot/hand writes, even if a second packet restores the old hand this tick. */
    public static void checkEquipment(ServerPlayer player) {
        if (player.server == null || !player.server.isSameThread()) return;
        AttackWindup.checkEquipment(player);
        dev.combatprototype.defense.AxeWindup.checkEquipment(player);
        PhaseDashManager.checkPendingEquipment(player);
        TimeStopGrabManager.checkPendingEquipment(player);
        FinisherManager.checkPendingEquipment(player);
        AxeDefense.checkEquipment(player);
        DerivedSkillInput.checkEquipment(player);
        TimeStopSwordTap.equipment(player);
        TimeStopOrdinaryAttack.checkEquipment(player);
    }

    private DerivedActions() {}
}
