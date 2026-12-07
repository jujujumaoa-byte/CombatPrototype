package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.ChargedAttackReleasedEvent;
import dev.combatprototype.attack.KnockbackWallCollision;
import dev.combatprototype.attack.PunchHandler;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.state.ChargeKind;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.animal.Wolf;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID) @PrefixGameTestTemplate(false)
public final class StageEightPunchGameTests {
    private static final String ARENA = "stage_two_arena";
    @GameTest(template=ARENA,timeoutTicks=30)
    public static void followupConsumesOneEffectiveAttackAcrossSeveralTargets(GameTestHelper h) {
        try(Fixture f=new Fixture(h)){
            var a=f.mob(-.7,0,2);var b=f.mob(.7,0,2);
            f.flash();
            for(var m:List.of(a,b)){m.invulnerableTime=0;m.setInvulnerable(true);m.setDeltaMovement(Vec3.ZERO);}
            PunchHandler.punch(f.player);
            h.assertTrue(dev.combatprototype.attack.BlackFlashReward.remaining(f.player)>0,"Immune contact spent follow-up");
            for(var m:List.of(a,b)){m.setInvulnerable(false);m.invulnerableTime=0;m.setHealth(100);}
            PunchHandler.punch(f.player);
            boolean single=dev.combatprototype.config.TrialProfiles.singleBlackFollowup();
            for(var m:List.of(a,b)){near(h,m.getHealth(),single?80:85,"Shared follow-up multiplier");m.invulnerableTime=0;}
            PunchHandler.punch(f.player);
            for(var m:List.of(a,b))near(h,m.getHealth(),70,"Second attack used the wrong bonus");
            h.succeed();
        }
    }
    @GameTest(template=ARENA,batch="v0146_flash_expiry",timeoutTicks=145)
    public static void followupDeadlineUsesActualHitTick(GameTestHelper h){
        var f=new Fixture(h);
        var enemy=f.mob(0,0,2);
        f.flash();
        int duration=dev.combatprototype.attack.BlackFlashReward.duration();
        boolean single=dev.combatprototype.config.TrialProfiles.singleBlackFollowup();
        var pending=new dev.combatprototype.attack.BlackFlashReward.Attack(f.player);
        h.runAfterDelay(duration-1,()->{
            near(h,dev.combatprototype.attack.BlackFlashReward.remaining(f.player),1,"Last legal tick");
            enemy.setHealth(100);
            new dev.combatprototype.attack.BlackFlashReward.Attack(f.player).contact(enemy,multiplier->{
                enemy.setHealth(100-10*multiplier);return true;
            });
            near(h,enemy.getHealth(),single?80:85,"Confirmed contact on the last tick");
        });
        h.runAfterDelay(duration,()->{
            try {
                near(h,dev.combatprototype.attack.BlackFlashReward.remaining(f.player),0,"Expired on H+duration");
                pending.contact(enemy,multiplier->{enemy.setHealth(100-10*multiplier);return true;});
                near(h,enemy.getHealth(),single?90:85,"Already started attack uses the selected sampling rule");
                h.succeed();
            } finally { f.close(); }
        });
    }
    @GameTest(template=ARENA,batch="v0146_flash_expiry",timeoutTicks=145)
    public static void anUnusedOpportunityExpiresEvenIfTheAttackAlreadyStarted(GameTestHelper h) {
        var f=new Fixture(h);
        var enemy=f.mob(0,0,2);
        f.flash();
        var pending=new dev.combatprototype.attack.BlackFlashReward.Attack(f.player);
        h.runAfterDelay(dev.combatprototype.attack.BlackFlashReward.duration(),()->{
            try {
                near(h,dev.combatprototype.attack.BlackFlashReward.remaining(f.player),0,"Unused reward deadline");
                pending.contact(enemy,multiplier->{enemy.setHealth(100-10*multiplier);return true;});
                near(h,enemy.getHealth(),dev.combatprototype.config.TrialProfiles.singleBlackFollowup()?90:85,"Late first contact");
                h.succeed();
            } finally { f.close(); }
        });
    }
    static final class Fixture implements AutoCloseable {
        final GameTestHelper h;
        final ServerPlayer player;
        final Vec3 at;
        final List<Mob> targets = new ArrayList<>();
        Fixture(GameTestHelper h) {
            this.h = h;
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) h.getLevel().setBlockAndUpdate(h.absolutePos(new BlockPos(x, 0, z)), Blocks.STONE.defaultBlockState());
            player = StageFiveEvasionGameTests.player(h);
            at = h.absoluteVec(new Vec3(8.5, 1, 3.5)); player.moveTo(at.x, at.y, at.z, 0, 0);
            player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            // ServerPlayer.tick handles connection/spawn protection; doTick advances vanilla attack strength.
            player.setOnGround(true);
            for(int i=0;i<10;i++)player.doTick();
            player.setPos(at); player.setDeltaMovement(Vec3.ZERO); player.setOnGround(true);
        }
        Mob mob(double x, double y, double z) { return mob(EntityType.ZOMBIE, x, y, z); }
        Mob mob(EntityType<? extends Mob> type, double x, double y, double z) {
            Mob m = type.create(h.getLevel()); m.setNoAi(true); m.setNoGravity(true); m.setPersistenceRequired();
            m.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100); m.getAttribute(Attributes.ARMOR).setBaseValue(0); m.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(0);
            m.setHealth(100); m.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.CARVED_PUMPKIN));
            m.moveTo(at.x + x, at.y + y, at.z + z, 0, 0); m.setOnGround(true); h.getLevel().addFreshEntity(m); targets.add(m); return m;
        }
        void flash() { NeoForge.EVENT_BUS.post(new ChargedAttackReleasedEvent(player, ChargeKind.PUNCH, 60, 1, true)); }
        void cooldown() {
            var t = ParryManager.timeline(player); long now = ParryManager.clock(player);
            t.press(100, now); t.commit(t.reserve(now, false), now); t.effectEnded(now);
        }
        @Override public void close() {
            ChargeManager.cancel(player); ParryManager.cancel(player);
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(player)); StageFiveEvasionGameTests.cleanup(player);
            for (Mob m : targets) { StunManager.cancel(m); KnockbackWallCollision.clear(m); m.discard(); }
        }
    }
    static void near(GameTestHelper h, double actual, double expected, String why) { h.assertTrue(Math.abs(actual - expected) < .001, why + ": " + actual + " expected " + expected); }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void normalPunchHitsEveryFrontBodyAndNoRearOrOutsideBody(GameTestHelper h) {
        try (Fixture f = new Fixture(h)) {
            Mob a=f.mob(-1,0,2), b=f.mob(0,0,2.8), c=f.mob(1,0,1), rear=f.mob(0,0,-1), outside=f.mob(3,0,2), above=f.mob(0,4,2);
            h.assertTrue(PunchHandler.punch(f.player), "Group attack missed all bodies");
            for (Mob m : List.of(a,b,c)) { near(h,m.getHealth(),90,"Front body"); h.assertTrue(KnockbackWallCollision.isTracked(m),"Per-body launch missing"); }
            for (Mob m : List.of(rear,outside,above)) near(h,m.getHealth(),100,"Outside/behind/above body hit"); h.succeed();
        }
    }
    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void sharedDragonPartsAreSelectedOnceThroughAnActualPart(GameTestHelper h) {
        try(Fixture f=new Fixture(h)) {
            EnderDragon dragon=new EnderDragon(EntityType.ENDER_DRAGON,h.getLevel());
            // Keep the parent in this template's visible chunk, above the tested volume.
            // Merely loading a remote chunk does not start multipart tracking there.
            dragon.moveTo(f.at.x,f.at.y+30,f.at.z,0,0);dragon.setNoAi(true);
            h.assertTrue(h.getLevel().addFreshEntity(dragon),"Multipart fixture's remote parent failed to spawn");
            for(var part:dragon.getSubEntities())part.moveTo(f.at.x,f.at.y+30,f.at.z);
            dragon.getSubEntities()[0].moveTo(f.at.x,f.at.y+1,f.at.z+2);
            dragon.getSubEntities()[1].moveTo(f.at.x+.2,f.at.y+1,f.at.z+2.5);
            try {
                var targets=CombatTargets.inVolume(f.player,new dev.combatprototype.attack.SlashVolume(f.at.x,f.at.y,f.at.z,0,3,3,3));
                h.assertTrue(targets.size()==1&&targets.getFirst().core()==dragon
                        &&targets.getFirst().struck() instanceof net.neoforged.neoforge.entity.PartEntity<?>,"Multipart selected parent or duplicated health core: "+targets.stream().map(t->t.struck().getType()+"/"+t.core().getUUID()).toList());h.succeed();
            }finally{dragon.discard();}
        }
    }
    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void tamedAndFriendlyBodiesDoNotConsumeOtherTargets(GameTestHelper h) {
        try(Fixture f=new Fixture(h)) {
            Mob pet=f.mob(EntityType.WOLF,-1,0,2),enemy=f.mob(1,0,2);
            ((Wolf)pet).setOwnerUUID(f.player.getUUID());((Wolf)pet).setTame(true,true);
            float petBefore=pet.getHealth(); // Vanilla taming replaces the wolf's health/attributes.
            h.assertTrue(PunchHandler.punch(f.player),"Pet swallowed legal target");near(h,pet.getHealth(),petBefore,"Tamed body hit");near(h,enemy.getHealth(),90,"Enemy not hit");h.succeed();
        }
    }
    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void groupIncludesLargeIntersectingBoxWhoseCenterIsOutside(GameTestHelper h) {
        try (Fixture f = new Fixture(h)) {
            Mob large=f.mob(EntityType.IRON_GOLEM,0,0,3.6);
            h.assertTrue(PunchHandler.punch(f.player),"Large partial body was filtered by center"); near(h,large.getHealth(),90,"Partial-box damage"); h.succeed();
        }
    }
    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void blackFlashHealsOnceAndPreservesSharedCooldownForSeveralTargets(GameTestHelper h) {
        try (Fixture f = new Fixture(h)) {
            f.player.setHealth(5); f.player.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(10); f.player.setAbsorptionAmount(7); f.cooldown();
            Mob a=f.mob(-1,0,2),b=f.mob(0,0,2),c=f.mob(1,0,2); f.flash();
            for(Mob m:List.of(a,b,c)) near(h,m.getHealth(),85,"Per-target black flash damage");
            near(h,f.player.getHealth(),10,"Reward multiplied by target count"); near(h,f.player.getAbsorptionAmount(),7,"Reward modified absorption");
            near(h,ParryManager.timeline(f.player).cooldownRemaining(ParryManager.clock(f.player)),250,"Black flash changed the shared cooldown");
            h.assertTrue(dev.combatprototype.attack.BlackFlashReward.remaining(f.player) == dev.combatprototype.attack.BlackFlashReward.duration(), "Group did not receive exactly one buff");
            h.succeed();
        }
    }
    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void immuneTargetsGiveNoBlackFlashReward(GameTestHelper h) {
        try (Fixture f = new Fixture(h)) {
            f.player.setHealth(5); f.cooldown(); Mob a=f.mob(0,0,2); a.setInvulnerable(true); f.flash();
            near(h,a.getHealth(),100,"Invulnerable victim damaged"); near(h,f.player.getHealth(),5,"Invalid hit granted healing");
            near(h,ParryManager.timeline(f.player).cooldownRemaining(ParryManager.clock(f.player)),250,"Invalid hit changed CD");
            h.assertTrue(dev.combatprototype.attack.BlackFlashReward.remaining(f.player) == 0, "Immune target granted a buff");
            h.succeed();
        }
    }
    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void eachBlackFlashVictimHasItsOwnSingleWallBonus(GameTestHelper h) {
        try (Fixture f = new Fixture(h)) {
            f.player.setHealth(5);
            for(int x=5;x<=8;x++)for(int y=1;y<=4;y++)h.getLevel().setBlockAndUpdate(h.absolutePos(new BlockPos(x,y,7)),Blocks.STONE.defaultBlockState());
            Mob a=f.mob(-1.1,0,2),b=f.mob(0,0,2),c=f.mob(1.1,0,2); f.flash();
            for(Mob m:List.of(a,b,c))m.move(MoverType.SELF,m.getDeltaMovement());
            near(h,a.getHealth(),80,"Left wall bonus");near(h,b.getHealth(),80,"Middle wall bonus");near(h,c.getHealth(),85,"Open victim gained bonus");
            near(h,StunManager.remainingTicks(a),40,"Wall stun");near(h,StunManager.remainingTicks(b),40,"Independent wall stun");
            h.assertTrue(!StunManager.isStunned(c),"Open victim stunned");
            for(Mob m:List.of(a,b))m.move(MoverType.SELF,new Vec3(0,0,3));
            near(h,a.getHealth(),80,"Repeated wall reward");near(h,b.getHealth(),80,"Repeated wall reward");near(h,f.player.getHealth(),10,"Wall re-awarded healing");h.succeed();
        }
    }
    @GameTest(template=ARENA,batch="v08_charge58",timeoutTicks=100) public static void release58IsOrdinary(GameTestHelper h){release(h,58,1);}
    @GameTest(template=ARENA,batch="v08_charge59",timeoutTicks=100) public static void release59IsOrdinaryInV09(GameTestHelper h){release(h,59,1);}
    @GameTest(template=ARENA,batch="v08_charge61",timeoutTicks=100) public static void release61IsLateBlackFlash(GameTestHelper h){release(h,61,15);}
    @GameTest(template=ARENA,batch="v08_charge62",timeoutTicks=100) public static void release62IsBlackFlashInV09(GameTestHelper h){release(h,62,15);}
    private static void release(GameTestHelper h,int ticks,int expected) {
        Fixture f=new Fixture(h);Mob m=f.mob(0,0,2);ChargeManager.handle(f.player,new ChargeInputPayload(1,ChargeInputPayload.START,-1));
        for(int t=10;t<ticks;t+=10)h.runAfterDelay(t,()->ChargeManager.handle(f.player,new ChargeInputPayload(1,ChargeInputPayload.KEEP_ALIVE,-1)));
        h.runAfterDelay(ticks, () -> {
            var release = new ChargeInputPayload(1, ChargeInputPayload.RELEASE, m.getId());
            ChargeManager.handle(f.player, release);
            ChargeManager.handle(f.player, release);
        });
        h.runAfterDelay(ticks + 5, () -> {
            try { near(h, m.getHealth(), 100 - expected, "Server release tick " + ticks); h.succeed(); }
            finally { f.close(); }
        });
    }
}
