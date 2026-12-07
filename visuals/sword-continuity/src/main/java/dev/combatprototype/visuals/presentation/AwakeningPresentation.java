package dev.combatprototype.visuals.presentation;

import dev.combatprototype.network.AwakeningPresentationPayload;
import dev.combatprototype.visuals.VisualsMod;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

import static dev.combatprototype.network.AwakeningPresentationPayload.END;
import static dev.combatprototype.network.AwakeningPresentationPayload.LONG_FIGHT;
import static dev.combatprototype.network.AwakeningPresentationPayload.NEAR_DEATH;
import static dev.combatprototype.network.AwakeningPresentationPayload.RARE_NEAR_DEATH;
import static dev.combatprototype.network.AwakeningPresentationPayload.RESCUE;
import static dev.combatprototype.network.AwakeningPresentationPayload.SETBACKS;
import static dev.combatprototype.network.AwakeningPresentationPayload.START;

@EventBusSubscriber(modid = VisualsMod.ID, value = Dist.CLIENT)
public final class AwakeningPresentation {
    private static final String KEY = Ticket16Options.KEY + "awakening.";
    private static final int DUCK_TICKS = 3;
    private static final int HEARTBEAT_GAP = 3;
    private static final int LATE_HEARTBEAT = 22;
    private static final int TEXT_DELAY = 10;
    private static final int TEXT_IN = 3;
    private static final int TEXT_HOLD = 30;
    private static final int TEXT_OUT = 6;
    private static final int TEXT_DURATION = TEXT_IN + TEXT_HOLD + TEXT_OUT;
    private static final int INTRO_DURATION = TEXT_DELAY + TEXT_DURATION;
    private static final int LINE_INSET = 8;
    private static final int LINE_PADDING = 6;
    private static final int LINE_SHAKE = 2;
    private static final int LOWER_HUD_CLEARANCE = 62;
    private static final float MIN_LINE_SCALE = .75F;
    private static final PresentationAudio INTRO_AUDIO = new PresentationAudio();
    private static final PresentationAudio BREATH_AUDIO = new PresentationAudio();

    private static long generation;
    private static boolean started;
    private static boolean ended;
    private static boolean rescued;
    private static long introAt = -1;
    private static long lastTick = -1;
    private static long breathAt = -1;
    private static int rageBand;
    private static byte situation;
    private static Line line;
    private static AwakeningPose pose;
    private static volatile boolean ducked;

    private record Line(Component text, long at, boolean rescue, long fadingAt, float fadeFrom) {
        Line(Component text, long at, boolean rescue) {
            this(text, at, rescue, -1, 0F);
        }

        float opacity(double now) {
            float age = (float) (now - at);
            float opacity = AwakeningPose.smooth(age / TEXT_IN)
                    * (1F - AwakeningPose.smooth((age - TEXT_IN - TEXT_HOLD) / TEXT_OUT));
            return fadingAt < 0 ? opacity : Math.min(opacity,
                    fadeFrom * (1F - AwakeningPose.smooth((float) (now - fadingAt) / TEXT_OUT)));
        }

        boolean expired(long now) {
            return now - at >= TEXT_DURATION || fadingAt >= 0 && now - fadingAt >= TEXT_OUT;
        }

        Line fade(long now) {
            return now <= at ? null : new Line(text, at, rescue, now, opacity(now));
        }
    }

