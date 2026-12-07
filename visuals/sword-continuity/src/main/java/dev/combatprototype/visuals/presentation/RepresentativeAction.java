package dev.combatprototype.visuals.presentation;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

public enum RepresentativeAction {
    PUNCH_NEUTRAL("ux03_punch_neutral", Group.PUNCH),
    PUNCH_FORWARD("ux03_punch_forward", Group.PUNCH),
    PUNCH_LEFT("ux03_punch_left", Group.PUNCH),
    PUNCH_RIGHT("ux03_punch_right", Group.PUNCH),
    PUNCH_BACK("ux03_punch_back", Group.PUNCH, true),
    PUNCH_SPRINT("ux03_punch_sprint", Group.PUNCH, true),
    PUNCH_HALF("ux03_punch_half", Group.PUNCH, true),
    PUNCH_FULL("ux03_punch_full", Group.PUNCH, true),
    PUNCH_CHARGE("ux03_punch_charge", Group.CHARGE, true),
    SWORD_SWEEP("ux03_sword_sweep", Group.SWORD, true),
    STEP_FORWARD("ux03_b_step_forward", Group.STEP),
    STEP_BACK("ux03_b_step_back", Group.STEP),
    STEP_LEFT("ux03_b_step_left", Group.STEP),
    STEP_RIGHT("ux03_b_step_right", Group.STEP),
    STEP_FORWARD_LEFT("ux03_b_step_forward_left", Group.STEP),
    STEP_FORWARD_RIGHT("ux03_b_step_forward_right", Group.STEP),
    STEP_BACK_LEFT("ux03_b_step_back_left", Group.STEP),
    STEP_BACK_RIGHT("ux03_b_step_back_right", Group.STEP),
    BASIC_PARRY("ux03_basic_parry", Group.BASIC_PARRY),
    ORDINARY_PARRY("ux03_ordinary_parry", Group.ORDINARY_PARRY, true),
    AXE_DEFENSE("ux03_axe_defense", Group.AXE, true);

    public enum Group { PUNCH, CHARGE, SWORD, STEP, BASIC_PARRY, ORDINARY_PARRY, AXE }

    private static final Map<String, RepresentativeAction> BY_ID = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(RepresentativeAction::id, Function.identity()));

    private final String id;
    private final Group group;
    private final boolean expansion;

    RepresentativeAction(String id, Group group) { this(id, group, false); }

    RepresentativeAction(String id, Group group, boolean expansion) {
        this.id = id;
        this.group = group;
        this.expansion = expansion;
    }

    public String id() { return id; }
    public Group group() { return group; }
    public static RepresentativeAction find(String id) { return BY_ID.get(id); }

    public boolean enabled(boolean groupEnabled, boolean expanded, List<? extends String> disabled) {
        return groupEnabled && (!expansion || expanded) && !disabled.contains(id);
    }

    public boolean canRedirect() {
        return switch (this) {
            case PUNCH_NEUTRAL, PUNCH_FORWARD, PUNCH_LEFT, PUNCH_RIGHT, PUNCH_BACK -> true;
            default -> false;
        };
    }

    public int phaseOrder(String phase) {
        return switch (group) {
            case PUNCH -> phase.equals("windup") ? 0 : phase.equals("recovery") ? 1 : -1;
            case CHARGE -> phase.equals("charge") ? 0 : -1;
            case SWORD -> phase.equals("windup") ? 0 : phase.equals("active") ? 1 : -1;
            case STEP -> phase.equals("step") || phase.equals("short_step") ? 0 : -1;
            case BASIC_PARRY -> phase.equals("guard") ? 0 : phase.equals("confirm") ? 1 : -1;
            case ORDINARY_PARRY -> phase.equals("guard") ? 0 : -1;
            case AXE -> phase.equals("guard") ? 0 : phase.equals("held") ? 1 : -1;
        };
    }
}
