package dev.combatprototype.rating;

import java.io.PrintStream;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static dev.combatprototype.rating.RatingRules.Move;

public final class RatingSimulator {
    private static final List<String> SCENARIOS = List.of("casual", "balanced", "expert", "area", "repeat", "throughput", "anomaly");
    private static final int[] AREA_TARGET_COUNTS = {1, 2, 3, 4, 10, 10};
    private static final Move[] LIGHT_CHAIN = {Move.NEUTRAL_FIST, Move.FORWARD_FIST, Move.SIDE_FIST, Move.BACK_FIST,
            Move.SWORD_SWEEP, Move.SWORD_THRUST, Move.SWORD_RETREAT};

    public static void main(String[] args) {
        for (String scenario : args) {
            if (!SCENARIOS.contains(scenario)) throw new IllegalArgumentException("Unknown scenario: " + scenario + "; choose " + SCENARIOS);
        }
        System.out.println("scenario,tick,input,gain,penalty,decay,balance,result");
        for (String scenario : args.length == 0 ? SCENARIOS : Arrays.asList(args)) run(scenario, System.out);
    }

    static double run(String scenario, PrintStream out) {
        var ledger = new RatingLedger();
        int end = switch (scenario) {
            case "casual", "balanced", "expert" -> 900;
            case "area", "repeat" -> 150;
            case "throughput" -> 19;
            case "anomaly" -> 100;
            default -> throw new IllegalArgumentException(scenario);
        };
        long attackId = 0, damageId = 0, dodgeId = 0;
        for (int tick = 0; tick <= end; tick++) {
            boolean paused = false;
            switch (scenario) {
                case "casual", "balanced", "expert" -> {
                    if (tick == 0) row(out, scenario, tick, "basic_parry", ledger.defense(tick, 1, true, false));
                    int cadence = scenario.equals("casual") ? 27 : scenario.equals("balanced") ? 24 : 16;
                    if (tick > 0 && tick % cadence == 0) {
                        attackId++;
                        var move = scenario.equals("casual") ? Move.NEUTRAL_FIST : LIGHT_CHAIN[(int) ((attackId - 1) % LIGHT_CHAIN.length)];
                        boolean effective = !(scenario.equals("casual") && attackId % 4 == 0
                                || scenario.equals("balanced") && attackId % 7 == 0);
                        attack(out, scenario, ledger, tick, attackId, move, 1, effective, false, false);
                    }
                    if (tick > 0 && tick % 109 == 0 && !scenario.equals("expert"))
                        row(out, scenario, tick, "hostile_health_loss/2_of_20", ledger.damage(tick, ++damageId, true, 2, 20));
                    if (tick > 0 && tick % 155 == 0 && scenario.equals("casual"))
                        row(out, scenario, tick, "verified_dodge/eligible_25t", ledger.redeemDodge(tick, ++dodgeId, 25, false, false));
                }
                case "area" -> {
                    int sample = tick / 20;
                    if (tick > 0 && tick % 20 == 0 && sample <= AREA_TARGET_COUNTS.length) {
                        ledger = new RatingLedger();
                        int targets = AREA_TARGET_COUNTS[sample - 1];
                        boolean boosted = sample == AREA_TARGET_COUNTS.length;
                        var move = Move.CHARGED_FIST;
                        int base = 40;
                        attackId++;
                        row(out, scenario, tick, "fresh_begin/" + attackId + "/" + move + "/base_" + base
                                        + "/targets_" + targets + "/boost_" + boosted,
                                ledger.beginAttack(attackId, move, base, boosted, false));
                        contacts(out, scenario, ledger, tick, attackId, targets, true, false);
                        finish(out, scenario, ledger, tick, attackId);
                    }
                }
                case "repeat" -> {
                    if (tick <= 90 && tick % 10 == 0)
                        attack(out, scenario, ledger, tick, ++attackId, Move.SIDE_FIST, 1, true, false, false);
                }
                case "throughput" -> {
                    if (tick == 0) {
                        begin(out, scenario, ledger, tick, ++attackId, Move.CHARGED_FIST, false, false);
                        contacts(out, scenario, ledger, tick, attackId, 4, true, false);
                        row(out, scenario, tick, "replayed_contact/" + attackId + "/target_1/phase_0",
                                ledger.contact(tick, attackId, new UUID(0, 1), 0, true, false));
                        finish(out, scenario, ledger, tick, attackId);
                    }
                    if (tick == end) attack(out, scenario, ledger, tick, ++attackId, Move.NEUTRAL_FIST, 1, true, false, false);
                }
                case "anomaly" -> {
                    paused = tick >= 62 && tick < 68;
                    if (tick == 0) row(out, scenario, tick, "basic_parry", ledger.defense(tick, 1, true, false));
                    if (tick == 1) {
                        attack(out, scenario, ledger, tick, ++attackId, Move.NEUTRAL_FIST, 1, false, false, false);
                        row(out, scenario, tick, "replayed_begin/1", ledger.beginAttack(1, Move.NEUTRAL_FIST, 25, false, false));
                        row(out, scenario, tick, "replayed_finish/1", ledger.finishAttack(1));
                    }
                    if (tick == 2) attack(out, scenario, ledger, tick, ++attackId, Move.NEUTRAL_FIST, 10, true, true, true);
                    if (tick >= 3 && tick <= 5) {
                        int lost = switch (tick) { case 3 -> 1; case 4 -> 3; default -> 6; };
                        row(out, scenario, tick, "enemy_" + tick + "/" + lost + "_of_20", ledger.damage(tick, ++damageId, true, lost, 20));
                        row(out, scenario, tick, "replayed_health_loss/" + damageId, ledger.damage(tick, damageId, true, lost, 20));
                    }
                    if (tick == 6) row(out, scenario, tick, "absorbed", ledger.damage(tick, ++damageId, true, 0, 20));
                    if (tick == 7) row(out, scenario, tick, "environment", ledger.damage(tick, ++damageId, false, 10, 20));
                }
                default -> throw new IllegalStateException(scenario);
            }
            row(out, scenario, tick, paused ? "end_paused_tick" : "end_tick", ledger.endTick(tick, paused));
        }
        return ledger.score();
    }

