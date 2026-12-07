package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.config.CombatConfig;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateAttributesPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForgeMod;
import net.neoforged.neoforge.event.entity.living.LivingFallEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** One transient NeoForge flight grant per time-stop source. Never writes vanilla mayfly. */
@EventBusSubscriber(modid=CombatMod.ID)
public final class TimeStopOwnerFlight {
    private static final ResourceLocation ID=ResourceLocation.fromNamespaceAndPath(CombatMod.ID,"time_stop_flight");
    private static final String RECOVER="combatprototype_time_stop_flight_owned";
    private static final Map<UUID,Landing> LANDINGS=new HashMap<>();
    private record Landing(ServerPlayer player, ServerLevel level, long expires) {}
    private final ServerPlayer player;
    private final boolean previouslyPermitted, previouslyFlying;
    private boolean closed;
    private TimeStopOwnerFlight(ServerPlayer player) {
        this.player=player; previouslyPermitted=player.mayFly(); previouslyFlying=player.getAbilities().flying;
    }
    public static boolean owns(Player p) {
        var a=p.getAttribute(NeoForgeMod.CREATIVE_FLIGHT); return a!=null && a.getModifier(ID)!=null;
    }
    private static boolean supported(ServerPlayer p) {
        var box=p.getBoundingBox();
        var feet=new net.minecraft.world.phys.AABB(box.minX+.001,box.minY-.035,box.minZ+.001,box.maxX-.001,box.minY+.001,box.maxZ-.001);
        return p.onGround() || p.level().getBlockCollisions(p,feet).iterator().hasNext();
    }
    private static boolean safe(ServerPlayer p) {
        return p.isInWaterOrBubble() || p.isInLava() || p.onClimbable() || p.isPassenger() || p.isFallFlying()
                || p.hasEffect(MobEffects.SLOW_FALLING) || p.hasEffect(MobEffects.LEVITATION);
    }
    static TimeStopOwnerFlight grant(ServerPlayer p) {
        var lease = prepare(p);
        if (lease == null) return null;
        try {
            lease.open();
            return lease;
        } catch (RuntimeException | Error failure) {
            try { lease.close(); } catch (RuntimeException | Error cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }
    static TimeStopOwnerFlight prepare(ServerPlayer p) {
        return p.getAttribute(NeoForgeMod.CREATIVE_FLIGHT) == null ? null : new TimeStopOwnerFlight(p);
    }
    void open() {
        var p = player;
        var a = p.getAttribute(NeoForgeMod.CREATIVE_FLIGHT);
        invalidate(p);
        a.addOrUpdateTransientModifier(new AttributeModifier(ID,1,AttributeModifier.Operation.ADD_VALUE));
        if (!previouslyPermitted) p.getPersistentData().putBoolean(RECOVER,true);
        if (!supported(p) && !p.isPassenger()) {
            p.getAbilities().flying=true;
            Vec3 v=p.getDeltaMovement();
            if (v.y<0) { p.setDeltaMovement(v.x,0,v.z); p.hurtMarked=true; if(p.connection!=null) p.connection.send(new ClientboundSetEntityMotionPacket(p)); }
            p.resetFallDistance();
        }
        sync(p,a);
    }
    void close() {
        if (closed) return; closed=true;
        var p=player; var a=p.getAttribute(NeoForgeMod.CREATIVE_FLIGHT);
        if (a==null) return;
        boolean flying=p.getAbilities().flying;
        a.removeModifier(ID);
        boolean permitted=p.mayFly();
        if (!permitted) p.getAbilities().flying=false;
        else if (previouslyPermitted) p.getAbilities().flying=previouslyFlying;
        p.getPersistentData().remove(RECOVER);
        if (!permitted && flying && p.isAlive() && !p.isRemoved() && !supported(p) && !safe(p))
            LANDINGS.put(p.getUUID(),new Landing(p,p.serverLevel(),ParryManager.clock(p)+CombatConfig.TIME_STOP_LANDING_TICKS.get()));
        sync(p,a);
    }
    private static void sync(ServerPlayer p,AttributeInstance attribute) {
        if (p.connection==null) return;
        p.connection.send(new ClientboundUpdateAttributesPacket(p.getId(),List.of(attribute)));
        p.onUpdateAbilities();
    }
    static void invalidate(ServerPlayer p) { var l=LANDINGS.get(p.getUUID()); if(l!=null && l.player==p) LANDINGS.remove(p.getUUID(),l); }
    static void clearAll() { LANDINGS.clear(); }
    private static boolean valid(Landing l) {
        var p=l.player; return p.isAlive() && !p.isRemoved() && p.serverLevel()==l.level && !p.mayFly() && !safe(p) && ParryManager.clock(p)<l.expires;
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void land(LivingFallEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        var l=LANDINGS.get(p.getUUID());
        // Vanilla calls this from the block landing callback, which can precede the onGround flag.
        if(l==null || l.player!=p || !valid(l) || !supported(p)) return;
        invalidate(p); p.resetFallDistance(); event.setCanceled(true);
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        LANDINGS.values().removeIf(l -> !valid(l) || l.player.onGround());
    }
    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if(event.getEntity() instanceof ServerPlayer p && p.getPersistentData().getBoolean(RECOVER) && !owns(p)) {
            p.getPersistentData().remove(RECOVER);
            if (!p.mayFly() && p.getAbilities().flying) { p.getAbilities().flying=false; p.onUpdateAbilities(); }
        }
    }
}
