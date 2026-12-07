package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.defense.DefenseProtection;
import dev.combatprototype.defense.BuiltinDefenseEffects;
import dev.combatprototype.defense.ParryEffects;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.defense.MicroDodgeManager;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryClockSync;
import dev.combatprototype.defense.ParryEligibilityHistory;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.ParryTimeline;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.network.ParryStatePayload;
import dev.combatprototype.network.ParryClockReplyPayload;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/** Real packet handlers, player teleport, hurt and collision. Only the transport is stubbed by the fixture. */
@GameTestHolder(CombatMod.ID) @PrefixGameTestTemplate(false)
public final class MicroDodgeGameTests {
    private static final String ARENA = "stage_two_arena";
    private static void cooldown(StageEightPunchGameTests.Fixture f) {
        long now = ParryManager.clock(f.player);
        var timeline = ParryManager.timeline(f.player);
        timeline.pressAt(1, now - 31, now); timeline.advance(now);
        f.h.assertTrue(timeline.state() == ParryTimeline.State.COOLDOWN && timeline.cooldownRemaining(now) == 20,
                "Fixture did not enter the real failed-parry cooldown");
    }
    private static void press(StageEightPunchGameTests.Fixture f, long token, float forward, float left) {
        ParryManager.handle(f.player, new ParryInputPayload(token, ParryInputPayload.COOLDOWN_PRESS,
                ParryManager.clock(f.player), 0, forward, left));
    }
    private static void near(GameTestHelper h, double actual, double expected, String message) {
        StageEightPunchGameTests.near(h, actual, expected, message);
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void forwardBackwardStrafeAndDiagonalShareOneBlockMaximumWithoutTargets(GameTestHelper h) {
        try (var f = new StageEightPunchGameTests.Fixture(h)) {
            cooldown(f); long token = 2;
            double[][] cases = {{1,0,0,0,1}, {-1,0,0,0,-1}, {0,1,0,1,0}, {0,-1,0,-1,0},
                    {1,0,90,-1,0}, {1,0,180,0,-1}, {1,1,0,Math.sqrt(.5),Math.sqrt(.5)}};
            for (double[] c : cases) {
                MicroDodgeManager.clear(f.player); f.player.moveTo(f.at.x, f.at.y, f.at.z, (float)c[2], 85);
                press(f, token++, (float)c[0], (float)c[1]);
                near(h, f.player.getX()-f.at.x, c[3], "Wrong local horizontal direction");
                near(h, f.player.getZ()-f.at.z, c[4], "Wrong local forward direction");
                near(h, f.player.getY(), f.at.y, "Pitch changed height");
                near(h, f.player.getXRot(), 85, "Camera pitch changed");
                h.assertTrue(MicroDodgeManager.protectionRemaining(f.player)==2 && MicroDodgeManager.cooldownRemaining(f.player)==40,
                        "Successful move has wrong independent deadlines");
            }
            h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void normalAvailableParryOwnsUseInsteadOfMicroDodge(GameTestHelper h) {
        try (var f = new StageEightPunchGameTests.Fixture(h)) {
            ParryManager.handle(f.player,new ParryInputPayload(1,ParryInputPayload.PRESS,ParryManager.clock(f.player),0,1,0));
            near(h,f.player.position().distanceTo(f.at),0,"Available parry moved the player");
            h.assertTrue(ParryManager.timeline(f.player).state()==ParryTimeline.State.WINDOW
                    && MicroDodgeManager.cooldownRemaining(f.player)==0,"Micro replaced available parry");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void noDirectionOrMalformedRequestConsumesNoIndependentCooldown(GameTestHelper h) {
        try (var f = new StageEightPunchGameTests.Fixture(h)) {
            cooldown(f); press(f,2,0,0); press(f,3,Float.NaN,0); press(f,4,2,0);
            near(h,f.player.position().distanceTo(f.at),0,"Invalid/no input moved");
            h.assertTrue(MicroDodgeManager.cooldownRemaining(f.player)==0 && MicroDodgeManager.protectionRemaining(f.player)==0,
                    "No safe move granted immunity/cooldown");
            press(f,5,1,0);near(h,f.player.getZ()-f.at.z,1,"Invalid inputs spent cooldown");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void wallClipsTheActualPlayerBoxAndZeroSpaceGivesNoProtection(GameTestHelper h) {
        try (var f = new StageEightPunchGameTests.Fixture(h)) {
            cooldown(f);
            for(int y=1;y<=3;y++)h.setBlock(new BlockPos(8,y,4),Blocks.STONE);
            press(f,2,1,0);double moved=f.player.getZ()-f.at.z;
            h.assertTrue(moved>0 && moved<.21 && h.getLevel().noCollision(f.player,f.player.getBoundingBox()),"Wall sweep failed");
            MicroDodgeManager.clear(f.player);press(f,3,1,0);
            h.assertTrue(MicroDodgeManager.protectionRemaining(f.player)==0 && MicroDodgeManager.cooldownRemaining(f.player)==0,
                    "Blocked stationary input granted immunity");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void solidBoatClipsMovementInsteadOfPassingThroughIt(GameTestHelper h) {
        try(var f=new StageEightPunchGameTests.Fixture(h)) {
            cooldown(f);Boat boat=new Boat(EntityType.BOAT,h.getLevel());boat.setPos(f.at.add(0,0,1));h.getLevel().addFreshEntity(boat);
            try{press(f,2,1,0);h.assertTrue(f.player.getZ()<f.at.z+.5
                    && f.player.getBoundingBox().maxZ<=boat.getBoundingBox().minZ,"Solid entity was ignored");h.succeed();}
            finally{boat.discard();}
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void v0138CrossesOnlyNearestSweptBodyAndUsesItsFarEdge(GameTestHelper h) {
        try (var f = new StageEightPunchGameTests.Fixture(h)) {
            cooldown(f);
            var offAxis = f.mob(.85, 0, 1);
            var first = f.mob(0, 0, 2);
            var behind = f.mob(0, 0, 4.2);
            first.setYRot(90);
            double wanted = first.getBoundingBox().maxZ + 1;
            press(f, 2, 1, 0);
            near(h, f.player.getZ(), wanted, "Landing was not one block beyond the swept target's far edge");
            h.assertTrue(StunManager.remainingTicks(first)==10 && StunManager.remainingTicks(behind)==0
                    && StunManager.remainingTicks(offAxis)==0, "Stun hit the wrong body or more than one");
            MicroDodgeManager.clear(f.player);
            first.discard();
            var turned = f.mob(0, 0, 2);
            f.player.setPos(f.at); turned.setYRot(-90);
            press(f, 3, 1, 0);
            near(h, f.player.getZ(), wanted, "Turning the target changed the landing");
            h.succeed();
        }
    }
    @GameTest(template=ARENA, timeoutTicks=135)
    public static void passCooldownIsPerPairAndBlockedAttemptsDoNotRefreshIt(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        f.cooldown(); // The shared defensive cooldown must outlast all four legal dodge inputs.
        var first = f.mob(0, 0, 1);
        var behind = f.mob(0, 0, 3);
        var side = f.mob(2, 0, 0);
        press(f, 101, 1, 0);
        h.assertTrue(f.player.getBoundingBox().minZ > first.getBoundingBox().maxZ
                        && StunManager.remainingTicks(first) == 10, "First crossing failed");

        try (var other = new StageEightPunchGameTests.Fixture(h)) {
            other.cooldown();
            press(other, 101, 1, 0);
            h.assertTrue(other.player.getBoundingBox().minZ > first.getBoundingBox().maxZ,
                    "Another player's pass was incorrectly on cooldown");
        }
        h.runAfterDelay(40, () -> {
            f.player.setPos(f.at);
            press(f, 102, 0, 1);
            h.assertTrue(f.player.getBoundingBox().minX > side.getBoundingBox().maxX
                            && StunManager.remainingTicks(side) == 10, "Different target shared the first deadline");
        });
        h.runAfterDelay(80, () -> {
            f.player.setPos(f.at);
            press(f, 103, 1, 0);
            h.assertTrue(f.player.getZ() > f.at.z && f.player.getBoundingBox().maxZ <= first.getBoundingBox().minZ
                            && MicroDodgeManager.protectionRemaining(f.player) == 2
                            && StunManager.remainingTicks(first) == 0 && StunManager.remainingTicks(behind) == 0,
                    "Cooldown target did not stop a normal step on its near side");
        });
        h.runAfterDelay(120, () -> {
            try {
                f.player.setPos(f.at);
                press(f, 104, 1, 0);
                h.assertTrue(f.player.getBoundingBox().minZ > first.getBoundingBox().maxZ
                                && StunManager.remainingTicks(first) == 10, "Pass did not reopen at tick 120");
                h.succeed();
            } finally {
                f.close();
            }
        });
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void v0138WallAfterContactClipsLandingAndOverlapPreventsTwoPasses(GameTestHelper h) {
        try (var f = new StageEightPunchGameTests.Fixture(h)) {
            cooldown(f);
            var first = f.mob(0, 0, 2);
            var overlapping = f.mob(0, 0, 2);
            press(f, 2, 1, 0);
            near(h, f.player.getZ()-f.at.z, 1, "Overlapping bodies did not force the ordinary safe step");
            h.assertTrue(StunManager.remainingTicks(first)==0 && StunManager.remainingTicks(overlapping)==0,
                    "An obstructed pass still stunned a body");
            overlapping.discard();
            MicroDodgeManager.clear(f.player); f.player.setPos(f.at);
            for (int y = 1; y <= 3; y++) h.setBlock(new BlockPos(8, y, 7), Blocks.STONE);
            press(f, 3, 1, 0);
            h.assertTrue(f.player.getBoundingBox().minZ > first.getBoundingBox().maxZ
                    && f.player.getZ() < first.getBoundingBox().maxZ + 1
                    && h.getLevel().noCollision(f.player, f.player.getBoundingBox())
                    && StunManager.remainingTicks(first)==10, "Wall did not clip a completed pass safely");
            h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void airborneDodgeKeepsVelocityFallDistanceAndDoesNotImmunizeFall(GameTestHelper h) {
        try(var f=new StageEightPunchGameTests.Fixture(h)) {
            cooldown(f);f.player.setPos(f.at.add(0,2,0));f.player.setOnGround(false);f.player.fallDistance=9;
            Vec3 velocity=new Vec3(.2,-.7,.3);f.player.setDeltaMovement(velocity);
            f.player.addEffect(new MobEffectInstance(MobEffects.POISON,100));press(f,2,1,0);
            near(h,f.player.getY(),f.at.y+2,"Air dodge changed height");near(h,f.player.fallDistance,9,"Fall distance reset");
            near(h,f.player.getDeltaMovement().distanceTo(velocity),0,"External velocity reset");
            h.assertTrue(f.player.hasEffect(MobEffects.POISON),"Micro dodge cleansed a harmful effect");
            h.assertTrue(!DefenseProtection.immuneTo(f.player,f.player.damageSources().fall())
                    && !DefenseProtection.immuneTo(f.player,f.player.damageSources().stalagmite())
                    && !DefenseProtection.immuneTo(f.player,f.player.damageSources().fellOutOfWorld()),"Fall/void protection added");
            float health=f.player.getHealth();f.player.hurt(f.player.damageSources().fall(),5);
            near(h,health-f.player.getHealth(),5,"Actual fall damage was blocked");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void twoTickProtectionExpiresWithoutVanillaHurtFrameTail(GameTestHelper h) {
        var f=new StageEightPunchGameTests.Fixture(h);cooldown(f);press(f,2,1,0);float health=f.player.getHealth();
        h.assertTrue(!f.player.hurt(f.player.damageSources().magic(),5) && f.player.invulnerableTime==0,"Protected hurt installed vanilla frames");
        h.runAfterDelay(1,()->h.assertTrue(!f.player.hurt(f.player.damageSources().magic(),5)
                && MicroDodgeManager.protectionRemaining(f.player)==1,"Protection ended before two ticks"));
        h.runAfterDelay(2,()->{try{h.assertTrue(MicroDodgeManager.protectionRemaining(f.player)==0,"Protection outlived two ticks");
            f.player.hurt(f.player.damageSources().magic(),5);near(h,health-f.player.getHealth(),5,"Native tail blocked the next actual hit");
            h.assertTrue(MicroDodgeManager.cooldownRemaining(f.player)==38,"Cooldown did not start at activation");h.succeed();}finally{f.close();}});
    }
    @GameTest(template=ARENA,timeoutTicks=55)
    public static void duplicateAndRapidFreshPacketsNeverRefreshProtectionOrShortenCooldown(GameTestHelper h) {
        var f=new StageEightPunchGameTests.Fixture(h);f.cooldown();press(f,101,1,0);Vec3 after=f.player.position();
        press(f,101,1,0);press(f,102,1,0);near(h,f.player.position().distanceTo(after),0,"Repeated packet moved again");
        h.runAfterDelay(2,()->{press(f,103,1,0);h.assertTrue(MicroDodgeManager.protectionRemaining(f.player)==0
                && MicroDodgeManager.cooldownRemaining(f.player)==38,"Rapid click refreshed protection");});
        h.runAfterDelay(39,()->{press(f,104,1,0);near(h,f.player.position().distanceTo(after),0,"Cooldown ended early");});
        h.runAfterDelay(40,()->{try{press(f,105,1,0);near(h,f.player.position().distanceTo(after),1,"Fresh edge at forty ticks refused");
            h.assertTrue(ParryManager.timeline(f.player).cooldownRemaining(ParryManager.clock(f.player))==210,"Shared cooldown changed");
            h.succeed();}finally{f.close();}});
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void perfectDodgeClearsOnlyParryAndInFlightCooldownEdgeCannotOpenNewWindow(GameTestHelper h) {
        try(var f=new StageEightPunchGameTests.Fixture(h)) {
            cooldown(f);press(f,2,1,0);Vec3 after=f.player.position();
            var attacker = f.mob(2, 0, -2);
            h.assertTrue(!f.player.hurt(f.player.damageSources().mobAttack(attacker), 5), "Micro protection lost");
            h.assertTrue(dev.combatprototype.defense.PerfectDodgeManager.cooldownRemaining(f.player) == 400,
                    "Perfect dodge did not start its independent cooldown");
            press(f,3,1,0);
            h.assertTrue(ParryManager.timeline(f.player).state()==ParryTimeline.State.IDLE
                    && MicroDodgeManager.cooldownRemaining(f.player)==40,"Clear reset micro or reused cooldown edge");
            ParryManager.handle(f.player,new ParryInputPayload(3,ParryInputPayload.PRESS,ParryManager.clock(f.player)));
            h.assertTrue(ParryManager.timeline(f.player).state()==ParryTimeline.State.IDLE,"Same edge replay opened parry");
            ParryManager.handle(f.player,new ParryInputPayload(4,ParryInputPayload.PRESS,ParryManager.clock(f.player)));
            h.assertTrue(ParryManager.timeline(f.player).state()==ParryTimeline.State.WINDOW,"A genuinely fresh edge cannot open parry");
            near(h,f.player.position().distanceTo(after),0,"Perfect dodge gave another move");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void microDodgeInterruptsChargeAndReleaseCannotExecuteIt(GameTestHelper h) {
        try(var f=new StageEightPunchGameTests.Fixture(h)) {
            cooldown(f);ChargeManager.handle(f.player,new ChargeInputPayload(90,ChargeInputPayload.START,-1));
            h.assertTrue(ChargeManager.isCharging(f.player),"Charge fixture failed");press(f,2,1,0);
            h.assertTrue(!ChargeManager.isCharging(f.player) && MicroDodgeManager.protectionRemaining(f.player)==2,"Charge persisted through dodge");
            ChargeManager.handle(f.player,new ChargeInputPayload(90,ChargeInputPayload.RELEASE,-1));
            h.assertTrue(!ChargeManager.isCharging(f.player),"Release resurrected canceled charge");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void unsupportedMainHandItemsDoNotTriggerMicroDodge(GameTestHelper h) {
        try(var f=new StageEightPunchGameTests.Fixture(h)) {
            cooldown(f);long token=2;
            for(var item:new net.minecraft.world.item.Item[]{Items.CROSSBOW,Items.SHIELD,Items.APPLE}){
                f.player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(item));press(f,token++,1,0);
                near(h,f.player.position().distanceTo(f.at),0,"Other main-hand item moved");
                h.assertTrue(MicroDodgeManager.cooldownRemaining(f.player)==0,"Other item consumed cooldown");
            }
            f.player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.IRON_SWORD));press(f,token,1,0);
            near(h,f.player.position().distanceTo(f.at),1,"Sword could not dodge");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void activeTimeStopCancelConsumesThePressBeforeMicroRoute(GameTestHelper h) {
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            ResourceLocation provider=registerEffects(f);
            try{
                ParryManager.handle(f.player,new ParryInputPayload(1,ParryInputPayload.PRESS,ParryManager.clock(f.player)));
                f.player.hurt(f.player.damageSources().magic(),5);
                h.assertTrue(TimeStopManager.isOwnerActive(f.player),"Real time stop did not start");Vec3 before=f.player.position();
                press(f,2,1,0);
                h.assertTrue(!TimeStopManager.isOwnerActive(f.player) && MicroDodgeManager.cooldownRemaining(f.player)==0,
                        "Cancel also triggered micro");near(h,f.player.position().distanceTo(before),0,"Cancel moved");
                press(f,3,1,0);near(h,f.player.position().distanceTo(before),1,"Next fresh cooldown edge did not move");h.succeed();
            }finally{ParryEffects.unregister(provider);}
        }
    }
    private static ResourceLocation registerEffects(StageEightPunchGameTests.Fixture f) {
        var id=ResourceLocation.fromNamespaceAndPath(CombatMod.ID,"test/micro/"+f.player.getUUID());
        ParryEffects.register(id,new ParryEffects.Provider(){
            @Override public boolean supports(net.minecraft.server.level.ServerPlayer player,ParryOutcome outcome){return player==f.player;}
            @Override public ParryEffects.RunningEffect start(net.minecraft.server.level.ServerPlayer player,ParryOutcome outcome){return BuiltinDefenseEffects.activate(player,outcome);}
        });
        return id;
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void phaseCancelAlsoConsumesThePressBeforeMicroRoute(GameTestHelper h) {
        var f=new StageEightPunchGameTests.Fixture(h);var provider=registerEffects(f);
        ParryManager.handle(f.player,new ParryInputPayload(1,ParryInputPayload.PRESS,ParryManager.clock(f.player)));
        h.runAfterDelay(3,()->{try{
            f.player.hurt(f.player.damageSources().magic(),5);h.assertTrue(EvasiveEffects.isPhased(f.player),"Real phase did not start");
            press(f,2,1,0);h.assertTrue(!EvasiveEffects.isPhased(f.player)
                    && MicroDodgeManager.cooldownRemaining(f.player)==0,"Phase cancel also granted micro");
            near(h,f.player.position().distanceTo(f.at),0,"Phase cancel moved player");
            press(f,3,1,0);near(h,f.player.position().distanceTo(f.at),1,"Fresh edge after phase cancel failed");h.succeed();
        }finally{ParryEffects.unregister(provider);f.close();}});
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void logoutAndDimensionEventsClearOnlyTheCorrectTemporaryPlayerState(GameTestHelper h) {
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            cooldown(f);press(f,2,1,0);NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(f.player));
            h.assertTrue(MicroDodgeManager.cooldownRemaining(f.player)==0 && MicroDodgeManager.protectionRemaining(f.player)==0,
                    "Logout left micro state");
            cooldown(f);press(f,2,1,0);NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerChangedDimensionEvent(f.player,Level.OVERWORLD,Level.NETHER));
            h.assertTrue(MicroDodgeManager.cooldownRemaining(f.player)==0 && MicroDodgeManager.protectionRemaining(f.player)==0,
                    "Dimension event left micro state");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void externalTeleportCancelsProtectionWhileRetainingIndependentCooldown(GameTestHelper h) {
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            cooldown(f);press(f,2,1,0);
            NeoForge.EVENT_BUS.post(new EntityTeleportEvent(f.player,f.player.getX()+1,f.player.getY(),f.player.getZ()));
            h.assertTrue(MicroDodgeManager.protectionRemaining(f.player)==0 && MicroDodgeManager.cooldownRemaining(f.player)==40,
                    "External teleport leaked protection or reset independent cooldown");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void waterDoesNotBlockAndHalfSlabStillStopsTheSweptFeet(GameTestHelper h) {
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            cooldown(f);h.setBlock(new BlockPos(8,1,3),Blocks.WATER);h.setBlock(new BlockPos(8,1,4),Blocks.WATER);
            press(f,2,1,0);near(h,f.player.getZ()-f.at.z,1,"Water was treated as a solid wall");
            MicroDodgeManager.clear(f.player);f.player.setPos(f.at);
            h.setBlock(new BlockPos(8,1,4),Blocks.STONE_SLAB);press(f,3,1,0);
            h.assertTrue(f.player.getZ()-f.at.z<.21 && h.getLevel().noCollision(f.player,f.player.getBoundingBox()),
                    "Micro dodge stepped or tunneled through slab");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=80)
    public static void measuredOldTimestampIsConsumedAndCannotGrantFreshImmunity(GameTestHelper h) {
        var f=new StageEightPunchGameTests.Fixture(h);f.cooldown();
        h.runAfterDelay(1,()->{
            ParryEligibilityHistory.observe(f.player);var probe=ParryClockSync.probe(f.player);
            h.assertTrue(ParryClockSync.reply(f.player,new ParryClockReplyPayload(probe.epoch(),probe.nonce(),probe.serverTick())),"Clock handshake failed");
            // The existing maximumLateInputTicks defaults to 40; 21 ticks is valid, not stale.
            h.runAfterDelay(CombatConfig.PARRY_MAX_LATE_TICKS.get()+1,()->{try{
                Vec3 before=f.player.position();
                ParryManager.handle(f.player,new ParryInputPayload(101,ParryInputPayload.COOLDOWN_PRESS,probe.serverTick(),probe.epoch(),1,0));
                h.assertTrue(MicroDodgeManager.protectionRemaining(f.player)==0,"Stale measured input granted immunity");
                var fresh=ParryClockSync.probe(f.player);ParryClockSync.reply(f.player,new ParryClockReplyPayload(fresh.epoch(),fresh.nonce(),fresh.serverTick()));
                ParryEligibilityHistory.observe(f.player);
                ParryManager.handle(f.player,new ParryInputPayload(101,ParryInputPayload.COOLDOWN_PRESS,fresh.serverTick(),fresh.epoch(),1,0));
                near(h,f.player.position().distanceTo(before),0,"Rejected token replayed after calibration");
                ParryManager.handle(f.player,new ParryInputPayload(102,ParryInputPayload.COOLDOWN_PRESS,fresh.serverTick(),fresh.epoch(),1,0));
                near(h,f.player.position().distanceTo(before),1,"Fresh measured input failed after stale packet");h.succeed();
            }finally{f.close();}});
        });
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void actualTeleportPacketPreservesMotionAndFeedbackKeepsBothCooldownsSeparate(GameTestHelper h) {
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            cooldown(f);
            var positions=new java.util.ArrayList<net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket>();
            var states=new java.util.ArrayList<ParryStatePayload>();
            new net.minecraft.server.network.ServerGamePacketListenerImpl(h.getLevel().getServer(),
                    new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND),f.player,
                    net.minecraft.server.network.CommonListenerCookie.createInitial(f.player.getGameProfile(),false)) {
                private void record(net.minecraft.network.protocol.Packet<?> packet){
                    if(packet instanceof net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket move)positions.add(move);
                    if(packet instanceof net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket custom
                            && custom.payload() instanceof ParryStatePayload state)states.add(state);
                }
                @Override public void send(net.minecraft.network.protocol.Packet<?> packet){record(packet);}
                @Override public void send(net.minecraft.network.protocol.Packet<?> packet,net.minecraft.network.PacketSendListener listener){record(packet);}
            };
            press(f,2,1,0);
            h.assertTrue(positions.size()==1,"Missing/duplicate real position correction");
            h.assertTrue(positions.getFirst().getRelativeArguments().containsAll(java.util.Set.of(
                    net.minecraft.world.entity.RelativeMovement.X,net.minecraft.world.entity.RelativeMovement.Y,
                    net.minecraft.world.entity.RelativeMovement.Z)),"Position packet would clear client falling/external motion");
            near(h,positions.getFirst().getZ(),1,"Relative packet lost the actual movement");
            h.assertTrue(!states.isEmpty(),"No authoritative shared-state feedback sent");
            var state=states.getLast();h.assertTrue(state.remainingTicks()==20 && state.microCooldownTicks()==40
                    && state.microProtectionTicks()==2,"Shared feedback combined or omitted cooldowns");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void wrongConnectionEpochIsConsumedWithoutMovementOrProtection(GameTestHelper h) {
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            cooldown(f);ParryManager.handle(f.player,new ParryInputPayload(2,ParryInputPayload.COOLDOWN_PRESS,
                    ParryManager.clock(f.player),Long.MAX_VALUE,1,0));
            press(f,2,1,0);near(h,f.player.position().distanceTo(f.at),0,"Rejected epoch could replay");
            h.assertTrue(MicroDodgeManager.protectionRemaining(f.player)==0,"Wrong epoch granted immunity");press(f,3,1,0);
            near(h,f.player.position().distanceTo(f.at),1,"Valid fresh request failed");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void newInputAndFeedbackCodecsRetainDirectionAndIndependentDeadlines(GameTestHelper h) {
        RegistryFriendlyByteBuf buf=new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess());
        try{
            var input=new ParryInputPayload(55,ParryInputPayload.COOLDOWN_PRESS,99,123,1,-1);
            ParryInputPayload.CODEC.encode(buf,input);h.assertTrue(input.equals(ParryInputPayload.CODEC.decode(buf)),"Input codec lost movement/route");
            var state=new ParryStatePayload(55,h.getLevel().dimension().location(),ParryStatePayload.COOLDOWN,ParryStatePayload.NONE,20,10,2);
            ParryStatePayload.CODEC.encode(buf,state);h.assertTrue(state.equals(ParryStatePayload.CODEC.decode(buf)),"Feedback codec lost independent times");h.succeed();
        }finally{buf.release();}
    }
    private MicroDodgeGameTests() {}
}
