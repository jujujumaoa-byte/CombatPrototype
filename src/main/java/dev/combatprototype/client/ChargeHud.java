package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.BlackFlashWindow;
import dev.combatprototype.network.ChargeHudCue;
import dev.combatprototype.state.ChargeKind;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.common.ModConfigSpec;

/** Shared charge indicator only: dedicated dimension-cut and throw interfaces keep their own renderers. */
@EventBusSubscriber(modid=CombatMod.ID,value=Dist.CLIENT)
public final class ChargeHud {
    public enum Mode { STANDARD, MINIMAL, IMMERSIVE }
    public static final ModConfigSpec SPEC;
    static final ModConfigSpec.EnumValue<Mode> MODE;
    static final ModConfigSpec.BooleanValue PRECISE,CHIME;
    static {var b=new ModConfigSpec.Builder();MODE=b.comment("Common charge indicator").defineEnum("mode",Mode.MINIMAL);
        PRECISE=b.comment("Mark real precision windows, including in immersive mode").define("precisionCue",true);
        CHIME=b.comment("Short local sound on confirmed full charge").define("fullChargeSound",true);SPEC=b.build();}
    private static long press;private static boolean full;private static int flashUntil;
    private static ChargeHudCue detail;
    static void clear(){press=0;full=false;flashUntil=0;detail=null;}
    static void acknowledge(long token,int ticks,int required){
        if(press!=token){clear();press=token;}
        var p=Minecraft.getInstance().player;
        if(!full && ticks>=required && required>0 && p!=null){full=true;flashUntil=p.tickCount+7;
            boolean duelCrossbow=CombatInputHandler.snapshot().kind()==ChargeKind.CROSSBOW
                    && net.neoforged.fml.ModList.get().isLoaded("combatprototype_visuals");
            if(CHIME.get() && !duelCrossbow)p.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP,.28f,1.65f);}
    }
    static void receive(ChargeHudCue cue){
        var l=Minecraft.getInstance().level;var s=CombatInputHandler.snapshot();
        if(l!=null && s.charging() && s.token()==cue.token() && press==cue.token() && cue.dimension().equals(l.dimension().location())
                && cue.fullAt()>=0 && cue.sampledTick()>=cue.fullAt() && (detail==null || cue.sampledTick()>=detail.sampledTick()))detail=cue;
    }
    static void draw(GuiGraphics g,ChargeKind kind,long token,int ticks,int need){
        var mc=Minecraft.getInstance();if(press!=token || mc.player==null || need<1 || kind==ChargeKind.NONE)return;
        int x=g.guiWidth()/2,y=g.guiHeight()/2+25;
        long now=detail==null?-1:Math.max(detail.sampledTick(),ClientParryClock.inputTick());
        boolean precise=detail!=null && PRECISE.get() && BlackFlashWindow.contains(detail.fullAt(),now,detail.preciseTicks());
        Mode mode=MODE.get();int pct=(int)Math.clamp(ticks*100L/need,0L,100L);
        int col=precise?0xff94fff4:full?0xffffcf68:0xffdadce8;
        if(mode==Mode.STANDARD){
            String key=switch(kind){case PUNCH->"punch";case SWORD->"sword";case CROSSBOW->"crossbow";default->throw new IllegalStateException();};
            g.drawCenteredString(mc.font,Component.translatable("combatprototype.charge."+key,pct,Math.min(ticks,need),need),x,y+7,0xffffffff);
            if(full){int left=detail==null?0:Math.max(0,detail.holdTicks()-(int)Math.min(Integer.MAX_VALUE,now-detail.fullAt()));
                var state=precise?Component.translatable("cspr.hud.precise"):left>0?Component.translatable("cspr.hud.holding",left):Component.translatable("cspr.hud.full");
                g.drawCenteredString(mc.font,state,x,y+18,col);}
        }
        if(mode!=Mode.IMMERSIVE){int w=mode==Mode.STANDARD?70:24,h=mode==Mode.STANDARD?3:2;g.fill(x-w/2-1,y-1,x+w/2+1,y+h+1,0xb0212028);
            int fill=(int)(w*Math.clamp((double)ticks/need,0,1));if(fill>0)g.fill(x-w/2,y,x-w/2+fill,y+h,col);}
        if(precise || (full && mc.player.tickCount<flashUntil)){ // brackets, visually distinguishable from colour alone
            int r=mode==Mode.STANDARD?39:16;
            g.fill(x-r-1,y-2,x-r+1,y+4,col);g.fill(x+r-1,y-2,x+r+1,y+4,col);
            if(precise){g.fill(x-r-3,y-1,x-r-2,y+3,col);g.fill(x+r+2,y-1,x+r+3,y+3,col);}}
    }
    @SubscribeEvent public static void commands(RegisterClientCommandsEvent e){
        var root=Commands.literal("combatprototypehud");for(var mode:Mode.values())root.then(Commands.literal(mode.name().toLowerCase(java.util.Locale.ROOT)).executes(ctx->{
            MODE.set(mode);MODE.save();ctx.getSource().sendSuccess(()->Component.translatable("cspr.hud.changed",Component.translatable("cspr.hud."+mode.name().toLowerCase(java.util.Locale.ROOT))),false);return 1;}));
        e.getDispatcher().register(root);
    }
    private ChargeHud(){}
}