    static void receive(AwakeningPresentationPayload cue) {
        byte phase = cue.phase();
        if (phase != START && phase != END && phase != RESCUE || cue.generation() <= 0
                || !Ticket16Options.accepts(cue.dimension()) || cue.generation() < generation) return;
        var mc = Minecraft.getInstance();
        long now = Ticket16Options.tick();
        if (cue.generation() > generation) {
            stopIntro(mc);
            line = null;
            generation = cue.generation();
            started = ended = rescued = false;
        }
        switch (phase) {
            case START -> {
                if (started || ended) return;
                startIntro(mc, now, cue.situation());
                if (Ticket16Options.text(false)) {
                    Component text = contextLine(situation);
                    if (text != null) line = new Line(text, now + TEXT_DELAY, false);
                }
            }
            case RESCUE -> {
                if (rescued || ended) return;
                rescued = true;
                if (!started) startIntro(mc, now, cue.situation());
                line = null;
                if (Ticket16Options.text(true)) {
                    Component text = styled("rescue", emphasis("rescue", 0xFFC589, true));
                    line = new Line(text, introAt < 0 ? now : Math.max(now, introAt + TEXT_DELAY), true);
                }
            }
            case END -> {
                if (ended) return;
                ended = true;
                stopIntro(mc);
                if (line != null && !line.rescue()) line = line.fade(now);
            }
            default -> { }
        }
    }

    private static void startIntro(Minecraft mc, long now, byte cause) {
        started = true;
        introAt = now;
        situation = cause;
        breathAt = -1;
        CombatHud.quiet(mc);
        BREATH_AUDIO.stop(mc);
        setDucked(mc, Ticket16Options.cuesAudio() && !mc.isPaused() && mc.screen == null);
    }

    public static float mixGain(SoundSource source) {
        if (!ducked) return 1F;
        return switch (source) {
            case AMBIENT -> .37F;
            case HOSTILE -> .60F;
            default -> 1F;
        };
    }

    private static void setDucked(Minecraft mc, boolean active) {
        if (ducked == active) return;
        ducked = active;
        mc.getSoundManager().updateSourceVolume(SoundSource.AMBIENT, mc.options.getSoundSourceVolume(SoundSource.AMBIENT));
    }

    private static Component contextLine(byte cause) {
        boolean alternate = ThreadLocalRandom.current().nextBoolean();
        return switch (cause) {
            case SETBACKS -> alternate
                    ? styled("setbacks_alt", emphasis("setbacks_alt", 0xFFE0B2, false))
                    : styled("setbacks", emphasis("setbacks", 0xFFE0B2, false));
            case NEAR_DEATH -> alternate
                    ? styled("near_death_alt", emphasis("near_death_alt", 0xFFC297, true))
                    : styled("near_death", emphasis("near_death", 0xFFC297, true));
            case LONG_FIGHT -> alternate
                    ? styled("long_fight_alt", emphasis("long_fight_alt", 0xE1CAFC, false))
                    : styled("long_fight", emphasis("long_fight", 0xE1CAFC, false));
            case RARE_NEAR_DEATH -> styled("high_threat", emphasis("high_threat", 0xFFD38B, true));
            default -> null;
        };
    }

    private static Component styled(String key, Component emphasis) {
        return Component.translatable(KEY + key, emphasis)
                .withStyle(Style.EMPTY.withColor(TextColor.fromRgb(0xFFF0DD)).withItalic(true));
    }

    private static Component emphasis(String key, int rgb, boolean underline) {
        return Component.translatable(KEY + key + ".emphasis")
                .withStyle(Style.EMPTY.withColor(TextColor.fromRgb(rgb)).withBold(true).withUnderlined(underline));
    }

    static void rageBand(int band) {
        band = Math.clamp(band, 0, 2);
        if (band == rageBand) return;
        rageBand = band;
        breathAt = -1;
        if (band == 0) BREATH_AUDIO.stop(Minecraft.getInstance());
    }

    static void tick(Minecraft mc) {
        long now = Ticket16Options.tick();
        if (ducked && (now - introAt >= DUCK_TICKS || !Ticket16Options.cuesAudio()
                || mc.isPaused() || mc.screen != null)) setDucked(mc, false);
        INTRO_AUDIO.tick(mc);
        BREATH_AUDIO.tick(mc);
        if (line != null && (!Ticket16Options.text(line.rescue()) || line.expired(now))) line = null;
        if (pose != null && (!Ticket16Options.pose() || now - introAt >= AwakeningPose.END)) removePose();
        if (mc.isPaused() || lastTick == now) return;
        lastTick = now;
        if (introAt >= 0) {
            long age = now - introAt;
            if (age >= INTRO_DURATION) {
                stopIntro(mc);
            } else {
                if (age == AwakeningPose.START && Ticket16Options.pose()) pose = new AwakeningPose(mc.player, introAt);
                playIntro(mc, age);
            }
        } else if (rageBand > 0) {
            playBreath(mc, now);
        }
    }

