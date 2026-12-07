package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.OrdinaryMelee.Contact;
import dev.combatprototype.charge.ChargeManager;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID) @PrefixGameTestTemplate(false)
public final class V014MissRecoveryGameTests {
    @GameTest(template="stage_two_arena",timeoutTicks=20)
    public static void settledMissConsumesCooldownButBlockedAndGroupContactsAreNotMisses(GameTestHelper h) {
        try(var f=new StageEightPunchGameTests.Fixture(h)) {
            var p=f.player; p.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.IRON_SWORD));
            h.assertTrue(ChargeManager.resolveOrdinary(p,-1)==Contact.EMPTY && p.getAttackStrengthScale(0)==0,"Empty sword volume must spend original attack ticker");
            var first=f.mob(0,0,2);first.setInvulnerable(true);
            h.assertTrue(ChargeManager.resolveOrdinary(p,-1)==Contact.CONTACT && first.getHealth()==100,"An invulnerable contact is not a pursuit miss");
            var second=f.mob(.4,0,2);p.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            h.assertTrue(ChargeManager.resolveOrdinary(p,-1)==Contact.CONTACT && second.getHealth()<100,"One legal contact suppresses recovery for entire sweep");
            first.setPos(f.at.add(0,0,20));second.discard();
            h.assertTrue(ChargeManager.resolveOrdinary(p,first.getId())==Contact.EMPTY,"Stale cursor id must not fabricate contact");
            p.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.IRON_AXE));
            h.assertTrue(ChargeManager.resolveOrdinary(p,-1)==Contact.UNHANDLED,"Other weapons must not receive fist/sword miss rewards");
            h.succeed();
        }
    }
}
