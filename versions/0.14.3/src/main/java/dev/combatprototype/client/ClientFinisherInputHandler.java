package dev.combatprototype.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.combatprototype.CombatMod;
import dev.combatprototype.client.aim.ClientCombatAim;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.input.DoubleTapWindow;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.network.FinisherInputPayload;
import dev.combatprototype.state.ChargeKind;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** The actual back binding supplies distinct press edges; no hardcoded S, autorepeat or client damage. */
@EventBusSubscriber(modid=CombatMod.ID,value=Dist.CLIENT)
public final class ClientFinisherInputHandler {
    private static boolean wasDown,first,sentDown;
    private static long sequence,firstAt,awaiting;
    private static long defenseToken;
    private static InputConstants.Key binding;
    private static LocalPlayer owner;
    private static ResourceKey<Level> dimension;
    private static ItemStack sword = ItemStack.EMPTY;
    private static int slot;
    public static void acknowledge(long token){if(awaiting==token)awaiting=0;}
    static void committed(long token){if(sequence==token)resetCandidate();}
    private static void resetCandidate(){first=false;sentDown=false;awaiting=0;owner=null;sword=ItemStack.EMPTY;}
    public static void lifecycleReset(){resetCandidate();wasDown=Minecraft.getInstance().options.keyDown.isDown();}
    private static void send(byte action) {
        var input = new FinisherInputPayload(sequence, action, ClientParryClock.epoch(), ClientParryClock.inputTick());
        if (action == FinisherInputPayload.PRESS) {
            if (ClientCombatAim.sendAimed(input)) return;
            var player = Minecraft.getInstance().player;
            player.connection.send(new net.minecraft.network.protocol.game.ServerboundMovePlayerPacket.Rot(player.getYRot(), player.getXRot(), player.onGround()));
        }
        PacketDistributor.sendToServer(input);
    }
    private static void poll(){
        Minecraft mc=Minecraft.getInstance();boolean down=mc.options.keyDown.isDown();
        if(mc.player==null||mc.level==null||mc.getConnection()==null){wasDown=down;resetCandidate();return;}
        var currentBinding = mc.options.keyDown.getKey();
        boolean rebound = binding != null && !binding.equals(currentBinding);
        binding = currentBinding;
        boolean usable=mc.screen==null&&mc.isWindowActive()&&mc.player.isAlive()&&!mc.player.isSpectator()&&!StunManager.isStunned(mc.player)
                &&!EntityFreezeManager.isFrozen(mc.player)&&!CombatStatus.hasActionSession(mc.player)
                &&!mc.options.keyUse.isDown()&&WeaponClassifier.classify(mc.player.getMainHandItem())==ChargeKind.SWORD
                &&(ClientParryState.isTimeStopped()||ClientParryState.isPhased());
        if (owner != null && (!usable || rebound || owner != mc.player || !mc.level.dimension().equals(dimension)
                || defenseToken != ClientParryState.defenseInputToken() || slot != mc.player.getInventory().selected
                || !ItemStack.matches(sword, mc.player.getMainHandItem()))) {
            send(FinisherInputPayload.CANCEL);
            resetCandidate();
        }
        if(usable&&!rebound&&down&&!wasDown&&awaiting==0&&sequence<Long.MAX_VALUE){
            long now=System.nanoTime();sequence++;
            if(first&&DoubleTapWindow.containsDerived(firstAt,now)){awaiting=sequence;first=false;}
            else {firstAt=now;first=true;}
            owner=mc.player;dimension=mc.level.dimension();slot=mc.player.getInventory().selected;
            sword=mc.player.getMainHandItem().copy();defenseToken=ClientParryState.defenseInputToken();
            // Keep the current look ordered before the server's target selection on the second edge.
            send(FinisherInputPayload.PRESS);
            sentDown=true;
        }
        if(!down&&wasDown&&sentDown){send(FinisherInputPayload.RELEASE);sentDown=false;}
        wasDown=down;
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST) public static void key(InputEvent.Key e){poll();}
    @SubscribeEvent(priority=EventPriority.HIGHEST) public static void mouse(InputEvent.MouseButton.Post e){poll();}
    @SubscribeEvent(priority=EventPriority.HIGHEST) public static void tick(ClientTickEvent.Pre e){poll();}
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void movement(MovementInputUpdateEvent e){
        if(e.getEntity()!=Minecraft.getInstance().player||!ClientFinisherState.isActive(e.getEntity())&&awaiting==0)return;
        var input=e.getInput();input.forwardImpulse=0;input.leftImpulse=0;input.up=false;input.down=false;input.left=false;input.right=false;input.jumping=false;e.getEntity().setSprinting(false);
    }
    @SubscribeEvent public static void screen(ScreenEvent.Opening e){
        if(e.getNewScreen()!=null&&Minecraft.getInstance().getConnection()!=null&&(owner!=null||Minecraft.getInstance().player!=null&&ClientFinisherState.isActive(Minecraft.getInstance().player))){send(FinisherInputPayload.CANCEL);resetCandidate();}
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){wasDown=false;resetCandidate();sequence=0;binding=null;}
    private ClientFinisherInputHandler(){}
}
