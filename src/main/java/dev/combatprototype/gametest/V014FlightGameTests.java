package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.defense.TimeStopOwnerFlight;
import dev.combatprototype.defense.TimeStopManager;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForgeMod;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID) @PrefixGameTestTemplate(false)
public final class V014FlightGameTests {
    private static final String ARENA="stage_two_arena";
    private static AttributeModifier foreign() { return new AttributeModifier(ResourceLocation.fromNamespaceAndPath("testflight","wings"),1,AttributeModifier.Operation.ADD_VALUE); }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void groundGrantAndRadiusExitDoNotChangeVanillaPermission(GameTestHelper h) {
        try(var f=new StageEightPunchGameTests.Fixture(h)) {
            var p=f.player; var run=TimeStopManager.start(p);
            h.assertTrue(run.isActive() && TimeStopOwnerFlight.owns(p) && p.mayFly() && !p.getAbilities().mayfly && !p.getAbilities().flying,"Ground grant forced takeoff or replaced vanilla permissions");
            p.setPos(f.at.add(32,0,0)); h.assertTrue(!run.isActive() && !p.mayFly() && !TimeStopOwnerFlight.owns(p),"Leaving radius retained flight");
        } h.succeed();
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void airborneGrantPreservesHorizontalMotionAndProtectsOnlyFirstLanding(GameTestHelper h) {
        try(var f=new StageEightPunchGameTests.Fixture(h)) {
            var p=f.player; for(int dy=0;dy<=6;dy++) p.level().setBlockAndUpdate(net.minecraft.core.BlockPos.containing(f.at).above(dy),net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
            p.setPos(f.at.add(0,3,0)); p.setOnGround(false); p.setDeltaMovement(.25,-.8,-.3);
            var run=TimeStopManager.start(p); h.assertTrue(p.getAbilities().flying && p.getDeltaMovement().distanceTo(new Vec3(.25,0,-.3))<1e-6,"Grant did not suspend fall in place: flying="+p.getAbilities().flying+", onGround="+p.onGround()+", velocity="+p.getDeltaMovement());
            p.setDeltaMovement(.4,.2,.1); h.assertTrue(run.isActive() && p.getDeltaMovement().y>.19,"Flight overwrote intentional movement");
            run.stop(); h.assertTrue(!p.mayFly() && !p.getAbilities().flying,"Unrelated permission stuck after release");
            p.setPos(f.at); p.setOnGround(true); float hp=p.getHealth(); p.causeFallDamage(8,1,p.damageSources().fall());
            h.assertTrue(p.getHealth()==hp,"First landing dealt damage"); p.invulnerableTime=0; p.causeFallDamage(8,1,p.damageSources().fall());
            h.assertTrue(p.getHealth()<hp,"Second independent fall was also protected");
        } h.succeed();
    }
    @GameTest(template=ARENA,timeoutTicks=20)
    public static void creativeAndForeignFlightSurviveSourceRemoval(GameTestHelper h) {
        try(var f=new StageEightPunchGameTests.Fixture(h)) {
            var p=f.player; var attr=p.getAttribute(NeoForgeMod.CREATIVE_FLIGHT); var other=foreign();
            p.getAbilities().mayfly=true; p.getAbilities().flying=true;
            var run=TimeStopManager.start(p); run.stop(); h.assertTrue(p.getAbilities().mayfly && p.getAbilities().flying && !TimeStopOwnerFlight.owns(p),"Vanilla flight lost");
            p.getAbilities().mayfly=false; p.getAbilities().flying=false; run=TimeStopManager.start(p);
            attr.addTransientModifier(other); p.getAbilities().flying=true; run.stop();
            h.assertTrue(p.mayFly() && p.getAbilities().flying && attr.getModifier(other.id())!=null && !TimeStopOwnerFlight.owns(p),"Flight added by another source during stop was lost");
            attr.removeModifier(other.id()); p.getAbilities().flying=false;
        } h.succeed();
    }
}
