package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.ForcedHealthDamage;
import dev.combatprototype.attack.SlashHit;
import dev.combatprototype.attack.SwordSlashHandler;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.*;
import dev.combatprototype.network.ParryInputPayload;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID) @PrefixGameTestTemplate(false)
public final class V014ConsistencyGameTests {
    private static final String ARENA = "stage_two_arena";
    private static SlashHit.Result hit(ServerPlayer p, LivingEntity target) {
        return SlashHit.resolve(p, target, ForcedHealthDamage.resolve(target), 60);
    }
    private static void press(ServerPlayer p) {
        ParryManager.handle(p, new ParryInputPayload(1, ParryInputPayload.PRESS, ParryManager.clock(p)));
    }
    @GameTest(template=ARENA, batch="v014_slash_transactions")
    public static void armorAndIframesOnlyAffectFirstComponent(GameTestHelper h) {
        try (var f = new StageEightPunchGameTests.Fixture(h)) {
            var plain=f.mob(-1,0,2); var armor=f.mob(0,0,2); var iframe=f.mob(1,0,2);
            armor.getAttribute(Attributes.ARMOR).setBaseValue(20);
            iframe.hurt(iframe.damageSources().magic(), 9); float before=iframe.getHealth();
            h.assertTrue(hit(f.player, plain)==SlashHit.Result.HIT && plain.getHealth()==39, "Unarmored: expected 1+60");
            hit(f.player,armor);
            h.assertTrue(armor.getHealth()>39 && armor.getHealth()<40,"Armor must mitigate only 1: "+armor.getHealth());
            hit(f.player,iframe);
            h.assertTrue(iframe.getHealth()==before-60,"Vanilla i-frame swallowed direct HP or double-applied normal");
            h.succeed();
        }
    }
    @GameTest(template=ARENA, batch="v014_slash_terminal")
    public static void lethalOrdinaryComponentCannotStrikeTotemSurvivorAgain(GameTestHelper h) {
        try (var f=new StageEightPunchGameTests.Fixture(h)) {
            var survivor=f.mob(0,0,2); survivor.setHealth(.5F); survivor.setItemInHand(InteractionHand.OFF_HAND,new ItemStack(Items.TOTEM_OF_UNDYING));
            var dead=f.mob(1,0,2); dead.setHealth(.5F);
            h.assertTrue(hit(f.player,survivor)==SlashHit.Result.TERMINAL && survivor.isAlive() && survivor.getHealth()==1 && survivor.getOffhandItem().isEmpty(),"Second component killed a totem survivor");
            h.assertTrue(hit(f.player,dead)==SlashHit.Result.TERMINAL && !dead.isAlive() && dead.getKillCredit()==f.player,"First component death not credited once");
            h.succeed();
        }
    }
    @GameTest(template=ARENA, batch="v014_slash_counter", timeoutTicks=32)
    public static void lowHpCounterOnSixthPlayableTickBlocksEntireSlash(GameTestHelper h) {
        var f=new V0138TimeStopGameTests.Fixture(h);
        try {
            var b=f.other(0,3); f.start(); b.setHealth(.5F); b.setItemInHand(InteractionHand.OFF_HAND,new ItemStack(Items.TOTEM_OF_UNDYING)); press(b);
            h.runAfterDelay(5,()->{try {
                h.assertTrue(hit(f.caster,b)==SlashHit.Result.REJECTED && TimeStopManager.isOwnerActive(b) && !f.original.isActive(),"+5 did not swap time");
                h.assertTrue(b.getHealth()==.5F && !b.getOffhandItem().isEmpty() && !StunManager.isStunned(b),"Parried contact touched HP, totem or stun");
                h.succeed();
            } finally {f.close();}});
        } catch(RuntimeException|Error e) { f.close(); throw e; }
    }
    @GameTest(template=ARENA, batch="v014_slash_group", timeoutTicks=32)
    public static void onePhaseParryDoesNotProtectNeighborOrLeaveVelocity(GameTestHelper h) {
        var f=new V0138TimeStopGameTests.Fixture(h); var b=f.other(-.65,2.8);
        var provider=ResourceLocation.fromNamespaceAndPath(CombatMod.ID,"test/slash/"+b.getUUID());
        ParryEffects.register(provider,new ParryEffects.Provider(){
            public boolean supports(ServerPlayer p,ParryOutcome o){return p==b;}
            public ParryEffects.RunningEffect start(ServerPlayer p,ParryOutcome o){return BuiltinDefenseEffects.activate(p,o);}
        });
        try {
            var neighbor=f.base.mob(.7,0,2.8); f.caster.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.IRON_SWORD)); b.setHealth(.5F); press(b);
            h.runAfterDelay(3,()->{try {
                b.setDeltaMovement(.5,.75,-.4); SwordSlashHandler.start(f.caster,228);
                h.assertTrue(b.getHealth()==.5F && b.getLastHurtByMob()!=f.caster && !StunManager.isStunned(b),"Slash leaked through the live phase parry");
                h.assertTrue(b.getDeltaMovement().equals(Vec3.ZERO),"Parry retained incoming velocity");
                h.assertTrue(neighbor.getHealth()==40 && StunManager.isStunned(neighbor),"A parry suppressed the other target");
                b.setDeltaMovement(.2,0,.4); h.assertTrue(b.getDeltaMovement().horizontalDistanceSqr()>0,"Unrelated later movement was suppressed");
                h.succeed();
            }finally{SwordSlashHandler.cancel(f.caster);ParryEffects.unregister(provider);f.close();}});
        } catch(RuntimeException|Error e){ParryEffects.unregister(provider);f.close();throw e;}
    }
    private enum Derived { HEAVY, FLASH, SUSANOO, GRAB }
    private static void counterDerived(GameTestHelper h, Derived skill) {
        var f = new V0138TimeStopGameTests.Fixture(h);
        var channel = skill == Derived.SUSANOO ? NextSkillGameTests.derivedChannel(f.caster) : null;
        try {
            var victim = f.other(0, 2);
            if (skill == Derived.SUSANOO) f.caster.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            f.start();
            press(victim);
            Vec3 position = victim.position();
            float hp = victim.getHealth();
            if (skill == Derived.HEAVY || skill == Derived.FLASH) {
                dev.combatprototype.attack.PunchHandler.released(new dev.combatprototype.attack.ChargedAttackReleasedEvent(
                        f.caster, dev.combatprototype.state.ChargeKind.PUNCH, 60, 83, skill == Derived.FLASH));
            } else {
                long pressTime = System.nanoTime();
                for (long token = 1; token <= 2; token++) {
                    dev.combatprototype.charge.ChargeManager.handle(f.caster, new dev.combatprototype.network.ChargeInputPayload(
                            token, dev.combatprototype.network.ChargeInputPayload.START, victim.getId()), pressTime + token * 1000);
                    dev.combatprototype.charge.ChargeManager.handle(f.caster, new dev.combatprototype.network.ChargeInputPayload(
                            token, dev.combatprototype.network.ChargeInputPayload.RELEASE, victim.getId()), pressTime + token * 1000 + 1);
                }
            }
            h.assertTrue(TimeStopManager.isOwnerActive(victim) && !f.original.isActive(), skill + " did not transfer its own time stop");
            h.assertTrue(victim.getHealth() == hp && victim.position().equals(position) && !StunManager.isStunned(victim)
                    && !StunManager.hasControlLease(victim) && !dev.combatprototype.attack.TimeStopGrabManager.isActorActive(f.caster)
                    && !SusanooManager.isActorActive(f.caster), skill + " left damage, movement or control");
            h.succeed();
        } finally { f.close(); if (channel != null) channel.finishAndReleaseAll(); }
    }
    @GameTest(template=ARENA, batch="v014_heavy_counter")
    public static void chargedPunchCanReverseTime(GameTestHelper h) { counterDerived(h, Derived.HEAVY); }
    @GameTest(template=ARENA, batch="v014_flash_counter")
    public static void blackFlashCanReverseTime(GameTestHelper h) { counterDerived(h, Derived.FLASH); }
    @GameTest(template=ARENA, batch="v014_susanoo_counter")
    public static void realSusanooContactCanReverseTimeBeforeThePull(GameTestHelper h) { counterDerived(h, Derived.SUSANOO); }
    @GameTest(template=ARENA, batch="v014_grab_counter")
    public static void realGripCanReverseTimeBeforeTheThreePunches(GameTestHelper h) { counterDerived(h, Derived.GRAB); }
    private static void cutAgainstLiveCounter(GameTestHelper h, boolean perfect) {
        var f = new V0138TimeStopGameTests.Fixture(h);
        var p = f.caster;
        var victim = f.other(0, 3);
        victim.getAttribute(Attributes.MAX_HEALTH).setBaseValue(400);
        victim.setHealth(400);
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        try {
            f.start();
            p.setShiftKeyDown(true);
            h.assertTrue(dev.combatprototype.dimensioncut.DimensionCutManager.start(p, 71), "Could not start actual cut");
            int release = perfect ? 40 : 44;
            for (int beat = 10; beat < release; beat += 10)
                h.runAfterDelay(beat, () -> dev.combatprototype.dimensioncut.DimensionCutManager.keepAlive(p, 71));
            h.runAfterDelay(release, () -> {
                try {
                    h.assertTrue(dev.combatprototype.dimensioncut.DimensionCutManager.release(p, 71), "Cut never released");
                    var cut = dev.combatprototype.dimensioncut.DimensionCutManager.snapshot(p);
                    int remaining = Math.toIntExact(cut.performanceEnds() - ParryManager.clock(p));
                    h.assertTrue(cut.targetCount() > 0 && remaining > 5, "Cut failed to include a real target");
                    h.runAfterDelay(remaining - 3, () -> {
                        h.assertTrue(dev.combatprototype.control.EntityFreezeManager.isFrozen(victim), "Target already thawed");
                        press(victim);
                    });
                    h.runAfterDelay(remaining + 2, () -> { try {
                        float expected = perfect ? 115.5F : 69;
                        h.assertTrue(victim.getHealth() == 400 - expected && !TimeStopManager.isOwnerActive(victim)
                                && ParryManager.counterCooldownRemaining(victim) == 0, "Formal settlement was countered: hp=" + victim.getHealth());
                        h.succeed();
                    } finally { f.close(); } });
                } catch (RuntimeException | Error failure) { f.close(); throw failure; }
            });
        } catch (RuntimeException | Error failure) { f.close(); throw failure; }
    }
    @GameTest(template=ARENA, batch="v014_normal_cut_counter", timeoutTicks=170)
    public static void normalDimensionCutSettlesInsideAnArmedEnemyCounter(GameTestHelper h) { cutAgainstLiveCounter(h, false); }
    @GameTest(template=ARENA, batch="v014_perfect_cut_counter", timeoutTicks=170)
    public static void perfectDimensionCutSettlesInsideAnArmedEnemyCounter(GameTestHelper h) { cutAgainstLiveCounter(h, true); }
}
