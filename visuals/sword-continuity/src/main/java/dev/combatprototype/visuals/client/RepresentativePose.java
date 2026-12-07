package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.combatprototype.client.ClientBodyslamState;
import dev.combatprototype.client.ClientFreezeState;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.network.MeleeVisualPayload;
import dev.combatprototype.state.ChargeKind;
import dev.combatprototype.visuals.VisualsMod;
import dev.combatprototype.visuals.domain.DomainPresentation;
import dev.combatprototype.visuals.presentation.CombatPresentationClient;
import dev.combatprototype.visuals.presentation.RepresentativeAction;
import dev.combatprototype.visuals.presentation.RepresentativeAction.Group;
import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Render-only UX-03 poses, sampled from the server's verified phase. */
@EventBusSubscriber(modid = VisualsMod.ID, value = Dist.CLIENT)
public final class RepresentativePose {
    private static final String[] BONES = {"body", "right_arm", "left_arm", "right_leg", "left_leg"};
    private static final long TICK_NANOS = 50_000_000L;
    private static final long SNAPSHOT_MAX_AGE = 3 * TICK_NANOS;
    private static final WeakHashMap<AbstractClientPlayer, RenderState> STATES = new WeakHashMap<>();
    private static final WeakHashMap<PlayerModel<?>, ArrayDeque<Map<ModelPart, float[]>>> SCOPES = new WeakHashMap<>();

    private static final class RenderState {
        float[][] displayed;
        float[][] origin;
        PhaseKey key;
        long capturedAt, beganAt, duration;
        boolean releasing;
        float[] displayedBends, originBends;
        long bendCapturedAt;
        float bendWeight = 1, legBendWeight = 1;
        Vec3 previousPosition, measuredStep = Vec3.ZERO;
        int measuredAt;
        final Map<Group, Playback> playback = new EnumMap<>(Group.class);
        final Map<Group, Long> consumedThrough = new EnumMap<>(Group.class);
        final HandState right = new HandState(), left = new HandState();
        final HandState item = new HandState();
    }

    private static final class HandState {
        Matrix4f displayed, origin;
        PhaseKey key;
        long capturedAt, beganAt, duration;
        boolean releasing;
    }

    private static final class Playback {
        final long instance;
        final Item item;
        final int slot;
        boolean candidate, closed;

        Playback(long instance, AbstractClientPlayer player) {
            this.instance = instance;
            item = player.getMainHandItem().getItem();
            slot = player == Minecraft.getInstance().player ? player.getInventory().selected : -1;
        }

        boolean sameEquipment(AbstractClientPlayer player) {
            return player.getMainHandItem().getItem() == item && (slot < 0 || player.getInventory().selected == slot);
        }
    }

    private record PhaseKey(long instance, RepresentativeAction action, String phase, long startTick) {}

    private record Selection(RepresentativeAction action, CombatPresentationClient.Phase phase, float progress,
                             double remaining) {
        PhaseKey key() { return new PhaseKey(phase.instanceId(), action, phase.phase(), phase.startTick()); }
        long duration() {
            long preferred = switch (action.group()) {
                case STEP, BASIC_PARRY, ORDINARY_PARRY, AXE -> TICK_NANOS;
                default -> phase.reason().equals("redirected") ? TICK_NANOS : 2 * TICK_NANOS;
            };
            return Math.max(1, Math.min(preferred, (long) (remaining * TICK_NANOS)));
        }
    }

