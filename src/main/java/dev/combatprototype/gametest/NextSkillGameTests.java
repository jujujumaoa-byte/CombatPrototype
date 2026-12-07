package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.attack.SpareDamage;
import dev.combatprototype.attack.SpareRecords;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.AxeDefense;
import dev.combatprototype.defense.BuiltinDefenseEffects;
import dev.combatprototype.defense.DerivedSkillInput;
import dev.combatprototype.defense.DomainSkills;
import dev.combatprototype.defense.GardenShell;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.Pacification;
import dev.combatprototype.defense.ParryEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.defense.SusanooManager;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.network.AmaterasuVisualPayload;
import dev.combatprototype.network.AmaterasuVisualPayload.Phase;
import dev.combatprototype.network.AxeDefenseInputPayload;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.DerivedSkillInputPayload;
import dev.combatprototype.network.ParryInputPayload;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class NextSkillGameTests {
    private static final String ARENA = "stage_two_arena";
    private static final long WINDOW = 1_000_000_000L;

    private static void near(GameTestHelper h, double actual, double expected, String what) {
        StageEightPunchGameTests.near(h, actual, expected, what);
    }
    private static void axe(ServerPlayer p, long token, byte action) {
        AxeDefense.handle(p, new AxeDefenseInputPayload(token, action));
    }
    private static void edge(ServerPlayer p, long token, byte binding, byte action, long nanos) {
        DerivedSkillInput.handle(p, new DerivedSkillInputPayload(token, binding, action), nanos);
    }
    static EmbeddedChannel derivedChannel(ServerPlayer p) {
        return derivedChannel(p, null);
    }
    private static EmbeddedChannel derivedChannel(ServerPlayer p, List<AmaterasuVisualPayload> cues) { return derivedChannel(p,cues,null); }
    private static EmbeddedChannel derivedChannel(ServerPlayer p, List<AmaterasuVisualPayload> cues, List<dev.combatprototype.network.AxeVisualPayload> axes) {
        var connection = new Connection(PacketFlow.SERVERBOUND);
        var channel = new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(p.server, connection, p, CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public boolean hasChannel(ResourceLocation id) {
                return id.equals(DerivedSkillInputPayload.TYPE.id()) || cues != null && id.equals(AmaterasuVisualPayload.TYPE.id()) || axes != null && id.equals(dev.combatprototype.network.AxeVisualPayload.TYPE.id());
            }
            @Override public void send(Packet<?> packet) {
                if(axes!=null && packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof dev.combatprototype.network.AxeVisualPayload cue)axes.add(cue);
                if (cues != null && packet instanceof ClientboundCustomPayloadPacket custom
                        && custom.payload() instanceof AmaterasuVisualPayload cue) cues.add(cue);
            }
            @Override public void send(Packet<?> packet, PacketSendListener listener) { send(packet); }
        };
        return channel;
    }
    private static void pair(ServerPlayer p, byte binding) {
        long t = System.nanoTime();
        edge(p, 1, binding, DerivedSkillInputPayload.PRESS, t);
        edge(p, 1, binding, DerivedSkillInputPayload.RELEASE, t + 1);
        edge(p, 2, binding, DerivedSkillInputPayload.PRESS, t + WINDOW);
    }
    private static ResourceLocation startParry(ServerPlayer p) {
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "test/next/" + p.getUUID());
        ParryEffects.register(id, new ParryEffects.Provider() {
            @Override public boolean supports(ServerPlayer player, ParryOutcome outcome) { return player == p; }
            @Override public ParryEffects.RunningEffect start(ServerPlayer player, ParryOutcome outcome) {
                return BuiltinDefenseEffects.activate(player, outcome);
            }
        });
        ParryManager.handle(p, new ParryInputPayload(1, ParryInputPayload.PRESS, ParryManager.clock(p)));
        return id;
    }
    private static void parryHit(ServerPlayer p, ResourceLocation provider) {
        try {
            p.invulnerableTime = 0;
            p.hurt(p.damageSources().magic(), 4);
        } finally { ParryEffects.unregister(provider); }
    }

    @GameTest(template = ARENA, batch = "v0142_axe_cues", timeoutTicks = 40)
    public static void axePresentationReportsOnlyRealContactsAndStrength(GameTestHelper h){
        try(var f=new StageEightPunchGameTests.Fixture(h)){
            var p=f.player;var cues=new java.util.ArrayList<dev.combatprototype.network.AxeVisualPayload>();
            var wire=derivedChannel(p,null,cues);
            try{
                p.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.IRON_AXE));
                var enemy=f.mob(0,0,2.5);var rear=f.mob(0,0,-2);
                axe(p,1,AxeDefenseInputPayload.PRESS);axe(p,1,AxeDefenseInputPayload.CANCEL);
                axe(p,2,AxeDefenseInputPayload.PRESS);p.hurt(p.damageSources().mobAttack(enemy),8);
                var nextAttacker=f.mob(0,0,2.5); // the first attacker is stunned by the parry
                p.invulnerableTime=0;p.hurt(p.damageSources().mobAttack(nextAttacker),8);
                p.invulnerableTime=0;p.hurt(p.damageSources().mobAttack(rear),3);
                axe(p,2,AxeDefenseInputPayload.RELEASE);axe(p,2,AxeDefenseInputPayload.RELEASE);
                p.attack(enemy);
                var phases=cues.stream().map(v->v.phase().name()).toList();
                h.assertTrue(phases.equals(List.of("READY","END","READY","PERFECT","HOLD_CONTACT","POWER","CHOP")),"wrong visible outcomes: "+phases);
                h.assertTrue(cues.subList(2,6).stream().allMatch(v->v.token()==2 && v.actor().equals(p.getUUID())),"wrong cast/owner");
                h.succeed();
            }finally{wire.finishAndReleaseAll();}
        }
    }

    @GameTest(template = ARENA, batch = "next_axe_perfect", timeoutTicks = 40)
    public static void perfectAxeGuardUsesRawDamageAndKeepsRearDamageUnreduced(GameTestHelper h) {
        try (var f = new StageEightPunchGameTests.Fixture(h)) {
            var p = f.player;
            p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_AXE));
            var front = f.mob(0, 0, 2.5);
            var rear = f.mob(0, 0, -2);
            double oldSpeed = p.getAttributeValue(Attributes.MOVEMENT_SPEED), originalZ = front.getZ();
            float oldHealth = p.getHealth();
            axe(p, 1, AxeDefenseInputPayload.PRESS);
            h.assertTrue(AxeDefense.snapshot(p).stage() == AxeDefense.Stage.WINDOW, "Axe press did not arm");
            h.assertTrue(!p.hurt(p.damageSources().mobAttack(front), 8), "Perfect axe did not cancel the actual hit");
            near(h, p.getHealth(), oldHealth, "Perfect axe damage");
            near(h, front.getZ() - originalZ, 2, "Perfect axe attacker displacement");
            near(h, StunManager.remainingTicks(front), 80, "Perfect axe attacker stun");
            near(h, AxeDefense.snapshot(p).cooldownRemaining(), 200, "Perfect axe cooldown");
            near(h, p.getAttributeValue(Attributes.MOVEMENT_SPEED), oldSpeed * .5, "Held axe speed");
            var nextAttacker = f.mob(0, 0, 2.5);
            p.invulnerableTime = 0;
            h.assertTrue(p.hurt(p.damageSources().mobAttack(nextAttacker), 20), "Held front should still take damage");
            near(h, p.getHealth(), oldHealth - 2, "Held axe front reduction");
            p.invulnerableTime = 0;
            h.assertTrue(p.hurt(p.damageSources().mobAttack(rear), 3), "Held axe rear hit");
            near(h, p.getHealth(), oldHealth - 5, "Held axe reduced a rear hit");
            near(h, AxeDefense.snapshot(p).points(), 9, "Effective raw points");
            axe(p, 1, AxeDefenseInputPayload.RELEASE);
            near(h, AxeDefense.snapshot(p).level(), 9, "Released axe level");
            near(h, p.getAttributeValue(Attributes.MOVEMENT_SPEED), oldSpeed, "Held speed leaked");
            var fresh = f.mob(1.5, 0, 1.5);
            p.attack(fresh);
            h.assertTrue(fresh.getHealth() < 100 && !StunManager.isStunned(fresh), "Level nine should damage without stun");
            p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            near(h, AxeDefense.attackBonus(p), 0, "Axe bonus leaked into sword");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "next_axe_block", timeoutTicks = 125)
    public static void tickFourBlocksProjectileAndHoldTimeoutGrantsFiftyOnce(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var p = f.player;
        var attacker = f.mob(0, 0, 3);
        var arrow = EntityType.ARROW.create(h.getLevel());
        arrow.setOwner(attacker);
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_AXE));
        axe(p, 1, AxeDefenseInputPayload.PRESS);
        h.runAfterDelay(4, () -> {
            try {
                Vec3 position = p.position();
                p.setDeltaMovement(0, -0.23, 0);
                arrow.setDeltaMovement(0, 0, -1);
                h.assertTrue(!p.hurt(p.damageSources().arrow(arrow, attacker), 200), "Tick four did not block the projectile");
                near(h, position.distanceTo(p.position()), 0, "Ordinary block teleported defender");
                near(h, p.getDeltaMovement().horizontalDistance(), .4 * .15, "Guarded projectile horizontal impulse");
                near(h, p.getDeltaMovement().y, -.23, "Guard interrupted original fall");
                near(h, AxeDefense.snapshot(p).cooldownRemaining(), 120, "Tick four chose perfect instead of ordinary block");
                near(h, AxeDefense.snapshot(p).points(), 50, "Axe points exceeded or missed cap");
                h.assertTrue(!StunManager.isStunned(attacker), "Projectile reflected stun to its owner");
            } catch (RuntimeException | Error e) { f.close(); throw e; }
        });
        h.runAfterDelay(105, () -> { try {
            near(h, AxeDefense.snapshot(p).level(), 50, "Hold did not time out into level 50");
            near(h, AxeDefense.snapshot(p).remaining(), 79, "Axe buff start deadline");
            var enemy = f.mob(1.5, 0, 1.5);
            enemy.getAttribute(Attributes.MAX_HEALTH).setBaseValue(500);
            enemy.setHealth(500);
            for (int i = 0; i < 25; i++) p.doTick();
            p.attack(enemy);
            h.assertTrue(enemy.getHealth() < 350 && StunManager.remainingTicks(enemy) == 40, "High-level axe did not add damage and the two-second stun");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "axe_golem_impulse", timeoutTicks = 40)
    public static void axeFiltersOnlyTheGuardedGolemHit(GameTestHelper h) {
        try (var f = new StageEightPunchGameTests.Fixture(h)) {
            var p = f.player;
            var golem = f.mob(EntityType.IRON_GOLEM, 0, 0, 2);
            golem.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(1);
            p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_AXE));
            Vec3 falling = new Vec3(.12, -.24, 0);

            p.setDeltaMovement(Vec3.ZERO);
            p.invulnerableTime = 0;
            h.assertTrue(golem.doHurtTarget(p), "Unguarded golem missed");
            near(h, p.getDeltaMovement().z, -.4, "Unguarded horizontal reference");
            h.assertTrue(p.getDeltaMovement().y > 0, "Unguarded golem did not launch defender");

            p.setDeltaMovement(falling);
            p.invulnerableTime = 0;
            axe(p, 1, AxeDefenseInputPayload.PRESS);
            h.assertTrue(!golem.doHurtTarget(p), "Perfect axe failed");
            near(h, p.getDeltaMovement().distanceTo(falling), 0, "Perfect axe changed existing momentum");

            StunManager.cancel(golem);
            golem.setPos(f.at.add(0, 0, 2));
            p.invulnerableTime = 0;
            h.assertTrue(golem.doHurtTarget(p), "Held guard must still accept reduced front damage");
            near(h, p.getDeltaMovement().x, falling.x, "Held axe removed lateral player motion");
            near(h, p.getDeltaMovement().y, falling.y, "Golem applied delayed launch to held axe");
            near(h, p.getDeltaMovement().z, -.4 * .15, "Held axe horizontal fraction");

            var rear = f.mob(EntityType.IRON_GOLEM, 0, 0, -2);
            rear.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(1);
            p.invulnerableTime = 0;
            p.setDeltaMovement(Vec3.ZERO);
            h.assertTrue(rear.doHurtTarget(p), "Second attacker missed");
            near(h, p.getDeltaMovement().z, .4, "Unblocked rear hit inherited previous guard");
            h.assertTrue(p.getDeltaMovement().y > 0, "Second attacker lost vertical impulse");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "axe_golem_ordinary", timeoutTicks = 30)
    public static void ordinaryAxeRetainsFifteenPercentGolemImpulse(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var p = f.player;
        var golem = f.mob(EntityType.IRON_GOLEM, 0, 0, 2);
        golem.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(1);
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_AXE));
        axe(p, 1, AxeDefenseInputPayload.PRESS);
        h.runAfterDelay(4, () -> {
            try {
                Vec3 start = p.position();
                p.setDeltaMovement(.11, -.23, 0);
                p.setOnGround(false);
                p.invulnerableTime = 0;
                h.assertTrue(!golem.doHurtTarget(p), "Fourth tick did not block the golem hit");
                near(h, p.getDeltaMovement().x, .11, "Initial block removed lateral velocity");
                near(h, p.getDeltaMovement().y, -.23, "Initial block interrupted falling");
                near(h, p.getDeltaMovement().z, -.4 * .15, "Initial block horizontal impulse");
                near(h, p.position().distanceTo(start), 0, "Block teleported instead of scaling impulse");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, batch = "next_axe_threshold", timeoutTicks = 25)
    public static void axeStunBeginsAtExactlyLevelTen(GameTestHelper h) {
        try (var f = new StageEightPunchGameTests.Fixture(h)) {
            var p = f.player;
            p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_AXE));
            var attacker = f.mob(0, 0, 2.5);
            axe(p, 1, AxeDefenseInputPayload.PRESS);
            h.assertTrue(!p.hurt(p.damageSources().mobAttack(attacker), 36), "Axe threshold setup missed");
            axe(p, 1, AxeDefenseInputPayload.RELEASE);
            near(h, AxeDefense.snapshot(p).level(), 10, "Raw 36 maps to level 10");
            var enemy = f.mob(1, 0, 2);
            for (int i = 0; i < 25; i++) p.doTick();
            p.attack(enemy);
            near(h, StunManager.remainingTicks(enemy), 40, "Axe level ten stun");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "next_pacification", timeoutTicks = 30)
    public static void onlyARealSpareCreatesAnOwnedOneShotPacification(GameTestHelper h) {
        try (var f = new StageEightPunchGameTests.Fixture(h)) {
            var p = f.player;
            var target = f.mob(0, 0, 3);
            var origin = new SpareDamage.Origin(p, UUID.randomUUID(), 1, SpareDamage.Skill.FINISHER);
            var source = p.damageSources().playerAttack(p);
            target.setHealth(12);
            SpareDamage.hurt(target, target, source, 4, origin);
            h.assertTrue(SpareRecords.aimed(p) == null, "Nonlethal hit created a record");
            target.invulnerableTime = 0;
            SpareDamage.hurt(target, target, source, 20, origin);
            near(h, target.getHealth(), 1, "Spare did not retain half a heart");
            h.assertTrue(SpareRecords.aimed(p) != null, "Truncated damage did not create a record");
            target.setTarget(p);
            long nanos = System.nanoTime();
            edge(p, 1, DerivedSkillInputPayload.SNEAK, DerivedSkillInputPayload.PRESS, nanos);
            edge(p, 2, DerivedSkillInputPayload.SNEAK, DerivedSkillInputPayload.PRESS, nanos + 1);
            h.assertTrue(!Pacification.preventsTarget(target, p), "Long hold counted as a pair");
            edge(p, 1, DerivedSkillInputPayload.SNEAK, DerivedSkillInputPayload.RELEASE, nanos + 2);
            edge(p, 3, DerivedSkillInputPayload.SNEAK, DerivedSkillInputPayload.PRESS, nanos + WINDOW + 1);
            h.assertTrue(!Pacification.preventsTarget(target, p), "Late second press was accepted");
            edge(p, 3, DerivedSkillInputPayload.SNEAK, DerivedSkillInputPayload.RELEASE, nanos + WINDOW + 2);
            edge(p, 4, DerivedSkillInputPayload.SNEAK, DerivedSkillInputPayload.PRESS, nanos + 2 * WINDOW + 1);
            h.assertTrue(Pacification.preventsTarget(target, p) && target.getTarget() == null && SpareRecords.aimed(p) == null,
                    "Exact-boundary pacification did not consume the owned record");
            target.setTarget(p);
            h.assertTrue(target.getTarget() == null, "Pacified mob reacquired the caster");
            var other = f.mob(1, 0, 2);
            target.setTarget(other);
            h.assertTrue(target.getTarget() == other, "Pacification changed unrelated targets");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "next_void", timeoutTicks = 35)
    public static void voidIsSphericalAndDoesNotRefreshPhaseOrAddStun(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var inside = f.mob(0, 0, -2);
        var longer = f.mob(3, 0, 4);
        var outside = f.mob(0, 0, 12);
        var provider = startParry(f.player);
        h.runAfterDelay(3, () -> {
            parryHit(f.player, provider);
            StunManager.stun(longer, 150);
            pair(f.player, DerivedSkillInputPayload.BACK);
            h.assertTrue(DomainSkills.isCasting(f.player) && !StunManager.isStunned(inside), "Void skipped its four-tick windup");
        });
        h.runAfterDelay(8, () -> { try {
            h.assertTrue(StunManager.remainingTicks(inside) >= 99 && StunManager.remainingTicks(inside) <= 100, "Void did not stun a target behind the caster");
            h.assertTrue(StunManager.remainingTicks(longer) >= 144 && StunManager.remainingTicks(longer) <= 150,
                    "Void extended a longer stun by addition");
            h.assertTrue(!StunManager.isStunned(outside) && !StunManager.isStunned(f.player) && EvasiveEffects.isPhased(f.player), "Void affected the caster, radius or phase incorrectly");
            near(h, inside.getHealth(), 100, "Void dealt damage");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "next_spare_bound_sneak", timeoutTicks = 45)
    public static void grabSpareUsesBoundSneakAndClearsOnCancelEvenWhileCrouched(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var p = f.player;
        var channel = derivedChannel(p);
        f.target.setHealth(5);
        f.startTimeStop();
        f.doubleTap();
        p.setShiftKeyDown(true);
        byte sneak = DerivedSkillInputPayload.SNEAK;
        long t = System.nanoTime();
        h.assertTrue(!DerivedSkillInput.sneakHeld(p), "Toggle crouch alone armed the spare");
        edge(p, 1, sneak, DerivedSkillInputPayload.PRESS, t);
        f.after(15, () -> {
            near(h, f.target.getHealth(), 1, "Physical sneak did not spare the first lethal punch");
            edge(p, 1, sneak, DerivedSkillInputPayload.CANCEL, t + 1);
            h.assertTrue(!DerivedSkillInput.sneakHeld(p), "Cancel left the original hold active");
            edge(p, 2, sneak, DerivedSkillInputPayload.PRESS, t + 2);
            edge(p, 1, sneak, DerivedSkillInputPayload.CANCEL, t + 3);
            h.assertTrue(DerivedSkillInput.sneakHeld(p), "Stale cancel cleared a newer press");
            edge(p, 2, sneak, DerivedSkillInputPayload.RELEASE, t + 4);
            edge(p, 2, sneak, DerivedSkillInputPayload.PRESS, t + 5);
            h.assertTrue(!DerivedSkillInput.sneakHeld(p), "Replay rearmed a released press");
        });
        f.after(34, () -> { try {
            h.assertTrue(p.isShiftKeyDown() && !f.target.isAlive(), "The next punch still spared after release with crouch toggled");
            h.succeed();
        } finally { f.close(); channel.finishAndReleaseAll(); } });
    }

    @GameTest(template = ARENA, batch = "next_susanoo_wall", timeoutTicks = 40)
    public static void phaseSusanooPullsThenRequiresARealWall(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var target = f.mob(0, 0, 2.5);
        var impacts=new java.util.ArrayList<dev.combatprototype.defense.SusanooWallEvent>();
        java.util.function.Consumer<dev.combatprototype.defense.SusanooWallEvent> listener=e->{if(e.caster==f.player)impacts.add(e);};
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(listener);
        target.setNoGravity(false);
        for (int z = 5; z < 10; z++) for (int y = 1; y <= 4; y++)
            h.setBlock(new BlockPos(7, y, z), Blocks.STONE);
        f.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        var provider = startParry(f.player);
        h.runAfterDelay(3, () -> {
            parryHit(f.player, provider);
            pair(f.player, DerivedSkillInputPayload.ATTACK);
            h.assertTrue(!EvasiveEffects.isPhased(f.player) && SusanooManager.isActorActive(f.player), "Phase Susanoo did not hand off");
            near(h, target.getZ() - f.player.getZ(), 4, "Susanoo grab anchor");
            near(h, target.getHealth(), 88, "Iron sword panel 6 gives a twelve-point Susanoo grip");
            h.assertTrue(StunManager.allowsLook(target), "Susanoo target cannot turn its view");
            h.assertTrue(target.isNoGravity() && !target.saveWithoutId(new net.minecraft.nbt.CompoundTag()).getBoolean("NoGravity"),
                    "Hold was not active or persisted temporary gravity");
            f.player.setYRot(55);
        });
        h.runAfterDelay(5, () -> { try {
            near(h, target.getHealth(), 82, "Iron sword panel 6 gives a six-point Susanoo wall hit");
            h.assertTrue(impacts.size()==1 && impacts.getFirst().target==target && impacts.getFirst().index==1, "Expected one real wall contact after damage");
            int remaining = StunManager.remainingTicks(target);
            h.assertTrue(!SusanooManager.isActorActive(f.player) && remaining >= 18 && remaining <= 20,
                    "Wall slam did not end hold with timed stun, remaining=" + remaining);
            h.assertTrue(!target.isNoGravity(), "Wall slam retained the hold's no-gravity");
            h.succeed();
        } finally { net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(listener); f.close(); } });
    }

    @GameTest(template = ARENA, batch = "next_susanoo_amaterasu", timeoutTicks = 50)
    public static void timeStopSwordPairThawsThenUsesTenTickAmaterasu(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var p = f.player;
        var cues = new ArrayList<AmaterasuVisualPayload>();
        var channel = derivedChannel(p, cues);
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        f.startTimeStop();
        long t = System.nanoTime();
        ChargeManager.handle(p, new ChargeInputPayload(1, ChargeInputPayload.START, -1), t);
        ChargeManager.handle(p, new ChargeInputPayload(1, ChargeInputPayload.RELEASE, -1), t + 1);
        near(h, f.target.getHealth(), 100, "First sword press escaped the pair buffer");
        ChargeManager.handle(p, new ChargeInputPayload(2, ChargeInputPayload.START, -1), t + WINDOW);
        ChargeManager.handle(p, new ChargeInputPayload(2, ChargeInputPayload.RELEASE, -1), t + WINDOW + 1);
        h.assertTrue(!TimeStopManager.isOwnerActive(p) && SusanooManager.isActorActive(p), "Successful grab did not immediately end time stop");
        near(h, f.target.getHealth(), 88, "Time-stop Susanoo grip did not use iron sword panel 6");
        edge(p, 1, DerivedSkillInputPayload.ATTACK, DerivedSkillInputPayload.PRESS, t + WINDOW + 2);
        f.after(4, () -> edge(p, 1, DerivedSkillInputPayload.ATTACK, DerivedSkillInputPayload.RELEASE, System.nanoTime()));
        f.after(12, () -> {
            near(h, f.target.getHealth(), 88, "Cancelled Amaterasu still hit");
            h.assertTrue(cues.stream().map(AmaterasuVisualPayload::phase).toList().equals(List.of(Phase.CHARGE, Phase.ABORT)),
                    "Cancelled Amaterasu did not emit only charge and abort");
            edge(p, 2, DerivedSkillInputPayload.ATTACK, DerivedSkillInputPayload.PRESS, System.nanoTime());
        });
        f.after(21, () -> near(h, f.target.getHealth(), 88, "Amaterasu ignored the hold interval"));
        f.after(23, () -> { try {
            near(h, f.target.getHealth(), 52, "Grip plus 4S physical and 2S direct did not total 48");
            h.assertTrue(cues.stream().map(AmaterasuVisualPayload::phase).toList()
                    .equals(List.of(Phase.CHARGE, Phase.ABORT, Phase.CHARGE, Phase.IGNITE)), "Completed Amaterasu must ignite exactly once");
            h.assertTrue(cues.stream().allMatch(cue -> cue.cast().equals(cues.getFirst().cast())
                    && cue.target().equals(f.target.getUUID()) && cue.entityId() == f.target.getId()),
                    "Amaterasu cues changed cast or target during the grab");
            h.assertTrue(cues.getFirst().duration() == 10 && cues.getLast().duration() == 15, "Wrong Amaterasu visual timeline");
            h.assertTrue(!SusanooManager.isActorActive(p) && SusanooManager.shieldsKnockback(p), "Fire completion leaked control or removed the separate guard");
            h.assertTrue(f.target.isNoGravity(), "Fire completion erased the target's original no-gravity");
            h.succeed();
        } finally { f.close(); channel.finishAndReleaseAll(); } });
    }

    @GameTest(template = ARENA, batch = "next_susanoo_fireball", timeoutTicks = 80)
    public static void phaseFireballUsesNativeProjectileWithoutChangingBlocks(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var target = f.mob(0, 0, 2.5);
        var stone = new BlockPos(9, 1, 7);
        h.setBlock(stone, Blocks.STONE);
        f.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        var provider = startParry(f.player);
        h.runAfterDelay(3, () -> {
            parryHit(f.player, provider);
            pair(f.player, DerivedSkillInputPayload.ATTACK);
            long now = System.nanoTime();
            edge(f.player, 2, DerivedSkillInputPayload.ATTACK, DerivedSkillInputPayload.RELEASE, now);
            edge(f.player, 3, DerivedSkillInputPayload.ATTACK, DerivedSkillInputPayload.PRESS, now + 1);
        });
        h.runAfterDelay(50, () -> { try {
            near(h, target.getHealth(), 79, "Iron sword grip plus its 1.5S explosion should deal 21 to the held target");
            h.assertTrue(!SusanooManager.isActorActive(f.player) && h.getBlockState(stone).is(Blocks.STONE),
                    "Fireball leaked grab control or changed real terrain");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "next_susanoo_guard", timeoutTicks = 145)
    public static void susanooGuardCountsOnlyThreeDirectHitsAndKeepsKnockbackImmunity(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var p = f.player;
        var attacker = f.mob(0, 0, -3);
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        var provider = startParry(p);
        h.runAfterDelay(3, () -> {
            parryHit(p, provider);
            pair(p, DerivedSkillInputPayload.ATTACK);
            h.assertTrue(!EvasiveEffects.isPhased(p) && !SusanooManager.isActorActive(p) && SusanooManager.shieldsKnockback(p),
                    "Miss did not consume phase into the separate guard");
            float hp = p.getHealth();
            p.invulnerableTime = 0;
            p.hurt(p.damageSources().onFire(), 2);
            near(h, p.getHealth(), hp - 2, "Guard modified burning damage");
            for (int i = 1; i <= 4; i++) {
                p.invulnerableTime = 0;
                h.assertTrue(p.hurt(p.damageSources().mobAttack(attacker), 4), "Guard made a direct hit completely immune");
                near(h, p.getHealth(), hp - 2 - (i <= 3 ? 2 * i : 10), "Guard reduction count at hit " + i);
            }
            p.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            p.knockback(2, 0, 1);
            near(h, p.getDeltaMovement().horizontalDistance(), 0, "Guard lost knockback immunity after its third hit");
        });
        h.runAfterDelay(124, () -> { try {
            h.assertTrue(!SusanooManager.shieldsKnockback(p), "Expired guard remained active");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "next_susanoo_post_guard_timeout", timeoutTicks = 355)
    public static void susanooRibGuardGetsTheFullTenSecondsAfterTheGrabEnds(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var p = f.player;
        var target = f.mob(0, 0, 2.5);
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        var provider = startParry(p);
        h.runAfterDelay(3, () -> {
            parryHit(p, provider);
            pair(p, DerivedSkillInputPayload.ATTACK);
            h.assertTrue(SusanooManager.isActorActive(p), "Test did not start a real Susanoo grab");
            long began = ParryManager.clock(p);

            h.runAfterDelay(121, () -> h.assertTrue(!SusanooManager.isActorActive(p) && SusanooManager.shieldsKnockback(p),
                    "Grab timeout failed to hand over to a separate rib guard"));
            h.runAfterDelay(319, () -> {
                near(h, ParryManager.clock(p) - began, 319, "Last guarded tick");
                h.assertTrue(SusanooManager.shieldsKnockback(p), "Rib guard was timed from the grab's start");
                float hp = p.getHealth();
                p.invulnerableTime = 0;
                p.hurt(p.damageSources().mobAttack(target), 4);
                near(h, p.getHealth(), hp - 2, "Last active tick did not halve damage");
            });
            h.runAfterDelay(320, () -> { try {
                near(h, ParryManager.clock(p) - began, 320, "First expired tick");
                h.assertTrue(!SusanooManager.shieldsKnockback(p), "Guard survived the 200-tick deadline");
                float hp = p.getHealth();
                p.invulnerableTime = 0;
                p.hurt(p.damageSources().mobAttack(target), 4);
                near(h, p.getHealth(), hp - 4, "Fade incorrectly granted damage reduction");
                h.succeed();
            } finally { f.close(); } });
        });
    }

    @GameTest(template = ARENA, batch = "next_susanoo_post_guard_hits", timeoutTicks = 40)
    public static void susanooRibGuardEndsOnItsThirdEffectiveDirectHit(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var p = f.player;
        var target = f.mob(0, 0, 2.5);
        var golem = f.mob(EntityType.IRON_GOLEM, -2, 0, -1);
        golem.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(0.8);
        for (int z = 5; z < 10; z++) for (int y = 1; y <= 4; y++)
            h.setBlock(new BlockPos(7, y, z), Blocks.STONE);
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        var provider = startParry(p);
        h.runAfterDelay(3, () -> {
            parryHit(p, provider);
            pair(p, DerivedSkillInputPayload.ATTACK);
            h.assertTrue(SusanooManager.isActorActive(p), "Expected to grab before testing the after-grab guard");
            float hp = p.getHealth();
            p.invulnerableTime = 0;
            p.hurt(p.damageSources().mobAttack(golem), 4);
            near(h, p.getHealth(), hp - 2, "Old grab guard was not active");
            p.setYRot(55);
        });
        h.runAfterDelay(5, () -> { try {
            h.assertTrue(!SusanooManager.isActorActive(p) && SusanooManager.shieldsKnockback(p),
                    "Wall release did not activate the rib guard");
            float hp = p.getHealth();
            p.invulnerableTime = 0;
            p.hurt(p.damageSources().onFire(), 2);
            near(h, p.getHealth(), hp - 2, "Burning spent or used a rib charge");
            p.getAbilities().invulnerable = true;
            try {
                p.invulnerableTime = 0;
                h.assertTrue(!p.hurt(p.damageSources().mobAttack(golem), 4), "Fixture did not reject the invulnerable hit");
                near(h, p.getHealth(), hp - 2, "Rejected hit changed health");
            } finally { p.getAbilities().invulnerable = false; }

            for (int i = 1; i <= 2; i++) {
                p.invulnerableTime = 0;
                p.hurt(p.damageSources().mobAttack(golem), 4);
                near(h, p.getHealth(), hp - 2 - i * 2, "Reduced post-grab hit " + i);
            }
            p.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            p.invulnerableTime = 0;
            h.assertTrue(golem.doHurtTarget(p), "Third hit did not enter the real iron golem attack");
            near(h, p.getHealth(), hp - 6.4, "Third hit was not halved");
            near(h, p.getDeltaMovement().length(), 0, "Third hit lost its own knockback protection");
            h.assertTrue(!SusanooManager.shieldsKnockback(p), "Third effective hit did not end the guard");

            p.invulnerableTime = 0;
            h.assertTrue(p.hurt(p.damageSources().mobAttack(golem), 4), "Fourth hit must come from an attacker that is not stunned");
            near(h, p.getHealth(), hp - 10.4, "Fourth hit still consumed a shield");
            p.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            p.knockback(2, 1, 0);
            h.assertTrue(p.getDeltaMovement().horizontalDistanceSqr() > 0, "Expired guard leaked knockback protection");
            h.succeed();
        } finally { f.close(); } });
    }


    @GameTest(template = ARENA, batch = "pve_warden_snapshot", timeoutTicks = 50)
    public static void onlySummonedWardenUsesTheCastTimeArmorBonus(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var p = f.player;
        f.target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(250);
        f.target.setHealth(250);
        p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
        f.target.getAttribute(Attributes.ARMOR).setBaseValue(0);
        int x = p.chunkPosition().x, z = p.chunkPosition().z;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) h.getLevel().getChunk(x + dx, z + dz);
        f.startTimeStop();
        p.invulnerableTime = 0;
        pair(p, DerivedSkillInputPayload.BACK);
        f.after(14, () -> {
            var wardens = h.getLevel().getEntitiesOfClass(Warden.class, p.getBoundingBox().inflate(15), DomainSkills::isGardenWarden);
            h.assertTrue(wardens.size() == 1, "No unique domain Warden");
            var warden = wardens.getFirst();
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, ItemStack.EMPTY);
            float before = f.target.getHealth();
            h.assertTrue(before == 250, "The domain opening itself damaged the target");
            f.target.invulnerableTime = 0;
            f.target.hurt(p.damageSources().mobAttack(warden), 30);
            h.assertTrue(Math.abs(before - f.target.getHealth() - 33.2F) < .002F, "Warden melee lost its cast-time chestplate bonus");
            f.target.invulnerableTime = 0;
            before = f.target.getHealth();
            f.target.hurt(p.damageSources().sonicBoom(warden), 10);
            h.assertTrue(Math.abs(before - f.target.getHealth() - 11.6F) < .002F, "Warden sonic damage lost its cast-time bonus");
            var unrelated = EntityType.WARDEN.create(h.getLevel());
            f.target.invulnerableTime = 0;
            before = f.target.getHealth();
            f.target.hurt(p.damageSources().sonicBoom(unrelated), 10);
            h.assertTrue(Math.abs(before - f.target.getHealth() - 10) < .002F, "Unrelated Warden inherited the domain bonus");
            unrelated.discard();
            f.target.discard();
            f.close();
            h.succeed();
        });
    }

    @GameTest(template = ARENA, batch = "next_garden", timeoutTicks = 220)
    public static void gardenThawsAfterBuildAndOnlyItsWardenIsRemoved(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var p = f.player;
        f.target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(250);
        f.target.setHealth(250);
        float hp = p.getHealth();
        h.setBlock(new BlockPos(3, 1, 3), Blocks.CHEST);
        // Test fixture makes its region available before the cast. Production never adds chunk tickets.
        int x = p.chunkPosition().x, z = p.chunkPosition().z;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) h.getLevel().getChunk(x + dx, z + dz);
        f.startTimeStop();
        // The synthetic ServerPlayer is not ticked by the normal player list between test callbacks.
        p.invulnerableTime = 0;
        pair(p, DerivedSkillInputPayload.BACK);
        h.assertTrue(DomainSkills.isCasting(p) && TimeStopManager.isOwnerActive(p) && !DomainSkills.hidden(p), "Garden activated before construction");
        h.assertTrue(!StunManager.isStunned(f.target) && f.target.getTarget() == null, "Garden controlled its target before closure");
        f.after(14, () -> {
            var wardens = h.getLevel().getEntitiesOfClass(Warden.class, p.getBoundingBox().inflate(15), DomainSkills::isGardenWarden);
            h.assertTrue(wardens.size() == 1 && !TimeStopManager.isOwnerActive(p) && DomainSkills.hidden(p), "Garden did not complete and thaw once");
            var warden = wardens.getFirst();
            h.assertTrue(warden.canTargetEntity(f.target) && !warden.canTargetEntity(p), "Warden target lock was not isolated");
            h.assertTrue(DomainSkills.gardenCooldown(p) == 0, "Garden cooldown began during the effect");
            int stun = StunManager.remainingTicks(f.target);
            h.assertTrue(stun >= 80 - 14 && stun <= 80, "Garden did not stun the single target for 80 ticks from closure");
            h.assertTrue(f.target.getTarget() == warden, "Goal-based mob did not target the summoned Warden");
            f.target.setTarget(p);
            h.assertTrue(f.target.getTarget() == warden, "Goal-based mob retargeted the caster inside the Garden");
            h.assertTrue(!p.hurt(p.damageSources().sonicBoom(warden), 10), "Warden attacked an unauthorized entity");
            h.assertTrue(p.getHealth() < hp, "Domain poison did not start on the caster");
            h.assertTrue(h.getBlockState(new BlockPos(3, 1, 3)).is(Blocks.CHEST), "Garden touched a real block");
        });
        f.after(35, () -> {
            var wardens = h.getLevel().getEntitiesOfClass(Warden.class, p.getBoundingBox().inflate(15), DomainSkills::isGardenWarden);
            h.assertTrue(wardens.size() == 1 && wardens.getFirst().hasPose(net.minecraft.world.entity.Pose.ROARING),
                    "Garden bypassed the native Warden roar");
        });
        f.after(94, () -> {
            h.assertTrue(!StunManager.isStunned(f.target) && DomainSkills.hidden(p), "Garden reapplied the entry stun while active");
            f.target.setNoAi(false);
        });
        f.after(200, () -> { try {
            var wardens = h.getLevel().getEntitiesOfClass(Warden.class, p.getBoundingBox().inflate(15), DomainSkills::isGardenWarden);
            h.assertTrue(wardens.size() == 1 && f.target.getHealth() < 250, "Warden did not actually fight its locked target");
            var warden = wardens.getFirst();
            h.assertTrue(warden.getHealth() < warden.getMaxHealth(), "Zombie did not fight the summoned Warden after the stun expired");
            f.target.invulnerableTime = 0;
            f.target.hurt(p.damageSources().genericKill(), 1000);
            h.assertTrue(!f.target.isAlive() && warden.isRemoved() && !DomainSkills.hidden(p), "Garden did not clean up on target death");
            h.assertTrue(DomainSkills.gardenCooldown(p) == 1500 && DomainSkills.voidCooldown(p) == 0,
                    "Garden did not start its independent cooldown when the effect ended");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "next_garden_duel", timeoutTicks = 326)
    public static void gardenLocksBrainTargetAndRestoresItOnTimeout(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.WARDEN);
        var p = f.player;
        var target = (Warden) f.target;
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000);
        target.setHealth(1000);
        var brain = target.getBrain();
        brain.setMemoryWithExpiry(MemoryModuleType.ATTACK_TARGET, p, 500);
        int x = p.chunkPosition().x, z = p.chunkPosition().z;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) h.getLevel().getChunk(x + dx, z + dz);
        f.startTimeStop();
        pair(p, DerivedSkillInputPayload.BACK);
        Warden[] summoned = new Warden[1];
        f.after(14, () -> {
            var wardens = h.getLevel().getEntitiesOfClass(Warden.class, p.getBoundingBox().inflate(15), DomainSkills::isGardenWarden);
            h.assertTrue(wardens.size() == 1, "Garden did not summon a Warden for the Brain-based mob");
            summoned[0] = wardens.getFirst();
            h.assertTrue(brain.isMemoryValue(MemoryModuleType.ATTACK_TARGET, summoned[0])
                            && target.canTargetEntity(summoned[0]) && summoned[0].canTargetEntity(target),
                    "Garden did not allow this specific pair of Wardens to target each other");
            brain.eraseMemory(MemoryModuleType.ATTACK_TARGET);
        });
        f.after(18, () -> h.assertTrue(brain.isMemoryValue(MemoryModuleType.ATTACK_TARGET, summoned[0]),
                "Garden did not restore the assigned Brain target when native AI dropped it"));
        f.after(316, () -> { try {
            h.assertTrue(!DomainSkills.hidden(p) && summoned[0].isRemoved() && DomainSkills.gardenShell(target) == null,
                    "Garden did not free the target and clean up the summon on timeout");
            h.assertTrue(brain.isMemoryValue(MemoryModuleType.ATTACK_TARGET, p)
                            && brain.getTimeUntilExpiry(MemoryModuleType.ATTACK_TARGET) > 0
                            && brain.getTimeUntilExpiry(MemoryModuleType.ATTACK_TARGET) <= 200,
                    "Brain-based mob did not recover its prior target and remaining memory time");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "next_garden_repulsion", timeoutTicks = 45)
    public static void gardenRepelsBystandersAroundRealBlocksAndRejectsLateEntrants(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var p = f.player;
        var level = h.getLevel();
        Vec3 center = p.position();
        int x = p.chunkPosition().x, z = p.chunkPosition().z;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) level.getChunk(x + dx, z + dz);

        // Above the template's eight-block barrier enclosure; only the test wall should obstruct this route.
        Vec3 from = center.add(-5, 10, 0);
        var outsider = EntityType.ZOMBIE.create(level);
        outsider.setNoGravity(true);
        outsider.setNoAi(true);
        outsider.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.CARVED_PUMPKIN));
        outsider.moveTo(from);
        level.addFreshEntity(outsider);
        var wall = BlockPos.containing(from.add(-2, 0, 0));
        for (int dy = 0; dy <= 1; dy++) level.setBlockAndUpdate(wall.above(dy), Blocks.STONE.defaultBlockState());
        h.assertTrue(level.noBlockCollision(outsider, outsider.getBoundingBox()), "Bystander fixture started in solid terrain");

        f.startTimeStop();
        StunManager.stun(outsider, 60);
        pair(p, DerivedSkillInputPayload.BACK);
        h.assertTrue(outsider.position().equals(from), "Garden pushed a bystander before closure");
        var lateFrom = center.add(6, 10, 0);
        var late = new ItemEntity(level, lateFrom.x, lateFrom.y, lateFrom.z, new ItemStack(Items.STICK));
        late.setNoGravity(true);
        late.setDeltaMovement(Vec3.ZERO);
        f.after(14, () -> {
            h.assertTrue(outsider.distanceToSqr(center) > 15 * 15 && Math.abs(outsider.getZ() - from.z) > 1,
                    "Garden did not find an unobstructed route around the wall for a standing stunned mob: from=" + from
                            + " now=" + outsider.position() + " distanceSquared=" + outsider.distanceToSqr(center)
                            + " active=" + DomainSkills.hidden(p) + " frozen=" + EntityFreezeManager.isFrozen(outsider)
                            + " alive=" + outsider.isAlive() + " collision=" + !level.noBlockCollision(outsider, outsider.getBoundingBox()));
            h.assertTrue(level.noBlockCollision(outsider, outsider.getBoundingBox()) && level.getBlockState(wall).is(Blocks.STONE),
                    "Repulsion overlapped or replaced a real block");
            h.assertTrue(outsider.getHealth() == outsider.getMaxHealth() && StunManager.remainingTicks(outsider) <= 60
                            && StunManager.isStunned(outsider), "Repulsion damaged the bystander or changed its existing stun");
            h.assertTrue(f.target.distanceToSqr(center) < 15 * 15 && DomainSkills.hidden(p),
                    "Garden displaced one of its own participants");
            level.addFreshEntity(late);
        });
        f.after(19, () -> { try {
            h.assertTrue(late.distanceToSqr(center) > 15 * 15, "Garden did not repel a non-living entity that entered late");
            h.succeed();
        } finally {
            f.close(); outsider.discard(); late.discard();
            for (int dy = 0; dy <= 1; dy++) level.removeBlock(wall.above(dy), false);
        } });
    }

    @GameTest(template = ARENA, batch = "next_garden_motion", timeoutTicks = 40)
    public static void closedGardenClipsAndSlidesOnlyItsContestant(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var p = f.player;
        var target = f.target;
        Vec3 center = p.position();
        int x = p.chunkPosition().x, z = p.chunkPosition().z;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) h.getLevel().getChunk(x + dx, z + dz);
        f.startTimeStop();
        pair(p, DerivedSkillInputPayload.BACK);
        h.assertTrue(DomainSkills.gardenShell(target) == null, "Unfinished shell constrained the target");
        f.after(14, () -> { try {
            var shell = DomainSkills.gardenShell(target);
            h.assertTrue(shell != null && DomainSkills.gardenShell(p) == null, "Invalid closed shell ownership");
            // Work above the arena walls, using real Entity.move calls on the locked mob.
            target.moveTo(center.add(0, 9, 0));
            target.move(MoverType.SELF, new Vec3(30, 0, 0));
            double leadingEdge = target.getBoundingBox().maxX - center.x;
            h.assertTrue(leadingEdge > 8 && leadingEdge < 12, "Fast movement did not stop at the inner shell");
            double beforeZ = target.getZ();
            target.move(MoverType.SELF, new Vec3(.6, 0, .6));
            h.assertTrue(target.getZ() > beforeZ + .2 && Math.abs(target.getY() - center.y - 9) < 1e-6,
                    "Tangent walk stalled or changed feet height");
            var box = target.getBoundingBox();
            h.assertTrue(new Vec3(box.maxX, box.maxY, box.maxZ).distanceToSqr(center) <= 225 + 1e-6,
                    "Body crossed closed shell during diagonal movement");
            h.assertTrue(DomainSkills.gardenTravelFraction(target, target.position(), new Vec3(2, 1, 0)) < .01,
                    "Dash or launch from the inner face could escape");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "next_garden_player_motion", timeoutTicks = 45)
    public static void gardenClipsSmallPlayerPacketsAtTheInnerFace(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var target = StageFiveEvasionGameTests.player(h);
        Vec3 center = f.player.position();
        f.target.moveTo(center.add(4, 0, 2));
        target.moveTo(center.add(0, 0, 2));
        target.setDeltaMovement(Vec3.ZERO);
        target.setOnGround(true);
        h.getLevel().addNewPlayer(target);
        int x = f.player.chunkPosition().x, z = f.player.chunkPosition().z;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) h.getLevel().getChunk(x + dx, z + dz);
        boolean priorPvp = f.player.server.isPvpAllowed();
        f.player.server.setPvpAllowed(true);
        try {
            f.startTimeStop();
            h.assertTrue(dev.combatprototype.attack.CombatTargets.legal(f.player, target, target),
                    "PvP fixture rejected the opponent before domain targeting");
            h.assertTrue(dev.combatprototype.attack.PunchHandler.targetOnRay(f.player, 10, e -> e == target) == target,
                    "Opponent was outside the caster's actual aim ray");
            pair(f.player, DerivedSkillInputPayload.BACK);
            h.assertTrue(DomainSkills.isCasting(f.player), "PvP garden did not begin building");
        } catch (RuntimeException | Error error) {
            f.player.server.setPvpAllowed(priorPvp);
            StageFiveEvasionGameTests.cleanup(target);
            f.close();
            throw error;
        }
        f.after(14, () -> { try {
            var shell = DomainSkills.gardenShell(target);
            h.assertTrue(shell != null, "Closed shell did not identify the opposing player");
            StunManager.cancel(target);
            target.moveTo(center.add(0, 9, 0));
            target.move(MoverType.SELF, new Vec3(20, 0, 0));
            var start = target.position();
            // A fresh listener has no pending acknowledgement from the preceding time stop.
            var listener = new ServerGamePacketListenerImpl(target.server, new Connection(PacketFlow.SERVERBOUND),
                    target, CommonListenerCookie.createInitial(target.getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) {}
                @Override public void send(Packet<?> packet, PacketSendListener callback) {}
            };
            listener.resetPosition();
            listener.handleMovePlayer(new ServerboundMovePlayerPacket.PosRot(start.x + .10, start.y,
                    start.z + .12, 72, 5, false));
            h.assertTrue(target.getZ() > start.z + .05, "Server dropped legal motion along the wall");
            h.assertTrue(target.getX() <= start.x + 1e-6, "Packet committed an outside position after move()");
            near(h, target.getYRot(), 72, "Target could not rotate while moving along the wall");
            h.succeed();
        } finally { f.player.server.setPvpAllowed(priorPvp); StageFiveEvasionGameTests.cleanup(target); f.close(); } });
    }

    @GameTest(template = ARENA, batch = "v2_garden_bypass", timeoutTicks = 45)
    public static void closedGardenRecoversDirectMobPlacement(GameTestHelper h) {
        var fixture = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var center = fixture.player.position();
        int chunkX=fixture.player.chunkPosition().x, chunkZ=fixture.player.chunkPosition().z;
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)h.getLevel().getChunk(chunkX+dx,chunkZ+dz);
        fixture.startTimeStop();
        pair(fixture.player,DerivedSkillInputPayload.BACK);
        fixture.after(15,()->{
            h.assertTrue(DomainSkills.gardenShell(fixture.target)!=null,"Garden is not closed");
            fixture.target.moveTo(center.add(18,2,1));
        });
        fixture.after(17,()->{try {
            var shell=DomainSkills.gardenShell(fixture.target);
            h.assertTrue(shell!=null && shell.contains(fixture.target.getBoundingBox()),"Locked mob remained outside after direct placement");
            h.succeed();
        } finally { fixture.close(); }});
    }

    @GameTest(template = ARENA, batch = "v21_garden_low_steps", timeoutTicks = 340)
    public static void closedGardenContainsKnockbackAfterTwoStepsUnderLowRoof(GameTestHelper h) {
        var fixture = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var target = fixture.target;
        var level = h.getLevel();
        Vec3 center = fixture.player.position();
        var base = BlockPos.containing(center).above(5);
        var slab = Blocks.STONE_SLAB.defaultBlockState();
        var stone = Blocks.STONE.defaultBlockState();
        for (int x = 8; x <= 18; x++) {
            for (int z = -1; z <= 1; z++) {
                var column = base.offset(x, 0, z);
                level.getChunkAt(column);
                for (int y = 0; y <= 3; y++) level.setBlockAndUpdate(column.above(y), Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(column.below(), stone);
                if (x == 9) level.setBlockAndUpdate(column, slab);
                if (x >= 10) level.setBlockAndUpdate(column, stone);
                if (x >= 11) level.setBlockAndUpdate(column.above(3), stone);
            }
        }
        int chunkX = fixture.player.chunkPosition().x, chunkZ = fixture.player.chunkPosition().z;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) level.getChunk(chunkX + dx, chunkZ + dz);
        float initialHealth = target.getHealth();
        fixture.startTimeStop();
        pair(fixture.player, DerivedSkillInputPayload.BACK);
        GardenShell[] closed = new GardenShell[1];
        Vec3[] innerFace = new Vec3[1];
        fixture.after(15, () -> {
            var shell = DomainSkills.gardenShell(target);
            h.assertTrue(shell != null && DomainSkills.gardenShell(fixture.player) == null, "Incorrect closed lock set");
            h.assertTrue(target.getHealth() == initialHealth, "Opening the Garden damaged its target");
            closed[0] = shell;
            level.getEntitiesOfClass(Warden.class, target.getBoundingBox().inflate(20), DomainSkills::isGardenWarden)
                    .forEach(warden -> warden.setNoAi(true));
            StunManager.cancel(target);
            target.moveTo(center.add(8, 5, 0));
            target.setDeltaMovement(Vec3.ZERO);
            target.setOnGround(true);
            target.move(MoverType.SELF, new Vec3(1, -.08, 0));
            near(h, target.getX(), center.x + 9, "Advance onto lower step at " + target.position());
            near(h, target.getY(), center.y + 5.5, "First half-block ascent");
            h.assertTrue(shell.contains(target.getBoundingBox()), "Lower step escaped the closed shell");
            target.setOnGround(true);
            target.move(MoverType.SELF, new Vec3(1, -.08, 0));
            near(h, target.getX(), center.x + 10, "Advance onto upper step");
            near(h, target.getY(), center.y + 6, "Second half-block ascent");
            h.assertTrue(shell.contains(target.getBoundingBox()), "Upper step escaped the closed shell");
            target.move(MoverType.SELF, new Vec3(4, 0, 0));
            innerFace[0] = target.position();
            h.assertTrue(target.getX() > center.x + 11.4 && target.getX() < center.x + 13,
                    "Target did not reach the inner face beneath the ceiling: " + innerFace[0]);
            target.setOnGround(true);
            target.knockback(2.5, -1, 0);
            h.assertTrue(target.getDeltaMovement().x > 1 && target.getDeltaMovement().y > 0,
                    "Expected an outward and upward knockback impulse");
            // This tunnel can extend into a loaded but non-entity-ticking neighboring chunk.
            // Submit the actual knockback vector to the production terrain and shell move path.
            target.move(MoverType.SELF, target.getDeltaMovement());
        });
        for (int delay = 16; delay <= 22; delay++) fixture.after(delay, () -> {
            h.assertTrue(DomainSkills.gardenShell(target) == closed[0] && closed[0].contains(target.getBoundingBox()),
                    "Locked mob crossed the boundary during knockback at " + target.position());
            h.assertTrue(level.noBlockCollision(target, target.getBoundingBox()), "Knockback penetrated the low roof");
        });
        fixture.after(315, () -> {
            h.assertTrue(DomainSkills.gardenShell(target) == null, "Target lock survived expiry");
            target.moveTo(innerFace[0]);
            target.setDeltaMovement(Vec3.ZERO);
            target.setOnGround(true);
            target.knockback(2.5, -1, 0);
            target.move(MoverType.SELF, target.getDeltaMovement());
        });
        fixture.after(318, () -> {
            h.assertTrue(!closed[0].contains(target.getBoundingBox()) && target.getX() > innerFace[0].x + 1,
                    "The same knockback failed to cross the released shell from " + innerFace[0] + " to " + target.position());
            h.assertTrue(level.noBlockCollision(target, target.getBoundingBox()), "Released control penetrated a real block");
            fixture.close();
            h.succeed();
        });
    }

    @GameTest(template = ARENA, batch = "v2_axe_timing", timeoutTicks = 40)
    public static void trialAxeKeepsOneOriginalTargetAndInputStrength(GameTestHelper h) {
        var fixture=new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var owner=fixture.player;
        owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.IRON_AXE));
        if(!CombatConfig.AXE_WINDUP.get()) {
            h.assertTrue(!dev.combatprototype.defense.AxeWindup.ownsInput(owner),"Immediate axe routed through delay");
            fixture.close();h.succeed();return;
        }
        owner.resetAttackStrengthTicker();
        float input=owner.getAttackStrengthScale(.5f);
        int[] calls={0};
        Runnable nativeHit=()->{
            h.assertTrue(dev.combatprototype.defense.AxeWindup.strength(owner,1)==input,"Trial used strength earned after acceptance");
            calls[0]++;owner.attack(fixture.target);
        };
        h.assertTrue(dev.combatprototype.defense.AxeWindup.begin(owner,fixture.target,nativeHit),"Initial fixture did not acquire target: ray="+dev.combatprototype.attack.PunchHandler.targetOnRay(owner,3,entity->true)+" reach="+owner.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE)+" legal="+dev.combatprototype.attack.CombatTargets.legal(owner,fixture.target,fixture.target));
        h.assertTrue(!dev.combatprototype.defense.AxeWindup.begin(owner,fixture.target,nativeHit),"Repeated press was not merged");
        fixture.after(5,()->h.assertTrue(calls[0]==0,"Axe hit before sixth tick"));
        fixture.after(8,()->{
            h.assertTrue(calls[0]==1 && fixture.target.getHealth()<fixture.target.getMaxHealth(),"Expected exactly one native attack; calls="+calls[0]+" health="+fixture.target.getHealth()+" ray="+dev.combatprototype.attack.PunchHandler.targetOnRay(owner,3,entity->true));
            fixture.target.moveTo(owner.position().add(0,0,2));
            h.assertTrue(dev.combatprototype.defense.AxeWindup.begin(owner,fixture.target,()->calls[0]++),"Second input not accepted");
            fixture.target.moveTo(owner.position().add(2.7,0,0));
        });
        fixture.after(16,()->{try {
            h.assertTrue(calls[0]==1,"Moved target received a delayed hit");h.succeed();
        } finally { fixture.close(); }});
    }

    @GameTest(template = ARENA, batch = "next_garden_motion", timeoutTicks = 10)
    public static void gardenShellUsesBodyCornersAndSweepsTheCeiling(GameTestHelper h) {
        var shell = new GardenShell(Vec3.ZERO, 15);
        var box = new AABB(-.3, 0, -.3, .3, 1.8, .3);
        Vec3 motion = new Vec3(45, 0, 0);
        double limit = shell.travelFraction(box, motion);
        near(h, limit * 45, Math.sqrt(225 - 1.8 * 1.8 - .3 * .3) - .3, "First corner contact");
        Vec3 ceiling = shell.slide(box, new Vec3(0, 90, 0));
        near(h, ceiling.y, Math.sqrt(225 - 2 * .3 * .3) - 1.8, "Ceiling contact");
        h.assertTrue(ceiling.horizontalDistanceSqr() == 0 && shell.travelFraction(box.move(ceiling), new Vec3(0,-1,0)) == 1,
                "Ceiling clip shifted the player sideways or blocked movement back inside");
        h.succeed();
    }

    @GameTest(template = ARENA, batch = "next_garden_deadline", timeoutTicks = 205)
    public static void unfinishedGardenRollsBackAtOriginalTimeStopDeadline(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var p = f.player;
        int x = p.chunkPosition().x, z = p.chunkPosition().z;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) h.getLevel().getChunk(x + dx, z + dz);
        f.startTimeStop();
        f.after(177, () -> {
            pair(p, DerivedSkillInputPayload.BACK);
            h.assertTrue(DomainSkills.isCasting(p), "Late but valid source did not begin the build");
        });
        f.after(183, () -> { try {
            h.assertTrue(!DomainSkills.isCasting(p) && !DomainSkills.hidden(p) && !TimeStopManager.isOwnerActive(p),
                    "Incomplete Garden stretched time stop or left caster state");
            h.assertTrue(DomainSkills.gardenCooldown(p) == 0
                    && h.getLevel().getEntitiesOfClass(Warden.class, p.getBoundingBox().inflate(15), DomainSkills::isGardenWarden).isEmpty(),
                    "Incomplete Garden charged cooldown or spawned a Warden");
            h.assertTrue(!StunManager.isStunned(f.target) && f.target.getTarget() == null,
                    "Incomplete Garden stunned or retargeted its contestant");
            h.succeed();
        } finally { f.close(); } });
    }
    private NextSkillGameTests() {}
}
