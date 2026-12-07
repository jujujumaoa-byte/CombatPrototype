package dev.combatprototype.playerrage;

import dev.combatprototype.CombatMod;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/** Tracks collision-resolved movement from one verified launch while its position and motion remain continuous. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class PlayerRageKnockback {
    private static final double EPSILON = 1.0E-5;
    private static final double PACKET_MOTION_TOLERANCE = 0.004;
    private static final long MAX_FLIGHT_TICKS = 40;
    private static final long MAX_PACKET_START_TICKS = 12;
    private static final Map<ServerPlayer, Flight> FLIGHTS = new WeakHashMap<>();
    private static final ThreadLocal<ServerPlayer> ROLLED_BACK_SIMULATION = new ThreadLocal<>();

    public static final class Flight {
        private final long cause;
        private final ResourceKey<Level> dimension;
        private final long started;
        private final Vec3 direction;
        private Vec3 position;
        private Vec3 velocity;
        private Vec3 lastDisplacement = Vec3.ZERO;
        private long lastMove;
        private long sentTick = -1;
        private double distance;
        private double descent;
        private boolean airborne;
        private boolean landed;
        private boolean packetLanded;

        private Flight(ServerPlayer player, long cause, Vec3 velocity) {
            this.cause = cause;
            this.dimension = player.level().dimension();
            this.started = player.level().getGameTime();
            this.direction = new Vec3(velocity.x, 0, velocity.z).normalize();
            this.position = player.position();
            this.velocity = velocity;
            this.lastMove = started - 1;
        }
    }

    public static void launch(ServerPlayer player, long cause, Vec3 before, Vec3 after) {
        if (!eligible(player) || ROLLED_BACK_SIMULATION.get() == player || !player.onGround()
                || Math.abs(player.fallDistance) > EPSILON || before.horizontalDistance() > EPSILON
                || before.y > EPSILON || before.y < -0.1 || !finite(before) || !finite(after)
                || after.lengthSqr() <= EPSILON * EPSILON
                || player.level().noBlockCollision(player, player.getBoundingBox().move(0, -0.02, 0))) return;
        FLIGHTS.put(player, new Flight(player, cause, after));
    }

    public static Flight beginTravel(ServerPlayer player, Vec3 input) {
        if (ROLLED_BACK_SIMULATION.get() == player) return null;
        Flight flight = current(player);
        if (flight == null) return null;
        if (!near(input, Vec3.ZERO) || !near(flight.velocity, player.getDeltaMovement())) {
            clear(player);
            return null;
        }
        return flight;
    }

    public static void endTravel(ServerPlayer player, Flight flight) {
        if (flight == null || current(player) != flight) return;
        Vec3 velocity = player.getDeltaMovement();
        double previousHorizontal = flight.velocity.horizontalDistance();
        if (!finite(velocity) || velocity.horizontalDistance() > previousHorizontal + EPSILON
                || velocity.horizontalDistance() > EPSILON && velocity.dot(flight.direction) <= 0
                || velocity.y > Math.max(0, flight.velocity.y) + EPSILON) {
            clear(player);
            return;
        }
        flight.velocity = velocity;
    }

    public static Flight beginMove(ServerPlayer player, MoverType type, Vec3 requested) {
        // PLAYER movement is speculative until the connection accepts its final position.
        if (type == MoverType.PLAYER || ROLLED_BACK_SIMULATION.get() == player) return null;
        Flight flight = current(player);
        if (flight == null) return null;
        long now = player.level().getGameTime();
        if (type != MoverType.SELF || flight.sentTick >= 0 || flight.landed || now <= flight.lastMove || now - flight.lastMove > 2
                || !near(requested, flight.velocity) || !near(requested, player.getDeltaMovement())) {
            clear(player);
            return null;
        }
        return flight;
    }

    public static void endMove(ServerPlayer player, Flight flight, Vec3 requested) {
        if (flight == null || FLIGHTS.get(player) != flight) return;
        Vec3 moved = player.position().subtract(flight.position);
        if (!eligible(player) || !bounded(moved.x, requested.x) || !bounded(moved.y, requested.y)
                || !bounded(moved.z, requested.z)) {
            clear(player);
            return;
        }
        boolean wall = Math.abs(moved.x - requested.x) > EPSILON || Math.abs(moved.z - requested.z) > EPSILON;
        double distance = Math.hypot(Math.max(0, moved.dot(flight.direction)), wall ? 0 : Math.max(0, moved.y));
        flight.position = player.position();
        flight.lastDisplacement = moved;
        flight.lastMove = player.level().getGameTime();
        if (player.onGround()) {
            flight.landed = flight.airborne && player.verticalCollisionBelow && requested.y < 0;
        } else {
            flight.airborne = true;
            flight.descent += Math.max(0, -moved.y);
        }
        if (wall || near(moved, Vec3.ZERO) && !flight.landed) clear(player);
        credit(player, flight, distance);
    }

    /** Establish the initial trajectory from the authoritative impulse actually sent to this player. */
    public static void sentMotion(ServerPlayer player, ClientboundSetEntityMotionPacket packet) {
        if (!player.server.isSameThread()) return;
        Flight flight = current(player);
        if (flight == null) return;
        Vec3 motion = new Vec3(packet.getXa(), packet.getYa(), packet.getZa());
        // Vanilla quantizes the outbound velocity to steps of 1/8000.
        if (flight.sentTick >= 0 || motion.distanceToSqr(flight.velocity) > 5.0E-8) {
            clear(player);
            return;
        }
        flight.sentTick = player.level().getGameTime();
        flight.velocity = motion;
    }

    /**
     * Compare actual committed displacement with one collision-resolved passive physics step.
     * Packet timing can delay that step but cannot increase its distance or yield an extra step.
     */
    public static void acceptedMove(ServerPlayer player, AABB previousBox, Vec3 moved, boolean onGround) {
        Flight flight = FLIGHTS.get(player);
        if (flight == null) return;
        long now = player.level().getGameTime();
        if (!eligible(player) || !player.level().dimension().equals(flight.dimension)
                || !near(player.position().subtract(moved), flight.position) || now - flight.started > MAX_FLIGHT_TICKS
                || flight.landed) {
            clear(player);
            return;
        }
        if (near(moved, Vec3.ZERO) && onGround && !flight.airborne) return;
        if (flight.sentTick < 0 || now <= flight.lastMove || player.isSprinting() || player.isShiftKeyDown()
                || (!flight.airborne ? now - flight.sentTick > MAX_PACKET_START_TICKS : now - flight.lastMove > 3)) {
            clear(player);
            return;
        }

        Vec3 velocity = flight.velocity;
        Vec3 requested = new Vec3(skipSmall(velocity.x), skipSmall(velocity.y), skipSmall(velocity.z));
        var level = player.level();
        var entities = level.getEntityCollisions(player, previousBox.expandTowards(requested));
        Vec3 expected = Entity.collideBoundingBox(player, requested, previousBox, level, entities);
        boolean grounded = requested.y < 0 && requested.y - expected.y < -EPSILON;
        if (onGround != grounded || moved.distanceToSqr(expected) > PACKET_MOTION_TOLERANCE * PACKET_MOTION_TOLERANCE) {
            clear(player);
            return;
        }

        boolean wall = Math.abs(expected.x - requested.x) > EPSILON || Math.abs(expected.z - requested.z) > EPSILON;
        double horizontal = Math.min(moved.dot(flight.direction), expected.dot(flight.direction));
        double upward = wall ? 0 : Math.min(moved.y, expected.y);
        flight.position = player.position();
        flight.lastDisplacement = moved;
        flight.lastMove = now;
        flight.landed = grounded;
        flight.packetLanded = grounded;
        if (!grounded) flight.descent += Math.max(0, -moved.y);
        if (flight.airborne) {
            flight.velocity = new Vec3(requested.x * 0.91F, (requested.y - player.getGravity()) * 0.98F, requested.z * 0.91F);
        } else {
            var surface = net.minecraft.core.BlockPos.containing(
                    flight.position.x - moved.x, flight.position.y - moved.y - 0.500001F, flight.position.z - moved.z);
            float friction = level.getBlockState(surface).getFriction(level, surface, player) * 0.91F;
            flight.velocity = new Vec3(requested.x * friction, (requested.y - player.getGravity()) * 0.98F, requested.z * friction);
        }
        flight.airborne |= !grounded;
        if (wall || grounded && flight.descent <= EPSILON) clear(player);
        credit(player, flight, Math.hypot(Math.max(0, horizontal), Math.max(0, upward)));
    }

    public static long landingCause(ServerPlayer player, double dx, double dy, double dz, boolean onGround) {
        if (!onGround || ROLLED_BACK_SIMULATION.get() == player) return 0;
        Flight flight = current(player);
        if (flight == null || !flight.landed || flight.lastMove != player.level().getGameTime()
                || !player.onGround() || !flight.packetLanded && !player.verticalCollisionBelow
                || !near(flight.lastDisplacement, new Vec3(dx, dy, dz))
                || !Float.isFinite(player.fallDistance) || Math.abs(player.fallDistance - flight.descent) > 1.0E-3) return 0;
        clear(player);
        return flight.cause;
    }

    public static ServerPlayer beginRolledBackSimulation(ServerPlayer player) {
        ServerPlayer previous = ROLLED_BACK_SIMULATION.get();
        ROLLED_BACK_SIMULATION.set(player);
        return previous;
    }

    public static void endRolledBackSimulation(ServerPlayer previous) {
        if (previous == null) ROLLED_BACK_SIMULATION.remove();
        else ROLLED_BACK_SIMULATION.set(previous);
    }

    private static Flight current(ServerPlayer player) {
        Flight flight = FLIGHTS.get(player);
        if (flight == null) return null;
        if (!eligible(player) || !player.level().dimension().equals(flight.dimension)
                || player.level().getGameTime() - flight.started > MAX_FLIGHT_TICKS || !near(player.position(), flight.position)) {
            clear(player);
            return null;
        }
        return flight;
    }

    private static boolean eligible(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && !player.noPhysics && !player.isPassenger()
                && !player.isInWater() && !player.isInLava() && !player.onClimbable() && !player.isFallFlying()
                && !player.hasEffect(MobEffects.LEVITATION) && !player.hasEffect(MobEffects.SLOW_FALLING)
                && !player.getAbilities().flying && !player.isSleeping();
    }

    private static double skipSmall(double velocity) { return Math.abs(velocity) < 0.003 ? 0 : velocity; }

    private static void credit(ServerPlayer player, Flight flight, double distance) {
        if (distance <= EPSILON) return;
        flight.distance += distance;
        if (flight.distance >= 0.25) PlayerRage.knockback(player, flight.cause, flight.distance);
    }

    private static boolean bounded(double moved, double requested) {
        return Double.isFinite(moved) && moved >= Math.min(0, requested) - EPSILON
                && moved <= Math.max(0, requested) + EPSILON;
    }

    private static boolean finite(Vec3 vector) { return Double.isFinite(vector.lengthSqr()); }

    private static boolean near(Vec3 first, Vec3 second) { return first.distanceToSqr(second) <= EPSILON * EPSILON; }

    public static void clear(ServerPlayer player) { FLIGHTS.remove(player); }

    @SubscribeEvent public static void leave(EntityLeaveLevelEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }

    private PlayerRageKnockback() {}
}
