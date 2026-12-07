package dev.combatprototype.gametest;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.defense.ParryClockSync;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.defense.ParryTimeline;
import dev.combatprototype.network.ParryInputPayload;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/**
 * Explicitly enabled developer harness for the isolated client test world. The input really crosses
 * the client codec/connection; only its server handler is delayed. This is not a TCP latency test.
 * Nothing is registered or intercepted without -Dcombatprototype.clientValidation=true.
 */
@EventBusSubscriber(modid = CombatMod.ID)
public final class StageSixClientValidation {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<UUID, Trial> TRIALS = new HashMap<>();

    private static final class Trial {
        final ServerPlayer player;
        final ResourceKey<Level> dimension;
        final int delay, hitAge;
        final long expires;
        ParryInputPayload press, cancel;
        long queuedAt, hitAt;
        float healthBeforeHit, healthAfterHit, absorptionAfterHit;
        boolean hit;
        Trial(ServerPlayer player, int delay, int hitAge) {
            this.player = player;
            dimension = player.level().dimension();
            this.delay = delay;
            this.hitAge = hitAge;
            expires = ParryManager.clock(player) + 100;
        }
    }

    private static boolean enabled() { return Boolean.getBoolean("combatprototype.clientValidation"); }

    @SubscribeEvent public static void commands(RegisterCommandsEvent event) {
        if (!enabled()) return;
        event.getDispatcher().register(Commands.literal("combatvalidate")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("status").executes(context -> status(context.getSource())))
                .then(Commands.literal("arm")
                        .then(Commands.argument("delayTicks", IntegerArgumentType.integer(1, 40))
                                .then(Commands.argument("hitAge", IntegerArgumentType.integer(0, 20))
                                        .executes(context -> arm(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "delayTicks"),
                                                IntegerArgumentType.getInteger(context, "hitAge")))))));
    }

    private static int status(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        String result = "clockReady=" + ParryClockSync.ready(player) + " state=" + ParryManager.timeline(player).state()
                + " trial=" + TRIALS.containsKey(player.getUUID());
        LOGGER.info("[CombatValidation] status {}", result);
        source.sendSuccess(() -> Component.literal(result), false);
        return 1;
    }

    private static boolean canArm(ServerPlayer player) {
        return player.server.getPlayerList().getPlayer(player.getUUID()) == player
                && player.isAlive() && !player.isRemoved() && player.getHealth() > 8
                && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                && ParryManager.eligibleForParry(player) && ParryClockSync.ready(player)
                && ParryManager.timeline(player).state() == ParryTimeline.State.IDLE;
    }

    private static int arm(CommandSourceStack source, int delay, int hitAge) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        if (hitAge >= delay || TRIALS.containsKey(player.getUUID()) || !canArm(player)) {
            source.sendFailure(Component.literal("Not armed: need hitAge < delay, survival, health > 8, empty hand/sword, ready clock, idle parry and no existing trial."));
            return 0;
        }
        TRIALS.put(player.getUUID(), new Trial(player, delay, hitAge));
        LOGGER.info("[CombatValidation] armed handlerDelay={} hitAge={} clockReady=true", delay, hitAge);
        source.sendSuccess(() -> Component.literal("Armed for 100 server ticks. Close chat and press the parry key once; this test causes 5 magic damage before delivering that actual input."), false);
        return 1;
    }

    /** True means this opt-in trial owns the packet; the normal handler must not run it again. */
    public static boolean deferInput(ServerPlayer player, ParryInputPayload payload) {
        if (!enabled()) return false;
        Trial trial = TRIALS.get(player.getUUID());
        if (trial == null || trial.player != player) return false;
        if (trial.press != null) {
            if (payload.action() == ParryInputPayload.CANCEL && payload.token() == trial.press.token()) {
                trial.cancel = payload; // One focus/window cancellation, kept behind its queued press.
                return true;
            }
            if (payload.action() == ParryInputPayload.PRESS && payload.token() == trial.press.token()) return true;
            if (payload.action() == ParryInputPayload.PRESS) fail(trial, "another_press_before_delivery");
            return false;
        }
        if (payload.action() != ParryInputPayload.PRESS) return false;
        long now = ParryManager.clock(player);
        if (now > trial.expires || !canArm(player)) { fail(trial, "eligibility_changed_before_press"); return false; }
        if (ParryClockSync.map(player, payload.clockEpoch(), payload.clientGameTick(), now,
                CombatConfig.PARRY_MAX_LATE_TICKS.get(), CombatConfig.PARRY_FUTURE_TOLERANCE.get()).isEmpty()) {
            fail(trial, "invalid_actual_input_clock");
            return false;
        }
        trial.press = payload;
        trial.queuedAt = now;
        LOGGER.info("[CombatValidation] queued actual_client_input=true handlerDelay={} hitAge={}", trial.delay, trial.hitAge);
        if (trial.hitAge == 0) hit(trial, now);
        return true;
    }

    private static void hit(Trial trial, long now) {
        trial.hit = true;
        trial.hitAt = now;
        trial.healthBeforeHit = trial.player.getHealth();
        trial.player.invulnerableTime = 0;
        trial.player.hurt(trial.player.damageSources().magic(), 5);
        trial.healthAfterHit = trial.player.getHealth();
        trial.absorptionAfterHit = trial.player.getAbsorptionAmount();
        LOGGER.info("[CombatValidation] actual_hit healthBefore={} healthAfter={} absorptionAfter={} queuedAge={}",
                trial.healthBeforeHit, trial.healthAfterHit, trial.absorptionAfterHit, now - trial.queuedAt);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public static void tick(ServerTickEvent.Post event) {
        if (!enabled() || TRIALS.isEmpty()) return;
        long now = event.getServer().overworld().getGameTime();
        for (Trial trial : new ArrayList<>(TRIALS.values())) {
            ServerPlayer player = trial.player;
            if (!player.isAlive() || player.isRemoved() || player.level().dimension() != trial.dimension
                    || player.server.getPlayerList().getPlayer(player.getUUID()) != player) {
                fail(trial, "player_lifecycle_changed"); continue;
            }
            if (trial.press == null) {
                if (now > trial.expires) fail(trial, "armed_timeout");
                continue;
            }
            if (!trial.hit && now - trial.queuedAt >= trial.hitAge) hit(trial, now);
            if (TRIALS.get(player.getUUID()) == trial && now - trial.queuedAt >= trial.delay) deliver(trial, now);
        }
    }

    private static ParryOutcome expected(long age) {
        int first = CombatConfig.PARRY_TIME_STOP_LAST_TICK.get(), second = CombatConfig.PARRY_PHASE_LAST_TICK.get();
        int last = CombatConfig.PARRY_WINDOW_LAST_TICK.get();
        if (first >= second || second >= last) { first = 2; second = 13; last = 30; }
        return age < 0 || age > last ? null : age <= first ? ParryOutcome.TIME_STOP : age <= second ? ParryOutcome.PHASE : ParryOutcome.DODGE;
    }

    private static void deliver(Trial trial, long now) {
        ServerPlayer player = trial.player;
        TRIALS.remove(player.getUUID(), trial);
        var mapped = ParryClockSync.map(player, trial.press.clockEpoch(), trial.press.clientGameTick(), now,
                CombatConfig.PARRY_MAX_LATE_TICKS.get(), CombatConfig.PARRY_FUTURE_TOLERANCE.get());
        double loss = (double) trial.healthBeforeHit - trial.healthAfterHit;
        float healthBeforeDelivery = player.getHealth();
        double expectedHealth = Math.min(player.getMaxHealth(), healthBeforeDelivery + loss);
        ParryOutcome expected = mapped.isPresent() ? expected(trial.hitAt - mapped.getAsLong()) : null;
        ParryManager.handle(player, trial.press);
        var timeline = ParryManager.timeline(player);
        boolean pass = trial.hit && loss > 0 && player.isAlive() && expected != null
                && Math.abs(player.getHealth() - expectedHealth) < 1.0E-3
                && Math.abs(player.getAbsorptionAmount() - trial.absorptionAfterHit) < 1.0E-3
                && timeline.state() == ParryTimeline.State.ACTIVE && timeline.activeOutcome() == expected;
        LOGGER.info("[CombatValidation] client_queue {} actual_client_input=true emulated_handler_delay=true delayTicks={} impactAge={} ordinaryLoss={} healthBeforeDelivery={} healthAfterDelivery={} absorptionAfter={} state={} outcome={} expected={} clockReady={}",
                pass ? "PASS" : "FAIL", now - trial.queuedAt,
                mapped.isPresent() ? trial.hitAt - mapped.getAsLong() : -1,
                loss, healthBeforeDelivery, player.getHealth(), player.getAbsorptionAmount(), timeline.state(), timeline.activeOutcome(), expected, ParryClockSync.ready(player));
        player.sendSystemMessage(Component.literal("Combat validation " + (pass ? "PASS" : "FAIL") + ": queued actual client input, " + (now - trial.queuedAt) + " server ticks, " + timeline.activeOutcome()));
        if (trial.cancel != null) ParryManager.handle(player, trial.cancel);
    }

    private static void fail(Trial trial, String reason) {
        if (TRIALS.remove(trial.player.getUUID(), trial)) LOGGER.info("[CombatValidation] client_queue FAIL reason={}", reason);
    }

    private static void clear(ServerPlayer player) {
        Trial trial = TRIALS.get(player.getUUID());
        if (trial != null && trial.player == player) fail(trial, "lifecycle_clear");
    }
    @SubscribeEvent public static void death(LivingDeathEvent event) { if (event.getEntity() instanceof ServerPlayer player) clear(player); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) { if (event.getEntity() instanceof ServerPlayer player) clear(player); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) { if (event.getEntity() instanceof ServerPlayer player) clear(player); }
    @SubscribeEvent public static void clone(PlayerEvent.Clone event) { if (event.getOriginal() instanceof ServerPlayer player) clear(player); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) { TRIALS.clear(); }
    private StageSixClientValidation() {}
}
