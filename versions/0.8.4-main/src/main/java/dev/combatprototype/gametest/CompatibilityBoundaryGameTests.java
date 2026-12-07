package dev.combatprototype.gametest;

import com.mojang.authlib.GameProfile;
import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.ForcedHealthDamage;
import dev.combatprototype.compatibility.EntityControlAdapter;
import dev.combatprototype.compatibility.EntityFreezeAdapter;
import dev.combatprototype.compatibility.SlashTargetAdapter;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Public adapter contracts on real entities; does not claim compatibility with an uninstalled boss. */
@GameTestHolder(CombatMod.ID) @PrefixGameTestTemplate(false)
public final class CompatibilityBoundaryGameTests {
    private static ResourceLocation id(){return ResourceLocation.fromNamespaceAndPath(CombatMod.ID,"test/adapter/"+UUID.randomUUID());}
    private static Cow cow(GameTestHelper h){
        Cow cow=new Cow(EntityType.COW,h.getLevel());cow.setPos(h.absoluteVec(new Vec3(8.5,2,8.5)));
        cow.getPersistentData().putInt("foreign",73);return cow;
    }
    private static void clear(Cow cow){StunManager.cancel(cow);EntityFreezeManager.clear(cow);cow.discard();}
    private static ServerTickEvent.Post post(GameTestHelper h){return new ServerTickEvent.Post(()->true,h.getLevel().getServer());}

