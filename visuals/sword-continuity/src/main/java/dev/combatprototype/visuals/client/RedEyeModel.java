package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.combatprototype.visuals.domain.mixin.ImpactAgeableParts;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.model.CreeperModel;
import net.minecraft.client.model.DrownedModel;
import net.minecraft.client.model.EndermanModel;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.HeadedModel;
import net.minecraft.client.model.HierarchicalModel;
import net.minecraft.client.model.IllagerModel;
import net.minecraft.client.model.IronGolemModel;
import net.minecraft.client.model.ZombieModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.entity.EntityType;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class RedEyeModel {
    private enum Priority {
        DISCOVERED_HEAD, AGEABLE_HEAD, DECLARED_HEAD, CALIBRATED_HEAD, NAMED_LEFT_EYE
    }

    private record Eye(float x, float y, float front, float halfWidth, float halfHeight) {}
    private record Anchor(Priority priority, Eye eye) {}

    record Rendered(Matrix4f pose, Eye eye, Vector3f marker) {
        void draw(Matrix4f view, Quaternionf cameraRotation, VertexConsumer vertices, boolean strong) {
            if (eye != null) {
                drawGlint(new Matrix4f(view).mul(pose), vertices, eye, strong);
            } else {
                var anchor = pose.transformPosition(marker, new Vector3f());
                drawMarker(new Matrix4f(view).translate(anchor).rotate(cameraRotation), vertices);
            }
        }
    }

    private static final class Capture {
        final Map<ModelPart, Anchor> anchors = new IdentityHashMap<>();
        Priority best;
        Rendered rendered;

        void register(ModelPart part, Priority priority, Eye eye) {
            var existing = anchors.get(part);
            if (existing == null || priority.compareTo(existing.priority()) > 0) {
                anchors.put(part, new Anchor(priority, eye));
            }
        }

        void capture(ModelPart part, PoseStack.Pose pose) {
            var anchor = anchors.get(part);
            if (anchor == null) return;

            var priority = anchor.priority();
            var eye = anchor.eye();
            if (eye != null && (part.skipDraw || part.isEmpty())) {
                if (priority != Priority.CALIBRATED_HEAD) return;
                priority = Priority.DECLARED_HEAD;
                eye = null;
            }
            if (best != null && priority.compareTo(best) <= 0) return;

            Vector3f marker = null;
            if (eye == null) {
                var bounds = part.skipDraw ? null : bounds(part);
                marker = bounds == null ? new Vector3f(0, -.08F, 0)
                        : new Vector3f((bounds.minX + bounds.maxX) / 32, bounds.minY / 16 - .065F,
                                (bounds.minZ + bounds.maxZ) / 32);
            }
            best = priority;
            rendered = new Rendered(new Matrix4f(pose.pose()), eye, marker);
        }
    }

    private static Capture rendering;

    private static final Eye GOLEM = new Eye(2.5F, -5.5F, -5.5F, .46F, .46F);
    private static final Eye ZOMBIE = new Eye(2F, -3.5F, -4F, .90F, .46F);
    private static final Eye ENDERMAN = new Eye(2.5F, -3.5F, -4F, 1.35F, .46F);
    private static final Eye CREEPER = new Eye(1.5F, -4.5F, -4F, .46F, .46F);
    private static final Eye ILLAGER = new Eye(1.5F, -3.5F, -4F, .46F, .46F);

    private static Eye eye(EntityType<?> type, EntityModel<?> model) {
        Class<?> modelType = model.getClass();
        if (modelType == IronGolemModel.class && type == EntityType.IRON_GOLEM) return GOLEM;
        if ((modelType == ZombieModel.class && (type == EntityType.ZOMBIE || type == EntityType.HUSK))
                || (modelType == DrownedModel.class && type == EntityType.DROWNED)) return ZOMBIE;
        if (modelType == EndermanModel.class && type == EntityType.ENDERMAN) return ENDERMAN;
        if (modelType == CreeperModel.class && type == EntityType.CREEPER) return CREEPER;
        if (modelType == IllagerModel.class && (type == EntityType.PILLAGER || type == EntityType.VINDICATOR
                || type == EntityType.EVOKER || type == EntityType.ILLUSIONER)) return ILLAGER;
        return null;
    }

    static void capturePart(ModelPart part, PoseStack.Pose pose) {
        if (rendering != null) rendering.capture(part, pose);
    }

    static Rendered captureModel(EntityType<?> type, EntityModel<?> model, Runnable drawModel) {
        var capture = anchors(type, model);
        var previous = rendering;
        rendering = capture;
        try {
            drawModel.run();
        } finally {
            rendering = previous;
        }
        return capture.rendered;
    }

    private static Capture anchors(EntityType<?> type, EntityModel<?> model) {
        var capture = new Capture();
        var authoredEye = eye(type, model);
        var root = model instanceof HierarchicalModel<?> hierarchical ? hierarchical.root() : null;
        var declaredHead = model instanceof HeadedModel headed ? headed.getHead() : null;
        Set<ModelPart> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        if (declaredHead == null && authoredEye != null && root != null && root.hasChild("head")) {
            declaredHead = root.getChild("head");
        }
        if (declaredHead != null) {
            capture.register(declaredHead, authoredEye == null ? Priority.DECLARED_HEAD : Priority.CALIBRATED_HEAD, authoredEye);
            discover(capture, declaredHead, visited);
        }
        if (root != null) discover(capture, root, visited);
        if (model instanceof ImpactAgeableParts ageable) {
            for (var head : ageable.impactHeads()) {
                capture.register(head, Priority.AGEABLE_HEAD, null);
                discover(capture, head, visited);
            }
        }
        return capture;
    }

    private static void discover(Capture capture, ModelPart root, Set<ModelPart> visited) {
        if (!visited.add(root)) return;
        for (var child : ((WorldCombatCues.WarningModelPart) (Object) root).combatprototype$warningChildren().entrySet()) {
            var part = child.getValue();
            switch (child.getKey()) {
                case "head" -> capture.register(part, Priority.DISCOVERED_HEAD, null);
                case "left_eye", "eye_left", "leftEye", "eyeLeft" -> {
                    var eye = part.skipDraw ? null : eyeFromBounds(part);
                    if (eye != null) capture.register(part, Priority.NAMED_LEFT_EYE, eye);
                }
                default -> {}
            }
            discover(capture, part, visited);
        }
    }

    private static final class Bounds {
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;

        void add(ModelPart.Cube cube) {
            minX = Math.min(minX, cube.minX);
            minY = Math.min(minY, cube.minY);
            minZ = Math.min(minZ, cube.minZ);
            maxX = Math.max(maxX, cube.maxX);
            maxY = Math.max(maxY, cube.maxY);
            maxZ = Math.max(maxZ, cube.maxZ);
        }
    }

    private static Bounds bounds(ModelPart part) {
        if (part.isEmpty()) return null;
        var bounds = new Bounds();
        for (var cube : ((WorldCombatCues.WarningModelPart) (Object) part).combatprototype$warningCubes()) {
            bounds.add(cube);
        }
        return Float.isFinite(bounds.minX) ? bounds : null;
    }

    private static Eye eyeFromBounds(ModelPart part) {
        var bounds = bounds(part);
        if (bounds == null) return null;
        return new Eye((bounds.minX + bounds.maxX) / 2, (bounds.minY + bounds.maxY) / 2, bounds.minZ,
                Math.clamp((bounds.maxX - bounds.minX) / 2, .28F, .9F),
                Math.clamp((bounds.maxY - bounds.minY) / 2, .28F, .7F));
    }

    private static void drawGlint(Matrix4f pose, VertexConsumer vertices, Eye eye, boolean strong) {
        float x = eye.x / 16, y = eye.y / 16, z = (eye.front - .04F) / 16;
        float width = eye.halfWidth / 16, height = eye.halfHeight / 16;
        int color = strong ? 0xECFF3A40 : 0xB4A52D32;
        vertices.addVertex(pose, x - width, y - height, z).setColor(color);
        vertices.addVertex(pose, x - width, y + height, z).setColor(color);
        vertices.addVertex(pose, x + width, y + height, z).setColor(color);
        vertices.addVertex(pose, x + width, y - height, z).setColor(color);
    }

    static void drawMarker(Matrix4f pose, VertexConsumer vertices) {
        int color = 0xB499373B;
        vertices.addVertex(pose, 0, -.047F, 0).setColor(color);
        vertices.addVertex(pose, -.038F, 0, 0).setColor(color);
        vertices.addVertex(pose, 0, .047F, 0).setColor(color);
        vertices.addVertex(pose, .038F, 0, 0).setColor(color);
    }

    private RedEyeModel() {}
}
