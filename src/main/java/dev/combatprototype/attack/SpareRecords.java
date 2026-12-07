package dev.combatprototype.attack;

import dev.combatprototype.CombatMod;
import dev.combatprototype.defense.ParryManager;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = CombatMod.ID)
public final class SpareRecords {
    private static final int RECORD_TICKS = 100;
    private record Key(UUID owner, UUID target) {}
    public record Record(UUID id, SpareDamage.Origin origin, LivingEntity target, long until) {}
    private static final Map<Key, Record> RECORDS = new HashMap<>();

    static void record(SpareDamage.Origin origin, LivingEntity target, long now) {
        ServerPlayer owner = origin.actor();
        if (!owner.isAlive() || !CombatTargets.legal(owner, target, target)) return;
        var key = new Key(owner.getUUID(), target.getUUID());
        RECORDS.put(key, new Record(UUID.randomUUID(), origin, target, now + RECORD_TICKS));
    }

    public static Record aimed(ServerPlayer owner) {
        // Intervening bodies can occlude the intended target just like a solid block.
        Entity hit = PunchHandler.targetOnRay(owner, 10, entity -> entity instanceof LivingEntity);
        if (!(hit instanceof LivingEntity target)) return null;
        var record = RECORDS.get(new Key(owner.getUUID(), target.getUUID()));
        return record != null && record.origin.actor() == owner && record.target == target
                && valid(record, ParryManager.clock(owner)) ? record : null;
    }

    public static boolean consume(ServerPlayer owner, Record expected) {
        return expected != null && expected.origin.actor() == owner && aimed(owner) == expected
                && RECORDS.remove(new Key(owner.getUUID(), expected.target.getUUID()), expected);
    }

    private static boolean valid(Record record, long now) {
        ServerPlayer owner = record.origin.actor();
        return now < record.until && owner.isAlive() && !owner.isRemoved() && record.target.getHealth() == 1
                && CombatTargets.legal(owner, record.target, record.target);
    }

    private static void remove(Entity entity) {
        RECORDS.values().removeIf(record -> record.target == entity || record.origin.actor() == entity);
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        long now = e.getServer().overworld().getGameTime();
        RECORDS.values().removeIf(record -> !valid(record, now));
    }
    @SubscribeEvent public static void leave(EntityLeaveLevelEvent e) { if (!e.getLevel().isClientSide) remove(e.getEntity()); }
    @SubscribeEvent(priority = EventPriority.LOWEST) public static void death(LivingDeathEvent e) { if (!e.isCanceled()) remove(e.getEntity()); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { remove(e.getEntity()); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) { remove(e.getEntity()); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent e) { RECORDS.clear(); }
    private SpareRecords() {}
}