    @GameTest(template="stage_two_arena",timeoutTicks=20)
    public static void slashAdapterMapsOneCoreAndResolutionFailureDoesNotFallThrough(GameTestHelper h){
        Cow struck=cow(h),core=cow(h);var id=id();int[] calls={0};
        var attacker=FakePlayerFactory.get(h.getLevel(),new GameProfile(UUID.randomUUID(),"AdapterBoundary"));
        core.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200);core.setHealth(200);
        core.getAttribute(Attributes.ARMOR).setBaseValue(30);
        ForcedHealthDamage.registerAdapter(id,new SlashTargetAdapter(){
            public boolean supports(Entity entity){return entity==struck;}
            public LivingEntity healthCore(Entity entity){return core;}
            public void subtractHealth(net.minecraft.server.level.ServerPlayer player,LivingEntity entity,float amount){calls[0]++;SlashTargetAdapter.super.subtractHealth(player,entity,amount);}
        });
        try{
            var target=ForcedHealthDamage.resolve(struck);
            h.assertTrue(target!=null&&target.core()==core&&ForcedHealthDamage.apply(attacker,target,100),"Public core/write adapter did not execute");
            h.assertTrue(calls[0]==1&&core.getHealth()==100&&struck.getHealth()==struck.getMaxHealth(),"Core health was reduced twice or through armor");
            ForcedHealthDamage.unregisterAdapter(id);
            ForcedHealthDamage.registerAdapter(id,new SlashTargetAdapter(){
                public boolean supports(Entity entity){return entity==struck;}
                public LivingEntity healthCore(Entity entity){throw new IllegalStateException("expected adapter resolution failure");}
            });
            h.assertTrue(ForcedHealthDamage.resolve(struck)==null&&core.getHealth()==100,"Failed resolution fell through to a different health body");
            h.succeed();
        }finally{ForcedHealthDamage.unregisterAdapter(id);clear(struck);clear(core);}
    }

    @GameTest(template="stage_two_arena",timeoutTicks=20)
    public static void failedStunStartReleasesPartialAdapterOnceAndKeepsBaseHold(GameTestHelper h){stunFailure(h,true);}
    @GameTest(template="stage_two_arena",timeoutTicks=20)
    public static void failedStunTickReleasesOnlyAdapterAndKeepsIndependentHolds(GameTestHelper h){stunFailure(h,false);}
    private static void stunFailure(GameTestHelper h,boolean startFailure){
        Cow cow=cow(h);var id=id();int[] starts={0},ticks={0},ends={0};
        StunManager.registerAdapter(id,new EntityControlAdapter(){
            public boolean supports(LivingEntity entity){return entity==cow;}
            public void onStunStarted(LivingEntity entity){starts[0]++;entity.getPersistentData().putBoolean("owned",true);if(startFailure)throw new IllegalStateException("expected stun start failure");}
            public void tickStunned(LivingEntity entity){ticks[0]++;throw new IllegalStateException("expected stun tick failure");}
            public void onStunEnded(LivingEntity entity){ends[0]++;entity.getPersistentData().remove("owned");}
        });
        try{
            try(var first=StunManager.holdFor(cow,40);var second=StunManager.holdFor(cow,80)){
                StunManager.serverTick(post(h));StunManager.serverTick(post(h));
                h.assertTrue(starts[0]==1&&ticks[0]==(startFailure?0:1)&&ends[0]==1,"Failed binding was retried or cleanup was missed");
                h.assertTrue(StunManager.isStunned(cow)&&StunManager.remainingTicks(cow)>=80,"Adapter failure removed independent base control");
                first.close();h.assertTrue(StunManager.isStunned(cow),"First hold cleared second hold");
                h.assertTrue(!cow.getPersistentData().contains("owned")&&cow.getPersistentData().getInt("foreign")==73,"Cleanup lost unrelated state");
            }
            h.assertTrue(!StunManager.isStunned(cow)&&ends[0]==1,"Adapter cleanup ran twice on final release");h.succeed();
        }finally{StunManager.unregisterAdapter(id);clear(cow);}
    }

    @GameTest(template="stage_two_arena",timeoutTicks=20)
    public static void failedFreezeStartCleansPartialAdapterWithoutRemovingSources(GameTestHelper h){freezeFailure(h,true);}
    @GameTest(template="stage_two_arena",timeoutTicks=20)
    public static void failedFreezeTickCleansOnlyAdapterAndKeepsOtherSource(GameTestHelper h){freezeFailure(h,false);}
    private static void freezeFailure(GameTestHelper h,boolean startFailure){
        Cow cow=cow(h);var id=id();UUID first=UUID.randomUUID(),second=UUID.randomUUID();
        int[] starts={0},ticks={0},ends={0};
        EntityFreezeManager.registerAdapter(id,new EntityFreezeAdapter(){
            public boolean supports(Entity entity){return entity==cow;}
            public void onFrozen(Entity entity){starts[0]++;entity.getPersistentData().putBoolean("owned",true);if(startFailure)throw new IllegalStateException("expected freeze start failure");}
            public void tickFrozen(Entity entity){ticks[0]++;throw new IllegalStateException("expected freeze tick failure");}
            public void onThawed(Entity entity){ends[0]++;entity.getPersistentData().remove("owned");}
        });
        try{
            EntityFreezeManager.addSource(cow,first);EntityFreezeManager.addSource(cow,second);
            EntityFreezeManager.tick(post(h));EntityFreezeManager.tick(post(h));
            h.assertTrue(starts[0]==1&&ticks[0]==(startFailure?0:1)&&ends[0]==1,"Freeze adapter was retried or failed cleanup");
            h.assertTrue(EntityFreezeManager.isFrozen(cow)&&EntityFreezeManager.hasSource(cow,second),"Failure removed base freeze");
            EntityFreezeManager.removeSource(cow,first);h.assertTrue(EntityFreezeManager.isFrozen(cow),"First source thawed second source");
            h.assertTrue(!cow.getPersistentData().contains("owned")&&cow.getPersistentData().getInt("foreign")==73,"Cleanup restored unrelated NBT");
            EntityFreezeManager.removeSource(cow,second);h.assertTrue(!EntityFreezeManager.isFrozen(cow)&&ends[0]==1,"Last source repeated cleanup");h.succeed();
        }finally{EntityFreezeManager.unregisterAdapter(id);clear(cow);}
    }
    private CompatibilityBoundaryGameTests(){}
}
