package dev.combatprototype.config;

import java.util.List;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.common.ModConfigSpec;

/** Server configuration is synchronized by NeoForge to connected clients. */
public final class CombatConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.IntValue V09_REVISION, V12_REVISION, V13_COUNTER_REVISION;
    public static final ModConfigSpec.DoubleValue ORDINARY_WIDTH, ORDINARY_HEIGHT, ORDINARY_PUNCH_DEPTH, ORDINARY_SWORD_DEPTH;
    public static final ModConfigSpec.BooleanValue PERFECT_DODGE_ENABLED;
    public static final ModConfigSpec.IntValue PERFECT_BUFF_TICKS, PERFECT_STUN_TICKS, PERFECT_DODGE_COOLDOWN;
    public static final ModConfigSpec.DoubleValue PERFECT_BONUS_DAMAGE, PERFECT_EXTRA_KNOCKBACK, PERFECT_VIRTUAL_PADDING;
    public static final ModConfigSpec.ConfigValue<String> PERFECT_SUBTITLE_COLOR;
    public static final ModConfigSpec.IntValue PUNCH_CHARGE_TICKS;
    public static final ModConfigSpec.IntValue SWORD_CHARGE_TICKS;
    public static final ModConfigSpec.DoubleValue CHARGE_SPEED_MULTIPLIER;
    public static final ModConfigSpec.DoubleValue PUNCH_CHARGE_SPEED_MULTIPLIER;
    public static final ModConfigSpec.IntValue PUNCH_DAMAGE_BOOST_TICKS, SWORD_DAMAGE_LOSS_TICKS;
    public static final ModConfigSpec.IntValue SLASH_FULL_HOLD_TICKS, SLASH_COOLDOWN_TICKS;
    public static final ModConfigSpec.DoubleValue PHASE_DASH_RANGE, PHASE_DASH_DAMAGE;
    public static final ModConfigSpec.DoubleValue PUNCH_DAMAGE;
    public static final ModConfigSpec.DoubleValue PUNCH_KNOCKBACK;
    public static final ModConfigSpec.DoubleValue PUNCH_WIDTH, PUNCH_HEIGHT, PUNCH_DEPTH;
    public static final ModConfigSpec.BooleanValue BLACK_FLASH_ENABLED;
    public static final ModConfigSpec.IntValue BLACK_FLASH_WINDOW, BLACK_FLASH_BUFF_TICKS;
    public static final ModConfigSpec.DoubleValue BLACK_FLASH_MULTIPLIER, BLACK_FLASH_HEAL, BLACK_FLASH_BUFF_MULTIPLIER;
    public static final ModConfigSpec.BooleanValue BREAK_RANKS_ENABLED;
    public static final ModConfigSpec.DoubleValue BREAK_RANKS_RADIUS;
    public static final ModConfigSpec.BooleanValue MICRO_DODGE_ENABLED;
    public static final ModConfigSpec.DoubleValue MICRO_DODGE_DISTANCE, MICRO_DODGE_REACH, MICRO_DODGE_CLEARANCE;
    public static final ModConfigSpec.IntValue MICRO_DODGE_TICKS, MICRO_DODGE_COOLDOWN, MICRO_DODGE_STUN_TICKS;
    public static final ModConfigSpec.BooleanValue CROSSBOW_LOCK_ENABLED, CROSSBOW_SORT_BY_ANGLE;
    public static final ModConfigSpec.IntValue CROSSBOW_RANGE_REVISION;
    public static final ModConfigSpec.IntValue CROSSBOW_CHARGE_TICKS, CROSSBOW_SEARCH_BEGIN, CROSSBOW_FIRST_LOCK,
            CROSSBOW_LOCK_INTERVAL, CROSSBOW_ARROW_LIFETIME;
    public static final ModConfigSpec.DoubleValue CROSSBOW_SEARCH_RANGE, CROSSBOW_VIEW_ANGLE, CROSSBOW_ARROW_DAMAGE,
            CROSSBOW_ARROW_SPEED, CROSSBOW_ARROW_TURN, CROSSBOW_TRACK_RANGE;
    public static final ModConfigSpec.IntValue FINISHER_TICKS, FINISHER_TRAVEL_TICKS, FINISHER_STUN_TICKS;
    public static final ModConfigSpec.DoubleValue FINISHER_RANGE, FINISHER_ANGLE;
    public static final ModConfigSpec.DoubleValue WALL_MIN_SPEED;
    public static final ModConfigSpec.DoubleValue WALL_BONUS_DAMAGE;
    public static final ModConfigSpec.IntValue WALL_STUN_TICKS;
    public static final ModConfigSpec.IntValue PUNCH_TRACK_TICKS;
    public static final ModConfigSpec.DoubleValue SLASH_HEALTH_LOSS;
    public static final ModConfigSpec.IntValue SLASH_STUN_TICKS;
    public static final ModConfigSpec.IntValue SLASH_WINDOW_TICKS;
    public static final ModConfigSpec.DoubleValue SLASH_MAX_YAW_DEGREES;
    public static final ModConfigSpec.DoubleValue SLASH_WIDTH;
    public static final ModConfigSpec.DoubleValue SLASH_HEIGHT;
    public static final ModConfigSpec.DoubleValue SLASH_DEPTH;
    public static final ModConfigSpec.DoubleValue SLASH_BLOCK_HARDNESS_LIMIT;
    public static final ModConfigSpec.IntValue SLASH_BLOCK_DURABILITY_COST;
    public static final ModConfigSpec.IntValue PARRY_TIME_STOP_LAST_TICK;
    public static final ModConfigSpec.IntValue PARRY_PHASE_LAST_TICK;
    public static final ModConfigSpec.IntValue PARRY_WINDOW_LAST_TICK;
    public static final ModConfigSpec.IntValue PARRY_FAILURE_COOLDOWN;
    public static final ModConfigSpec.DoubleValue PARRY_KILL_MIN_HEALTH;
    public static final ModConfigSpec.IntValue PARRY_KILL_REFUND_TICKS;
    public static final ModConfigSpec.IntValue COUNTER_STOP_WINDOW_TICKS, COUNTER_STOP_COOLDOWN_TICKS;
    public static final ModConfigSpec.IntValue TIME_STOP_SUCCESS_COOLDOWN;
    public static final ModConfigSpec.IntValue PHASE_SUCCESS_COOLDOWN;
    public static final ModConfigSpec.IntValue DODGE_SUCCESS_COOLDOWN;
    public static final ModConfigSpec.IntValue PARRY_HISTORY_TICKS;
    public static final ModConfigSpec.IntValue PARRY_HISTORY_CAPACITY;
    public static final ModConfigSpec.IntValue PARRY_MAX_LATE_TICKS;
    public static final ModConfigSpec.IntValue PARRY_FUTURE_TOLERANCE;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> PARRY_INCLUDED_DAMAGE_TYPES;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> PARRY_EXCLUDED_DAMAGE_TYPES;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> PARRY_INCLUDED_DAMAGE_TAGS;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> PARRY_EXCLUDED_DAMAGE_TAGS;
    public static final ModConfigSpec.DoubleValue TIME_STOP_RADIUS;
    public static final ModConfigSpec.BooleanValue TIME_STOP_EXEMPT_TEAMMATES;
    public static final ModConfigSpec.IntValue TIME_STOP_TICKS, TIME_STOP_LANDING_TICKS;
    public static final ModConfigSpec.IntValue TIME_STOP_ATTACK_END_TICKS;
    public static final ModConfigSpec.IntValue DIMENSION_CUT_NORMAL_TICKS, DIMENSION_CUT_PERFECT_TICKS;
    public static final ModConfigSpec.IntValue BALANCE_REVISION;
    public static final ModConfigSpec.BooleanValue DIAGNOSTIC_LOGGING;
    public static final ModConfigSpec.IntValue REVOLT_ORDINARY_ARMOR_TICKS, REVOLT_HEAVY_ARMOR_TICKS;
    public static final ModConfigSpec.IntValue REVOLT_SMALL_ELITE_ARMOR_TICKS, REVOLT_LARGE_ELITE_ARMOR_TICKS,
            REVOLT_GIANT_ELITE_ARMOR_TICKS;
    public static final ModConfigSpec.BooleanValue SHIELD_PRIORITY;
    public static final ModConfigSpec.IntValue DERIVED_BACK_DOUBLE_TAP_TICKS;
    public static final ModConfigSpec.IntValue PHASE_TICKS;
    public static final ModConfigSpec.IntValue DODGE_TICKS;
    public static final ModConfigSpec.DoubleValue DODGE_DISTANCE;
    public static final ModConfigSpec.BooleanValue PHASE_IMMUNE_VOID;
    public static final ModConfigSpec.BooleanValue DODGE_IMMUNE_VOID;
    public static final ModConfigSpec.DoubleValue GRAB_RANGE;
    public static final ModConfigSpec.IntValue GRAB_PUNCH_COUNT;
    public static final ModConfigSpec.DoubleValue GRAB_PUNCH_DAMAGE;
    public static final ModConfigSpec.IntValue GRAB_INTERVAL_TICKS;
    public static final ModConfigSpec.IntValue GRAB_PRESENTATION_REVISION, GRAB_FIRST_HIT_TICKS, GRAB_WINDUP_TICKS, GRAB_PULL_TICKS;
    public static final ModConfigSpec.IntValue GRAB_FINAL_STUN_TICKS;
    public static final ModConfigSpec.IntValue SUSANOO_POST_GUARD_TICKS, SUSANOO_POST_GUARD_HITS;
    public static final ModConfigSpec.DoubleValue SUSANOO_POST_GUARD_REDUCTION;
    public static final ModConfigSpec.IntValue AXE_PERFECT_TICKS, AXE_WINDOW_TICKS, AXE_HOLD_TICKS;
    public static final ModConfigSpec.IntValue AXE_PARRY_COOLDOWN_TICKS, AXE_BLOCK_COOLDOWN_TICKS, AXE_STRENGTH_TICKS;
    public static final ModConfigSpec.IntValue GARDEN_ENTRY_STUN_TICKS;
    public static final ModConfigSpec.BooleanValue COMBAT_AIM_ENABLED, TARGET_LOCK_ENABLED, TARGET_LOCK_PVP, TARGET_LOCK_PVP_CAMERA;
    public static final ModConfigSpec.DoubleValue TARGET_LOCK_RANGE, TARGET_LOCK_KEEP_RANGE;
    public static final ModConfigSpec.IntValue TARGET_LOCK_OCCLUSION;
    public static final ModConfigSpec.IntValue AXE_PARRY_STUN_TICKS, AXE_HIT_STUN_TICKS;
    public static final ModConfigSpec.DoubleValue AXE_PARRY_RECOIL, AXE_HELD_REDUCTION, AXE_HELD_SPEED;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> SWORD_ITEMS;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> SWORD_TAGS;

    public static final ModConfigSpec.EnumValue<TrialProfiles.Profile> BLACK_FOLLOWUP_PROFILE, SLAM_PROFILE, CROSSBOW_PROFILE;
    public static final ModConfigSpec.BooleanValue ZOMBIE_WINDUP;
    public static final ModConfigSpec.BooleanValue AXE_WINDUP;
    public static final ModConfigSpec.BooleanValue PLAYER_RAGE_PVP;
    public static final ModConfigSpec.BooleanValue EMERGENCY_RAGE_FIRST;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> EMERGENCY_CLEAR_DEBUFFS;
    public static final ModConfigSpec.BooleanValue EMERGENCY_CLEAR_FIRE;
    private static final List<String> EMERGENCY_DEBUFF_IDS = List.of(
            "minecraft:slowness", "minecraft:blindness", "minecraft:weakness", "minecraft:poison", "minecraft:wither");
    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        BALANCE_REVISION = builder.comment("Automatically migrated balance schema. Missing/older values migrate once to V0.7; later custom settings are retained.")
                .defineInRange("balanceRevision", 0, 0, Integer.MAX_VALUE);
        DIAGNOSTIC_LOGGING = builder.comment("Log server charge starts/releases, ray selection and actual damage for diagnosing missed attacks. Default off.")
                .define("diagnosticLogging", false);
        builder.push("playerRage");
        PLAYER_RAGE_PVP = builder.comment("Allow legal player-versus-player exchanges to affect player rage and its emergency eligibility.")
                .define("allowPvp", false);
        EMERGENCY_RAGE_FIRST = builder.comment("Try emergency rage before totems and compatible death protection instead of after them.")
                .define("emergencyRageFirst", false);
        EMERGENCY_CLEAR_DEBUFFS = builder.comment("Vanilla debuffs eligible for removal when either emergency rage start commits.",
                        "Choose from slowness, blindness, weakness, poison and wither using the listed Minecraft IDs. An empty list disables debuff removal.")
                .defineListAllowEmpty("emergencyClearDebuffs", EMERGENCY_DEBUFF_IDS, EMERGENCY_DEBUFF_IDS::getFirst,
                        value -> value instanceof String id && EMERGENCY_DEBUFF_IDS.contains(id));
        EMERGENCY_CLEAR_FIRE = builder.comment("Extinguish the player when either emergency rage start commits.")
                .define("emergencyClearFire", true);
        builder.pop();
        builder.push("redEyeRevolt");
        REVOLT_ORDINARY_ARMOR_TICKS = builder.comment("Revolt superarmor for ordinary and light mobs, in ticks.")
                .defineInRange("ordinaryArmorTicks", 30, 1, 1200);
        REVOLT_HEAVY_ARMOR_TICKS = builder.defineInRange("heavyArmorTicks", 40, 1, 1200);
        REVOLT_SMALL_ELITE_ARMOR_TICKS = builder.defineInRange("smallEliteArmorTicks", 30, 30, 50);
        REVOLT_LARGE_ELITE_ARMOR_TICKS = builder.defineInRange("largeEliteArmorTicks", 40, 30, 50);
        REVOLT_GIANT_ELITE_ARMOR_TICKS = builder.defineInRange("giantEliteArmorTicks", 50, 30, 50);
        builder.pop();
        builder.push("input");
        SHIELD_PRIORITY = builder.comment("Prefer vanilla offhand shield use over the sword counter on the Use key. Block and entity interactions keep vanilla priority.")
                .define("shieldPriority", false);
        DERIVED_BACK_DOUBLE_TAP_TICKS = builder.comment("Maximum interval between derived back-button presses, in units of 50 ms.")
                .defineInRange("derivedBackDoubleTapTicks", 6, 1, 20);
        builder.pop();
        builder.push("presentationTrials");
        AXE_WINDUP = builder.comment("Six-tick ordinary axe trial, independent of the three A/B profiles.").worldRestart().define("axeWindupTrial", false);
        BLACK_FOLLOWUP_PROFILE = builder.comment("A: timed melee bonus. B: one effective melee attack at 2x within 120 ticks. Restart the world to compare profiles.")
                .worldRestart().defineEnum("blackFlash", TrialProfiles.Profile.B);
        SLAM_PROFILE = builder.comment("A: impact at 71/153 ticks. B: 48/100 ticks, with 40/60 ticks of primary stun.")
                .worldRestart().defineEnum("bodyslam", TrialProfiles.Profile.B);
        CROSSBOW_PROFILE = builder.comment("A: configurable original schedule. B: search 40, locks 52/68/84/100.")
                .worldRestart().defineEnum("crossbow", TrialProfiles.Profile.B);
        builder.pop();
        ZOMBIE_WINDUP=builder.define("experimentalZombieWindup",false);
        builder.push("charge");
        PUNCH_CHARGE_TICKS = builder.comment("Legacy charge duration for integrations. The directional prototype uses 50 ticks.")
                .defineInRange("punchChargeTicks", 50, 50, 100);
        SWORD_CHARGE_TICKS = builder.comment("Full sword charge in game ticks. V0.7 default: 6 seconds at 20 TPS.")
                .defineInRange("swordChargeTicks", 120, 1, Integer.MAX_VALUE);
        CHARGE_SPEED_MULTIPLIER = builder.comment("Multiplier on effective walking speed for sword and crossbow charges; preserves existing settings.")
                .defineInRange("movementMultiplier", 0.4, 0.01, 1.0);
        PUNCH_CHARGE_SPEED_MULTIPLIER = builder.comment("Multiplier on effective walking speed for an unarmed charge.")
                .defineInRange("punchMovementMultiplier", 0.9, 0.01, 1.0);
        PUNCH_DAMAGE_BOOST_TICKS = builder.comment("Legacy setting retained for config compatibility; hits do not increase punch charge.")
                .defineInRange("punchProgressPerDirectHit", 10, 0, 12000);
        SWORD_DAMAGE_LOSS_TICKS = builder.defineInRange("swordProgressLossPerDirectHit", 40, 0, 12000);
        builder.pop();
        builder.push("punch");
        PUNCH_DAMAGE = builder.comment("Legacy setting. From 0.14.4 a full punch uses 8 + 2F.")
                .defineInRange("damage", 10.0, 0.01, 1000000.0);
        PUNCH_KNOCKBACK = builder.comment("Vanilla knockback strength before resistance/events. Vanilla ordinary hurt uses about 0.4.")
                .defineInRange("knockback", 3.0, 0.0, 20.0);
        WALL_MIN_SPEED = builder.comment("Minimum velocity into an actual block side, in blocks/tick; excludes slow wall contact.")
                .defineInRange("wallMinimumSpeed", 0.6, 0.05, 20.0);
        WALL_BONUS_DAMAGE = builder.comment("Legacy setting. From 0.14.4 a genuine punch wall impact uses 4 + F.")
                .defineInRange("wallBonusDamage", 5.0, 0.0, 1000000.0);
        WALL_STUN_TICKS = builder.comment("Fixed wall stun after a genuine fast side impact; max remaining duration merges with other stun.")
                .defineInRange("wallStunTicks", 40, 1, 12000);
        PUNCH_TRACK_TICKS = builder.comment("Maximum life of a punch launch record. Low-speed/reversed motion and unrelated knockback end it earlier.")
                .defineInRange("launchTrackingTicks", 40, 1, 200);
        builder.pop();
        builder.push("manualPunchArea");
        PUNCH_WIDTH = builder.defineInRange("widthBlocks", 3.0, 0.1, 32.0);
        PUNCH_HEIGHT = builder.defineInRange("heightBlocks", 3.0, 0.1, 32.0);
        PUNCH_DEPTH = builder.defineInRange("forwardDepthBlocks", 3.0, 0.1, 32.0);
        builder.pop();
        builder.push("blackFlash");
        BLACK_FLASH_ENABLED = builder.define("enabled", true);
        BLACK_FLASH_WINDOW = builder.comment("Consecutive real server ticks starting when this press first reaches full charge.")
                .defineInRange("perfectWindowTicks", 5, 1, 10);
        BLACK_FLASH_MULTIPLIER = builder.defineInRange("baseDamageMultiplier", 1.5, 0.01, 100.0);
        BLACK_FLASH_HEAL = builder.defineInRange("healHealthPoints", 5.0, 0.0, 1000000.0);
        BLACK_FLASH_BUFF_TICKS = builder.defineInRange("meleeBuffTicks", 100, 1, 12000);
        BLACK_FLASH_BUFF_MULTIPLIER = builder.defineInRange("meleeBuffMultiplier", 1.5, 1.0, 100.0);
        builder.pop();
        builder.push("breakRanks");
        BREAK_RANKS_ENABLED = builder.define("enabled", true);
        BREAK_RANKS_RADIUS = builder.defineInRange("shockwaveRadius", 3.0, 0.1, 32.0);
        builder.pop();
        builder.push("microDodge");
        MICRO_DODGE_ENABLED = builder.define("enabled", true);
        MICRO_DODGE_DISTANCE = builder.defineInRange("unobstructedStepBlocks", 1.0, 0.01, 5.0);
        MICRO_DODGE_REACH = builder.defineInRange("passThroughSearchBlocks", 3.0, 0.01, 16.0);
        MICRO_DODGE_CLEARANCE = builder.defineInRange("passThroughLandingBlocks", 1.0, 0.01, 5.0);
        MICRO_DODGE_STUN_TICKS = builder.defineInRange("passThroughStunTicks", 10, 0, 1200);
        MICRO_DODGE_TICKS = builder.defineInRange("invulnerableTicks", 2, 1, 100);
        MICRO_DODGE_COOLDOWN = builder.defineInRange("stepCooldownTicks", 40, 1, 12000);
        builder.pop();
        builder.push("crossbowLock");
        CROSSBOW_RANGE_REVISION = builder.comment("One-time range migration; does not reset other combat balance.").defineInRange("rangeRevision", 0, 0, Integer.MAX_VALUE);
        CROSSBOW_LOCK_ENABLED = builder.define("enabled", true);
        CROSSBOW_CHARGE_TICKS = builder.defineInRange("chargeTicks", 100, 1, 12000);
        CROSSBOW_SEARCH_BEGIN = builder.defineInRange("searchBeginTicks", 60, 0, 12000);
        CROSSBOW_FIRST_LOCK = builder.defineInRange("firstLockTicks", 70, 1, 12000);
        CROSSBOW_LOCK_INTERVAL = builder.defineInRange("lockIntervalTicks", 10, 1, 12000);
        CROSSBOW_SEARCH_RANGE = builder.defineInRange("searchRangeBlocks", 64.0, 1.0, 128.0);
        CROSSBOW_VIEW_ANGLE = builder.defineInRange("maxViewAngleDegrees", 45.0, 0.1, 180.0);
        CROSSBOW_SORT_BY_ANGLE = builder.comment("True: prefer aim alignment then distance. False: prefer distance then alignment.")
                .define("sortByViewAngle", true);
        CROSSBOW_ARROW_DAMAGE = builder.comment("Per-arrow baseline incoming damage before armor/events; scaled for vanilla's speed multiplier, no critical bonus.")
                .defineInRange("baseArrowDamage", 21.0, 0.01, 1000000.0);
        CROSSBOW_ARROW_SPEED = builder.defineInRange("maximumSpeedBlocksPerTick", 3.0, 0.1, 20.0);
        CROSSBOW_ARROW_TURN = builder.defineInRange("maximumTurnDegreesPerTick", 20.0, 0.1, 180.0);
        CROSSBOW_TRACK_RANGE = builder.defineInRange("maximumTrackingRangeBlocks", 64.0, 1.0, 256.0);
        CROSSBOW_ARROW_LIFETIME = builder.defineInRange("maximumLifetimeTicks", 100, 1, 12000);
        builder.pop();
        builder.push("slash");
        SLASH_HEALTH_LOSS = builder.comment("Legacy setting. From 0.14.4 the slash direct component uses the cast-time sword panel.")
                .defineInRange("healthLoss", 60.0, 0.01, 1000000.0);
        SLASH_STUN_TICKS = builder.comment("Standing stun after a surviving slash hit. V0.7 default: 3 seconds.")
                .defineInRange("stunTicks", 60, 1, 12000);
        SLASH_WINDOW_TICKS = builder.comment("Authoritative release-to-end sweep duration. Default: 0.1 seconds at 20 TPS.")
                .defineInRange("windowTicks", 2, 1, 20);
        SLASH_MAX_YAW_DEGREES = builder.comment("Cumulative horizontal rotation; reversing direction never refunds budget. Pitch stays free.")
                .defineInRange("maximumYawDegrees", 45.0, 0.0, 180.0);
        SLASH_WIDTH = builder.defineInRange("width", 3.0, 0.1, 32.0);
        SLASH_HEIGHT = builder.defineInRange("height", 4.0, 0.1, 32.0);
        SLASH_DEPTH = builder.defineInRange("depth", 7.0, 0.1, 32.0);
        SLASH_BLOCK_HARDNESS_LIMIT = builder.comment("Strict upper bound, negative hardness is always excluded.")
                .defineInRange("blockHardnessLimit", 1.5, 0.0, 1000.0);
        SLASH_BLOCK_DURABILITY_COST = builder.comment("Actual durability consumed for each successfully removed block, including creative mode.")
                .defineInRange("blockDurabilityCost", 5, 1, 10000);
        SLASH_FULL_HOLD_TICKS = builder.defineInRange("fullHoldTicks", 60, 1, 12000);
        SLASH_COOLDOWN_TICKS = builder.defineInRange("cooldownTicks", 200, 0, 12000);
        builder.pop();
        builder.push("parry");
        PARRY_TIME_STOP_LAST_TICK = builder.comment("Inclusive windows: 0..2 time stop, 3..13 phase (user correction includes 3/13), 14..30 dodge. Invalid ordering falls back to 2/13/30.")
                .defineInRange("timeStopLastTick", 2, 0, 1200);
        PARRY_PHASE_LAST_TICK = builder.defineInRange("phaseLastTick", 13, 1, 1201);
        PARRY_WINDOW_LAST_TICK = builder.defineInRange("windowLastTick", 30, 2, 1202);
        PARRY_FAILURE_COOLDOWN = builder.defineInRange("failureCooldownTicks", 20, 0, 12000);
        PARRY_KILL_MIN_HEALTH = builder.defineInRange("killRefundMinMaxHealth", 19.0, 1.0, 1024.0);
        PARRY_KILL_REFUND_TICKS = builder.defineInRange("killRefundTicks", 60, 1, 12000);
        COUNTER_STOP_WINDOW_TICKS = builder.defineInRange("counterTimeStopWindowTicks", 6, 1, 20);
        COUNTER_STOP_COOLDOWN_TICKS = builder.defineInRange("counterTimeStopCooldownTicks", 300, 1, 12000);
        TIME_STOP_SUCCESS_COOLDOWN = builder.comment("Begins only at actual effect end, including manual/range/attack/grab termination.")
                .defineInRange("timeStopSuccessCooldownTicks", 500, 0, 12000);
        PHASE_SUCCESS_COOLDOWN = builder.defineInRange("phaseSuccessCooldownTicks", 300, 0, 12000);
        DODGE_SUCCESS_COOLDOWN = builder.defineInRange("dodgeSuccessCooldownTicks", 200, 0, 12000);
        PARRY_INCLUDED_DAMAGE_TYPES = builder.defineListAllowEmpty("includedDamageTypes", List.<String>of(), () -> "minecraft:magic", CombatConfig::isResourceId);
        PARRY_EXCLUDED_DAMAGE_TYPES = builder.defineListAllowEmpty("excludedDamageTypes", List.of("minecraft:out_of_world", "minecraft:cactus", "minecraft:lava",
                        "minecraft:on_fire", "minecraft:wither", "minecraft:starve", "minecraft:in_wall", "minecraft:cramming", "neoforge:poison"),
                () -> "minecraft:cactus", CombatConfig::isResourceId);
        PARRY_INCLUDED_DAMAGE_TAGS = builder.defineListAllowEmpty("includedDamageTags", List.of("combatprototype:parry_direct"), () -> "combatprototype:parry_direct", CombatConfig::isResourceId);
        PARRY_EXCLUDED_DAMAGE_TAGS = builder.defineListAllowEmpty("excludedDamageTags", List.of("combatprototype:parry_excluded"), () -> "combatprototype:parry_excluded", CombatConfig::isResourceId);
        builder.pop();
        builder.push("latency");
        PARRY_HISTORY_TICKS = builder.comment("Bounded ordinary-damage journal retention, in server game ticks.")
                .defineInRange("historyTicks", 100, 21, 1200);
        PARRY_HISTORY_CAPACITY = builder.defineInRange("historyCapacityPerPlayer", 256, 16, 4096);
        PARRY_MAX_LATE_TICKS = builder.comment("Maximum accepted age of a measured input. Independent of skill windows; no client tick extrapolation under low TPS.")
                .defineInRange("maximumLateInputTicks", 40, 0, 1200);
        PARRY_FUTURE_TOLERANCE = builder.comment("Small clock measurement uncertainty; accepted future timestamps clamp to receipt time.")
                .defineInRange("futureToleranceTicks", 2, 0, 10);
        builder.pop();
        builder.push("timeStop");
        TIME_STOP_RADIUS = builder.comment("Fixed 3D sphere at activation; does not load chunks or freeze world block ticks.")
                .defineInRange("radius", 24.0, 10.0, 64.0);
        TIME_STOP_EXEMPT_TEAMMATES = builder.define("exemptTeammates", false);
        TIME_STOP_TICKS = builder.defineInRange("durationTicks", 180, 1, 12000);
        TIME_STOP_LANDING_TICKS = builder.comment("Maximum ticks to consume the first safe landing after temporary flight ends.")
                .defineInRange("safeLandingTimeoutTicks", 160, 1, 1200);
        TIME_STOP_ATTACK_END_TICKS = builder.comment("First effective attack starts this end countdown. Later attacks never extend it.")
                .defineInRange("attackEndTicks", 10, 1, 12000);
        builder.pop();
        builder.push("dimensionCut");
        DIMENSION_CUT_NORMAL_TICKS = builder.comment("Normal dimension-cut performance length. Damage resolves on its final tick.")
                .defineInRange("normalPerformanceTicks", 16, 1, 100);
        int perfectTicks = dev.combatprototype.dimensioncut.DimensionCutSession.PERFECT_PERFORMANCE_TICKS;
        DIMENSION_CUT_PERFECT_TICKS = builder.comment("Perfect dimension-cut resolves at tick 100. Old values are corrected on load.")
                .defineInRange("perfectPerformanceTicks", perfectTicks, perfectTicks, perfectTicks);
        builder.pop();
        builder.push("evasion");
        PHASE_TICKS = builder.defineInRange("phaseTicks", 60, 1, 12000);
        DODGE_TICKS = builder.defineInRange("dodgeInvulnerabilityTicks", 10, 1, 12000);
        DODGE_DISTANCE = builder.comment("Third-tier dodge distance (blocks).")
                .defineInRange("dodgeDistance", 3.0, 0.0, 3.0);
        PHASE_IMMUNE_VOID = builder.comment("Implementation default: void can harm phase. Does not affect time-stop full immunity.")
                .define("phaseImmuneVoid", false);
        DODGE_IMMUNE_VOID = builder.comment("Implementation default: void can harm dodge. Fall damage is immune during either effect.")
                .define("dodgeImmuneVoid", false);
        builder.pop();
        builder.push("phaseDash");
        builder.comment("Legacy rollback value. Derived skills use a fixed 1000 ms server receipt window.")
                .defineInRange("doubleTapWindowTicks", 6, 1, 20);
        PHASE_DASH_RANGE = builder.defineInRange("rangeBlocks", 10.0, 0.1, 10.0);
        PHASE_DASH_DAMAGE = builder.comment("Legacy setting. Phase thrust now uses 12 + 2F.").defineInRange("damage", 15.0, 0.01, 1000000.0);
        builder.pop();
        builder.push("timeStopGrab");
        builder.comment("Legacy rollback value. Derived skills use a fixed 1000 ms server receipt window.")
                .defineInRange("doubleTapWindowMs", 250, 50, 1000);
        GRAB_PRESENTATION_REVISION = builder.defineInRange("presentationRevision", 0, 0, 1000);
        GRAB_RANGE = builder.defineInRange("rangeBlocks", 5.0, 0.1, 16.0);
        GRAB_PUNCH_COUNT = builder.comment("V0.7 requires three independent damage nodes.")
                .defineInRange("punchCount", 3, 1, 16);
        GRAB_PUNCH_DAMAGE = builder.comment("Legacy setting. Triple punch now uses two hits of 5 + F and one of 9 + 3F.").defineInRange("punchDamage", 10.0, 0.01, 1000000.0);
        GRAB_INTERVAL_TICKS = builder.comment("2026-11-05: normal-time hits at 14/32/50 ticks by default; three tens, no automatic black flash.")
                .defineInRange("punchIntervalTicks", 18, 1, 200);
        GRAB_FIRST_HIT_TICKS = builder.defineInRange("firstHitDelayTicks", 14, 0, 200);
        GRAB_WINDUP_TICKS = builder.defineInRange("windupTicks", 6, 1, 40);
        GRAB_PULL_TICKS = builder.defineInRange("pullTicks", 8, 1, 40);
        GRAB_FINAL_STUN_TICKS = builder.defineInRange("finalStunTicks", 60, 1, 12000);
        builder.pop();
        builder.push("finisher");
        builder.comment("Legacy rollback value. Derived skills use a fixed 1000 ms server receipt window.")
                .defineInRange("doubleTapWindowTicks", 20, 1, 120);
        FINISHER_TICKS = builder.defineInRange("durationTicks", 36, 36, 200);
        FINISHER_TRAVEL_TICKS = builder.comment("Technical default: traverse the safe path in the first eight ticks; no animation is created.")
                .defineInRange("travelTicks", 8, 1, 30);
        FINISHER_STUN_TICKS = builder.defineInRange("phaseTargetStunTicks", 60, 1, 12000);
        FINISHER_RANGE = builder.comment("Implementation default, not a new user-confirmed range.").defineInRange("targetRangeBlocks", 8.0, 1.0, 32.0);
        FINISHER_ANGLE = builder.comment("Implementation default: maximum view deviation in degrees.").defineInRange("targetAngleDegrees", 45.0, 1.0, 90.0);
        builder.pop();
        builder.push("weapons");
        SWORD_ITEMS = builder.comment("Additional sword item IDs; intended for modded weapons without appropriate tags.")
                .defineListAllowEmpty("swordItems", List.<String>of(), () -> "minecraft:iron_sword", CombatConfig::isResourceId);
        SWORD_TAGS = builder.comment("Item tags recognized as swords, without a leading #. All tags are combined.")
                .defineListAllowEmpty("swordTags", List.of("minecraft:swords", "combatprototype:swords"),
                        () -> "minecraft:swords", CombatConfig::isResourceId);
        builder.pop();
        V09_REVISION=builder.defineInRange("v09Revision",0,0,1000);
        V13_COUNTER_REVISION = builder.defineInRange("v13CounterRevision", 0, 0, 1000);
        V12_REVISION = builder.defineInRange("v12Revision", 0, 0, 1000);
        builder.push("ordinaryMelee");
        ORDINARY_WIDTH=builder.defineInRange("widthBlocks",3.0,.1,32.0);
        ORDINARY_HEIGHT=builder.defineInRange("heightBlocks",3.0,.1,32.0);
        ORDINARY_PUNCH_DEPTH=builder.defineInRange("unarmedForwardDepth",3.0,.1,32.0);
        ORDINARY_SWORD_DEPTH=builder.defineInRange("swordForwardDepth",4.0,.1,32.0);
        builder.pop();builder.push("perfectDodge");
        PERFECT_DODGE_ENABLED=builder.define("enabled",true);
        PERFECT_DODGE_COOLDOWN = builder.defineInRange("independentCooldownTicks", 400, 1, 12000);
        PERFECT_BUFF_TICKS=builder.defineInRange("buffTicks",70,1,12000);
        PERFECT_BONUS_DAMAGE=builder.defineInRange("bonusDamage",3.0,0.0,1000000.0);
        PERFECT_STUN_TICKS=builder.defineInRange("stunTicks",20,1,12000);
        PERFECT_EXTRA_KNOCKBACK=builder.comment("Additive horizontal impulse, about three extra blocks under ordinary vanilla drag; resistance and collisions remain.")
                .defineInRange("extraKnockbackStrength",.35,0.0,10.0);
        PERFECT_VIRTUAL_PADDING=builder.comment("Horizontal detection padding only; never changes real entity dimensions.")
                .defineInRange("virtualPaddingBlocks",.2,0.0,.5);
        PERFECT_SUBTITLE_COLOR=builder.define("subtitleColor","GOLD",v->v instanceof String s&&java.util.Set.of("GOLD","BLUE","AQUA").contains(s));
        builder.pop();
        builder.push("susanoo");
        SUSANOO_POST_GUARD_TICKS = builder.comment("Rib guard starts when a successful grab releases its target.")
                .defineInRange("postGrabGuardTicks", 200, 1, 12000);
        SUSANOO_POST_GUARD_HITS = builder.comment("Positive direct hits spend a charge. The final charge ends the guard.")
                .defineInRange("postGrabGuardHits", 3, 1, 100);
        SUSANOO_POST_GUARD_REDUCTION = builder.defineInRange("postGrabGuardDamageReduction", 0.5, 0.01, 0.99);
        builder.pop();

        builder.push("chimeraShadowGarden");
        GARDEN_ENTRY_STUN_TICKS = builder.comment("Stun applied to the selected target when a garden successfully closes.")
                .defineInRange("entryStunTicks", 80, 1, 1200);
        builder.pop();

        builder.push("combatAim");
        COMBAT_AIM_ENABLED = builder.comment("Accept separately validated viewport aim for CombatPrototype actions.").define("enabled", true);
        TARGET_LOCK_ENABLED = builder.define("lockEnabled", true);
        TARGET_LOCK_RANGE = builder.defineInRange("lockRange", 20.0, 2.0, 48.0);
        TARGET_LOCK_KEEP_RANGE = builder.defineInRange("keepRange", 25.0, 2.0, 56.0);
        TARGET_LOCK_OCCLUSION = builder.defineInRange("occlusionTicks", 10, 1, 100);
        TARGET_LOCK_PVP = builder.define("allowPlayerLock", true);
        TARGET_LOCK_PVP_CAMERA = builder.define("allowPlayerCameraAssist", true);
        builder.pop();

        builder.push("axeDefense");
        AXE_PERFECT_TICKS = builder.defineInRange("perfectTicks", 4, 1, 20);
        AXE_WINDOW_TICKS = builder.defineInRange("windowTicks", 20, 1, 100);
        AXE_HOLD_TICKS = builder.defineInRange("holdTicks", 100, 1, 1200);
        AXE_PARRY_COOLDOWN_TICKS = builder.defineInRange("parryCooldownTicks", 200, 0, 12000);
        AXE_BLOCK_COOLDOWN_TICKS = builder.defineInRange("blockCooldownTicks", 120, 0, 12000);
        AXE_STRENGTH_TICKS = builder.defineInRange("strengthTicks", 80, 1, 1200);
        AXE_PARRY_STUN_TICKS = builder.defineInRange("parryStunTicks", 80, 0, 1200);
        AXE_HIT_STUN_TICKS = builder.defineInRange("hitStunTicks", 40, 0, 1200);
        AXE_PARRY_RECOIL = builder.defineInRange("attackerRecoil", 2.0, 0.0, 8.0);
        AXE_HELD_REDUCTION = builder.defineInRange("heldDamageReduction", 0.9, 0.0, 1.0);
        AXE_HELD_SPEED = builder.defineInRange("heldSpeedMultiplier", 0.5, 0.0, 1.0);
        builder.pop();
        SPEC = builder.build();
    }

    private static boolean isResourceId(Object value) {
        return value instanceof String text && ResourceLocation.tryParse(text) != null;
    }

    private CombatConfig() {}
}
