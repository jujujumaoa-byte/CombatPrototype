package dev.combatprototype.client;
import dev.combatprototype.CombatMod;
import dev.combatprototype.guide.FieldManual;
import dev.combatprototype.guide.SkillStats;
import java.util.function.BiFunction;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

@EventBusSubscriber(modid=CombatMod.ID,bus=EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
public final class FieldManualView {
    private static dev.combatprototype.network.GuideAttributePayload sample;
    public static String value(String key){var p=Minecraft.getInstance().player;if(!key.equals("attack"))return SkillStats.read(key,p);
        if(p==null||sample==null||!sample.player().equals(p.getUUID())||!sample.dimension().equals(p.level().dimension().location()))return "—";
        return java.math.BigDecimal.valueOf(sample.attack()).stripTrailingZeros().toPlainString();}
    @net.neoforged.fml.common.EventBusSubscriber(modid=CombatMod.ID,value=Dist.CLIENT)
    public static final class Logout { @SubscribeEvent public static void leave(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut e){sample=null;} }
    @SubscribeEvent public static void setup(FMLClientSetupEvent e){if(FieldManual.installed())e.enqueueWork(()->{
        try{dev.combatprototype.network.GuideAttributePayload.receiver=p->sample=p;
            BiFunction<String,Object,String> values=(key,style)->value(key);
            FieldManual.apiInterface().getMethod("registerFunction",String.class,BiFunction.class).invoke(FieldManual.api(),"cpstat",values);
        }catch(ReflectiveOperationException|LinkageError|RuntimeException ex){FieldManual.unavailable(ex);}
    });}
    private FieldManualView(){}
}
