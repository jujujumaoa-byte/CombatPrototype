package dev.combatprototype.visuals.presentation;

import dev.combatprototype.client.ClientParryState;
import dev.combatprototype.network.RatingPresentationPayload;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.visuals.VisualsMod;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

@EventBusSubscriber(modid = VisualsMod.ID, value = Dist.CLIENT)
public final class CombatHud {
    private static final String KEY = Ticket16Options.KEY + "hud.";
    private static final int FADE_TICKS = 12;
    private static final int SPEND_TICKS = 14;
    private static final int TRANSITION_TICKS = 10;
    private static final PresentationAudio AUDIO = new PresentationAudio();
    private static RatingPresentationPayload snapshot;
    private static Spend spend;
    private static long lastSpendId;
    private static long snapshotAt;
    private static long fadeAt = -1;
    private static long rankChangedAt = -1;

    private record Spend(int from, int to, long at) {}

    static void receive(RatingPresentationPayload packet) {
        if (!Ticket16Options.accepts(packet.dimension())) return;
        long now = Ticket16Options.tick();
        var previous = snapshot;
        snapshot = packet;
        snapshotAt = now;
        if (hasRating(packet)) {
            fadeAt = -1;
        } else if (previous != null && hasRating(previous)) {
            fadeAt = now;
        }
        if (previous == null) {
            lastSpendId = Math.max(lastSpendId, packet.spendId());
        } else if (packet.spendId() > lastSpendId) {
            lastSpendId = packet.spendId();
            int from = Math.clamp(packet.spendFrom(), 0, 1000);
            int to = Math.clamp(packet.spendTo(), 0, 1000);
            spend = from > to ? new Spend(from, to, now) : null;
        }
        boolean newRank = previous != null && packet.rank() != previous.rank() && packet.rank() != RatingRank.NONE;
        if (newRank && (packet.rank() != RatingRank.SSS || packet.sssTicks() > 0)) {
            rankChangedAt = now;
            float pitch = packet.rank().ordinal() > previous.rank().ordinal() ? 1.17F : .83F;
            AUDIO.play(Minecraft.getInstance(), SoundEvents.NOTE_BLOCK_CHIME.value(), .33F, pitch);
        }
        AwakeningPresentation.rageBand(packet.rageBand());
    }

    static void tick(Minecraft mc) {
        AUDIO.tick(mc);
        if (spend != null && Ticket16Options.tick() - spend.at() >= SPEND_TICKS) spend = null;
    }

    static void quiet(Minecraft mc) {
        AUDIO.stop(mc);
    }

    static void clear(boolean newSession) {
        snapshot = null;
        spend = null;
        fadeAt = rankChangedAt = -1;
        if (newSession) lastSpendId = 0;
        quiet(Minecraft.getInstance());
    }

    @SubscribeEvent
    public static void render(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        var rating = snapshot;
        if (rating == null || !Ticket16Options.visible(mc) || mc.getDebugOverlay().showDebugScreen()
                || mc.options.keyPlayerList.isDown()) return;
        double now = Ticket16Options.tick() + event.getPartialTick().getGameTimeDeltaPartialTick(false);
        float opacity = hasRating(rating) || spend != null ? 1F
                : fadeAt < 0 ? 0F : 1F - (float) Math.clamp((now - fadeAt) / FADE_TICKS, 0, 1);
        var graphics = event.getGuiGraphics();
        if (graphics.guiWidth() < 150) return;
        int y = 12;
        if (opacity > .05F) {
            y += drawRating(graphics, mc.font, rating, now, opacity);
        }
        drawCooldowns(graphics, mc, rating, now, y);
    }

