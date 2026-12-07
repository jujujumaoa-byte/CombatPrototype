package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import dev.combatprototype.visuals.VisualsMod;
import java.io.IOException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/** Grade the rendered scene before HUD layers; aim, quickbar and health keep their native colours. */
@EventBusSubscriber(modid=VisualsMod.ID,value=Dist.CLIENT)
public final class DuelFrame {
    private static final Matrix4f viewProjection=new Matrix4f();
    private static net.minecraft.world.phys.Vec3 camera;
    private static PostChain grade;
    private static int width,height;
    private static boolean failed;

    @SubscribeEvent public static void camera(RenderLevelStageEvent e) {
        if (e.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        camera=e.getCamera().getPosition();
        viewProjection.set(e.getProjectionMatrix()).mul(e.getModelViewMatrix());
    }
    @SubscribeEvent public static void hud(RenderGuiEvent.Pre event) {
        float partial=event.getPartialTick().getGameTimeDeltaPartialTick(false);
        float f=DuelCrossbow.focus(partial);
        if (f<=0 || !VisualConfig.TRIAL_EFFECTS.get()) return;
        var mc=Minecraft.getInstance();
        if (mc.level==null || mc.player==null) return;
        GuiGraphics gui=event.getGuiGraphics();
        boolean reduced=VisualConfig.REDUCED_FLASH.get();
        if(!reduced) applyGrade(mc,f);
        int w=gui.guiWidth(),h=gui.guiHeight();
        int edge=reduced ? Math.max(1,Math.round(2*f)) : Math.round(h*.05f*f);
        gui.fill(0,0,w,edge,0xea160f0b);
        gui.fill(0,h-edge,w,h,0xea160f0b);
        if (failed && !reduced) gui.fill(0,edge,w,h-edge,(int)(f*23)<<24|0xd9a064);
        if (camera==null || mc.options.hideGui) return;
        for (var mark:DuelCrossbow.marks.values()) {
            var target=mc.level.getEntity(mark.entityId);
            if(target==null || !target.getUUID().equals(mark.uuid) || !target.isAlive()) continue;
            var at=target.getPosition(partial).add(0,target.getBbHeight()*.64,0).subtract(camera);
            var clip=viewProjection.transform(new Vector4f((float)at.x,(float)at.y,(float)at.z,1));
            if(clip.w<=1e-4f || Math.abs(clip.x)>clip.w || Math.abs(clip.y)>clip.w || Math.abs(clip.z)>clip.w) continue;
            int x=Math.round((1+clip.x/clip.w)*w*.5f),y=Math.round((1-clip.y/clip.w)*h*.5f);
            float squeeze=1-Mth.clamp(((mc.level.getGameTime()-mark.acquired)+partial)/6f,0,1);
            int radius=5+Math.round(6*squeeze*squeeze);
            int color=squeeze>.1f ? 0xffffe7af : 0xffed6257;
            for(int sx : new int[]{-1,1}) for(int sy : new int[]{-1,1}) {
                int px=x+sx*radius,py=y+sy*radius;
                gui.fill(Math.min(px,px-2*sx),py,Math.max(px,px-2*sx)+1,py+1,color);
                gui.fill(px, Math.min(py,py-2*sy),px+1,Math.max(py,py-2*sy)+1,color);
            }
        }
    }
    private static void applyGrade(Minecraft mc,float amount) {
        if (failed) return;
        var target=mc.getMainRenderTarget();
        try {
            if(grade==null) grade=new PostChain(mc.getTextureManager(),mc.getResourceManager(),target,DuelCrossbow.id("shaders/post/duel.json"));
            if(width!=target.width || height!=target.height) {
                grade.resize(target.width,target.height);
                width=target.width; height=target.height;
            }
            grade.setUniform("Intensity",amount);
            RenderSystem.disableBlend();
            RenderSystem.disableDepthTest();
            grade.process(0);
        } catch(IOException | RuntimeException error) {
            clear();
            failed=true;
            LogUtils.getLogger().warn("Crossbow scene grade unavailable",error);
        } finally {
            target.bindWrite(true);
            RenderSystem.enableDepthTest();
        }
    }
    static void clear() {
        if (grade!=null) grade.close();
        grade=null; width=height=0; camera=null; failed=false;
    }
    @EventBusSubscriber(modid=VisualsMod.ID,value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
    public static final class Reload {
        @SubscribeEvent public static void resources(RegisterClientReloadListenersEvent event) {
            event.registerReloadListener((ResourceManagerReloadListener) manager -> clear());
        }
    }
    private DuelFrame() {}
}
