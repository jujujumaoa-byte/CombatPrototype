package dev.combatprototype.guide;
import static dev.combatprototype.config.CombatConfig.*;
import dev.combatprototype.attack.*;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.state.ChargeKind;
import dev.combatprototype.defense.DomainSkills;
import dev.combatprototype.defense.SusanooManager;
import dev.combatprototype.ultimate.BodyslamTimeline;
import dev.combatprototype.config.TrialProfiles;
import java.math.BigDecimal;
import dev.combatprototype.defense.ParryCost;
import net.minecraft.world.entity.player.Player;

/** NeoForge syncs this SERVER config on connection/reload. No last-world cache. */
public final class SkillStats {
    public static String read(String key,Player p){return p==null?"—":read(key,p,PveDamage.snapshot(p));}
    public static String read(String key,Player p,PveDamage.Snapshot stats){if(p==null || !SPEC.isLoaded())return "—";
        if(key.startsWith("pve_")) {
            var parts=key.substring(4).split("-",2);
            if(parts.length!=2)return "—";
            try {
                var move=PveDamage.Move.valueOf(parts[1].toUpperCase(java.util.Locale.ROOT));
                boolean armor=parts[0].equals("armor");
                var tiers=new PveDamage.Snapshot[]{new PveDamage.Snapshot(1,0,4),new PveDamage.Snapshot(1,15,6),new PveDamage.Snapshot(1,20,8)};
                var values=new java.util.ArrayList<String>();
                for(int index=0;index<3;index++){
                    var tier=tiers[armor?2:index]; double a=armor?new int[]{0,15,20}[index]:0,t=armor&&index==2?12:0;
                    double value = PveDamage.against(move, tier, a, t, BLACK_FLASH_MULTIPLIER.get());
                    values.add(BigDecimal.valueOf(value).setScale(2,java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString());
                }
                return String.join(" / ",values);
            } catch (IllegalArgumentException ignored) {return "—";}
        }
        if(key.equals("flashprofile"))return BLACK_FOLLOWUP_PROFILE.get().name();
        if(key.equals("slamprofile"))return SLAM_PROFILE.get().name();
        if(key.equals("bowprofile"))return CROSSBOW_PROFILE.get().name();
        if(key.equals("lockslots")){
            boolean b=dev.combatprototype.config.TrialProfiles.earlyCrossbow();
            int first=b?52:CROSSBOW_FIRST_LOCK.get(),step=b?16:CROSSBOW_LOCK_INTERVAL.get();
            return first+" / "+(first+step)+" / "+(first+2*step)+" / "+(first+3*step);
        }
        boolean seconds=key.endsWith("_s"); if(seconds) key=key.substring(0,key.length()-2);
        double v=switch(key){
            case "punchcharge" -> ChargeManager.threshold(ChargeKind.PUNCH);
            case "swordcharge" -> ChargeManager.threshold(ChargeKind.SWORD);
            case "bowsearch" -> dev.combatprototype.config.TrialProfiles.earlyCrossbow()?40:CROSSBOW_SEARCH_BEGIN.get();
            case "bowcharge" -> ChargeManager.threshold(ChargeKind.CROSSBOW);
            case "punch" -> stats.punch();
            case "reach" -> PUNCH_DEPTH.get();
            case "flash" -> BLACK_FLASH_WINDOW.get();
            case "flashmul" -> BLACK_FLASH_MULTIPLIER.get();
            case "flashheal" -> BLACK_FLASH_HEAL.get();
            case "brange" -> BREAK_RANKS_RADIUS.get();
            case "wall" -> stats.wall();
            case "wallstun" -> WALL_STUN_TICKS.get();
            case "sn" -> stats.sword(2.5);
            case "sd" -> stats.direct(1);
            case "stotal" -> stats.sword(2.5)+stats.direct(1);
            case "sdepth" -> SLASH_DEPTH.get();
            case "scd" -> SLASH_COOLDOWN_TICKS.get();
            case "shold" -> SLASH_FULL_HOLD_TICKS.get();
            case "sstun" -> SLASH_STUN_TICKS.get();
            case "cn" -> dev.combatprototype.dimensioncut.DimensionCutSession.CHARGE_TICKS;
            case "cp" -> dev.combatprototype.dimensioncut.DimensionCutSession.PERFECT_WINDOW_TICKS;
            case "ar" -> AXE_PERFECT_TICKS.get();
            case "ab" -> AXE_WINDOW_TICKS.get();
            case "ah" -> AXE_HOLD_TICKS.get();
            case "astr" -> AXE_STRENGTH_TICKS.get();
            case "acp" -> AXE_PARRY_COOLDOWN_TICKS.get();
            case "acb" -> AXE_BLOCK_COOLDOWN_TICKS.get();
            case "astun" -> AXE_HIT_STUN_TICKS.get();
            case "arange" -> CROSSBOW_SEARCH_RANGE.get();
            case "adamage" -> CROSSBOW_ARROW_DAMAGE.get();
            case "counter" -> COUNTER_STOP_WINDOW_TICKS.get();
            case "cc" -> COUNTER_STOP_COOLDOWN_TICKS.get();
            case "duration" -> TIME_STOP_TICKS.get();
            case "after" -> TIME_STOP_ATTACK_END_TICKS.get();
            case "radius" -> TIME_STOP_RADIUS.get();
            case "fail" -> PARRY_FAILURE_COOLDOWN.get();
            case "stopend" -> PARRY_TIME_STOP_LAST_TICK.get();
            case "phasebegin" -> PARRY_TIME_STOP_LAST_TICK.get()+1;
            case "phaseend" -> PARRY_PHASE_LAST_TICK.get();
            case "dodgefrom" -> PARRY_PHASE_LAST_TICK.get()+1;
            case "dodgeend" -> PARRY_WINDOW_LAST_TICK.get();
            case "pcd" -> PHASE_SUCCESS_COOLDOWN.get();
            case "tcd" -> TIME_STOP_SUCCESS_COOLDOWN.get();
            case "dcd" -> DODGE_SUCCESS_COOLDOWN.get();
            case "pt" -> PHASE_TICKS.get();
            case "dt" -> DODGE_TICKS.get();
            case "md" -> MICRO_DODGE_DISTANCE.get();
            case "mcd" -> MICRO_DODGE_COOLDOWN.get();
            case "pd" -> PERFECT_BONUS_DAMAGE.get();
            case "dash" -> PHASE_DASH_RANGE.get();
            case "dashdamage" -> stats.thrust();
            case "finrange" -> FINISHER_RANGE.get();
            case "fint" -> FINISHER_TICKS.get();
            case "finc" -> FINISHER_STUN_TICKS.get();
            case "scast" -> SusanooManager.FIRE_PRESS_TICKS;
            case "sgrip" -> SusanooManager.HOLD_TICKS;
            case "an" -> stats.sword(4);
            case "ad" -> stats.sword(2);
            case "vwind" -> DomainSkills.VOID_WINDUP;
            case "vrad" -> DomainSkills.VOID_RADIUS;
            case "vstun" -> DomainSkills.VOID_STUN;
            case "vcd" -> DomainSkills.VOID_CD;
            case "grad" -> DomainSkills.RADIUS;
            case "garden" -> DomainSkills.GARDEN_TICKS;
            case "gcd" -> DomainSkills.GARDEN_CD;
            case "gentry" -> GARDEN_ENTRY_STUN_TICKS.get();
            case "bsfull" -> BodyslamTimeline.FULL;
            case "superw" -> BodyslamTimeline.SUPER_WINDOW;
            case "bsnormalimpact" -> (TrialProfiles.fastSlam() ? BodyslamTimeline.B : BodyslamTimeline.A).normalImpact;
            case "bssuperimpact" -> (TrialProfiles.fastSlam() ? BodyslamTimeline.B : BodyslamTimeline.A).superImpact;
            case "bsnormalstun" -> (TrialProfiles.fastSlam() ? BodyslamTimeline.B : BodyslamTimeline.A).stunned(BodyslamTimeline.Branch.NORMAL);
            case "bssuperstun" -> (TrialProfiles.fastSlam() ? BodyslamTimeline.B : BodyslamTimeline.A).stunned(BodyslamTimeline.Branch.SUPER);
            case "grab" -> GRAB_RANGE.get();
            case "grabd" -> stats.grab();
            case "ultcd" -> dev.combatprototype.ultimate.UltimateCooldown.FULL_TICKS;
            case "ultmiss" -> dev.combatprototype.ultimate.UltimateCooldown.MISS_TICKS;
            case "grabcount" -> GRAB_PUNCH_COUNT.get();
            case "base_stop" -> TIME_STOP_SUCCESS_COOLDOWN.get()/2;
            case "base_phase" -> PHASE_SUCCESS_COOLDOWN.get()/2;
            case "jab_cd" -> ParryCost.JAB;
            case "triple_cd" -> ParryCost.TRIPLE;
            case "phase_dance" -> ParryCost.PHASE_DANCE;
            case "stop_dance" -> ParryCost.STOP_DANCE;
            case "phase_grip" -> ParryCost.PHASE_GRIP;
            case "stop_grip" -> ParryCost.STOP_GRIP;
            case "ignite_cd" -> ParryCost.IGNITE;
            case "void_main" -> ParryCost.VOID;
            case "ult_main" -> ParryCost.STOP_ULTIMATE;
            case "attack" -> stats.sword();
            default -> Double.NaN;
        };if(seconds)v/=20.0;return Double.isFinite(v)?BigDecimal.valueOf(v).stripTrailingZeros().toPlainString():"—";
    }
    private SkillStats(){}
}
