package dev.combatprototype.visuals.client;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import java.io.IOException;
import net.minecraft.client.renderer.ShaderInstance;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;

@EventBusSubscriber(modid="combatprototype_visuals", value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
public final class CombatScreenShaders {
    @SubscribeEvent public static void shaders(RegisterShadersEvent event) throws IOException {
        event.registerShader(new ShaderInstance(event.getResourceProvider(),VisualAssets.id("combat_screen"),DefaultVertexFormat.POSITION_TEX),s->CombatScreenFx.program=s);
        dev.combatprototype.client.ClientBodyslamFocus.enabled=()->CombatScreenFxConfig.camera.get();
    }
    private CombatScreenShaders(){}
}
