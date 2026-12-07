package dev.combatprototype.rating;

import dev.combatprototype.CombatMod;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.player.Player;

/** Only the top-lock deadline survives the ordinary rating session. */
final class RatingTopLock {
    static final String KEY = CombatMod.ID + ":rating_top_lock_v1";

    static long load(CompoundTag entityData) {
        if (!(entityData.get(Player.PERSISTED_NBT_TAG) instanceof CompoundTag persisted)
                || !persisted.contains(KEY, Tag.TAG_LONG)) return 0;
        return Math.max(0, persisted.getLong(KEY));
    }

    static void save(CompoundTag entityData, long deadline) {
        CompoundTag persisted;
        if (entityData.get(Player.PERSISTED_NBT_TAG) instanceof CompoundTag existing) {
            persisted = existing;
        } else {
            persisted = new CompoundTag();
            entityData.put(Player.PERSISTED_NBT_TAG, persisted);
        }
        persisted.putLong(KEY, deadline);
    }

    private RatingTopLock() {}
}
