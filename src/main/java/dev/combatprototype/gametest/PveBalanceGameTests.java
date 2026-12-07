package dev.combatprototype.gametest;
import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.*;
import dev.combatprototype.ultimate.UltimateCooldown;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.*;
import net.minecraft.world.item.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.*;
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class PveBalanceGameTests {
    @GameTest(template="stage_two_arena", templateNamespace="combatprototype_23a")
    public static void equippedPanelAndArmorPerNode(GameTestHelper helper){
        var f=new StageSevenGrabGameTests.Fixture(helper,EntityType.ZOMBIE);
        try {
            var p=f.player;var mob=f.target;
            mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(500);
            Item[][] gear={{Items.AIR,Items.AIR,Items.AIR,Items.AIR,Items.WOODEN_SWORD},{Items.IRON_BOOTS,Items.IRON_LEGGINGS,Items.IRON_CHESTPLATE,Items.IRON_HELMET,Items.IRON_SWORD},{Items.NETHERITE_BOOTS,Items.NETHERITE_LEGGINGS,Items.NETHERITE_CHESTPLATE,Items.NETHERITE_HELMET,Items.NETHERITE_SWORD}};
            var slots=new EquipmentSlot[]{EquipmentSlot.FEET,EquipmentSlot.LEGS,EquipmentSlot.CHEST,EquipmentSlot.HEAD};
            for(int tier=0;tier<3;tier++){
                for(int i=0;i<4;i++)p.setItemSlot(slots[i],new ItemStack(gear[tier][i]));
                p.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(gear[tier][4]));
                var stats=PveDamage.snapshot(p);
                helper.assertTrue(stats.sword()==4+2*tier && stats.fist()==new double[]{1,2.5,3}[tier],"sword or worn armor snapshot: "+stats);
                for(int armor=0;armor<3;armor++){
                    int defense=new int[]{0,15,20}[armor], toughness=armor==2?12:0;
                    mob.getAttribute(Attributes.ARMOR).setBaseValue(defense);mob.getAttribute(Attributes.ARMOR_TOUGHNESS).setBaseValue(toughness);
                    mob.setHealth(500);mob.invulnerableTime=0;
                    SlashHit.resolve(p,mob,ForcedHealthDamage.resolve(mob),stats.sword(2.5),stats.direct(1));
                    double expected=PveDamage.against(PveDamage.Move.HEAVY_SLASH,stats,defense,toughness);
                    helper.assertTrue(Math.abs(500-mob.getHealth()-expected)<.002,"slash tier="+tier+" targetArmor="+defense+" expected="+expected+" hp="+mob.getHealth());
                }
            }
            p.getAttribute(Attributes.ATTACK_DAMAGE).addTransientModifier(new AttributeModifier(ResourceLocation.fromNamespaceAndPath(CombatMod.ID,"qa_bonus"),12,AttributeModifier.Operation.ADD_VALUE));
            var high=PveDamage.snapshot(p);
            helper.assertTrue(high.sword()==20 && high.sword(2.5)+high.direct(1)==122 && high.sword(4)==80 && high.sword(8)==160,"high panel counted incorrectly "+high);
            mob.getAttribute(Attributes.ARMOR).setBaseValue(0);
            mob.setHealth(500);
            mob.invulnerableTime = 0;
            SlashHit.resolve(p, mob, ForcedHealthDamage.resolve(mob), high.sword(2.5), high.direct(1));
            helper.assertTrue(Math.abs(mob.getHealth() - 378) < .002F, "S=20 heavy slash failed to remove 122 HP");
            helper.succeed();
        } finally {f.close();}
    }
    @GameTest(template="stage_two_arena")
    public static void twoSavedDeadlinesAndMiss(GameTestHelper helper){
        var f=new StageSevenGrabGameTests.Fixture(helper,EntityType.ZOMBIE);
        try{
            var p=f.player;var cut=UltimateCooldown.Kind.DIMENSION_CUT;var slam=UltimateCooldown.Kind.BODYSLAM;
            long now=dev.combatprototype.defense.ParryManager.clock(p);
            UltimateCooldown.start(p,cut);
            helper.assertTrue(UltimateCooldown.deadline(p,slam)==0 && UltimateCooldown.deadline(p,cut)==now+3600,"cut incorrectly wrote slam");
            UltimateCooldown.start(p,slam);
            for(var kind:UltimateCooldown.Kind.values()){
                long saved=UltimateCooldown.deadline(p,kind);
                helper.assertTrue(UltimateCooldown.remainingAt(saved,now+3599)==1 && UltimateCooldown.remainingAt(saved,now+3600)==0,"3600 boundary "+kind);
            }
            UltimateCooldown.miss(p);
            helper.assertTrue(UltimateCooldown.deadline(p,slam)==now+300 && UltimateCooldown.deadline(p,cut)==now+3600,"miss did not only replace slam");
            helper.succeed();
        }finally{f.close();}
    }
    @GameTest(template="stage_two_arena",timeoutTicks=85)
    public static void chargedStepConsumesOnlyMobility(GameTestHelper helper){
        var f=new StageSevenGrabGameTests.Fixture(helper,EntityType.ZOMBIE);
        var player=f.player;var origin=player.position();
        var charge=dev.combatprototype.network.ChargeInputPayload.START;
        f.input(1,charge);
        for(int tick=1;tick<=64;tick++){
            int index=tick;
            f.after(tick,()->{
                if(index==40){
                    long now=dev.combatprototype.defense.ParryManager.clock(player);
                    var timeline=dev.combatprototype.defense.ParryManager.timeline(player);timeline.pressAt(1,now-31,now);timeline.advance(now);
                    dev.combatprototype.defense.ParryManager.handle(player,new dev.combatprototype.network.ParryInputPayload(2,dev.combatprototype.network.ParryInputPayload.COOLDOWN_PRESS,now,0,0,1));
                    helper.assertTrue(dev.combatprototype.defense.MicroDodgeManager.cooldownRemaining(player)==40 && dev.combatprototype.defense.MicroDodgeManager.protectionRemaining(player)==0,"step acquired immunity or did not spend its cooldown");
                }
                f.input(1,dev.combatprototype.network.ChargeInputPayload.KEEP_ALIVE);
                dev.combatprototype.charge.ChargeManager.tick(new net.neoforged.neoforge.event.tick.PlayerTickEvent.Pre(player));
                if(index==45){
                    helper.assertTrue(dev.combatprototype.charge.ChargeManager.isCharging(player) && Math.abs(player.getX()-origin.x-1)<.002,"charge canceled or lateral motion wrong: "+player.position());
                    helper.assertTrue(dev.combatprototype.control.StunManager.remainingTicks(f.target)==0,"step stunned target");
                }
                if(index==64){f.input(1,dev.combatprototype.network.ChargeInputPayload.RELEASE);f.close();helper.succeed();}
            });
        }
    }
    @GameTest(template="stage_two_arena",batch="pve_zombie_trial",timeoutTicks=55)
    public static void vanillaZombiePairedTrial(GameTestHelper helper){
        var f=new StageSevenGrabGameTests.Fixture(helper,EntityType.ZOMBIE);
        var zombie=(net.minecraft.world.entity.monster.Zombie)f.target;var player=f.player;
        zombie.setTarget(player);zombie.setPos(player.position().add(0,0,1));zombie.setYRot(180);
        var setting=dev.combatprototype.config.CombatConfig.ZOMBIE_WINDUP;
        boolean original=setting.get();var start=player.position();
        Runnable swing=()->{
            player.invulnerableTime=0;
            var goal=new net.minecraft.world.entity.ai.goal.ZombieAttackGoal(zombie,1,false);
            try{
                var call=net.minecraft.world.entity.ai.goal.MeleeAttackGoal.class.getDeclaredMethod("checkAndPerformAttack",LivingEntity.class);
                call.setAccessible(true);call.invoke(goal,player);
            }catch(ReflectiveOperationException error){throw new IllegalStateException(error);}
        };
        Runnable restore=()->{setting.set(original);f.close();};
        java.util.function.BiConsumer<Integer,Runnable> after=(when,body)->helper.runAfterDelay(when,()->{try{body.run();}catch(RuntimeException|Error failure){restore.run();throw failure;}});
        float[] hp={player.getHealth()};
        try{
            setting.set(false);swing.run();
            helper.assertTrue(player.getHealth()<hp[0],"baseline did not strike immediately");
            hp[0]=player.getHealth();player.setDeltaMovement(0,0,0);player.setPos(start);setting.set(true);swing.run();
            helper.assertTrue(player.getHealth()==hp[0],"trial hit at startup");
        }catch(RuntimeException|Error error){restore.run();throw error;}
        after.accept(7,()->helper.assertTrue(player.getHealth()==hp[0],"trial hit before tick 8"));
        after.accept(10,()->{helper.assertTrue(player.getHealth()<hp[0],"unmoved target escaped valid strike");hp[0]=player.getHealth();player.setDeltaMovement(0,0,0);player.setPos(start);swing.run();});
        after.accept(16,()->player.setPos(start.add(1,0,0)));
        after.accept(20,()->{helper.assertTrue(player.getHealth()==hp[0],"late sidestep outside locked path still hit");player.setPos(start);swing.run();dev.combatprototype.defense.ZombieTrial.interrupt(zombie);});
        after.accept(30,()->{helper.assertTrue(player.getHealth()==hp[0],"interrupted attack landed");restore.run();helper.succeed();});
    }
    private PveBalanceGameTests(){}
}
