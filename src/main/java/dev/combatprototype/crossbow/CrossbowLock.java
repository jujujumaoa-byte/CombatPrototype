package dev.combatprototype.crossbow;

import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.attack.ForcedHealthDamage;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.mixin.ArrowPiercingAccess;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.CombatStatus;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import net.minecraft.advancements.CriteriaTriggers;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.event.EventHooks;

/** Per-press crossbow state, owned and cleaned up by the existing ChargeManager lifecycle. */
public final class CrossbowLock {
    private final ServerPlayer player;
    private final long token;
    private final int limit;
    private final CrossbowLockSchedule schedule;
    private final List<CombatTargets.Target> locked=new ArrayList<>();
    private final java.util.BitSet visibleSlots = new java.util.BitSet();
    private boolean searching;
    private int processed;
    private boolean consumed;

    public CrossbowLock(ServerPlayer player,long token) {
        this.player=player;this.token=token;
        boolean early = dev.combatprototype.config.TrialProfiles.earlyCrossbow();
        int charge = early ? 100 : CombatConfig.CROSSBOW_CHARGE_TICKS.get();
        int search=early ? 40 : Math.min(charge,CombatConfig.CROSSBOW_SEARCH_BEGIN.get());
        int first=early ? 52 : Math.min(charge,Math.max(search,CombatConfig.CROSSBOW_FIRST_LOCK.get()));
        schedule=new CrossbowLockSchedule(charge,search,first,early ? 16 : CombatConfig.CROSSBOW_LOCK_INTERVAL.get());
        var multishot=player.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT).getOrThrow(Enchantments.MULTISHOT);
        limit=CrossbowLockSchedule.targetLimit(EnchantmentHelper.getItemEnchantmentLevel(multishot,player.getMainHandItem()));
    }

    public static boolean loadedNormalArrows(ItemStack weapon) {
        if (!weapon.is(Items.CROSSBOW)) return false;
        var ammo=weapon.getOrDefault(DataComponents.CHARGED_PROJECTILES,ChargedProjectiles.EMPTY);
        return !ammo.isEmpty() && ammo.getItems().stream().allMatch(s->!s.isEmpty()&&s.is(Items.ARROW));
    }
    public static boolean canStart(Player player) {
        return CombatConfig.CROSSBOW_LOCK_ENABLED.get()&&!player.isShiftKeyDown()&&loadedNormalArrows(player.getMainHandItem());
    }
    public List<UUID> targets() {return locked.stream().map(t->t.core().getUUID()).toList();}

    public void advance(int elapsedTicks) {
        if(consumed)return;
        if(elapsedTicks<schedule.searchBeginTicks())return;
        if (!searching) {
            searching = true;
            cue(CrossbowLockEvent.Stage.SEARCH, -1);
        }
        // Reserved targets still use the original release-time eligibility rules.
        // Report each change in present eligibility without awarding extra lock opportunities.
        for (int slot = 0; !consumed && slot < locked.size(); slot++) {
            var target = locked.get(slot);
            boolean visible = visibleLegal(target.struck(), target.core());
            if (visible != visibleSlots.get(slot)) {
                visibleSlots.set(slot, visible);
                cue(visible ? CrossbowLockEvent.Stage.RESTORE : CrossbowLockEvent.Stage.HIDE, slot);
            }
        }
        if (consumed) return;
        var available=candidates();
        int due=schedule.opportunities(elapsedTicks);
        while(!consumed&&processed<due) {
            processed++;
            if(locked.size()>=limit)continue;
            var next=available.stream().filter(t->locked.stream().noneMatch(old->old.core().getUUID().equals(t.core().getUUID()))).findFirst();
            if(next.isPresent()) {
                locked.add(next.get());
                int slot = locked.size() - 1;
                visibleSlots.set(slot);
                cue(CrossbowLockEvent.Stage.LOCK, slot);
            }
        }
    }

    private void cue(CrossbowLockEvent.Stage stage, int slot) {
        NeoForge.EVENT_BUS.post(new CrossbowLockEvent(player, token, stage, targets(), 0, slot, limit));
    }

    private List<CombatTargets.Target> candidates() {
        double range=CombatConfig.CROSSBOW_SEARCH_RANGE.get();
        var cores=new LinkedHashMap<UUID,CombatTargets.Target>();
        for(Entity struck:player.level().getEntities(player,player.getBoundingBox().inflate(range))) {
            var resolved=ForcedHealthDamage.resolve(struck);
            if(resolved==null||!visibleLegal(struck,resolved.core()))continue;
            var previous=cores.get(resolved.core().getUUID());
            if(previous==null||!(previous.struck() instanceof PartEntity<?>)&&struck instanceof PartEntity<?>)
                cores.put(resolved.core().getUUID(),new CombatTargets.Target(struck,resolved.core()));
        }
        var result=new ArrayList<>(cores.values());
        Comparator<CombatTargets.Target> distance=Comparator.comparingDouble(t->aimPoint(t.struck()).distanceToSqr(player.getEyePosition()));
        Comparator<CombatTargets.Target> angle=Comparator.comparingDouble(t->-player.getLookAngle().dot(aimPoint(t.struck()).subtract(player.getEyePosition()).normalize()));
        result.sort((CombatConfig.CROSSBOW_SORT_BY_ANGLE.get()?angle.thenComparing(distance):distance.thenComparing(angle))
                .thenComparing(t->t.core().getUUID()));
        return result;
    }
    private boolean visibleLegal(Entity struck,LivingEntity core) {
        if(!CombatTargets.legal(player,struck,core)||struck.isInvisibleTo(player)||player.serverLevel().getEntity(core.getUUID())!=core)return false;
        Vec3 from=player.getEyePosition(),to=aimPoint(struck),delta=to.subtract(from);
        if(delta.lengthSqr()>CombatConfig.CROSSBOW_SEARCH_RANGE.get()*CombatConfig.CROSSBOW_SEARCH_RANGE.get())return false;
        if(delta.lengthSqr()>1.0E-12&&player.getLookAngle().dot(delta.normalize())+1.0E-10
                <Math.cos(Math.toRadians(CombatConfig.CROSSBOW_VIEW_ANGLE.get())))return false;
        return player.level().clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,player)).getType()==HitResult.Type.MISS;
    }
    static Vec3 aimPoint(Entity target) {return target.getBoundingBox().getCenter();}

    /** Called only after ChargeManager has consumed the physical-press session, including the release tick. */
    public int release() {
        if(consumed)return 0;
        consumed=true;
        int fired = fire();
        if (fired == 0) cue(CrossbowLockEvent.Stage.CANCEL, -1);
        return fired;
    }

    private int fire() {
        ItemStack weapon=player.getMainHandItem();
        if(!canStart(player)||!actorMayRelease())return 0;
        var valid=locked.stream().filter(t->visibleLegal(t.struck(),t.core())).toList();
        ItemStack beforeHook=weapon.copy();
        if(valid.isEmpty()||EventHooks.onArrowLoose(weapon,player.level(),player,schedule.chargeTicks(),true)<0)return 0;
        if(player.getMainHandItem()!=weapon||!ItemStack.isSameItemSameComponents(beforeHook,weapon)||!canStart(player)||!actorMayRelease())return 0;
        var loaded=weapon.getOrDefault(DataComponents.CHARGED_PROJECTILES,ChargedProjectiles.EMPTY);
        var ammo=loaded.getItems().getFirst();
        int fired=0;
        List<UUID> firedTargets=new ArrayList<>();
        // Reserve before calling projectile-spawn/custom-arrow hooks, like vanilla shooting. A nested use
        // cannot spend the same loading twice. If every spawn is rejected, restore our untouched reservation.
        weapon.set(DataComponents.CHARGED_PROJECTILES,ChargedProjectiles.EMPTY);
        ItemStack reserved=weapon.copy();
        try {
        for(var target:valid) {
            if(player.getMainHandItem()!=weapon||weapon.isEmpty()||!actorMayRelease())break;
            if(!visibleLegal(target.struck(),target.core()))continue;
            // A successful first spawn consumes the whole loading transaction. Extra lock arrows are intangible,
            // exactly like vanilla's extra Multishot projectiles, even when one loaded item supplies four locks.
            var shot=ammo.copyWithCount(1);
            if(fired>0)shot.set(DataComponents.INTANGIBLE_PROJECTILE,Unit.INSTANCE);
            AbstractArrow arrow=((ArrowItem)Items.ARROW).createArrow(player.level(),shot,player,weapon);
            arrow=((CrossbowItem)weapon.getItem()).customArrow(arrow,shot,weapon);
            if(arrow==null)continue;
            if(player.getMainHandItem()!=weapon||!actorMayRelease()) {arrow.discard();break;}
            arrow.setCritArrow(false);((ArrowPiercingAccess)arrow).combatprototype$setPiercing((byte)0);
            Vec3 direction=aimPoint(target.struck()).subtract(arrow.position()).normalize();
            if(direction.lengthSqr()<1.0E-12)direction=player.getLookAngle();
            arrow.shoot(direction.x,direction.y,direction.z,CombatConfig.CROSSBOW_ARROW_SPEED.get().floatValue(),0);
            HomingArrows.attach(arrow,player,target,CombatConfig.CROSSBOW_ARROW_DAMAGE.get());
            if(!((ServerLevel)player.level()).addFreshEntity(arrow)) {arrow.discard();continue;}
            fired++;
            firedTargets.add(target.core().getUUID());
            weapon.hurtAndBreak(1,player,EquipmentSlot.MAINHAND);
            if(weapon.isEmpty())break;
        }
        } finally {
            if(fired==0&&ItemStack.isSameItemSameComponents(reserved,weapon))weapon.set(DataComponents.CHARGED_PROJECTILES,loaded);
        }
        if(fired>0) {
            CriteriaTriggers.SHOT_CROSSBOW.trigger(player,weapon);
            player.awardStat(Stats.ITEM_USED.get(Items.CROSSBOW));
            NeoForge.EVENT_BUS.post(new CrossbowLockEvent(player,token,CrossbowLockEvent.Stage.RELEASE,firedTargets,fired));
        }
        return fired;
    }
    private boolean actorMayRelease(){
        return !player.isRemoved()&&!player.hasDisconnected()&&!player.isShiftKeyDown()&&ChargeControl.validPosture(player)&&!StunManager.isStunned(player)
                &&!CombatStatus.blocksActions(player)&&player.containerMenu==player.inventoryMenu;
    }
    public void cancel() {
        if(!consumed){consumed=true;NeoForge.EVENT_BUS.post(new CrossbowLockEvent(player,token,CrossbowLockEvent.Stage.CANCEL,targets(),0));}
    }
}