    private static Selection selection(AbstractClientPlayer player) {
        var frame = CombatPresentationClient.representativeFrame(player);
        if (frame.status() != CombatPresentationClient.Status.ACTIVE) return null;
        var phase = frame.phase();
        var action = RepresentativeAction.find(phase.kind());
        if (action == null) return null;
        var state = state(player);
        var playback = state.playback.get(action.group());
        if (playback == null || playback.instance != phase.instanceId()) {
            playback = new Playback(phase.instanceId(), player);
            state.playback.put(action.group(), playback);
        }
        if (!enabled(action) || !playback.sameEquipment(player) || !eligibleHand(player, action)) playback.closed = true;
        if (playback.closed || !canPose(player)) return null;

        var id = player.getUUID();
        var legacy = ClientEffects.STATES.get(id);
        var sword = ClientEffects.swordPose(id, 0);
        if (sword != null && !(action.group() == Group.SWORD && legacy.sword.token() == phase.instanceId())
                && !consumed(player, Group.SWORD, legacy.sword.token()) && !parry(action)) return null;
        var pose = ClientEffects.pose(id, 0);
        if (pose != null && sword == null && legacyGroup(pose) == null) return null;
        if (CsprAxe.blocksRepresentative(player, action == RepresentativeAction.AXE_DEFENSE ? phase.instanceId() : -1)
                || SwordGuardPose.blocksRepresentative(player, parry(action) ? phase.instanceId() : -1)) return null;

        var clock = CombatPresentationClient.clock();
        if (clock.status() != dev.combatprototype.visuals.presentation.CombatPresentationClock.Status.VERIFIED
                || clock.verifiedTick().orElse(-1) != frame.verifiedTick()) return null;
        playback.candidate = true;
        state.consumedThrough.merge(action.group(), phase.instanceId(), Math::max);
        double elapsed = frame.elapsedTicks() + clock.decorativeSubtick();
        double length = phase.endTickExclusive() - phase.startTick();
        double visualLength = switch (phase.phase()) {
            case "charge" -> 7;
            case "guard" -> Math.min(1, length);
            case "confirm" -> Math.min(4, length);
            default -> length;
        };
        return new Selection(action, phase, (float) Math.clamp(elapsed / visualLength, 0, 1),
                Math.max(0, frame.remainingTicks() - clock.decorativeSubtick()));
    }

    private static RenderState state(AbstractClientPlayer player) {
        return STATES.computeIfAbsent(player, ignored -> new RenderState());
    }

    private static boolean enabled(RepresentativeAction action) {
        boolean groupEnabled = switch (action.group()) {
            case PUNCH, CHARGE -> VisualConfig.UX03_PUNCH.get();
            case STEP -> VisualConfig.UX03_STEP.get();
            case BASIC_PARRY, ORDINARY_PARRY -> VisualConfig.UX03_PARRY.get();
            case SWORD -> VisualConfig.SWORD_SWING.get() == VisualConfig.Swing.V2;
            case AXE -> true;
        };
        return VisualAssets.ready && VisualConfig.ANIMATIONS.get()
                && action.enabled(groupEnabled, VisualConfig.UX03_EXPANDED_ACTIONS.get(),
                        VisualConfig.UX03_DISABLED_ACTIONS.get());
    }

    private static boolean eligibleHand(AbstractClientPlayer player, RepresentativeAction action) {
        return switch (action.group()) {
            case PUNCH, CHARGE -> player.getMainHandItem().isEmpty();
            case SWORD -> WeaponClassifier.classify(player.getMainHandItem()) == ChargeKind.SWORD;
            case AXE -> dev.combatprototype.defense.AxeDefense.isAxe(player.getMainHandItem());
            default -> true;
        };
    }

    private static boolean canPose(AbstractClientPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && !player.isSleeping()
                && !player.isUsingItem() && !ClientFreezeState.isFrozen(player)
                && !ClientBodyslamState.isControlled(player) && DomainPresentation.sign(player, 0) == null;
    }

    private static boolean parry(RepresentativeAction action) {
        return action.group() == Group.BASIC_PARRY || action.group() == Group.ORDINARY_PARRY;
    }

    public static boolean owns(AbstractClientPlayer player) { return selection(player) != null; }

    static boolean usesModel(AbstractClientPlayer player) {
        if (owns(player)) return true;
        var state = STATES.get(player);
        return state != null && (state.key != null || state.releasing) && canRelease(player, false);
    }

    private static boolean consumed(AbstractClientPlayer player, Group group, long token) {
        var state = STATES.get(player);
        return token > 0 && state != null && token <= state.consumedThrough.getOrDefault(group, 0L);
    }

