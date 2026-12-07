package dev.combatprototype.gametest;

import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.DefenseProtection;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.playerrage.EmergencyHealth;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.PlayerDataStorage;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.apache.commons.io.FileUtils;

@GameTestHolder("combatprototype_15")
@PrefixGameTestTemplate(false)
public final class Ticket15HealthGameTests {
    private static final String ARENA = "stage_two_arena";
    private static final String TEMPLATE_NAMESPACE = "combatprototype_23a";
    private static final String BATCH = "ticket_15_health";
    private static final long BURST = 15;

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 20)
    public static void finalHealEventsAndPotionsUseOneLedger(GameTestHelper test) {
        ServerPlayer player = player(test);
        Consumer<LivingHealEvent> listener = event -> {
            if (event.getEntity() != player) return;
            if (event.getAmount() == 9) event.setCanceled(true);
            if (event.getAmount() == 8) event.setAmount(3);
        };
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, listener);
        try {
            EmergencyHealth.commit(player, BURST, true);
            player.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(4);
            player.setAbsorptionAmount(4);
            player.setHealth(19);
            player.heal(9);
            player.heal(8);
            MobEffects.HEAL.value().applyInstantenousEffect(null, null, player, 0, 0.5);
            MobEffects.HEAL.value().applyEffectTick(player, 0);
            near(test, player.getHealth(), 1, "Real locked health");
            EmergencyHealth.finish(player, BURST - 1, true);
            near(test, player.getHealth(), 1, "A stale generation must leave the current lock in place");
            EmergencyHealth.finish(player, BURST, true);
            near(test, player.getHealth(), 10, "Only the final amounts from valid treatment should settle");
            near(test, player.getAbsorptionAmount(), 4, "Treatment must preserve absorption");
            player.setHealth(6);
            EmergencyHealth.finish(player, BURST, true);
            near(test, player.getHealth(), 6, "The receipt settled twice");
            test.succeed();
        } finally {
            NeoForge.EVENT_BUS.unregister(listener);
            close(player);
        }
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 20)
    public static void regenerationTicksAndMaximumChangesAreAccounted(GameTestHelper test) {
        ServerPlayer player = player(test);
        int[] ticks = {0};
        Consumer<LivingHealEvent> listener = event -> {
            if (event.getEntity() == player) ticks[0]++;
        };
        NeoForge.EVENT_BUS.addListener(listener);
        try {
            EmergencyHealth.commit(player, BURST, true);
            var regeneration = new MobEffectInstance(MobEffects.REGENERATION, 100, 0);
            regeneration.tick(player, () -> {});
            test.assertTrue(ticks[0] == 1 && regeneration.getDuration() == 99, "Only the first real regeneration tick should post");
            player.getFoodData().setFoodLevel(1);
            player.heal(9);
            player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(7);
            player.doTick();
            player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(20);
            player.heal(2);
            EmergencyHealth.finish(player, BURST, true);
            near(test, player.getHealth(), 9, "Maximum decrease must discard the overflow even if the cap grows later");
            test.succeed();
        } finally {
            NeoForge.EVENT_BUS.unregister(listener);
            close(player);
        }
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 20)
    public static void naturalTreatmentUsesBothVanillaIntervalsAndStopsAtVirtualFull(GameTestHelper test) {
        ServerPlayer player = player(test);
        int[] treatments = {0};
        Consumer<LivingHealEvent> listener = event -> {
            if (event.getEntity() == player) treatments[0]++;
        };
        NeoForge.EVENT_BUS.addListener(listener);
        try {
            test.assertTrue(player.level().getGameRules().getBoolean(GameRules.RULE_NATURAL_REGENERATION),
                    "This arena requires vanilla natural regeneration");
            EmergencyHealth.commit(player, BURST, true);
            player.heal(18);
            FoodData fast = new FoodData();
            fast.setSaturation(6);
            tickFood(fast, player, 9);
            test.assertTrue(treatments[0] == 1, "Saturation healed early");
            tickFood(fast, player, 1);
            test.assertTrue(treatments[0] == 2, "Saturation did not heal at tick 10");
            tickFood(fast, player, 100);
            near(test, fast.getSaturationLevel(), 5, "Only one saturation charge should be consumed");
            near(test, fast.getExhaustionLevel(), 2, "Saturation kept adding exhaustion after virtual full HP");

            player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(21);
            FoodData slow = new FoodData();
            slow.setFoodLevel(18);
            slow.setSaturation(0);
            tickFood(slow, player, 79);
            test.assertTrue(treatments[0] == 2, "Hunger healed early");
            tickFood(slow, player, 1);
            test.assertTrue(treatments[0] == 3, "Hunger did not heal at tick 80");
            slow.setFoodLevel(20);
            tickFood(slow, player, 100);
            new MobEffectInstance(MobEffects.REGENERATION, 50).tick(player, () -> {});
            test.assertTrue(treatments[0] == 3, "A virtually full player kept posting periodic treatments");
            int expectedFood = player.level().getDifficulty() == Difficulty.PEACEFUL ? 20 : 19;
            test.assertTrue(slow.getFoodLevel() == expectedFood, "Hunger treatment consumed more than one charge");
            near(test, player.getHealth(), 1, "Periodic healing changed real HP during the lock");
            EmergencyHealth.finish(player, BURST, true);
            near(test, player.getHealth(), 21, "Periodic treatment did not settle to the current maximum");
            test.succeed();
        } finally {
            NeoForge.EVENT_BUS.unregister(listener);
            close(player);
        }
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 20)
    public static void pendingAndSettledSnapshotsRecoverThroughPlayerNbt(GameTestHelper test) throws IOException {
        ServerPlayer original = player(test);
        ServerPlayer recovered = sameProfilePlayer(test, original);
        ServerPlayer reloaded = sameProfilePlayer(test, original);
        ServerPlayer dead = sameProfilePlayer(test, original);
        ServerPlayer wrongOwner = player(test);
        Path saves = Files.createTempDirectory("combatprototype-ticket15-");
        try (var world = LevelStorageSource.createDefault(saves).createAccess("health")) {
            PlayerDataStorage playerData = world.createPlayerStorage();
            EmergencyHealth.commit(original, BURST, true);
            original.heal(8);
            playerData.save(original);
            EmergencyHealth.finish(original, BURST, false);
            CompoundTag pending = playerData.load(recovered)
                    .orElseThrow(() -> new GameTestAssertException("Pending player data was not loaded from disk")).copy();
            test.assertTrue(recovered.getUUID().equals(original.getUUID()), "A reload must use the saved player's GameProfile");
            near(test, recovered.getHealth(), 1, "Pending snapshot health");
            near(test, EmergencyHealth.remainingCooldown(recovered), 6000, "Deadline was not co-saved");
            EmergencyHealth.finish(recovered, BURST, true);
            near(test, recovered.getHealth(), 1, "Loading activated a live generation");
            recovered.setHealth(4);
            near(test, recovered.getHealth(), 4, "Loading rearmed the health lock");
            recovered.setHealth(1);
            login(recovered);
            near(test, recovered.getHealth(), 9, "Living authorized receipt did not recover at login");
            playerData.save(recovered);
            test.assertTrue(playerData.load(reloaded).isPresent(), "Settled player data was not loaded from disk");
            near(test, reloaded.getHealth(), 9, "Settled snapshot health");
            reloaded.setHealth(1);
            login(reloaded);
            login(reloaded);
            near(test, reloaded.getHealth(), 1, "A saved consumed receipt replayed");
            near(test, EmergencyHealth.remainingCooldown(reloaded), 6000, "Settlement changed the persisted cooldown");

            CompoundTag deadSnapshot = pending.copy();
            deadSnapshot.putFloat("Health", 0);
            dead.load(deadSnapshot);
            login(dead);
            near(test, dead.getHealth(), 0, "A dead snapshot was revived");
            dead.setHealth(1);
            login(dead);
            near(test, dead.getHealth(), 1, "A rejected dead receipt was left pending");

            wrongOwner.load(pending.copy());
            test.assertTrue(!wrongOwner.getUUID().equals(original.getUUID()), "A foreign GameProfile overrode the wrong UUID");
            login(wrongOwner);
            near(test, wrongOwner.getHealth(), 1, "A foreign owner receipt was accepted");
        } finally {
            try {
                FileUtils.deleteDirectory(saves.toFile());
            } finally {
                close(wrongOwner);
                dead.discard();
                reloaded.discard();
                recovered.discard();
                close(original);
            }
        }
        test.succeed();
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 20)
    public static void activeEmergencyLogoutThawsAndSettlesOnce(GameTestHelper test) {
        var target = test.spawnWithNoFreeWill(EntityType.ZOMBIE, 8, 1, 11);
        ServerPlayer player = player(test);
        try {
            player.setHealth(0);
            long generation = PerfectCounterattack.nextActionId();
            test.assertTrue(TimeStopManager.startEmergency(player, generation, true), "Lethal emergency did not start");
            var stop = TimeStopManager.snapshot(player);
            test.assertTrue(stop != null && EntityFreezeManager.hasSource(target, stop.source()),
                    "The emergency did not freeze the nearby target");
            var damage = player.damageSources().magic();
            test.assertTrue(DefenseProtection.immuneTo(player, damage), "The active emergency did not protect the player");
            player.heal(8);
            near(test, player.getHealth(), 1, "Treatment must remain pending before logout");

            EventHooks.firePlayerLoggedOut(player);
            test.assertTrue(!TimeStopManager.hasEmergencySession(player) && TimeStopManager.snapshot(player) == null,
                    "Logout left an active emergency");
            test.assertTrue(!EntityFreezeManager.hasSource(target, stop.source()), "Logout left the emergency's freeze source");
            test.assertTrue(!DefenseProtection.immuneTo(player, damage), "Logout left emergency damage protection");
            var rating = ServerRating.snapshot(player);
            test.assertTrue(rating.emergencyGeneration() == 0 && rating.effectiveRank() == RatingRank.NONE,
                    "Logout left emergency rating permissions");
            near(test, player.getHealth(), 9, "Logout did not settle treatment");
            near(test, EmergencyHealth.remainingCooldown(player), 6000, "Logout changed the independent cooldown");

            player.setHealth(1);
            EventHooks.firePlayerLoggedOut(player);
            login(player);
            near(test, player.getHealth(), 1, "Repeated logout or login replayed the settled treatment");
            player.heal(2);
            near(test, player.getHealth(), 3, "Logout left the health lock armed");
        } finally {
            close(player);
            target.discard();
        }
        test.succeed();
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 20)
    public static void nonlethalFinishAndDeathCloneKeepIndependentCooldown(GameTestHelper test) {
        ServerPlayer nonlethal = player(test);
        ServerPlayer original = player(test);
        ServerPlayer clone = player(test);
        try {
            nonlethal.setHealth(11);
            EmergencyHealth.commit(nonlethal, BURST, false);
            near(test, nonlethal.getHealth(), 11, "Nonlethal commit changed HP");
            nonlethal.heal(4);
            EmergencyHealth.finish(nonlethal, BURST, true);
            near(test, nonlethal.getHealth(), 15, "Nonlethal healing must proceed normally");
            near(test, EmergencyHealth.remainingCooldown(nonlethal), 6000, "Nonlethal cooldown");

            EmergencyHealth.commit(original, BURST, true);
            original.heal(7);
            clone.setUUID(original.getUUID());
            clone.setHealth(1);
            NeoForge.EVENT_BUS.post(new PlayerEvent.Clone(clone, original, true));
            login(clone);
            near(test, clone.getHealth(), 1, "Death Clone inherited pending treatment");
            near(test, EmergencyHealth.remainingCooldown(clone), 6000, "Death Clone dropped its cooldown");

            EmergencyHealth.commit(original, BURST + 1, true);
            original.heal(7);
            original.setHealth(0);
            EmergencyHealth.finish(original, BURST + 1, true);
            near(test, original.getHealth(), 0, "A bypass zero-HP write was prevented or subsequently revived");
            original.setHealth(1);
            login(original);
            near(test, original.getHealth(), 1, "A bypass zero-HP write left a stale receipt behind");
            test.succeed();
        } finally {
            close(clone);
            close(original);
            close(nonlethal);
        }
    }

    private static ServerPlayer player(GameTestHelper test) {
        ServerPlayer player = StageFiveEvasionGameTests.player(test);
        player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(20);
        player.setHealth(20);
        return player;
    }

    private static ServerPlayer sameProfilePlayer(GameTestHelper test, ServerPlayer original) {
        // Player.readAdditionalSaveData reapplies the authenticated GameProfile UUID after reading entity NBT.
        return new ServerPlayer(test.getLevel().getServer(), test.getLevel(), original.getGameProfile(),
                ClientInformation.createDefault());
    }

    private static void close(ServerPlayer player) {
        EmergencyHealth.finish(player, BURST, false);
        EmergencyHealth.finish(player, BURST + 1, false);
        StageFiveEvasionGameTests.cleanup(player);
    }

    private static void login(ServerPlayer player) {
        EmergencyHealth.login(new PlayerEvent.PlayerLoggedInEvent(player));
    }

    private static void tickFood(FoodData food, ServerPlayer player, int ticks) {
        for (int i = 0; i < ticks; i++) food.tick(player);
    }

    private static void near(GameTestHelper test, float actual, float expected, String detail) {
        StageEightPunchGameTests.near(test, actual, expected, detail);
    }

    private Ticket15HealthGameTests() {}
}