    private static void playIntro(Minecraft mc, long age) {
        float force = introIntensity();
        if (age == DUCK_TICKS || age == LATE_HEARTBEAT) {
            INTRO_AUDIO.play(mc, SoundEvents.NOTE_BLOCK_BASEDRUM.value(), force * .25F, .66F);
        } else if (age == DUCK_TICKS + HEARTBEAT_GAP || age == LATE_HEARTBEAT + HEARTBEAT_GAP) {
            INTRO_AUDIO.play(mc, SoundEvents.NOTE_BLOCK_BASEDRUM.value(), force * .15F, .66F);
        } else if (age == 10) {
            INTRO_AUDIO.play(mc, SoundEvents.NOTE_BLOCK_BASS.value(), force * .44F, .75F);
        } else if (age == 14 || age == 19) {
            INTRO_AUDIO.play(mc, SoundEvents.NOTE_BLOCK_HARP.value(), force * (age == 14 ? .36F : .21F),
                    age == 14 ? 1F : 1.19F);
        }
    }

    private static float introIntensity() {
        return switch (situation) {
            case NEAR_DEATH -> .96F;
            case LONG_FIGHT -> .78F;
            case RARE_NEAR_DEATH -> 1F;
            default -> .69F;
        };
    }

    private static int breathInterval() {
        return rageBand == 2 ? 18 : 27;
    }

    private static void playBreath(Minecraft mc, long now) {
        if (breathAt < 0 || now - breathAt >= breathInterval()) {
            breathAt = now;
            BREATH_AUDIO.play(mc, SoundEvents.NOTE_BLOCK_BASEDRUM.value(), rageBand == 2 ? .20F : .12F, .63F);
        } else if (rageBand == 2 && now - breathAt == HEARTBEAT_GAP) {
            BREATH_AUDIO.play(mc, SoundEvents.NOTE_BLOCK_BASEDRUM.value(), .12F, .59F);
        }
    }

    @SubscribeEvent
    public static void render(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (!Ticket16Options.visible(mc)) return;
        double now = Ticket16Options.tick() + event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var graphics = event.getGuiGraphics();
        float pulse = pulse(now);
        if (Ticket16Options.edge()) drawEdge(graphics, pulse);
        if (line != null && Ticket16Options.text(line.rescue())) drawLine(graphics, mc, line, now, pulse);
    }

    private static void drawEdge(GuiGraphics graphics, float pulse) {
        float strength = pulse * (introAt >= 0 ? .135F * introIntensity() : rageBand == 2 ? .09F : .05F);
        if (strength <= .004F) return;
        boolean strong = Ticket16Options.strongLight();
        int rgb = strong ? 0xB44239 : 0x812D39;
        int alpha = CombatHud.argb(rgb, strength * (strong ? 1.6F : 1F));
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        graphics.fillGradient(0, height - 12, width, height, rgb, alpha);
        graphics.fillGradient(0, 0, width, 7, alpha, rgb);
    }