    private static Group legacyGroup(ClientEffects.Pose pose) {
        if (pose == null) return null;
        String animation = pose.animation();
        if (animation.startsWith("anim_player_punch_charge_")) return Group.CHARGE;
        if (animation.equals("anim_player_punch_release") || animation.equals("anim_player_punch_recover")) return Group.PUNCH;
        if (animation.equals("anim_player_parry_prepare") || animation.equals("anim_player_parry_success")
                || animation.equals("anim_player_parry_fail")) return Group.BASIC_PARRY;
        return null;
    }

    static boolean suppressesLegacyPose(AbstractClientPlayer player, ClientEffects.Pose pose) {
        var effects = ClientEffects.STATES.get(player.getUUID());
        var group = legacyGroup(pose);
        if (effects == null || group == null) return false;
        var selected = selection(player);
        return switch (group) {
            case CHARGE -> selected != null || consumed(player, group, effects.chargeToken);
            case PUNCH -> selected != null || consumed(player, group, effects.punchReleaseToken);
            case BASIC_PARRY -> selected != null && parry(selected.action())
                    || consumed(player, Group.BASIC_PARRY, effects.parryToken)
                    || pose.animation().equals("anim_player_parry_prepare")
                    && consumed(player, Group.ORDINARY_PARRY, effects.parryToken);
            default -> false;
        };
    }

    static boolean suppressesSword(AbstractClientPlayer player, long token) {
        var selected = selection(player);
        return selected != null && (selected.action().group() == Group.SWORD || parry(selected.action()))
                || consumed(player, Group.SWORD, token);
    }

    static boolean suppressesParry(AbstractClientPlayer player, long token) {
        var selected = selection(player);
        return selected != null && parry(selected.action()) && selected.phase().instanceId() == token
                || consumed(player, Group.BASIC_PARRY, token) || consumed(player, Group.ORDINARY_PARRY, token);
    }

    static boolean suppressesAxe(AbstractClientPlayer player, long token) {
        var selected = selection(player);
        return selected != null && selected.action().group() == Group.AXE && selected.phase().instanceId() == token
                || consumed(player, Group.AXE, token) || endedBeforePlayback(player, Group.AXE, token);
    }

    static boolean replacesAxe(AbstractClientPlayer player) {
        var selected = selection(player);
        return selected != null && selected.action().group() == Group.AXE;
    }

    static boolean interruptsMelee(AbstractClientPlayer player, MeleeVisualPayload cue) {
        var selected = selection(player);
        Group group = cue.move() == MeleeVisualPayload.Move.SWORD ? Group.SWORD : Group.PUNCH;
        return selected != null && (selected.action().group() == Group.STEP || selected.action().group() == Group.AXE
                || selected.action().group() == Group.CHARGE
                || parry(selected.action()) || selected.action().group() == group
                && selected.phase().instanceId() == cue.token()) || consumed(player, group, cue.token());
    }

    static boolean rejectsMeleeCue(AbstractClientPlayer player, MeleeVisualPayload cue) {
        Group group = cue.move() == MeleeVisualPayload.Move.SWORD ? Group.SWORD : Group.PUNCH;
        return interruptsMelee(player, cue) || endedBeforePlayback(player, group, cue.token());
    }

    private static boolean endedBeforePlayback(AbstractClientPlayer player, Group group, long token) {
        var state = STATES.get(player);
        var playback = state == null ? null : state.playback.get(group);
        if (playback != null && playback.instance == token && playback.closed && !playback.candidate) return false;
        for (var action : RepresentativeAction.values()) {
            if (action.group() != group || !enabled(action)) continue;
            var frame = CombatPresentationClient.frame(player, CombatPresentationClient.Channel.ACTION, action.id());
            if (frame.status() == CombatPresentationClient.Status.INACTIVE && frame.phase().instanceId() == token) {
                var live = CombatPresentationClient.representativeFrame(player);
                return live.status() != CombatPresentationClient.Status.ACTIVE || live.phase().instanceId() != token
                        || RepresentativeAction.find(live.phase().kind()).group() != group;
            }
        }
        return false;
    }

