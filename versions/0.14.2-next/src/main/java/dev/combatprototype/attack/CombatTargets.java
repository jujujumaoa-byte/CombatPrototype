package dev.combatprototype.attack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.entity.PartEntity;

/** Shared selection only. Normal attacks always use the struck entity's ordinary hurt entry. */
public final class CombatTargets {
    public record Target(Entity struck, LivingEntity core) {}

    public static boolean legal(ServerPlayer player, Entity struck, LivingEntity core) {
        return legalPreview(player, struck, core);
    }

    /** The client can preview relationships, while PvP policy is only decided by the server. */
    public static boolean legalPreview(Player player, Entity struck, LivingEntity core) {
        if (struck == player || core == player || struck.level() != player.level() || core.level() != player.level()
                || struck.isRemoved() || core.isRemoved() || !core.isAlive() || struck.isSpectator() || core.isSpectator()
                || !struck.isPickable() || !struck.isAttackable()) return false;
        return permitsRelation(player, core);
    }

    /** Relation checks also usable after a confirmed death, when the live target checks must fail. */
    public static boolean permitsCombatCredit(ServerPlayer player, LivingEntity core) {
        return permitsRelation(player, core);
    }

    private static boolean permitsRelation(Player player, LivingEntity core) {
        if (player == core || player.level() != core.level() || core.isSpectator()
                || player.isAlliedTo(core) || core.isAlliedTo(player)) return false;
        if (core instanceof OwnableEntity owned && owned.getOwnerUUID() != null
                || core instanceof TamableAnimal tame && tame.isTame()
                || core instanceof AbstractHorse horse && horse.isTamed()) return false;
        return !(core instanceof Player other) || (!(player instanceof ServerPlayer server) || server.server.isPvpAllowed())
                && player.canHarmPlayer(other);
    }

    /** Snapshot all actual intersecting boxes before hurt or permission callbacks can move anything. */
    public static List<Target> inVolume(ServerPlayer player, SlashVolume volume) {
        return inVolume(player, volume, ignored -> true);
    }

    public static List<Target> inVolume(ServerPlayer player, SlashVolume volume, Predicate<Entity> canReachBody) {
        var b = volume.bounds();
        var search = new AABB(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()).inflate(1.0E-6);
        var cores = new LinkedHashMap<UUID, Target>();
        for (Entity struck : player.level().getEntities(player, search, e -> !e.isRemoved() && !e.isSpectator())) {
            AABB box = struck.getBoundingBox();
            if (!volume.intersects(new SlashVolume.Bounds(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ))) continue;
            var resolved = ForcedHealthDamage.resolve(struck);
            if (resolved == null || !legal(player, struck, resolved.core()) || !canReachBody.test(struck)) continue;
            Target previous = cores.get(resolved.core().getUUID());
            // Dragon-like parents may reject ordinary hurt; use an actual intersecting hurt part.
            if (previous == null || !(previous.struck() instanceof PartEntity<?>) && struck instanceof PartEntity<?>)
                cores.put(resolved.core().getUUID(), new Target(struck, resolved.core()));
        }
        return new ArrayList<>(cores.values());
    }
    private CombatTargets() {}
}