    private static int drawRating(GuiGraphics graphics, Font font, RatingPresentationPayload rating, double now, float opacity) {
        int x = 12;
        int y = 12;
        int barWidth = 94;
        int color = rankColor(rating.rank());
        if (!Ticket16Options.bare() && rankChangedAt >= 0 && now - rankChangedAt < 7) {
            color = mix(color, 0xFFF8E8, (float) ((7 - (now - rankChangedAt)) / 7) * .42F);
        }

        var rank = letter(rating.rank());
        boolean nextRank = rating.transitionTicks() > 0 && rating.projected() != rating.rank();
        Component next = nextRank
                ? Component.translatable(KEY + "next", letter(rating.projected())) : null;
        Component clock = rating.rank() == RatingRank.SSS && rating.sssTicks() > 0
                ? clock("seconds", remaining(rating.sssTicks(), now)) : null;
        Component landing = rating.landing() == null ? null
                : Component.translatable(KEY + "landing", letter(rating.landing()));
        int width = barWidth;
        if (next != null || clock != null) width = Math.max(width, font.width(rank) * 2 + 8
                + (next == null ? 0 : font.width(next) + 5) + (clock == null ? 0 : font.width(clock)));
        if (landing != null) width = Math.max(width, font.width(landing));
        if (rating.critical() && next == null) width = Math.max(width, font.width(Component.translatable(KEY + "critical"))
                + font.width(rank) * 2 + 9 + (clock == null ? 0 : font.width(clock) + 5));
        width = Math.min(width, graphics.guiWidth() - x - 8);

        var currentSpend = spend;
        int spendHeight = currentSpend == null ? 0 : 6;
        int height = (landing == null ? 26 : 36) + spendHeight;
        graphics.fill(x - 4, y - 3, x + width + 4, y + height, argb(0x121018, opacity * .76F));
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 0);
        graphics.pose().scale(1.65F, 1.65F, 1F);
        graphics.drawString(font, rank, 0, 0, argb(color, opacity), true);
        graphics.pose().popPose();

        int labelX = x + (int) Math.ceil(font.width(rank) * 1.65) + 7;
        if (next != null) {
            graphics.drawString(font, next, labelX, y + 5, argb(0xD7C6E6, opacity), true);
        } else if (rating.critical()) {
            graphics.drawString(font, Component.translatable(KEY + "critical"), labelX, y + 5, argb(0xFFD293, opacity), true);
        }
        if (clock != null) {
            graphics.drawString(font, clock, x + width - font.width(clock), y + 5, argb(0xF2D7AC, opacity), true);
        }

