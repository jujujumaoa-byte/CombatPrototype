package dev.combatprototype.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.gametest.ClientInputValidation;
import dev.combatprototype.gametest.InputValidationCase;
import dev.combatprototype.network.InputValidationPlanPayload;
import dev.combatprototype.network.InputValidationReplyPayload;
import dev.combatprototype.network.ParryStatePayload;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.ClientHooks;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/** Programmatic local-player KeyMapping + real NeoForge event tests, explicitly not physical mouse tests. */
@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class ClientInputValidationRunner {
    private static Run active;
    private static final class Run {
        final InputValidationPlanPayload plan;
        final InputValidationCase scenario;
        final LocalPlayer player;
        final ResourceKey<Level> dimension;
        final InputConstants.Key original;
        final KeyMapping binding;
        int ticks, stage;
        long firstTap;
        ChatScreen ownScreen;
        ParryStatePayload delayedParry;
        boolean sawFinisher;
        boolean ownsForward;
        boolean ownsSneak;
        int crossbowPressedAt;
        int microPressedAt;
        Run(InputValidationPlanPayload p, Minecraft mc) {
            plan = p; scenario = InputValidationCase.values()[p.scenario()]; player = mc.player;
            dimension = player.level().dimension();binding=scenario.micro()||scenario.crossbowNativeUse()?mc.options.keyUse:scenario.finisher()?mc.options.keyDown:mc.options.keyAttack;original = binding.getKey();
        }
    }
    /** One isolated scenario delays effect acknowledgement, never its authoritative server activation. */
    public static boolean deferParry(ParryStatePayload data) {
        Run r = active;
        if (!ClientInputValidation.enabled() || r == null || !r.scenario.delayedAck()) return false;
        r.delayedParry = data; return true;
    }
    public static void receive(InputValidationPlanPayload plan) {
        Minecraft mc = Minecraft.getInstance();
        if (!ClientInputValidation.enabled() || mc.getSingleplayerServer() == null) return;
        if (plan.scenario() == -1) { stop(false, false, "server_finished"); return; }
        if (mc.player == null || mc.level == null || plan.scenario() < 0 || plan.scenario() >= InputValidationCase.values().length) return;
        stop(false, false, "next_plan");
        if (mc.options.keyAttack.isDown() || mc.options.keyUse.isDown()) {
            PacketDistributor.sendToServer(new InputValidationReplyPayload(plan.run(), plan.scenario(), false)); return;
        }
        active = new Run(plan, mc);
        if (active.scenario.rebind) {
            InputConstants.Key g = InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_G);
            for (KeyMapping binding : mc.options.keyMappings) {
                if (binding != active.binding && binding.getKey().equals(g)) {
                    stop(true, false, "G_binding_conflict:" + binding.getName()); return;
                }
            }
            active.binding.setKey(g); KeyMapping.resetMapping();
        }
        LogUtils.getLogger().info("[InputValidationClient] begin case={} run={} binding={}", active.scenario, plan.run(), active.binding.getKey().getName());
        if (active.scenario.nativeInput()) mc.player.sendSystemMessage(Component.literal("Native input probe armed: close chat and physically tap G once. Keep the view still."));
    }

    /** Mirror the real post-keymapping input event. Never calls CombatInputHandler or server attack code. */
    private static void edge(KeyMapping binding, boolean down) {
        InputConstants.Key key = binding.getKey();
        KeyMapping.set(key, down);
        if (down) KeyMapping.click(key);
        if (key.getType() == InputConstants.Type.MOUSE)
            ClientHooks.onMouseButtonPost(key.getValue(), down ? GLFW.GLFW_PRESS : GLFW.GLFW_RELEASE, 0);
        else ClientHooks.onKeyInput(key.getValue(), 0, down ? GLFW.GLFW_PRESS : GLFW.GLFW_RELEASE, 0);
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post e) {
        Run r = active; if (r == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != r.player || mc.level == null || mc.level.dimension() != r.dimension || mc.getConnection() == null) {
            stop(false, false, "lifecycle_changed"); return;
        }
        r.ticks++;
        if (r.ticks > (r.scenario.nativeInput() ? 1220 : 420)) { stop(true, false, "client_timeout"); return; }
        if (r.stage == 0 && (mc.screen != null || !mc.isWindowActive())) return; // allow command chat to close
        if (!mc.isWindowActive() || mc.screen != null && mc.screen != r.ownScreen) { stop(true, false, "focus_or_external_screen"); return; }
        if (r.scenario.nativeInput()) return; // Only a real hardware input can finish this scenario.
        if (r.stage == 0) {
            if (r.ticks < 8 || mc.level.getEntity(r.plan.target()) == null) return;
            if(r.scenario.crossbow()){
                if(r.scenario.crossbowMining()&&!r.scenario.crossbowSneakInterrupt()){
                    if(mc.options.keyShift.isDown()){stop(true,false,"external_sneak_input");return;}
                    edge(mc.options.keyShift,true);r.ownsSneak=true;r.crossbowPressedAt=r.ticks;r.stage=12;return;
                }
                if(r.scenario.crossbowNativeUse()){edge(mc.options.keyUse,true);r.stage=10;return;}
                edge(mc.options.keyAttack,true);r.stage=9;return;
            }
            if(r.scenario.micro()){edge(mc.options.keyUse,true);edge(mc.options.keyUse,false);r.stage=6;return;}
            if (r.scenario.grab||r.scenario.finisher()) { edge(mc.options.keyUse, true); edge(mc.options.keyUse, false); r.stage = 1; }
            else { edge(mc.options.keyAttack, true); r.stage = 2; }
            return;
        }
        if (r.stage == 1) {
            if (r.scenario.delayedAck()) {
                if (r.delayedParry == null || r.delayedParry.state() != ParryStatePayload.EFFECT
                        || r.delayedParry.outcome() != ParryStatePayload.TIME_STOP) return;
            } else if (r.scenario.finisherPhase()?!ClientParryState.isPhased():!ClientParryState.isTimeStopped()) return;
            edge(r.binding, true); edge(r.binding, false);
            r.firstTap = System.nanoTime();
            if (r.scenario.cancel()) {
                r.ownScreen = new ChatScreen(""); mc.setScreen(r.ownScreen); r.stage = 4;
            } else r.stage = 3;
            return;
        }
        if (r.stage == 2) {
            var state = CombatInputHandler.snapshot();
            if (!state.charging()) { stop(true, false, "unexpected_charge_cancel:" + state); return; }
            if (r.scenario.cancel()) {
                r.ownScreen = new ChatScreen(""); mc.setScreen(r.ownScreen);
                edge(mc.options.keyAttack, false); r.stage = 4; return;
            }
            if (r.scenario.full && (state.requiredTicks() <= 0 || state.acknowledgedTicks() < state.requiredTicks())) return;
            edge(mc.options.keyAttack, false);
            if (!r.scenario.full) {
                // A late token-scoped CANCEL must not undo an ordinary attack already executed.
                r.ownScreen = new ChatScreen(""); mc.setScreen(r.ownScreen); r.stage = 4; return;
            }
            stop(true, true, "release_sent"); return;
        }
        if (r.stage == 3 && System.nanoTime() - r.firstTap >= 100_000_000L) {
            // Turn after the first RELEASE and before the second START, within the same client tick.
            // Production code must send that new direction before the server's second-press target check.
            if (r.scenario.turn()) { r.player.setYRot(90); r.player.setXRot(0); }
            edge(r.binding, true); edge(r.binding, false);
            if(r.scenario.finisher()||r.scenario.grab){r.stage=5;return;}
            stop(true, true, "double_press_sent"); return;
        }
        if (r.stage == 4) {
            if (mc.screen == r.ownScreen) mc.setScreen(null);
            r.ownScreen = null; stop(true, true, "screen_cancel_sent");
        }
        if(r.stage==5){
            boolean activeSequence=r.scenario.grab?ClientGrabState.isActive(r.player):ClientFinisherState.isActive(r.player);
            if(activeSequence)r.sawFinisher=true;else if(r.sawFinisher)stop(true,true,r.scenario.grab?"grab_completed":"finisher_completed");
        }
        if(r.stage==6){
            if(!ClientParryState.isOnCooldown())return;
            if(r.scenario.microCharge()){edge(mc.options.keyAttack,true);r.stage=7;return;}
            beginMicro(r,mc);return;
        }
        if(r.stage==7){if(CombatInputHandler.isCharging())beginMicro(r,mc);return;}
        if(r.stage==8){
            if(r.ownsForward&&r.ticks-r.microPressedAt>=2){edge(mc.options.keyUp,false);r.ownsForward=false;}
            // Hold the actual use mapping past the independent 10-tick cooldown. No fresh edge means no second dodge.
            if(r.ticks-r.microPressedAt>=12)stop(true,true,"micro_use_hold_complete");
        }
        if(r.stage==9){
            var state=CombatInputHandler.snapshot();
            if(!state.charging()){stop(true,false,"crossbow_unexpected_cancel:"+state);return;}
            if(r.scenario.crossbowSneakInterrupt()){
                if(mc.options.keyShift.isDown()){stop(true,false,"external_sneak_input");return;}
                edge(mc.options.keyShift,true);r.ownsSneak=true;r.crossbowPressedAt=r.ticks;r.stage=13;return;
            }
            if(r.scenario.crossbowScreenCancel()){
                r.ownScreen=new ChatScreen("");mc.setScreen(r.ownScreen);edge(mc.options.keyAttack,false);r.stage=4;return;
            }
            if(r.scenario.crossbowRightInterrupt()){
                edge(mc.options.keyUse,true);edge(mc.options.keyUse,false);stop(true,true,"crossbow_native_right_interrupt");return;
            }
            if(r.scenario.full&&state.acknowledgedTicks()<state.requiredTicks())return;
            edge(mc.options.keyAttack,false);stop(true,true,"crossbow_release_sent");return;
        }
        if(r.stage==10){
            if(!r.player.isUsingItem()||r.player.getTicksUsingItem()<net.minecraft.world.item.CrossbowItem.getChargeDuration(r.player.getMainHandItem(),r.player))return;
            edge(mc.options.keyUse,false);r.stage=11;return;
        }
        if(r.stage==11){
            if(!net.minecraft.world.item.CrossbowItem.isCharged(r.player.getMainHandItem()))return;
            edge(mc.options.keyUse,true);edge(mc.options.keyUse,false);stop(true,true,"crossbow_native_load_and_fire");return;
        }
        if(r.stage==12){
            if(r.ticks-r.crossbowPressedAt<4||!r.player.isShiftKeyDown())return;
            edge(mc.options.keyAttack,true);r.crossbowPressedAt=r.ticks;r.stage=13;return;
        }
        if(r.stage==13&&r.ticks-r.crossbowPressedAt>=30)stop(true,true,"crossbow_native_sneak_mining");
    }

    private static void beginMicro(Run r,Minecraft mc){
        if(!r.scenario.microIdle()){
            if(mc.options.keyUp.isDown()){stop(true,false,"external_forward_input");return;}
            edge(mc.options.keyUp,true);r.ownsForward=true;
        }
        edge(mc.options.keyUse,true);r.microPressedAt=r.ticks;r.stage=8;
    }

    private static void stop(boolean reply, boolean completed, String reason) {
        Run r = active; if (r == null) return; active = null;
        Minecraft mc = Minecraft.getInstance();
        // Release only mappings owned by this run; never overwrite a changed player binding.
        edge(mc.options.keyAttack, false); edge(mc.options.keyUse, false);
        if(r.ownsForward)edge(mc.options.keyUp,false);
        if(r.ownsSneak)edge(mc.options.keyShift,false);
        if(r.scenario.finisher())edge(r.binding,false);
        if (r.scenario.rebind && r.binding.getKey().equals(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_G))) {
            r.binding.setKey(r.original); KeyMapping.resetMapping();
        }
        if (mc.screen != null && mc.screen == r.ownScreen) mc.setScreen(null);
        if (r.delayedParry != null) ClientParryState.receive(r.delayedParry);
        if (reply && mc.getConnection() != null) PacketDistributor.sendToServer(new InputValidationReplyPayload(r.plan.run(), r.plan.scenario(), completed));
        LogUtils.getLogger().info("[InputValidationClient] end case={} completed={} reason={} bindingRestored={}", r.scenario, completed, reason, r.binding.getKey().equals(r.original));
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e) { stop(false, false, "logout"); }
    private ClientInputValidationRunner() {}
}
