package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.zigythebird.playeranim.animation.PlayerAnimResources;
import com.zigythebird.playeranim.animation.PlayerAnimationController;
import com.zigythebird.playeranim.api.PlayerAnimationAccess;
import com.zigythebird.playeranimcore.api.firstPerson.FirstPersonMode;
import com.zigythebird.playeranimcore.enums.PlayState;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.state.ChargeKind;
import dev.combatprototype.visuals.VisualsMod;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid=VisualsMod.ID,value=Dist.CLIENT)
public final class SwordGuardPose {
    private static final ResourceLocation CLIP = ResourceLocation.fromNamespaceAndPath("combatprototype_cspr","cspr_sword_guard");
    private static final Map<UUID,Guard> playing = new HashMap<>();

    private record Guard(AbstractClientPlayer actor, long token, int slot, Item weapon, PlayerAnimationController layer) {
        boolean active() {
            var state = ClientEffects.STATES.get(actor.getUUID());
            return Minecraft.getInstance().level == actor.level() && actor.isAlive() && !actor.isRemoved()
                    && !actor.isSpectator() && !actor.isSleeping() && !actor.isUsingItem()
                    && state != null && state.parryToken == token && state.parryState == 1
                    && !state.held && !state.frozen && state.stun <= 0
                    && actor.getMainHandItem().is(weapon) && (slot < 0 || slot == actor.getInventory().selected)
                    && VisualConfig.ANIMATIONS.get();
        }
        void stop() {
            PlayerAnimationAccess.getPlayerAnimManager(actor).removeLayer(layer);
            layer.stop();
        }
    }
    static void end(UUID id) {
        var previous = playing.remove(id);
        if (previous != null) previous.stop();
    }
    static void begin(AbstractClientPlayer actor, long token) {
        end(actor.getUUID());
        if (!VisualConfig.ANIMATIONS.get() || WeaponClassifier.classify(actor.getMainHandItem()) != ChargeKind.SWORD
                || RepresentativePose.suppressesParry(actor, token) || PlayerAnimResources.getAnimation(CLIP) == null) return;
        var layer = new PlayerAnimationController(actor, (a,d,s) -> PlayState.STOP) {
            @Override public boolean isActive() {
                return super.isActive() && !RepresentativePose.suppressesParry(actor, token);
            }
        };
        CsprPreview.followMainHand(layer,actor);
        layer.setFirstPersonMode(FirstPersonMode.DISABLED);
        if (!layer.triggerAnimation(CLIP)) return;
        PlayerAnimationAccess.getPlayerAnimManager(actor).addAnimLayer(8080,layer);
        int slot = actor == Minecraft.getInstance().player ? actor.getInventory().selected : -1;
        playing.put(actor.getUUID(),new Guard(actor,token,slot,actor.getMainHandItem().getItem(),layer));
    }
    static boolean owns(AbstractClientPlayer actor) {
        var g = playing.get(actor.getUUID());
        return g != null && g.actor == actor && g.active() && !RepresentativePose.suppressesParry(actor, g.token);
    }

    static boolean blocksRepresentative(AbstractClientPlayer actor, long token) {
        var g = playing.get(actor.getUUID());
        return g != null && g.actor == actor && g.token != token && g.active();
    }
    static void applyHand(AbstractClientPlayer actor, InteractionHand hand, PoseStack pose) {
        CsprPreview.wrist(playing.get(actor.getUUID()).layer,actor,hand,pose,true,true);
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        playing.values().removeIf(g -> {
            if (g.active() && !RepresentativePose.suppressesParry(g.actor, g.token)) return false;
            g.stop();
            return true;
        });
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        playing.values().forEach(Guard::stop);
        playing.clear();
    }
    private SwordGuardPose() {}
}
