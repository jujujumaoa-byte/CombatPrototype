package dev.combatprototype.defense;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;
/** Already accepted wall contact. Listeners cannot alter the hit or claim a second one. */
public final class SusanooWallEvent extends Event {
    public final ServerPlayer caster; public final LivingEntity target; public final UUID grab; public final int index; public final Vec3 direction;
    SusanooWallEvent(ServerPlayer caster,LivingEntity target,UUID grab,int index,Vec3 direction){
        this.caster=caster;this.target=target;this.grab=grab;this.index=index;this.direction=direction;
    }
}