        int barY = y + 17;
        int fillX = x + position(rating.fill(), width);
        int projectedX = x + position(rating.projectedFill(), width);
        graphics.fill(x, barY, x + width, barY + 4, argb(0x484050, opacity));
        fillRange(graphics, x, fillX, barY, 4, argb(color, opacity));
        if (nextRank) {
            fillRange(graphics, x, projectedX, barY + 5, 1, argb(rankColor(rating.projected()), opacity));
        } else if (rating.projected() == rating.rank() && projectedX != fillX) {
            int ghost = projectedX > fillX ? 0xD3C2ED : 0x362A42;
            fillRange(graphics, Math.min(fillX, projectedX), Math.max(fillX, projectedX), barY, 2, argb(ghost, opacity));
        }
        if (rating.transitionTicks() > 0) {
            double remaining = Math.clamp(rating.transitionTicks() - (now - snapshotAt), 0, TRANSITION_TICKS);
            int marker = x + (int) Math.round(width * remaining / TRANSITION_TICKS);
            fillRange(graphics, x, marker, barY + 7, 1, argb(0xBFA4DA, opacity));
        } else if (rating.critical()) {
            graphics.fill(x + width - 1, barY, x + width, barY + 4, argb(0xFFD293, opacity));
        }
        if (currentSpend != null) {
            drawSpend(graphics, currentSpend, x, barY + 9, width, now, opacity);
        }
        if (landing != null) {
            graphics.drawString(font, landing, x, y + 25 + spendHeight, argb(0xCFBADB, opacity), true);
        }
        return height + 6;
    }

    private static void drawSpend(GuiGraphics graphics, Spend spend, int x, int y, int width, double now, float opacity) {
        int beforeWidth = Math.max(2, position(spend.from(), width));
        int retainedWidth = spend.to() == 0 ? 0
                : Math.clamp(Math.round(spend.to() * width / 1000F), 1, beforeWidth - 1);
        int spentWidth = beforeWidth - retainedWidth;
        double age = Math.clamp((now - spend.at()) / SPEND_TICKS, 0, 1);
        int burnWidth = Ticket16Options.bare() ? spentWidth : (int) Math.ceil(spentWidth * (1 - age));
        fillRange(graphics, x, x + beforeWidth, y, 3, argb(0x484050, opacity));
        fillRange(graphics, x, x + retainedWidth, y, 3, argb(0xCCB8DE, opacity));
        fillRange(graphics, x + retainedWidth, x + retainedWidth + burnWidth, y, 3,
                argb(0xFF8658, (float) (opacity * (1 - .6 * age))));
    }

    private static void drawCooldowns(GuiGraphics graphics, Minecraft mc, RatingPresentationPayload rating, double now, int y) {
        var rows = new ArrayList<Component>(4);
        addClock(rows, "void", remaining(rating.voidCooldown(), now));
        addClock(rows, "garden", remaining(rating.gardenCooldown(), now));
        if (!mc.options.keyShift.isDown() && !ClientParryState.isTimeStopped()) {
            addClock(rows, "ultimate", remaining(rating.ultimateCooldown(), now));
        }
        if (mc.options.keyShift.isDown()) {
            addClock(rows, "emergency", remaining(rating.emergencyCooldown(), now));
        }
        for (var row : rows) {
            graphics.drawString(mc.font, row, 12, y, 0xFFE3CEE2, true);
            y += 11;
        }
    }

    private static void addClock(List<Component> rows, String name, int ticks) {
        if (ticks > 0) rows.add(clock(name, ticks));
    }

    private static Component clock(String name, int ticks) {
        return Component.translatable(KEY + name, Math.ceilDiv(ticks, 20));
    }

    private static int remaining(int packetTicks, double now) {
        return Math.max(0, packetTicks - (int) Math.floor(Math.max(0, now - snapshotAt)));
    }

    private static boolean hasRating(RatingPresentationPayload rating) {
        return rating.rank() != RatingRank.NONE || rating.projected() != RatingRank.NONE || rating.fill() > 0
                || rating.projectedFill() > 0 || rating.transitionTicks() > 0 || rating.landing() != null || rating.critical();
    }

    private static Component letter(RatingRank rank) {
        return rank == RatingRank.NONE ? Component.translatable(KEY + "unranked") : Component.literal(rank.name());
    }

    private static int position(int permille, int width) {
        return Math.clamp(permille, 0, 1000) * width / 1000;
    }

    private static void fillRange(GuiGraphics graphics, int from, int to, int y, int height, int color) {
        if (to > from) graphics.fill(from, y, to, y + height, color);
    }

    private static int rankColor(RatingRank rank) {
        return switch (rank) {
            case NONE -> 0xBEB8C3;
            case D -> 0xBDCCD4;
            case C -> 0x8DD9C8;
            case B -> 0x9BD7FF;
            case A -> 0xC7B5FF;
            case S -> 0xF6CC89;
            case SS -> 0xFFA478;
            case SSS -> 0xFFD2A0;
        };
    }

    static int argb(int rgb, float opacity) {
        return Math.round(Math.clamp(opacity, 0F, 1F) * 255) << 24 | rgb;
    }

    private static int mix(int from, int to, float amount) {
        int r = Math.round((from >> 16 & 255) * (1 - amount) + (to >> 16 & 255) * amount);
        int g = Math.round((from >> 8 & 255) * (1 - amount) + (to >> 8 & 255) * amount);
        int b = Math.round((from & 255) * (1 - amount) + (to & 255) * amount);
        return r << 16 | g << 8 | b;
    }

    private CombatHud() {}
}
