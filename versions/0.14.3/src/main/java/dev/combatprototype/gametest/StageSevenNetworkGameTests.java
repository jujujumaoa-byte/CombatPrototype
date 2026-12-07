package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.network.GrabStatePayload;
import dev.combatprototype.network.StunStatePayload;
import dev.combatprototype.network.InputValidationPlanPayload;
import dev.combatprototype.network.InputValidationReplyPayload;
import dev.combatprototype.network.FinisherInputPayload;
import dev.combatprototype.network.FinisherStatePayload;
import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageSevenNetworkGameTests {
    @GameTest(template="empty",timeoutTicks=20)
    public static void finisherCodecKeepsWeaponComponentsPathIdentityAndMilestones(GameTestHelper h){
        var b=new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess(),ConnectionType.NEOFORGE);
        try{
            var in=new FinisherInputPayload(99,FinisherInputPayload.PRESS,77,123);FinisherInputPayload.CODEC.encode(b,in);h.assertTrue(in.equals(FinisherInputPayload.CODEC.decode(b)),"Finisher press codec");
            var sword=new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_SWORD);sword.setDamageValue(7);
            var points=java.util.List.of(new net.minecraft.world.phys.Vec3(1,2,3),new net.minecraft.world.phys.Vec3(3,2,7));
            var state=new FinisherStatePayload(1,UUID.randomUUID(),2,UUID.randomUUID(),UUID.randomUUID(),ResourceLocation.parse("minecraft:overworld"),99,123,36,1,FinisherStatePayload.BEGIN,-1,true,UUID.randomUUID(),6,48,0,sword,points,"");
            FinisherStatePayload.CODEC.encode(b,state);var decoded=FinisherStatePayload.CODEC.decode(b);
            h.assertTrue(decoded.actorUuid().equals(state.actorUuid())&&decoded.targetUuid().equals(state.targetUuid())&&decoded.source().equals(state.source())&&decoded.path().equals(points),"Finisher identity/path codec");
            h.assertTrue(net.minecraft.world.item.ItemStack.isSameItemSameComponents(decoded.sword(),sword),"Sword snapshot components lost");
            var returned=decoded.sword();returned.setDamageValue(100);h.assertTrue(decoded.sword().getDamageValue()==7,"Exposed mutable sword snapshot");
            h.assertTrue(b.readableBytes()==0,"Finisher codec unread data");h.succeed();
        }finally{b.release();}
    }
    @GameTest(template = "empty", timeoutTicks = 20)
    public static void optionalInputValidationCodecRetainsRunAndScenario(GameTestHelper h) {
        var b = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.NEOFORGE);
        try {
            for (int scenario = -1; scenario < InputValidationCase.values().length; scenario++) {
                var plan = new InputValidationPlanPayload(Long.MAX_VALUE, scenario, 123);
                InputValidationPlanPayload.CODEC.encode(b, plan);
                h.assertTrue(plan.equals(InputValidationPlanPayload.CODEC.decode(b)), "Input plan lost run/scenario");
                var reply = new InputValidationReplyPayload(Long.MAX_VALUE, scenario, scenario % 2 == 0);
                InputValidationReplyPayload.CODEC.encode(b, reply);
                h.assertTrue(reply.equals(InputValidationReplyPayload.CODEC.decode(b)), "Input completion lost identity or result");
            }
            h.assertTrue(b.readableBytes() == 0, "Validation codecs left unread bytes"); h.succeed();
        } finally { b.release(); }
    }
    @GameTest(template = "empty", timeoutTicks = 20)
    public static void grabSnapshotAndOwnedHoldSurviveActualWireCodec(GameTestHelper h) {
        var b = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.NEOFORGE);
        try {
            var dim = ResourceLocation.parse("minecraft:overworld");
            var grab = new GrabStatePayload(2, UUID.randomUUID(), 3, UUID.randomUUID(), dim, 987L, 1234L, (byte) 1, 2, "tracking");
            GrabStatePayload.CODEC.encode(b, grab); h.assertTrue(grab.equals(GrabStatePayload.CODEC.decode(b)), "Grab milestone codec lost identity or sequence");
            var stun = new StunStatePayload(3, grab.targetUuid(), dim, 1, 20, 30, true);
            StunStatePayload.CODEC.encode(b, stun); h.assertTrue(stun.equals(StunStatePayload.CODEC.decode(b)), "Owned control bit was lost");
            h.assertTrue(b.readableBytes() == 0, "Codec left extra bytes"); h.succeed();
        } finally { b.release(); }
    }
}
