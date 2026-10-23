package biraw.online.bSInstruments;

import javax.sound.midi.*;
import java.util.*;

/** Tracks key-down overlap, not pedal sustain: a released and restruck key is a new attack. */
final class MidiFluteArticulation {
    private final Map<MidiEvent, Long> releases = new IdentityHashMap<>();
    private final Map<Key, Held> held = new HashMap<>();

    MidiFluteArticulation(Sequence sequence) {
        // Pair within the source track so independent voices sharing a channel stay separate.
        for (Track track : sequence.getTracks()) {
            Map<Integer, ArrayDeque<MidiEvent>> pending = new HashMap<>();
            for (int i = 0; i < track.size(); i++) {
                MidiEvent event = track.get(i);
                if (!(event.getMessage() instanceof ShortMessage message)) continue;
                int key = message.getChannel() * 128 + message.getData1();
                if (message.getCommand() == ShortMessage.NOTE_ON && message.getData2() > 0) {
                    pending.computeIfAbsent(key, ignored -> new ArrayDeque<>()).add(event);
                } else if (message.getCommand() == ShortMessage.NOTE_OFF
                        || message.getCommand() == ShortMessage.NOTE_ON && message.getData2() == 0) {
                    var queue = pending.get(key);
                    if (queue != null && !queue.isEmpty()) releases.put(queue.removeFirst(), event.getTick());
                } else if (message.getCommand() == ShortMessage.CONTROL_CHANGE
                        && (message.getData1() == 120 || message.getData1() == 123)) {
                    for (var entry : pending.entrySet()) {
                        if (entry.getKey() / 128 != message.getChannel()) continue;
                        while (!entry.getValue().isEmpty()) releases.put(entry.getValue().removeFirst(), event.getTick());
                    }
                }
            }
        }
    }

    void acceptControl(ShortMessage message) {
        if (message.getCommand() == ShortMessage.PROGRAM_CHANGE
                || message.getCommand() == ShortMessage.CONTROL_CHANGE
                && (message.getData1() == 120 || message.getData1() == 123)) {
            held.keySet().removeIf(key -> key.channel == message.getChannel());
        }
    }

    boolean continuesHeldNote(int track, int channel, int program, MidiEvent event, int velocity, double bend) {
        ShortMessage message = (ShortMessage) event.getMessage();
        Key key = new Key(track, channel, message.getData1());
        long start = event.getTick();
        long end = releases.getOrDefault(event, start);
        Held previous = held.get(key);
        // Unpaired notes are ambiguous; never suppress their explicit attacks.
        boolean continuation = program >= 72 && program <= 79 && channel != 9 && end > start
                && previous != null && previous.end > start && previous.start < start
                && previous.program == program && previous.velocity == velocity && previous.bend == bend;
        held.put(key, new Held(start, continuation ? Math.max(previous.end, end) : end, program, velocity, bend));
        return continuation;
    }

    private record Key(int track, int channel, int note) {}
    private record Held(long start, long end, int program, int velocity, double bend) {}
}
