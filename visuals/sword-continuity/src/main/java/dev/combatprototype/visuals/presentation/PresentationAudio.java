package dev.combatprototype.visuals.presentation;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

final class PresentationAudio {
    private final List<Note> notes = new ArrayList<>();

    private record Note(SoundInstance sound, long started) {}

    void play(Minecraft mc, SoundEvent event, float volume, float pitch) {
        if (!Ticket16Options.cuesAudio()) return;
        var sound = new SimpleSoundInstance(event.getLocation(), SoundSource.PLAYERS,
                volume * Ticket16Options.volume(), pitch, SoundInstance.createUnseededRandom(), false, 0,
                SoundInstance.Attenuation.NONE, 0, 0, 0, true);
        notes.add(new Note(sound, Ticket16Options.tick()));
        mc.getSoundManager().play(sound);
    }

    void tick(Minecraft mc) {
        if (!Ticket16Options.cuesAudio()) {
            stop(mc);
            return;
        }
        long now = Ticket16Options.tick();
        notes.removeIf(note -> now - note.started() > 2 && !mc.getSoundManager().isActive(note.sound()));
    }

    void stop(Minecraft mc) {
        if (notes.isEmpty()) return;
        var manager = mc.getSoundManager();
        for (var note : notes) manager.stop(note.sound());
        notes.clear();
    }
}
