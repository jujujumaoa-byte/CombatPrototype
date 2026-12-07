package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.crossbow.CrossbowLock;
import dev.combatprototype.crossbow.CrossbowLockEvent;
import dev.combatprototype.crossbow.HomingArrows;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.mixin.ArrowPiercingAccess;
import dev.combatprototype.network.ChargeInputPayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.Wolf;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.player.ArrowLooseEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Actual server game ticks, charged components, vanilla arrows/collisions, menus and public lifecycle events. */
@GameTestHolder(CombatMod.ID) @PrefixGameTestTemplate(false)
public final class CrossbowGameTests {
    private static final String ARENA="stage_two_arena";
    static final class Fixture implements AutoCloseable {
        final StageEightPunchGameTests.Fixture base;
        final GameTestHelper h;
        final ServerPlayer player;
        final Vec3 at;
        long started;
        final List<CrossbowLockEvent> events=new ArrayList<>();
        final Object listener=new Object(){@SubscribeEvent public void event(CrossbowLockEvent e){if(e.player()==player)events.add(e);}};
        Fixture(GameTestHelper h){
            this.h=h;base=new StageEightPunchGameTests.Fixture(h);player=base.player;at=base.at;
            // Prevent adjacent parallel GameTest arenas supplying locks inside the real 24-block search.
            for(int i=0;i<16;i++)for(int y=1;y<=6;y++)for(BlockPos p:List.of(new BlockPos(0,y,i),new BlockPos(15,y,i),new BlockPos(i,y,0),new BlockPos(i,y,15)))h.setBlock(p,Blocks.STONE);
            NeoForge.EVENT_BUS.register(listener);equip(3);
        }
        ItemStack equip(int level){
            ItemStack bow=new ItemStack(Items.CROSSBOW);
            if(level>0)bow.enchant(player.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.MULTISHOT),level);
            bow.set(DataComponents.CHARGED_PROJECTILES,ChargedProjectiles.of(new ItemStack(Items.ARROW)));
            player.setItemInHand(InteractionHand.MAIN_HAND,bow);return bow;
        }
        Mob mob(double x,double z){return base.mob(x,0,z);}
        void four(){mob(-3,7);mob(-1,9);mob(1,7);mob(3,9);}
        CrossbowLock lock(int elapsed){var lock=new CrossbowLock(player,1);lock.advance(elapsed);return lock;}
        List<AbstractArrow> arrows(){return h.getLevel().getEntitiesOfClass(AbstractArrow.class,player.getBoundingBox().inflate(48),a->a.getOwner()==player);}
        void start(){started=h.getLevel().getGameTime();ChargeManager.handle(player,new ChargeInputPayload(1,ChargeInputPayload.START,-1));}
        int elapsed(){return (int)(h.getLevel().getGameTime()-started);}
        void pump(){ChargeManager.handle(player,new ChargeInputPayload(1,ChargeInputPayload.KEEP_ALIVE,-1));ChargeManager.tick(new PlayerTickEvent.Pre(player));}
        void release(){ChargeManager.handle(player,new ChargeInputPayload(1,ChargeInputPayload.RELEASE,-1));}
        @Override public void close(){NeoForge.EVENT_BUS.unregister(listener);for(var a:arrows())a.discard();base.close();}
    }
    private static void near(GameTestHelper h,double a,double b,String message){StageEightPunchGameTests.near(h,a,b,message);}

    @GameTest(template=ARENA,timeoutTicks=20)
    public static void onlyEveryLoadedEntryBeingANormalArrowQualifies(GameTestHelper h){
        try(var f=new Fixture(h)){
            ItemStack bow=f.equip(3);
            h.assertTrue(CrossbowLock.canStart(f.player),"Loaded ordinary arrow rejected");
            for(var item:List.of(Items.TIPPED_ARROW,Items.SPECTRAL_ARROW,Items.FIREWORK_ROCKET)){
                bow.set(DataComponents.CHARGED_PROJECTILES,ChargedProjectiles.of(List.of(new ItemStack(Items.ARROW),new ItemStack(item))));
                h.assertTrue(!CrossbowLock.canStart(f.player),"Mixed/unsupported loaded entries admitted: "+item);
            }
            bow.set(DataComponents.CHARGED_PROJECTILES,ChargedProjectiles.EMPTY);
            h.assertTrue(!CrossbowLock.canStart(f.player),"Unloaded crossbow admitted");
            bow.set(DataComponents.CHARGED_PROJECTILES,ChargedProjectiles.of(java.util.Collections.nCopies(7,new ItemStack(Items.ARROW))));
            h.assertTrue(CrossbowLock.canStart(f.player),"Vanilla Multishot III's seven loaded entries rejected");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void sixtyFourBlockLockBoundaryAndGuidanceRetainTheDistantTarget(GameTestHelper h){
        try(var f=new Fixture(h)){
            h.assertTrue(CombatConfig.CROSSBOW_SEARCH_RANGE.get()>=64,"Old short lock configuration was not migrated");
            // Same visible chunk, separate vertical sections: no external chunk or adjacent-arena dependency.
            f.player.setPos(f.player.position().add(0,70,0));f.player.setXRot(90);
            Mob inside=f.mob(0,0),outside=f.mob(0,0);
            double half=inside.getBbHeight()/2;
            inside.setPos(f.player.getX(),f.player.getEyeY()-63.99-half,f.player.getZ());
            outside.setPos(f.player.getX(),f.player.getEyeY()-64.01-half,f.player.getZ());
            // This template's roof/old marker blocks are not part of the distance test.
            for(int y=1;y<=80;y++)h.getLevel().setBlockAndUpdate(BlockPos.containing(f.at).above(y),Blocks.AIR.defaultBlockState());
            var lock=f.lock(100);
            h.assertTrue(lock.targets().equals(List.of(inside.getUUID())),"64-block range boundary failed: "+lock.targets()+" indexed="+(h.getLevel().getEntity(inside.getUUID())==inside)+" look="+f.player.getLookAngle()+" target="+inside.getBoundingBox().getCenter()+" eye="+f.player.getEyePosition());
            h.assertTrue(lock.release()==1,"Distant lock did not fire");
            var arrow=f.arrows().getFirst();
            HomingArrows.tick(new EntityTickEvent.Pre(arrow));
            h.assertTrue(HomingArrows.isGuided(arrow),"Distant target lost guidance immediately after lock");
            h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void chargedComponentsOnOtherItemsDoNotCaptureNativeInput(GameTestHelper h){
        try(var f=new Fixture(h)){
            for(var item:List.of(Items.BOW,Items.TRIDENT,Items.STICK)){
                var stack=new ItemStack(item);
                stack.set(DataComponents.CHARGED_PROJECTILES,ChargedProjectiles.of(new ItemStack(Items.ARROW)));
                f.player.setItemInHand(InteractionHand.MAIN_HAND,stack);
                h.assertTrue(!CrossbowLock.loadedNormalArrows(stack)&&!CrossbowLock.canStart(f.player),"Non-vanilla crossbow item captured: "+item);
                h.assertTrue(WeaponClassifier.classifyCharge(f.player)==dev.combatprototype.state.ChargeKind.NONE,"Other item classified as charge weapon");
                h.assertTrue(WeaponClassifier.mayMine(f.player),"Other item mining captured");
                f.start();h.assertTrue(!ChargeManager.isCharging(f.player),"Other item started charge");
            }
            f.equip(3);h.assertTrue(CrossbowLock.canStart(f.player),"Vanilla crossbow rejected");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void sneakingKeepsNativeMiningAndCrossbowNeverBecomesParryWeapon(GameTestHelper h){
        try(var f=new Fixture(h)){
            h.assertTrue(WeaponClassifier.classify(f.player.getMainHandItem())==dev.combatprototype.state.ChargeKind.NONE,"Crossbow hijacked right-use classification");
            h.assertTrue(!WeaponClassifier.mayMine(f.player),"Standing loaded crossbow mines");
            f.player.setShiftKeyDown(true);
            h.assertTrue(WeaponClassifier.mayMine(f.player),"Sneaking crossbow cannot mine");
            var click=new PlayerInteractEvent.LeftClickBlock(f.player,BlockPos.containing(f.at),Direction.UP,PlayerInteractEvent.LeftClickBlock.Action.START);
            NeoForge.EVENT_BUS.post(click);h.assertTrue(!click.isCanceled(),"Sneaking mining event cancelled");
            f.start();h.assertTrue(!ChargeManager.isCharging(f.player),"Sneaking starts special charge");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=130)
    public static void realServerTicksLockAtSeventyEightyNinetyAndReleaseAddsHundredthTick(GameTestHelper h){
        var f=new Fixture(h);f.four();f.start();
        h.onEachTick(()->{if(f.elapsed()<100)f.pump();});
        for(int ticks:new int[]{search(),first()-1,first(),first()+interval()-1,first()+interval(),first()+2*interval()-1,first()+2*interval(),99})h.runAfterDelay(ticks,()->{
            int expected=ticks<first()?0:1+(ticks-first())/interval();
            // Explicit pump removes listener-order dependence without changing the authoritative clock.
            f.pump();h.assertTrue(ChargeManager.crossbowTargets(f.player).size()==expected,"Wrong real lock boundary "+ticks+" elapsed="+f.elapsed());
        });
        h.runAfterDelay(100,()->{try{
            h.assertTrue(f.elapsed()==100,"Test did not release at exact server tick100");
            h.assertTrue(ChargeManager.crossbowTargets(f.player).size()==3,"Fixture preprocessed release tick");
            f.release();h.assertTrue(f.arrows().size()==4,"Exact full-charge release missed fourth lock");
            h.assertTrue(f.events.stream().filter(e->e.stage()==CrossbowLockEvent.Stage.RELEASE&&e.arrows()==4).count()==1,"Release hook count");
            f.release();ChargeManager.handle(f.player,new ChargeInputPayload(1,ChargeInputPayload.START,-1));
            h.assertTrue(f.arrows().size()==4&&!ChargeManager.isCharging(f.player),"Replay created another shot/charge");h.succeed();
        }finally{f.close();}});
    }
    private static void specialLimit(GameTestHelper h,int level,int expected){
        try(var f=new Fixture(h)){
            ItemStack bow=f.equip(level);f.four();var lock=f.lock(100);
            h.assertTrue(lock.targets().size()==expected&&lock.targets().stream().distinct().count()==expected,"Special target cap/dedup level"+level);
            h.assertTrue(lock.release()==expected&&f.arrows().size()==expected,"Special arrow count"+level);
            h.assertTrue(f.arrows().stream().map(HomingArrows::targetId).distinct().count()==expected,"Several arrows assigned the same core");
            h.assertTrue(f.arrows().stream().filter(a->a.pickup==AbstractArrow.Pickup.ALLOWED).count()==1,"Multiplied recoverable ammo");
            near(h,bow.getDamageValue(),expected,"Durability cost per spawned arrow");
            h.assertTrue(!CrossbowItem.isCharged(bow)&&lock.release()==0,"Loading not consumed exactly once");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20) public static void noMultishotLocksOneDifferentTarget(GameTestHelper h){specialLimit(h,0,1);}
    @GameTest(template=ARENA,timeoutTicks=20) public static void multishotOneLocksTwoDifferentTargets(GameTestHelper h){specialLimit(h,1,2);}
    @GameTest(template=ARENA,timeoutTicks=20) public static void multishotTwoLocksThreeDifferentTargets(GameTestHelper h){specialLimit(h,2,3);}
    @GameTest(template=ARENA,timeoutTicks=20) public static void multishotThreeLocksFourDifferentTargets(GameTestHelper h){specialLimit(h,3,4);}

    @GameTest(template=ARENA,timeoutTicks=20)
    public static void oneEnemyNeverReceivesSeveralLocksEvenAfterLongHold(GameTestHelper h){
        try(var f=new Fixture(h)){f.mob(0,7);var lock=f.lock(Integer.MAX_VALUE);h.assertTrue(lock.targets().size()==1&&lock.release()==1,"Single enemy multiplied shots");h.succeed();}
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void beforeFirstLockNoTargetAndExplicitCancelPreserveLoadedComponentsAndDurability(GameTestHelper h){
        try(var f=new Fixture(h)){
            var bow=f.equip(3);var loaded=ChargedProjectiles.of(java.util.Collections.nCopies(7,new ItemStack(Items.ARROW)));bow.set(DataComponents.CHARGED_PROJECTILES,loaded);
            f.mob(0,7);h.assertTrue(f.lock(first()-1).release()==0&&bow.get(DataComponents.CHARGED_PROJECTILES).equals(loaded),"Search tick consumed ammo");
            f.start();ChargeManager.handle(f.player,new ChargeInputPayload(1,ChargeInputPayload.CANCEL,-1));
            h.assertTrue(!ChargeManager.isCharging(f.player)&&bow.get(DataComponents.CHARGED_PROJECTILES).equals(loaded)&&bow.getDamageValue()==0,"Cancel consumed ammo/durability");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void firstLockCanReleaseBeforeFullCharge(GameTestHelper h){
        try(var f=new Fixture(h)){f.four();var lock=f.lock(first());h.assertTrue(lock.targets().size()==1&&lock.release()==1,"First lock wrongly requires full100Ticks");h.succeed();}
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void wallsRearBodiesAndPetsNeverAcquireLocks(GameTestHelper h){
        try(var f=new Fixture(h)){
            var rear=f.mob(0,-2);var side=f.mob(5,1);var hidden=f.mob(0,7);
            var pet=(Wolf)f.base.mob(EntityType.WOLF,2,0,5);pet.setOwnerUUID(f.player.getUUID());pet.setTame(true,true);
            for(int x=7;x<=9;x++)for(int y=1;y<=4;y++)h.setBlock(new BlockPos(x,y,7),Blocks.STONE);
            h.assertTrue(f.lock(100).targets().isEmpty(),"Through-wall/rear/outside-cone/pet acquired");
            near(h,rear.getHealth(),100,"Rear body hit");near(h,side.getHealth(),100,"Side body hit");near(h,hidden.getHealth(),100,"Hidden hit");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void deadLockIsDroppedWithoutReassigningItsArrowToAnotherCore(GameTestHelper h){
        try(var f=new Fixture(h)){
            var first=f.mob(0,6);var second=f.mob(3,9);var lock=f.lock(100);
            h.assertTrue(lock.targets().size()==2,"Two distinct targets not locked");first.discard();
            h.assertTrue(lock.release()==1&&f.arrows().size()==1&&HomingArrows.targetId(f.arrows().getFirst()).equals(second.getUUID()),"Invalid lock duplicated another target");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void noValidRemainingLockPreservesLoadedAmmo(GameTestHelper h){
        try(var f=new Fixture(h)){var target=f.mob(0,7);var lock=f.lock(100);target.discard();h.assertTrue(lock.release()==0&&CrossbowItem.isCharged(f.player.getMainHandItem())&&f.player.getMainHandItem().getDamageValue()==0,"No valid lock spent ammo");h.succeed();}
    }
    @GameTest(template=ARENA,timeoutTicks=30)
    public static void realVanillaArrowsDealTwentyOneToEachSeparateUnarmoredBody(GameTestHelper h){
        var f=new Fixture(h);f.four();var targets=List.copyOf(f.base.targets);h.assertTrue(f.lock(100).release()==4,"Release failed");
        h.runAfterDelay(12,()->{try{for(var target:targets)near(h,target.getHealth(),79,"Per-arrow baseline21");h.assertTrue(f.arrows().isEmpty(),"Hit arrows pierced/remained");h.succeed();}finally{f.close();}});
    }
    @GameTest(template=ARENA,timeoutTicks=40)
    public static void movingTargetIsFollowedByPhysicalArrow(GameTestHelper h){
        var f=new Fixture(h);var target=f.mob(0,9);f.lock(100).release();
        h.runAfterDelay(1,()->target.setPos(target.position().add(1,0,0)));
        h.runAfterDelay(15,()->{try{near(h,target.getHealth(),79,"Moving target was not followed");h.succeed();}finally{f.close();}});
    }
    @GameTest(template=ARENA,timeoutTicks=30)
    public static void wallAddedAfterReleaseStopsArrowWithoutDamage(GameTestHelper h){
        var f=new Fixture(h);var target=f.mob(0,9);f.lock(100).release();
        for(int x=6;x<=10;x++)for(int y=1;y<=4;y++)h.setBlock(new BlockPos(x,y,7),Blocks.STONE);
        h.runAfterDelay(8,()->{try{near(h,target.getHealth(),100,"Arrow penetrated wall");h.assertTrue(f.arrows().stream().noneMatch(HomingArrows::isGuided),"Embedded arrow still steering");h.succeed();}finally{f.close();}});
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void missingTargetAndOwnerDisconnectStopGuidanceWithoutRetargeting(GameTestHelper h){
        try(var f=new Fixture(h)){
            var target=f.mob(0,8);f.mob(3,9);var lock=f.lock(first());lock.release();var arrow=f.arrows().getFirst();var id=HomingArrows.targetId(arrow);
            target.discard();HomingArrows.tick(new EntityTickEvent.Pre(arrow));h.assertTrue(!HomingArrows.isGuided(arrow)&&id.equals(HomingArrows.targetId(arrow)),"Lost target retargeted");
            f.equip(3);f.lock(first()).release();var newest=f.arrows().stream().filter(HomingArrows::isGuided).findFirst().orElseThrow();f.player.disconnect();
            HomingArrows.tick(new EntityTickEvent.Pre(newest));h.assertTrue(!HomingArrows.isGuided(newest),"Disconnected owner still steering");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void differentBodyInterceptsWithoutExtraDamageOrPassingThrough(GameTestHelper h){
        try(var f=new Fixture(h)){
            f.mob(0,8);var blocker=f.mob(3,9);f.lock(first()).release();var arrow=f.arrows().getFirst();
            var impact=new ProjectileImpactEvent(arrow,new net.minecraft.world.phys.EntityHitResult(blocker));NeoForge.EVENT_BUS.post(impact);
            h.assertTrue(arrow.isRemoved()&&impact.isCanceled(),"Wrong body did not physically consume projectile");near(h,blocker.getHealth(),100,"Crossing target received an assigned second arrow");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void maxLifetimeAndAgeSurviveArrowSaveLoad(GameTestHelper h){
        try(var f=new Fixture(h)){
            f.mob(0,8);f.lock(first()).release();var arrow=f.arrows().getFirst();
            HomingArrows.tick(new EntityTickEvent.Pre(arrow));HomingArrows.tick(new EntityTickEvent.Pre(arrow));
            CompoundTag saved=arrow.saveWithoutId(new CompoundTag());var reloaded=new Arrow(EntityType.ARROW,h.getLevel());reloaded.load(saved);
            h.assertTrue(HomingArrows.isSpecial(reloaded)&&HomingArrows.targetId(arrow).equals(HomingArrows.targetId(reloaded)),"Saved target missing");
            var data=reloaded.getPersistentData().getCompound("CombatPrototypeHoming");h.assertTrue(data.getInt("Age")==2,"Save reset lifetime");
            data.putInt("Lifetime",3);HomingArrows.tick(new EntityTickEvent.Pre(reloaded));h.assertTrue(!reloaded.isRemoved(),"Expired a tick early");
            HomingArrows.tick(new EntityTickEvent.Pre(reloaded));h.assertTrue(reloaded.isRemoved(),"Expired arrow stayed forever");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void spawnVetoAndArrowLooseVetoKeepAmmoAndDurability(GameTestHelper h){
        try(var f=new Fixture(h)){
            f.mob(0,8);var bow=f.player.getMainHandItem();
            Object spawnVeto=new Object(){@SubscribeEvent public void join(EntityJoinLevelEvent e){if(e.getEntity() instanceof AbstractArrow a&&a.getOwner()==f.player)e.setCanceled(true);}};
            NeoForge.EVENT_BUS.register(spawnVeto);try{h.assertTrue(f.lock(100).release()==0,"Spawn veto ignored");}finally{NeoForge.EVENT_BUS.unregister(spawnVeto);}
            Object looseVeto=new Object(){@SubscribeEvent public void loose(ArrowLooseEvent e){if(e.getEntity()==f.player)e.setCanceled(true);}};
            NeoForge.EVENT_BUS.register(looseVeto);try{h.assertTrue(f.lock(100).release()==0,"ArrowLoose veto ignored");}finally{NeoForge.EVENT_BUS.unregister(looseVeto);}
            h.assertTrue(CrossbowItem.isCharged(bow)&&bow.getDamageValue()==0&&f.arrows().isEmpty(),"Rejected release consumed/amplified ammo");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void weaponBreakingStopsFurtherSpecialArrows(GameTestHelper h){
        try(var f=new Fixture(h)){f.four();var bow=f.player.getMainHandItem();bow.setDamageValue(bow.getMaxDamage()-1);h.assertTrue(f.lock(100).release()==1&&bow.isEmpty()&&f.arrows().size()==1,"Broken bow fired further arrows");h.succeed();}
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void slotComponentSneakAndNativeRightUseSafelyCancelExistingCharge(GameTestHelper h){
        try(var f=new Fixture(h)){
            f.start();f.player.getInventory().selected=1;f.pump();h.assertTrue(!ChargeManager.isCharging(f.player),"Slot switch survived");f.player.getInventory().selected=0;
            f.equip(3);ChargeManager.handle(f.player,new ChargeInputPayload(2,ChargeInputPayload.START,-1));f.player.getMainHandItem().setDamageValue(1);ChargeManager.tick(new PlayerTickEvent.Pre(f.player));h.assertTrue(!ChargeManager.isCharging(f.player),"Component change survived");
            f.equip(3);ChargeManager.handle(f.player,new ChargeInputPayload(3,ChargeInputPayload.START,-1));f.player.setShiftKeyDown(true);ChargeManager.tick(new PlayerTickEvent.Pre(f.player));h.assertTrue(!ChargeManager.isCharging(f.player),"Sneak survived");f.player.setShiftKeyDown(false);
            f.equip(3);ChargeManager.handle(f.player,new ChargeInputPayload(4,ChargeInputPayload.START,-1));
            var use=new PlayerInteractEvent.RightClickItem(f.player,InteractionHand.MAIN_HAND);NeoForge.EVENT_BUS.post(use);
            h.assertTrue(!use.isCanceled()&&!ChargeManager.isCharging(f.player)&&CrossbowItem.isCharged(f.player.getMainHandItem()),"Right use hijacked/consumed");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=75)
    public static void missingHeartbeatCancelsWithoutSpendingLoadedArrow(GameTestHelper h){
        var f=new Fixture(h);f.start();h.runAfterDelay(61,()->{try{ChargeManager.tick(new PlayerTickEvent.Pre(f.player));h.assertTrue(!ChargeManager.isCharging(f.player)&&CrossbowItem.isCharged(f.player.getMainHandItem()),"Timed-out input consumed ammo or retained charge");h.succeed();}finally{f.close();}});
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void normalRightLoadingAndShootingUseOneThreeFiveSevenVanillaArrows(GameTestHelper h){
        try(var f=new Fixture(h)){
            for(int level=0;level<=3;level++){
                for(var a:f.arrows())a.discard();var bow=f.equip(level);bow.set(DataComponents.CHARGED_PROJECTILES,ChargedProjectiles.EMPTY);
                var ammo=new ItemStack(Items.ARROW,10);f.player.setItemInHand(InteractionHand.OFF_HAND,ammo);var item=(CrossbowItem)bow.getItem();
                item.releaseUsing(bow,h.getLevel(),f.player,item.getUseDuration(bow,f.player)-CrossbowItem.getChargeDuration(bow,f.player));
                int expected=1+2*level;
                h.assertTrue(ammo.getCount()==9&&bow.get(DataComponents.CHARGED_PROJECTILES).getItems().size()==expected,"Native loading count/ammo level"+level);
                item.use(h.getLevel(),f.player,InteractionHand.MAIN_HAND);
                h.assertTrue(f.arrows().size()==expected&&f.arrows().stream().noneMatch(HomingArrows::isSpecial),"Native right shot count/type level"+level);
                h.assertTrue(!CrossbowItem.isCharged(bow)&&bow.getDamageValue()==expected,"Native consumption/durability level"+level);
            }h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void anvilMergesBooksToTwoThenThreeAndAppliesAndSavesActualEnchantment(GameTestHelper h){
        try(var f=new Fixture(h)){
            var enchant=f.player.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.MULTISHOT);
            h.assertTrue(enchant.value().getMaxLevel()==3,"Resource override absent");
            ItemStack book=new ItemStack(Items.ENCHANTED_BOOK);book.enchant(enchant,1);
            var menu=new AnvilMenu(1,f.player.getInventory());menu.getSlot(0).set(book.copy());menu.getSlot(1).set(book.copy());menu.createResult();
            var two=menu.getSlot(2).getItem().copy();h.assertTrue(EnchantmentHelper.getEnchantmentsForCrafting(two).getLevel(enchant)==2,"I+I notII");
            menu.getSlot(0).set(two.copy());menu.getSlot(1).set(two.copy());menu.createResult();var three=menu.getSlot(2).getItem().copy();
            h.assertTrue(EnchantmentHelper.getEnchantmentsForCrafting(three).getLevel(enchant)==3,"II+II notIII");
            menu.getSlot(0).set(new ItemStack(Items.CROSSBOW));menu.getSlot(1).set(three);menu.createResult();var bow=menu.getSlot(2).getItem().copy();
            h.assertTrue(EnchantmentHelper.getItemEnchantmentLevel(enchant,bow)==3,"BookIII cannot apply");
            var saved=bow.save(f.player.registryAccess());var loaded=ItemStack.parse(f.player.registryAccess(),saved).orElseThrow();
            h.assertTrue(EnchantmentHelper.getItemEnchantmentLevel(enchant,loaded)==3,"III not saved/loaded");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=30)
    public static void actualEnchantmentTableCanObtainMultishotThreeWithUnchangedCosts(GameTestHelper h){
        try(var f=new Fixture(h)){
            var pos=h.absolutePos(new BlockPos(4,1,4));h.getLevel().setBlockAndUpdate(pos,Blocks.ENCHANTING_TABLE.defaultBlockState());
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)if(Math.abs(x)==2||Math.abs(z)==2)
                for(int y=0;y<2;y++)h.getLevel().setBlockAndUpdate(pos.offset(x,y,z),Blocks.BOOKSHELF.defaultBlockState());
            var enchant=f.player.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.MULTISHOT);
            boolean obtained=false;f.player.experienceLevel=1000;
            for(int seed=0;seed<100&&!obtained;seed++){
                f.player.onEnchantmentPerformed(new ItemStack(Items.CROSSBOW),0);
                var menu=new EnchantmentMenu(1,f.player.getInventory(),ContainerLevelAccess.create(h.getLevel(),pos));
                menu.getSlot(0).set(new ItemStack(Items.CROSSBOW));menu.getSlot(1).set(new ItemStack(Items.LAPIS_LAZULI,64));
                if(menu.costs[2]<20)continue;
                int before=f.player.experienceLevel;menu.clickMenuButton(f.player,2);
                obtained=EnchantmentHelper.getItemEnchantmentLevel(enchant,menu.getSlot(0).getItem())==3;
                if(obtained)h.assertTrue(menu.getSlot(1).getItem().getCount()==61&&f.player.experienceLevel==before-3,"Table did not really consume lapis/levels");
            }
            h.assertTrue(obtained,"Table never selected data-driven MultishotIII");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void frozenArrowPausesGuidanceAndLifetimeUntilActualLastSourceEnds(GameTestHelper h){
        try(var f=new Fixture(h)){
            f.mob(0,8);f.lock(first()).release();var arrow=f.arrows().getFirst();var source=java.util.UUID.randomUUID();
            h.assertTrue(EntityFreezeManager.addSource(arrow,source),"Arrow freeze rejected");
            var velocity=arrow.getDeltaMovement();int age=arrow.getPersistentData().getCompound("CombatPrototypeHoming").getInt("Age");
            try{for(int i=0;i<10;i++)HomingArrows.tick(new EntityTickEvent.Pre(arrow));
                h.assertTrue(arrow.getPersistentData().getCompound("CombatPrototypeHoming").getInt("Age")==age,"Frozen TTL advanced");
                near(h,arrow.getDeltaMovement().distanceToSqr(velocity),0,"Frozen guidance changed impulse");
            }finally{EntityFreezeManager.removeSource(arrow,source);}
            HomingArrows.tick(new EntityTickEvent.Pre(arrow));h.assertTrue(arrow.getPersistentData().getCompound("CombatPrototypeHoming").getInt("Age")==age+1,"TTL did not resume");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void actualOwnerTransferPermanentlyEndsGuidance(GameTestHelper h){
        try(var f=new Fixture(h)){
            var other=StageFiveEvasionGameTests.player(h);
            try{f.mob(0,8);f.lock(first()).release();var arrow=f.arrows().getFirst();arrow.setOwner(other);
                HomingArrows.tick(new EntityTickEvent.Pre(arrow));h.assertTrue(!HomingArrows.isGuided(arrow),"Transferred arrow kept following original target");
                var impact=new ProjectileImpactEvent(arrow,new net.minecraft.world.phys.EntityHitResult(f.player));HomingArrows.impact(impact);
                h.assertTrue(!impact.isCanceled()&&!arrow.isRemoved(),"Transferred arrow could not use normal parry/vanilla collision");arrow.discard();h.succeed();
            }finally{StageFiveEvasionGameTests.cleanup(other);}
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void nestedNativeUseCannotSpendLoadingDuringSpecialSpawn(GameTestHelper h){
        try(var f=new Fixture(h)){
            f.mob(0,8);int[] joins={0};
            Object nested=new Object(){@SubscribeEvent public void joined(EntityJoinLevelEvent e){
                if(e.getEntity() instanceof AbstractArrow a&&a.getOwner()==f.player){joins[0]++;if(joins[0]==1)((CrossbowItem)Items.CROSSBOW).performShooting(h.getLevel(),f.player,InteractionHand.MAIN_HAND,f.player.getMainHandItem(),3.15f,0,null);}
            }};
            NeoForge.EVENT_BUS.register(nested);try{h.assertTrue(f.lock(100).release()==1&&joins[0]==1,"Nested spawn spent same loaded component twice");}
            finally{NeoForge.EVENT_BUS.unregister(nested);}
            h.assertTrue(f.arrows().size()==1&&!CrossbowItem.isCharged(f.player.getMainHandItem()),"Nested-shot duplication");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void arrowLooseCallbackInvalidatingActorCannotReleaseOrConsumeAmmo(GameTestHelper h){
        try(var f=new Fixture(h)){
            f.mob(0,8);Object block=new Object(){@SubscribeEvent public void loose(ArrowLooseEvent e){if(e.getEntity()==f.player)f.player.setShiftKeyDown(true);}};
            NeoForge.EVENT_BUS.register(block);try{h.assertTrue(f.lock(100).release()==0,"Invalidated actor fired");}finally{NeoForge.EVENT_BUS.unregister(block);f.player.setShiftKeyDown(false);}
            h.assertTrue(CrossbowItem.isCharged(f.player.getMainHandItem())&&f.player.getMainHandItem().getDamageValue()==0,"Rejected actor lost loading");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void lifecycleEventsAndFreezeCancelLoadedChargeWithoutConsuming(GameTestHelper h){
        try(var f=new Fixture(h)){
            f.start();NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerChangedDimensionEvent(f.player,net.minecraft.world.level.Level.OVERWORLD,net.minecraft.world.level.Level.NETHER));
            h.assertTrue(!ChargeManager.isCharging(f.player)&&CrossbowItem.isCharged(f.player.getMainHandItem()),"Dimension event retained/spent charge");
            ChargeManager.handle(f.player,new ChargeInputPayload(2,ChargeInputPayload.START,-1));var source=java.util.UUID.randomUUID();
            try{EntityFreezeManager.addSource(f.player,source);h.assertTrue(!ChargeManager.isCharging(f.player),"Freeze retained charge");}finally{EntityFreezeManager.removeSource(f.player,source);}
            ChargeManager.handle(f.player,new ChargeInputPayload(3,ChargeInputPayload.START,-1));NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(f.player));
            h.assertTrue(!ChargeManager.isCharging(f.player)&&CrossbowItem.isCharged(f.player.getMainHandItem()),"Logout retained/spent charge");h.succeed();
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void invisibleTargetsAreNotLockedAndLaterInvalidTargetsDoNotReplaceThem(GameTestHelper h){
        try(var f=new Fixture(h)){var hidden=f.mob(0,7);hidden.setInvisible(true);var visible=f.mob(3,9);var lock=f.lock(100);
            h.assertTrue(lock.targets().size()==1&&lock.targets().getFirst().equals(visible.getUUID()),"Invisible body locked");h.succeed();}
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void actualMultipartBodiesShareOneLockAndOneAssignedArrow(GameTestHelper h){
        try(var f=new Fixture(h)){
            var dragon=new net.minecraft.world.entity.boss.enderdragon.EnderDragon(EntityType.ENDER_DRAGON,h.getLevel());
            dragon.moveTo(f.at.x,f.at.y+30,f.at.z,0,0);dragon.setNoAi(true);
            h.assertTrue(h.getLevel().addFreshEntity(dragon),"Remote multipart fixture did not spawn");
            try{
                for(var part:dragon.getSubEntities())part.moveTo(f.at.x,f.at.y+30,f.at.z);
                dragon.getSubEntities()[0].moveTo(f.at.x,f.at.y+1,f.at.z+7);
                dragon.getSubEntities()[1].moveTo(f.at.x+.3,f.at.y+1,f.at.z+7.2);
                var lock=f.lock(100);h.assertTrue(lock.targets().size()==1&&lock.targets().getFirst().equals(dragon.getUUID()),"Several parts became several target cores");
                h.assertTrue(lock.release()==1&&f.arrows().size()==1,"Several arrows assigned one multipart core");h.succeed();
            }finally{dragon.discard();}
        }
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void duelLockCuesFollowActualVisibilityAndRelease(GameTestHelper h) {
        try (var f=new Fixture(h)) {
            var lock=new CrossbowLock(f.player, 1);
            lock.advance(search()-1);
            h.assertTrue(f.events.isEmpty(),"The warmup emitted a search/lock cue");
            lock.advance(search());
            lock.advance(first()-1);
            h.assertTrue(f.events.size()==1 && f.events.getFirst().stage()==CrossbowLockEvent.Stage.SEARCH,
                    "Empty search should only produce one search cue");
            var first=f.mob(0,6);
            lock.advance(first());
            first.setInvisible(true);
            lock.advance(first()+1);
            lock.advance(first()+2);
            first.setInvisible(false);
            lock.advance(first()+3);
            f.mob(2,8);
            lock.advance(first()+interval());
            h.assertTrue(lock.release()==2,"Presentation changed the number of arrows");
            h.assertTrue(f.events.stream().map(CrossbowLockEvent::stage).toList().equals(List.of(
                    CrossbowLockEvent.Stage.SEARCH,CrossbowLockEvent.Stage.LOCK,CrossbowLockEvent.Stage.HIDE,
                    CrossbowLockEvent.Stage.RESTORE,CrossbowLockEvent.Stage.LOCK,CrossbowLockEvent.Stage.RELEASE)),
                    "Unexpected search, loss, reacquisition, or shot cue");
            h.assertTrue(f.events.subList(1,4).stream().allMatch(e->e.slot()==0)
                    && f.events.get(4).slot()==1,"Slot identity changed during visibility transitions");
            h.succeed();
        }
    }

    @GameTest(template=ARENA,timeoutTicks=20)
    public static void dryReleaseAndInterruptedDrawEachUnloadOnce(GameTestHelper h) {
        try (var f=new Fixture(h)) {
            var empty=f.lock(60);
            h.assertTrue(empty.release()==0,"Empty search fired an arrow");
            empty.cancel();
            var early=new CrossbowLock(f.player,2);
            early.cancel(); early.cancel();
            h.assertTrue(f.events.stream().map(CrossbowLockEvent::stage).toList().equals(List.of(
                    CrossbowLockEvent.Stage.SEARCH,CrossbowLockEvent.Stage.CANCEL,CrossbowLockEvent.Stage.CANCEL)),
                    "A dry/interrupted draw emitted a shot or duplicate cue");
            h.succeed();
        }
    }
    private static int first(){return dev.combatprototype.config.TrialProfiles.earlyCrossbow()?52:70;}
    private static int interval(){return dev.combatprototype.config.TrialProfiles.earlyCrossbow()?16:10;}
    private static int search(){return dev.combatprototype.config.TrialProfiles.earlyCrossbow()?40:60;}
    private CrossbowGameTests(){}
}