    private static void drawLine(GuiGraphics graphics, Minecraft mc, Line line, double now, float pulse) {
        float opacity = line.opacity(now);
        if (opacity < .04F) return;
        int viewportWidth = graphics.guiWidth();
        int viewportHeight = graphics.guiHeight();
        boolean crosshairIndicator = mc.options.getCameraType().isFirstPerson()
                && mc.options.attackIndicator().get() == AttackIndicatorStatus.CROSSHAIR;
        int top = viewportHeight / 2 + (crosshairIndicator ? 27 : 12) + LINE_SHAKE;
        int bottom = viewportHeight - LOWER_HUD_CLEARANCE - LINE_SHAKE;
        int wrapWidth = Math.min(360, viewportWidth - 2 * (LINE_INSET + LINE_PADDING + LINE_SHAKE + 1));
        if (bottom <= top || wrapWidth <= 0) return;
        var lines = mc.font.split(line.text(), wrapWidth);
        int lineHeight = mc.font.lineHeight + 1;
        int width = lines.stream().mapToInt(mc.font::width).max().orElse(0);
        if (width == 0) return;
        int boxHeight = lines.size() * lineHeight + 4;
        float scale = Math.min(1F, Math.min((float) (bottom - top) / boxHeight, (float) wrapWidth / width));
        if (scale < MIN_LINE_SCALE) return;
        float latestTop = Math.max(top, bottom - boxHeight * scale);
        float boxTop = Math.clamp(viewportHeight * .67F - boxHeight * scale / 2F, top, latestTop);
        float move = Ticket16Options.textShake() ? pulse * LINE_SHAKE : 0F;
        float center = viewportWidth / 2F + move;
        int right = (width + 1) / 2 + LINE_PADDING;
        var transform = graphics.pose();
        transform.pushPose();
        try {
            transform.translate(center, boxTop - move, 0F);
            transform.scale(scale, scale, 1F);
            graphics.fill(-width / 2 - LINE_PADDING, 0, right, boxHeight,
                    CombatHud.argb(0x170F15, opacity * .70F));
            float glyphOpacity = opacity * pulse * .8F;
            if (pulse > .22F && glyphOpacity >= .04F && Ticket16Options.textDisturbance()) {
                String glyph = pulse > .63F ? "+" : "·";
                int glyphX = right + 3;
                if (center + (glyphX + mc.font.width(glyph) + 1) * scale <= viewportWidth - LINE_INSET) {
                    graphics.drawString(mc.font, glyph, glyphX, 3, CombatHud.argb(0xFFB491, glyphOpacity), true);
                }
            }
            int textY = 3;
            for (var text : lines) {
                graphics.drawCenteredString(mc.font, text, 0, textY, CombatHud.argb(0xFFFFFF, opacity));
                textY += lineHeight;
            }
        } finally {
            transform.popPose();
        }
    }

    private static float pulse(double now) {
        if (introAt >= 0) {
            float age = (float) (now - introAt);
            float heartbeat = Math.max(doubleBeat(age - DUCK_TICKS), doubleBeat(age - LATE_HEARTBEAT));
            float breathing = .65F * swell(age - DUCK_TICKS, 8F, 29F);
            return Math.max(heartbeat, breathing) * (1F - AwakeningPose.smooth((age - LATE_HEARTBEAT) / 18F));
        }
        if (rageBand == 0 || breathAt < 0) return 0F;
        float age = (float) (now - breathAt);
        float heartbeat = rageBand == 2 ? doubleBeat(age) : beat(age);
        return Math.max(heartbeat, .35F * swell(age, 8F, breathInterval()));
    }

    private static float doubleBeat(float age) {
        return Math.max(beat(age), .65F * beat(age - HEARTBEAT_GAP));
    }

    private static float swell(float age, float rise, float length) {
        return AwakeningPose.smooth(age / rise) * (1F - AwakeningPose.smooth((age - rise) / (length - rise)));
    }

    private static float beat(float age) {
        return AwakeningPose.smooth(age * 2F) * (1F - AwakeningPose.smooth(age / 2.8F));
    }

    private static void stopIntro(Minecraft mc) {
        introAt = -1;
        setDucked(mc, false);
        INTRO_AUDIO.stop(mc);
        removePose();
    }

    private static void removePose() {
        if (pose == null) return;
        pose.detach();
        pose = null;
    }

    static void clear(boolean newSession) {
        var mc = Minecraft.getInstance();
        stopIntro(mc);
        BREATH_AUDIO.stop(mc);
        line = null;
        rageBand = 0;
        breathAt = -1;
        if (newSession) {
            generation = 0;
            started = ended = rescued = false;
        } else {
            ended = true;
        }
    }

    private AwakeningPresentation() {}
}
