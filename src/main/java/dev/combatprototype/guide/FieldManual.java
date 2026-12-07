package dev.combatprototype.guide;

import com.mojang.brigadier.Command;
import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/** No Patchouli type occurs in any class or method signature. A failed bridge never gates combat. */
@EventBusSubscriber(modid=CombatMod.ID)
public final class FieldManual {
    public static final ResourceLocation ID=ResourceLocation.fromNamespaceAndPath(CombatMod.ID,"field_manual");
    private static final String HELLO="combatprototype_welcome_v1",GIVEN="combatprototype_manual_v1";
    private static boolean warned;
    private FieldManual(){}
    public static boolean installed(){return ModList.get().isLoaded("patchouli");}
    private static CompoundTag record(ServerPlayer p){var root=p.getPersistentData();if(root.get(Player.PERSISTED_NBT_TAG) instanceof CompoundTag data)return data;
        var data=new CompoundTag();root.put(Player.PERSISTED_NBT_TAG,data);return data;}
    public static boolean welcome(ServerPlayer p){var data=record(p);if(data.getBoolean(HELLO))return false;
        p.sendSystemMessage(Component.translatable("cspr.guide.welcome"));data.putBoolean(HELLO,true);return true;}
    /** Public API lookup is deferred until both mods are present, including on a dedicated server. */
    public static Object api() throws ReflectiveOperationException {return Class.forName("vazkii.patchouli.api.PatchouliAPI").getMethod("get").invoke(null);}
    public static Class<?> apiInterface() throws ClassNotFoundException{return Class.forName("vazkii.patchouli.api.PatchouliAPI$IPatchouliAPI");}
    public static void unavailable(Throwable e){if(!warned){warned=true;LogUtils.getLogger().warn("Field manual integration unavailable; combat remains enabled",e);}}
    public static boolean give(ServerPlayer p,boolean explicit){if(!installed())return false;var data=record(p);
        if(data.getBoolean(GIVEN)){if(explicit)p.sendSystemMessage(Component.translatable("cspr.guide.already"));return false;}
        try{var api=api();apiInterface().getMethod("getSubtitle",ResourceLocation.class).invoke(api,ID);
            var book=(ItemStack)apiInterface().getMethod("getBookStack",ResourceLocation.class).invoke(api,ID);
            if(book==null || book.isEmpty())return false;
            if(!p.getInventory().add(book)){p.sendSystemMessage(Component.translatable("cspr.guide.pending"));return false;}
            data.putBoolean(GIVEN,true);return true;
        }catch(ReflectiveOperationException|LinkageError|RuntimeException e){unavailable(e);return false;}}
    private static final java.util.Map<ServerPlayer,dev.combatprototype.network.GuideAttributePayload> last=new java.util.WeakHashMap<>();
    @SubscribeEvent public static void tick(net.neoforged.neoforge.event.tick.PlayerTickEvent.Post e){
        if(!(e.getEntity() instanceof ServerPlayer p)||!installed()||p.tickCount%4!=0||p.connection==null||p.connection.getConnection().channel()==null||!p.connection.hasChannel(dev.combatprototype.network.GuideAttributePayload.TYPE))return;
        var dimension=p.level().dimension().location();var stats=dev.combatprototype.attack.PveDamage.snapshot(p);double attack=stats.sword();
        var old=last.get(p);if(old!=null&&old.dimension().equals(dimension)&&old.attack()==attack&&old.unarmed()==stats.unarmed()&&old.armor()==stats.armor())return;
        var sample=new dev.combatprototype.network.GuideAttributePayload(p.getUUID(),dimension,attack,stats.unarmed(),stats.armor());last.put(p,sample);net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(p,sample);
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e){if(e.getEntity() instanceof ServerPlayer p)last.remove(p);}
    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent e){if(e.getEntity() instanceof ServerPlayer p){welcome(p);give(p,false);}}
    @SubscribeEvent public static void commands(RegisterCommandsEvent e){if(installed())e.getDispatcher().register(Commands.literal("combatprototypebook").then(Commands.literal("claim").executes(c->give(c.getSource().getPlayerOrException(),true)?Command.SINGLE_SUCCESS:0)));}
}
