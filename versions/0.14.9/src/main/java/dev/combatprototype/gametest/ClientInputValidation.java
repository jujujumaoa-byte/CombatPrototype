package dev.combatprototype.gametest;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.ChargedAttackReleasedEvent;
import dev.combatprototype.attack.KnockbackWallCollision;
import dev.combatprototype.attack.TimeStopGrabEvent;
import dev.combatprototype.finisher.FinisherTimelineEvent;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.ParryClockSync;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.defense.MicroDodgeEvent;
import dev.combatprototype.defense.MicroDodgeManager;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.InputValidationPlanPayload;
import dev.combatprototype.network.InputValidationReplyPayload;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.crossbow.CrossbowLockEvent;
import dev.combatprototype.crossbow.HomingArrows;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.enchantment.Enchantments;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Isolated integrated-server test coordinator. All attacks come from normal local-player input packets. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class ClientInputValidation {
    public static final String TEST_WORLD = "CombatPrototype-Input-Validation";
    private static Trial active;
    private static long nextRun;
    public record Result(int passed, int failed, String reason) {}
    private static volatile Result latestResult;
    public static Result latestResult() { return latestResult; }
    /** Same opt-in, world, permission and real-input trial as /combatinput run. No attacks are injected. */
    public static boolean startProgrammatic(ServerPlayer player) {
        try { return start(player.createCommandSourceStack(), 0, InputValidationCase.values().length - 2) == 1; }
        catch (CommandSyntaxException error) { return false; }
    }

    private static final class Trial {
        final ServerPlayer player;
        final ServerLevel level;
        final Vec3 originalPosition, arena;
        final float yaw, pitch;
        final int slot, last;
        final Map<BlockPos, BlockState> floor = new LinkedHashMap<>();
        InputValidationCase scenario;
        Mob target;
        ItemStack issued = ItemStack.EMPTY;
        long run, prepareAt, deadline, finishedAt = -1;
        int index, passed, failed, starts, releases, cancels, fullEvents, hits;
        long grabAt = -1, parryHitAt=-1;
        int finisherActions,finisherDamage,finisherEnd;
        int microActions;
        boolean microValid;
        final List<Mob> crossbowTargets=new ArrayList<>();
        final List<AbstractArrow> arrows=new ArrayList<>();
        ItemStack issuedAmmo=ItemStack.EMPTY,originalOffhand=ItemStack.EMPTY;
        BlockPos miningProbe;
        BlockState miningBefore;
        int lockedEvents,crossbowReleases,specialArrows,nativeArrows,minedBlocks,parryPresses;
        boolean crossbowUnique;
        boolean planSent, clientDone, clientOK, cooldownAtGrab, blackFlash;
        Trial(ServerPlayer p, int first, int last) {
            player = p; level = p.serverLevel(); index = first; this.last = last; slot = p.getInventory().selected;
            originalPosition = p.position(); yaw = p.getYRot(); pitch = p.getXRot();
            arena = new Vec3(Math.floor(p.getX()) + .5, 280, Math.floor(p.getZ()) + .5);
        }
    }
    public static boolean enabled() { return Boolean.getBoolean("combatprototype.inputValidation"); }
    private static boolean isolated(ServerPlayer p) {
        return enabled() && p.server.isSingleplayer() && p.level().dimension() == Level.OVERWORLD
                && p.server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().getFileName().toString().equals(TEST_WORLD);
    }

    @SubscribeEvent public static void commands(RegisterCommandsEvent e) {
        if (!enabled()) return;
        e.getDispatcher().register(Commands.literal("combatinput").requires(s -> s.hasPermission(2))
                .then(Commands.literal("run").executes(c -> start(c.getSource(), 0, InputValidationCase.values().length - 2)))
                .then(Commands.literal("case").then(Commands.argument("id", IntegerArgumentType.integer(0, InputValidationCase.values().length - 1))
                        .executes(c -> { int id = IntegerArgumentType.getInteger(c, "id"); return start(c.getSource(), id, id); })))
                .then(Commands.literal("abort").executes(c -> { if (active != null && active.player == c.getSource().getPlayerOrException()) finish("operator_abort"); return 1; })));
    }

    private static int start(CommandSourceStack source, int first, int last) throws CommandSyntaxException {
        ServerPlayer p = source.getPlayerOrException();
        if (!isolated(p) || active != null || !p.isAlive() || p.getHealth() <= 10 || !p.getMainHandItem().isEmpty()
                || p.gameMode.getGameModeForPlayer() != GameType.SURVIVAL || !ParryClockSync.ready(p)
                || !ParryManager.eligibleForParry(p) || ChargeManager.isCharging(p)) {
            source.sendFailure(Component.literal("Need opt-in integrated test world " + TEST_WORLD + ", survival, empty main hand, health >10, clock/eligibility ready, no active trial/charge."));
            return 0;
        }
        Trial t = new Trial(p, first, last);
        // The high-altitude pad is written only in the specifically named test-world copy.
        for (int x = -4; x <= 4; x++) for (int z = -3; z <= 5; z++) {
            BlockPos at = BlockPos.containing(t.arena).offset(x, -1, z);
            if (!p.level().getBlockState(at).isAir()) {
                source.sendFailure(Component.literal("Test pad area is occupied; no blocks changed.")); return 0;
            }
            t.floor.put(at, p.level().getBlockState(at));
        }
        active = t;
        latestResult = null;
        t.floor.keySet().forEach(at -> p.level().setBlockAndUpdate(at, Blocks.STONE.defaultBlockState()));
        prepare(t);
        source.sendSuccess(() -> Component.literal("Input validation started in the isolated copy. Close chat and keep the game focused. /combatinput abort restores the pad and binding."), false);
        return 1;
    }

    private static void prepare(Trial t) {
        cleanupCase(t);
        t.scenario = InputValidationCase.values()[t.index]; t.run = ++nextRun;
        t.starts = t.releases = t.cancels = t.fullEvents = t.hits = 0; t.grabAt = -1;
        t.finishedAt = -1; t.clientDone = t.clientOK = t.planSent = t.cooldownAtGrab = t.blackFlash = false;
        t.parryHitAt=-1;t.finisherActions=t.finisherDamage=t.finisherEnd=0;
        t.microActions=0;t.microValid=true;
        t.lockedEvents=t.crossbowReleases=t.specialArrows=t.nativeArrows=t.minedBlocks=t.parryPresses=0;t.crossbowUnique=true;
        t.issued = t.scenario.sword ? new ItemStack(Items.IRON_SWORD) : ItemStack.EMPTY;
        if(t.scenario.crossbow()){
            t.issued=new ItemStack(Items.CROSSBOW);
            t.issued.enchant(t.player.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.MULTISHOT),3);
            if(t.scenario.crossbowNativeUse()){
                t.originalOffhand=t.player.getOffhandItem().copy();t.issuedAmmo=new ItemStack(Items.ARROW,8);
                t.player.setItemInHand(InteractionHand.OFF_HAND,t.issuedAmmo);
            }else{
                var ammo=new ArrayList<ItemStack>();for(int i=0;i<7;i++){var a=new ItemStack(Items.ARROW);if(i>0)a.set(DataComponents.INTANGIBLE_PROJECTILE,Unit.INSTANCE);ammo.add(a);}
                t.issued.set(DataComponents.CHARGED_PROJECTILES,ChargedProjectiles.of(ammo));
            }
        }
        t.player.setItemInHand(InteractionHand.MAIN_HAND, t.issued);
        t.player.connection.teleport(t.arena.x, t.arena.y, t.arena.z, 0, 0);
        t.player.setDeltaMovement(Vec3.ZERO); t.player.resetAttackStrengthTicker();
        t.target = (t.scenario.golem() ? EntityType.IRON_GOLEM : EntityType.WARDEN).create(t.player.serverLevel());
        t.target.setNoAi(true); t.target.setNoGravity(true); t.target.setPersistenceRequired();
        double meleeDistance=t.scenario.grab&&!t.scenario.cancel()?4.75:2;
        Vec3 at = t.scenario.turn() ? t.arena.add(-meleeDistance, 0, 0) : t.arena.add(0, 0, t.scenario.crossbow()?7:meleeDistance);
        t.target.moveTo(at.x, at.y, at.z, 180, 0); t.target.setOnGround(true);
        t.player.serverLevel().addFreshEntity(t.target);
        if(t.scenario==InputValidationCase.CROSSBOW_LOCK_KEY)for(Vec3 offset:List.of(new Vec3(-3,0,7),new Vec3(3,0,7),new Vec3(1.5,0,11))){
            var mob=EntityType.WARDEN.create(t.player.serverLevel());mob.setNoAi(true);mob.setNoGravity(true);mob.setPersistenceRequired();mob.setPos(t.arena.add(offset));
            t.player.serverLevel().addFreshEntity(mob);t.crossbowTargets.add(mob);
        }
        if(t.scenario.crossbowMining()){
            t.miningProbe=BlockPos.containing(t.arena.add(0,1,2));t.miningBefore=t.level.getBlockState(t.miningProbe);
            t.level.setBlockAndUpdate(t.miningProbe,Blocks.DIRT.defaultBlockState());
        }
        t.prepareAt = ParryManager.clock(t.player) + 25;
        t.deadline = t.prepareAt + (t.scenario.nativeInput() ? 1200 : 400);
        LogUtils.getLogger().info("[InputValidation] prepare case={} id={} run={} target={} health={}", t.scenario, t.index, t.run, t.target.getId(), t.target.getHealth());
    }

    /** Observe only after the real handler. The trial never replaces or fabricates ChargeInput. */
    public static void observeCharge(ServerPlayer p, ChargeInputPayload input) {
        Trial t = active;
        if (!enabled() || t == null || t.player != p || !t.planSent) return;
        switch (input.action()) {
            case ChargeInputPayload.START -> t.starts++;
            case ChargeInputPayload.RELEASE -> { t.releases++; if (t.scenario.nativeInput() && t.finishedAt < 0) t.finishedAt = ParryManager.clock(p) + 12; }
            case ChargeInputPayload.CANCEL -> t.cancels++;
            default -> { }
        }
    }
    /** A real, zero-age magic hit activates the production parry, after its actual client PRESS arrived. */
    public static void observeParry(ServerPlayer p, ParryInputPayload input) {
        Trial t = active;
        if(enabled()&&t!=null&&t.player==p&&t.planSent&&input.action()!=ParryInputPayload.CANCEL)t.parryPresses++;
        if (!enabled() || t == null || t.player != p || !t.planSent || !(t.scenario.grab||t.scenario.finisher()) || input.action() != ParryInputPayload.PRESS) return;
        if(t.scenario.finisherPhase()){t.parryHitAt=ParryManager.clock(p)+3;return;}
        p.invulnerableTime = 0; p.hurt(p.damageSources().magic(), 5);
        LogUtils.getLogger().info("[InputValidation] actual parry packet case={} ownTimeStop={}", t.scenario, TimeStopManager.isOwnerActive(p));
    }
    public static void reply(ServerPlayer p, InputValidationReplyPayload reply) {
        Trial t = active;
        if (!isolated(p) || t == null || t.player != p || !t.planSent || reply.run() != t.run || reply.scenario() != t.index || t.clientDone) return;
        t.clientDone = true; t.clientOK = reply.completed(); t.finishedAt = ParryManager.clock(p) + 16;
    }
    @SubscribeEvent(priority = EventPriority.LOWEST) public static void full(ChargedAttackReleasedEvent e) {
        if (enabled() && active != null && active.player == e.player()) { active.fullEvents++; active.blackFlash = e.blackFlash(); }
    }
    @SubscribeEvent public static void grab(TimeStopGrabEvent e) {
        Trial t = active;
        if (!enabled() || t == null || t.player != e.player() || t.target != e.target()) return;
        if (e.stage() == TimeStopGrabEvent.Stage.HIT) t.hits++;
        if (e.stage() == TimeStopGrabEvent.Stage.BEGIN) {
            t.grabAt = ParryManager.clock(t.player);
            t.cooldownAtGrab = !TimeStopManager.isOwnerActive(t.player)
                    && ParryManager.timeline(t.player).cooldownRemaining(t.grabAt) == 100;
        }
    }
    @SubscribeEvent public static void finisher(FinisherTimelineEvent e){
        Trial t=active;if(!enabled()||t==null||t.player!=e.player()||!t.scenario.finisher())return;
        byte stage=e.data().stage();if(stage==dev.combatprototype.network.FinisherStatePayload.THRUST||stage==dev.combatprototype.network.FinisherStatePayload.SLASH)t.finisherActions++;
        if(stage==dev.combatprototype.network.FinisherStatePayload.DAMAGE)t.finisherDamage++;
        if(stage==dev.combatprototype.network.FinisherStatePayload.END)t.finisherEnd++;
    }
    @SubscribeEvent public static void micro(MicroDodgeEvent e) {
        Trial t=active;if(!enabled()||t==null||t.player!=e.player||!t.scenario.micro())return;
        t.microActions++;
        t.microValid &= Math.abs(e.to.subtract(e.from).horizontalDistance()-1)<.001 && e.protectionTicks==2
                && e.cooldownTicks==40 && MicroDodgeManager.cooldownRemaining(t.player)==40
                && ParryManager.timeline(t.player).cooldownRemaining(ParryManager.clock(t.player))>0;
    }
    @SubscribeEvent public static void crossbow(CrossbowLockEvent e){
        Trial t=active;if(!enabled()||t==null||t.player!=e.player()||!t.scenario.crossbow())return;
        if(e.stage()==CrossbowLockEvent.Stage.LOCK)t.lockedEvents++;
        if(e.stage()==CrossbowLockEvent.Stage.RELEASE){t.crossbowReleases++;t.crossbowUnique&=e.arrows()==4&&e.targets().size()==4&&e.targets().stream().distinct().count()==4;}
    }
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void arrowSpawn(EntityJoinLevelEvent e){
        // Client entity-add packets run on the render thread in an integrated JVM. Never inspect
        // the server's mutable trial from that side, including while prepare() replaces a case.
        if(e.getLevel().isClientSide()||!(e.getEntity() instanceof AbstractArrow arrow))return;
        var server=e.getLevel().getServer();if(server==null||!server.isSameThread())return;
        Trial t=active;if(!enabled()||t==null||t.scenario==null||!t.scenario.crossbow()||arrow.getOwner()!=t.player)return;
        t.arrows.add(arrow);if(HomingArrows.isSpecial(arrow))t.specialArrows++;else t.nativeArrows++;
    }
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void mining(BlockEvent.BreakEvent e){
        Trial t=active;if(enabled()&&t!=null&&t.player==e.getPlayer()&&t.miningProbe!=null&&t.miningProbe.equals(e.getPos()))t.minedBlocks++;
    }
    @SubscribeEvent(priority = EventPriority.LOWEST) public static void tick(ServerTickEvent.Post e) {
        Trial t = active;
        if (!enabled() || t == null) return;
        ServerPlayer p = t.player; long now = ParryManager.clock(p);
        if (!isolated(p) || !p.isAlive() || p.isRemoved() || p.server.getPlayerList().getPlayer(p.getUUID()) != p
                || p.getInventory().selected != t.slot || p.position().distanceToSqr(t.arena) > (t.scenario.finisher()?100:16)) { finish("lifecycle_or_manual_movement"); return; }
        if(t.parryHitAt>=0&&now>=t.parryHitAt){t.parryHitAt=-1;p.invulnerableTime=0;p.hurt(p.damageSources().magic(),5);}
        if (!t.planSent && now >= t.prepareAt) {
            t.planSent = true;
            PacketDistributor.sendToPlayer(p, new InputValidationPlanPayload(t.run, t.index, t.target.getId()));
        }
        if (t.finishedAt >= 0 && now >= t.finishedAt || now > t.deadline) {
            boolean client = t.scenario.nativeInput() ? t.releases == 1 : t.clientDone && t.clientOK;
            float expected = t.scenario.crossbow()?(t.scenario==InputValidationCase.CROSSBOW_LOCK_KEY?21:0):t.scenario.micro()?0:t.scenario.finisher()?(t.scenario.finisherPhase()?24:48):t.scenario.cancel() ? 0 : t.scenario.grab ? 24 : t.scenario.full ? (t.scenario.sword ? 60 : t.blackFlash ? 15 : 10) : t.scenario.sword ? 6 : 1;
            float lost = t.target.getMaxHealth() - t.target.getHealth();
            boolean grabSucceeded = t.scenario.grab && !t.scenario.cancel();
            boolean nativeCrossbow=t.scenario.crossbowNativeUse()||t.scenario.crossbowRightInterrupt();
            boolean success = client && (nativeCrossbow||Math.abs(lost - expected) < .001f) && !ChargeManager.isCharging(p)
                    && t.starts == (t.scenario.crossbowMining()&&!t.scenario.crossbowSneakInterrupt()||t.scenario.crossbowNativeUse()?0:t.scenario.micro()?(t.scenario.microCharge()?1:0):t.scenario.finisher()?0:t.scenario.grab && !t.scenario.cancel() ? 2 : 1)
                    && t.fullEvents == (t.scenario.full&&!t.scenario.crossbow() ? 1 : 0)
                    && (!t.scenario.cancel() || t.cancels >= 1)
                    && (!(t.scenario.grab && t.scenario.cancel()) || TimeStopManager.isOwnerActive(p))
                    && (grabSucceeded ? t.hits == 3 && t.cooldownAtGrab : t.hits == 0)
                    && (!t.scenario.finisher()||t.finisherActions==(t.scenario.finisherPhase()?4:8)&&t.finisherDamage==1&&t.finisherEnd==1)
                    && (!t.scenario.micro()||t.microActions==(t.scenario.microIdle()?0:1)&&t.microValid)
                    && (!t.scenario.microCharge()||t.cancels>=1)
                    && (!t.scenario.crossbow()||crossbowResult(t))
                    && (!(t.scenario.sword && t.scenario.full || t.scenario.grab && !t.scenario.cancel()) || StunManager.remainingTicks(t.target) > 0);
            if (success) t.passed++; else t.failed++;
            LogUtils.getLogger().info("[InputValidation] {} case={} client={} health={}->{} expectedLoss={} starts={} releases={} cancels={} full={} hits={} stun={} cooldownAtGrab={}",
                    success ? "PASS" : "FAIL", t.scenario, client, t.target.getMaxHealth(), t.target.getHealth(), expected,
                    t.starts, t.releases, t.cancels, t.fullEvents, t.hits, StunManager.remainingTicks(t.target), t.cooldownAtGrab);
            if(t.scenario.micro())LogUtils.getLogger().info("[InputValidation] micro case={} accepted={} validOneBlockTwoForty={} idle={}",
                    t.scenario,t.microActions,t.microValid,t.scenario.microIdle());
            if(t.scenario.crossbow())LogUtils.getLogger().info("[InputValidation] crossbow case={} locks={} releases={} special={} native={} unique={} mined={} parry={} loaded={} durability={} extraHealth={}",
                    t.scenario,t.lockedEvents,t.crossbowReleases,t.specialArrows,t.nativeArrows,t.crossbowUnique,t.minedBlocks,t.parryPresses,
                    CrossbowItem.isCharged(p.getMainHandItem()),p.getMainHandItem().getDamageValue(),t.crossbowTargets.stream().map(Mob::getHealth).toList());
            if (t.index++ < t.last && client) prepare(t); else finish(client ? "complete" : "client_abort_or_timeout");
        }
    }

    private static boolean crossbowResult(Trial t){
        var weapon=t.player.getMainHandItem();
        if(!weapon.is(Items.CROSSBOW)||t.parryPresses!=0||t.microActions!=0)return false;
        if(t.scenario==InputValidationCase.CROSSBOW_LOCK_KEY)
            return t.lockedEvents==4&&t.crossbowReleases==1&&t.specialArrows==4&&t.nativeArrows==0&&t.crossbowUnique
                    &&!CrossbowItem.isCharged(weapon)&&weapon.getDamageValue()==4&&t.releases==1
                    &&t.crossbowTargets.stream().allMatch(m->Math.abs(m.getHealth()-(m.getMaxHealth()-21))<.001f);
        if(t.scenario.crossbowNativeUse()||t.scenario.crossbowRightInterrupt())
            return t.specialArrows==0&&t.nativeArrows==7&&t.lockedEvents==0&&t.crossbowReleases==0
                    &&!CrossbowItem.isCharged(weapon)&&weapon.getDamageValue()==7
                    &&(t.scenario.crossbowNativeUse()?t.issuedAmmo.getCount()==7:t.cancels>=1&&t.releases==0);
        return t.specialArrows==0&&t.nativeArrows==0&&t.lockedEvents==0&&t.crossbowReleases==0
                &&CrossbowItem.isCharged(weapon)&&weapon.getDamageValue()==0
                &&(!t.scenario.crossbowScreenCancel()||t.cancels>=1)
                &&(!t.scenario.crossbowSneakInterrupt()||t.cancels>=1&&t.releases==0)
                &&(!t.scenario.crossbowMining()||t.minedBlocks==1&&t.level.getBlockState(t.miningProbe).isAir());
    }

    private static void cleanupCase(Trial t) {
        dev.combatprototype.finisher.FinisherManager.cancel(t.player,"validation_cleanup");
        ChargeManager.cancel(t.player); ParryManager.cancel(t.player);
        MicroDodgeManager.clear(t.player);
        for(var arrow:t.arrows)arrow.discard();t.arrows.clear();
        for(var mob:t.crossbowTargets)mob.discard();t.crossbowTargets.clear();
        if(t.miningProbe!=null){if(t.level.getBlockState(t.miningProbe).isAir()||t.level.getBlockState(t.miningProbe).is(Blocks.DIRT))t.level.setBlockAndUpdate(t.miningProbe,t.miningBefore);t.miningProbe=null;}
        if(!t.issuedAmmo.isEmpty()&&t.player.getOffhandItem()==t.issuedAmmo)t.player.setItemInHand(InteractionHand.OFF_HAND,t.originalOffhand);
        t.issuedAmmo=ItemStack.EMPTY;t.originalOffhand=ItemStack.EMPTY;
        if (t.target != null) { StunManager.cancel(t.target); KnockbackWallCollision.clear(t.target); t.target.discard(); }
    }
    private static void finish(String reason) {
        Trial t = active; if (t == null) return; active = null;
        cleanupCase(t);
        // Restore only the slot containing our own issued stack, preserving unexpected player changes.
        if (ItemStack.isSameItemSameComponents(t.player.getInventory().getItem(t.slot), t.issued)) t.player.getInventory().setItem(t.slot, ItemStack.EMPTY);
        if (t.player.serverLevel() == t.level)
            t.player.connection.teleport(t.originalPosition.x, t.originalPosition.y, t.originalPosition.z, t.yaw, t.pitch);
        t.floor.forEach((at, state) -> { if (t.level.getBlockState(at).is(Blocks.STONE)) t.level.setBlockAndUpdate(at, state); });
        PacketDistributor.sendToPlayer(t.player, new InputValidationPlanPayload(t.run, -1, -1));
        LogUtils.getLogger().info("[InputValidation] finished passed={} failed={} reason={}", t.passed, t.failed, reason);
        latestResult=new Result(t.passed,t.failed,reason);
        t.player.sendSystemMessage(Component.literal("Input validation: " + t.passed + " passed, " + t.failed + " failed; " + reason));
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { if (active != null && active.player == e.getEntity()) finish("logout"); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent e) { if (active != null) finish("server_stopped"); }
    private ClientInputValidation() {}
}
