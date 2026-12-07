package dev.combatprototype.feedback;

import dev.combatprototype.config.CombatConfig;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.level.ServerPlayer;

/** Native text only. No client renderer, queue, particles or sound. */
public final class CombatSubtitles {
    private record Black(ServerPlayer player,long tick){}
    private static final Map<UUID,Black> LAST_BLACK=new HashMap<>();
    public static void blackFlash(ServerPlayer player){
        LAST_BLACK.put(player.getUUID(),new Black(player,player.level().getGameTime()));
        send(player,"黑闪",ChatFormatting.BLACK);
    }
    public static void perfectDodge(ServerPlayer player){
        Black black=LAST_BLACK.get(player.getUUID());
        if(black!=null&&black.player==player&&black.tick==player.level().getGameTime())return;
        ChatFormatting color=switch(CombatConfig.PERFECT_SUBTITLE_COLOR.get()){
            case "BLUE"->ChatFormatting.BLUE;case "AQUA"->ChatFormatting.AQUA;default->ChatFormatting.GOLD;
        };
        send(player,"完美闪避",color);
    }
    private static void send(ServerPlayer player,String text,ChatFormatting color){
        if(!player.isAlive()||player.isRemoved())return;
        player.connection.send(new ClientboundSetTitlesAnimationPacket(0,30,5));
        player.connection.send(new ClientboundSetSubtitleTextPacket(Component.literal(text).withStyle(color,ChatFormatting.BOLD)));
        // An empty native title starts the subtitle lifetime without displaying an extra heading.
        player.connection.send(new ClientboundSetTitleTextPacket(Component.empty()));
    }
    public static void clear(ServerPlayer player){Black b=LAST_BLACK.get(player.getUUID());if(b!=null&&b.player==player)LAST_BLACK.remove(player.getUUID());}
    public static void clearAll(){LAST_BLACK.clear();}
    private CombatSubtitles(){}
}
