package dev.combatprototype.network;

import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

public final class DerivedSkillSync {
    public static void send(ServerPlayer viewer, DerivedSkillStatePayload snapshot) {
        if (viewer.connection != null && viewer.connection.getConnection().channel() != null
                && viewer.connection.hasChannel(DerivedSkillStatePayload.TYPE))
            PacketDistributor.sendToPlayer(viewer, snapshot);
    }

    public static DerivedSkillStatePayload snapshot(LivingEntity subject, byte skill, boolean active,
                                                     UUID instance, long start, long end) {
        return new DerivedSkillStatePayload(skill, active, instance, subject.getUUID(), subject.level().dimension().location(),
                subject.position(), 0, start, end);
    }

    public static void nearby(LivingEntity subject, byte skill, boolean active, UUID instance, long start, long end) {
        nearby(subject, snapshot(subject, skill, active, instance, start, end));
    }

    public static void nearby(LivingEntity subject, DerivedSkillStatePayload snapshot) {
        if (!(subject.level() instanceof ServerLevel level)) return;
        Vec3 center = subject.position();
        for (var viewer : level.players()) {
            if (viewer == subject || viewer.distanceToSqr(center) <= 96 * 96) send(viewer, snapshot);
        }
    }

    private DerivedSkillSync() {}
}