    private static RepresentativeMotion.Support support(AbstractClientPlayer player, RenderState state, Selection selected) {
        Vec3 delta = new Vec3(player.getX() - player.xo, player.getY() - player.yo, player.getZ() - player.zo);
        if (selected.action().group() == Group.STEP && delta.lengthSqr() < .000036
                && state.measuredAt == player.tickCount) delta = state.measuredStep;
        Vec3 speed = player.getDeltaMovement();
        return RepresentativeMotion.support(selected.action().id(), player.onGround(), player.horizontalCollision,
                player.hurtTime > 0, player.yBodyRot, delta.x, delta.y, delta.z, speed.x, speed.z);
    }

    public static void begin(PlayerModel<?> model) {
        SCOPES.computeIfAbsent(model, ignored -> new ArrayDeque<>()).push(new IdentityHashMap<>());
    }

    public static void restore(PlayerModel<?> model) {
        var stack = SCOPES.get(model);
        if (stack == null || stack.isEmpty()) return;
        stack.pop().forEach((part, pose) -> {
            part.setRotation(pose[0], pose[1], pose[2]);
            part.setPos(pose[3], pose[4], pose[5]);
        });
        if (stack.isEmpty()) SCOPES.remove(model);
    }

    private static ModelPart[] parts(PlayerModel<?> model) {
        return new ModelPart[]{model.body, model.rightArm, model.leftArm, model.rightLeg, model.leftLeg};
    }

    private static float[] joint(ModelPart part) {
        return new float[]{part.xRot, part.yRot, part.zRot, part.x, part.y, part.z};
    }

    private static float[][] snapshot(PlayerModel<?> model) {
        ModelPart[] parts = parts(model);
        float[][] result = new float[parts.length][];
        for (int index = 0; index < parts.length; index++) result[index] = joint(parts[index]);
        return result;
    }

    public static void apply(PlayerModel<?> model, AbstractClientPlayer player) {
        var scopes = SCOPES.get(model);
        if (scopes == null || scopes.isEmpty()) return;
        var selected = selection(player);
        var state = state(player);
        long now = System.nanoTime();
        state.bendWeight = state.legBendWeight = 1;
        boolean hasSnapshot = state.displayed != null && now - state.capturedAt <= SNAPSHOT_MAX_AGE;
        if (selected == null) {
            if (state.key != null) {
                state.releasing = hasSnapshot && canRelease(player, false);
                state.origin = state.displayed;
                state.originBends = now - state.bendCapturedAt <= SNAPSHOT_MAX_AGE ? state.displayedBends : null;
                state.beganAt = now;
                state.duration = TICK_NANOS;
                state.key = null;
            }
            if (!state.releasing || now - state.beganAt >= state.duration || !canRelease(player, false)) {
                state.releasing = false;
                return;
            }
        } else if (!selected.key().equals(state.key)) {
            state.origin = hasSnapshot ? state.displayed : snapshot(model);
            state.originBends = now - state.bendCapturedAt <= SNAPSHOT_MAX_AGE ? state.displayedBends : null;
            state.key = selected.key();
            state.beganAt = now;
            state.duration = selected.duration();
            state.releasing = false;
        }
        var support = selected == null ? RepresentativeMotion.Support.NONE : support(player, state, selected);
        String action = selected == null ? "" : selected.action().id();
        String phase = selected == null ? "" : selected.phase().phase();
        float weight = RepresentativeMotion.transitionWeight(action, phase, now - state.beganAt, state.duration);
        state.bendWeight = weight;
        state.legBendWeight = player.onGround() && !player.horizontalCollision ? weight : 1;
        ModelPart[] parts = parts(model);
        boolean mainLeft = player.getMainArm() == HumanoidArm.LEFT;
        var originals = scopes.peek();
        for (int index = 0; index < parts.length; index++) {
            boolean offhand = index == (mainLeft ? 1 : 2);
            if (offhand && !player.getOffhandItem().isEmpty()) continue;
            ModelPart part = parts[index];
            float[] base = joint(part);
            originals.putIfAbsent(part, base);
            float[] offset = RepresentativeMotion.sample(action, phase, selected == null ? 0 : selected.progress(),
                    BONES[index], mainLeft, false, support);
            float jointWeight = index >= 3 ? state.legBendWeight : weight;
            float[] origin = state.origin[index];
            part.setRotation(RepresentativeMotion.blendAngle(origin[0], base[0] + offset[0], jointWeight, (float) Math.PI),
                    RepresentativeMotion.blendAngle(origin[1], base[1] + offset[1], jointWeight, (float) Math.PI),
                    RepresentativeMotion.blendAngle(origin[2], base[2] + offset[2], jointWeight, (float) Math.PI));
            part.setPos(blendPivot(origin[3], base[3], jointWeight), blendPivot(origin[4], base[4], jointWeight),
                    blendPivot(origin[5], base[5], jointWeight));
        }
        if (mainLeft || player.getOffhandItem().isEmpty()) copyOverlay(originals, model.rightArm, model.rightSleeve);
        if (!mainLeft || player.getOffhandItem().isEmpty()) copyOverlay(originals, model.leftArm, model.leftSleeve);
        copyOverlay(originals, model.rightLeg, model.rightPants);
        copyOverlay(originals, model.leftLeg, model.leftPants);
        copyOverlay(originals, model.body, model.jacket);
    }

