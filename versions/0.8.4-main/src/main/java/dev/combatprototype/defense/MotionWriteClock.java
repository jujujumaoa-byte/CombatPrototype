package dev.combatprototype.defense;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
/** Server-thread setter revisions, even for numerical no-ops; never infer ownership from equal vectors. */
public final class MotionWriteClock {
    private static final Map<ServerPlayer,Long> REVISIONS=new IdentityHashMap<>();
    private static long sequence;
    public static synchronized void changed(ServerPlayer player){if(player.server!=null)REVISIONS.put(player,player.server.isSameThread()?(sequence==Long.MAX_VALUE?-1:++sequence):-1);}
    public static synchronized long current(ServerPlayer player){return REVISIONS.getOrDefault(player,0L);}
    public static synchronized void clear(ServerPlayer player){REVISIONS.remove(player);}
    public static synchronized void clearAll(){REVISIONS.clear();}
    private MotionWriteClock(){}
}