    private static void attack(PrintStream out, String scenario, RatingLedger ledger, int tick, long attackId, Move move,
                               int targets, boolean effective, boolean boosted, boolean advanced) {
        begin(out, scenario, ledger, tick, attackId, move, boosted, advanced);
        contacts(out, scenario, ledger, tick, attackId, targets, effective, advanced);
        finish(out, scenario, ledger, tick, attackId);
    }

    private static void begin(PrintStream out, String scenario, RatingLedger ledger, int tick, long attackId, Move move,
                              boolean boosted, boolean advanced) {
        row(out, scenario, tick, "begin/" + attackId + "/" + move + "/boost_" + boosted + "/advanced_" + advanced,
                ledger.beginAttack(attackId, move, move.base, boosted, advanced));
    }

    private static void contacts(PrintStream out, String scenario, RatingLedger ledger, int tick, long attackId,
                                 int targets, boolean effective, boolean advanced) {
        for (int target = 1; target <= targets; target++) {
            row(out, scenario, tick, "contact/" + attackId + "/target_" + target + "/phase_0/effective_" + effective,
                    ledger.contact(tick, attackId, new UUID(0, target), 0, effective, advanced));
        }
    }

    private static void finish(PrintStream out, String scenario, RatingLedger ledger, int tick, long attackId) {
        row(out, scenario, tick, "finish/" + attackId, ledger.finishAttack(attackId));
    }

    private static void row(PrintStream out, String scenario, int tick, String input, RatingLedger.Change change) {
        double decay = change.outcome() == RatingLedger.Outcome.DECAY ? -change.delta() : 0;
        double penalty = decay == 0 ? Math.max(0, -change.delta()) : 0;
        out.printf(Locale.ROOT, "%s,%d,%s,%.3f,%.3f,%.3f,%.3f,%s%n", scenario, tick, input,
                Math.max(0, change.delta()), penalty, decay, change.balance(), change.outcome());
    }

    private RatingSimulator() {}
}