    private static float blendPivot(float origin, float target, float weight) {
        return target + Math.clamp(origin - target, -2, 2) * (1 - weight);
    }

    private static void copyOverlay(Map<ModelPart, float[]> originals, ModelPart source, ModelPart overlay) {
        originals.putIfAbsent(overlay, joint(overlay));
        overlay.setPos(source.x, source.y, source.z);
        overlay.setRotation(source.xRot, source.yRot, source.zRot);
    }

    public static void capture(PlayerModel<?> model, AbstractClientPlayer player) {
        var state = state(player);
        state.displayed = snapshot(model);
        state.capturedAt = System.nanoTime();
    }

    static float[] blendBends(AbstractClientPlayer player, float rightElbow, float leftElbow, float rightKnee, float leftKnee) {
        var state = state(player);
        float[] shown = {rightElbow, leftElbow, rightKnee, leftKnee};
        if (state.originBends != null) {
            for (int index = 0; index < shown.length; index++) {
                float weight = index < 2 ? state.bendWeight : state.legBendWeight;
                shown[index] = RepresentativeMotion.blendAngle(state.originBends[index], shown[index], weight, (float) Math.PI);
            }
        }
        state.displayedBends = shown;
        state.bendCapturedAt = System.nanoTime();
        return shown;
    }

    private static HandState handState(AbstractClientPlayer player, InteractionHand hand, boolean itemOnly) {
        HumanoidArm arm = hand == InteractionHand.MAIN_HAND ? player.getMainArm() : player.getMainArm().getOpposite();
        var state = state(player);
        return itemOnly ? state.item : arm == HumanoidArm.RIGHT ? state.right : state.left;
    }

    static void captureHand(AbstractClientPlayer player, InteractionHand hand, boolean itemOnly, Matrix4f relative) {
        if (itemOnly && hand != InteractionHand.MAIN_HAND) return;
        var view = handState(player, hand, itemOnly);
        view.displayed = relative;
        view.capturedAt = System.nanoTime();
        view.key = null;
        view.releasing = false;
    }

    static boolean applyHand(AbstractClientPlayer player, InteractionHand hand, PoseStack stack, boolean itemOnly) {
        if (itemOnly ? hand != InteractionHand.MAIN_HAND : hand == InteractionHand.OFF_HAND && !player.getOffhandItem().isEmpty())
            return false;
        var selected = selection(player);
        var view = handState(player, hand, itemOnly);
        long now = System.nanoTime();
        boolean recent = view.displayed != null && now - view.capturedAt <= SNAPSHOT_MAX_AGE;
        if (selected == null) {
            if (view.key != null) {
                view.releasing = recent && canRelease(player, true);
                view.origin = view.displayed;
                view.beganAt = now;
                view.duration = TICK_NANOS;
                view.key = null;
            }
            if (!view.releasing || now - view.beganAt >= view.duration || !canRelease(player, true)) return false;
        } else if (!selected.key().equals(view.key)) {
            view.origin = recent ? view.displayed : new Matrix4f();
            view.key = selected.key();
            view.beganAt = now;
            view.duration = selected.duration();
            view.releasing = false;
        }
        String action = selected == null ? "" : selected.action().id();
        String phase = selected == null ? "" : selected.phase().phase();
        float weight = RepresentativeMotion.transitionWeight(action, phase, now - view.beganAt, view.duration);
        var rotation = new Quaternionf();
        var position = new Vector3f();
        if (selected != null && !itemOnly) {
            boolean mainLeft = player.getMainArm() == HumanoidArm.LEFT;
            boolean left = hand == InteractionHand.MAIN_HAND ? mainLeft : !mainLeft;
            var target = RepresentativeMotion.sample(action, phase, selected.progress(), left ? "left_arm" : "right_arm",
                    mainLeft, true, support(player, state(player), selected));
            rotation.rotationZYX(target[2], target[1], target[0]);
            position.set(target[3] / 16, target[4] / 16, target[5] / 16);
        }
        rotation = view.origin.getUnnormalizedRotation(new Quaternionf()).normalize().slerp(rotation, weight);
        position = view.origin.getTranslation(new Vector3f()).lerp(position, weight);
        view.displayed = new Matrix4f().translationRotate(position, rotation);
        view.capturedAt = now;
        stack.translate(position.x, position.y, position.z);
        stack.mulPose(rotation);
        return true;
    }

    private static boolean canRelease(AbstractClientPlayer player, boolean firstPerson) {
        if (!canPose(player) || !VisualAssets.ready || (firstPerson ? !VisualConfig.FIRST_PERSON.get()
                : !VisualConfig.ANIMATIONS.get()) || CsprMelee.owns(player) || CsprAxe.posePhase(player) != null
                || SwordGuardPose.owns(player)) return false;
        var effects = ClientEffects.STATES.get(player.getUUID());
        if (effects != null && ClientEffects.swordPose(player.getUUID(), 0) != null)
            return suppressesSword(player, effects.sword.token());
        var pose = ClientEffects.pose(player.getUUID(), 0);
        return pose == null || suppressesLegacyPose(player, pose);
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        for (var player : level.players()) {
            var state = state(player);
            Vec3 position = player.position();
            state.measuredStep = state.previousPosition == null || ClientFreezeState.isFrozen(player)
                    ? Vec3.ZERO : position.subtract(state.previousPosition);
            state.previousPosition = position;
            state.measuredAt = player.tickCount;
        }
    }

    private static void clear() { STATES.clear(); SCOPES.clear(); }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { clear(); }
    @SubscribeEvent public static void clone(ClientPlayerNetworkEvent.Clone event) { STATES.remove(event.getOldPlayer()); }
    @SubscribeEvent public static void entityLeft(EntityLeaveLevelEvent event) {
        if (event.getEntity() instanceof AbstractClientPlayer player) STATES.remove(player);
    }
    @SubscribeEvent public static void levelUnloaded(LevelEvent.Unload event) {
        if (event.getLevel() == Minecraft.getInstance().level) clear();
    }

    @EventBusSubscriber(modid = VisualsMod.ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent public static void reload(RegisterClientReloadListenersEvent event) {
            event.registerReloadListener((ResourceManagerReloadListener) resources ->
                    STATES.replaceAll((actor, previous) -> {
                        var state = new RenderState();
                        state.playback.putAll(previous.playback);
                        state.consumedThrough.putAll(previous.consumedThrough);
                        return state;
                    }));
        }
    }

    private RepresentativePose() {}
}
