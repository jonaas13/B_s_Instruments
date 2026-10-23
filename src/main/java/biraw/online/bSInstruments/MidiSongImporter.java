package biraw.online.bSInstruments;

import javax.sound.midi.InvalidMidiDataException;
import javax.sound.midi.MetaMessage;
import javax.sound.midi.MidiEvent;
import javax.sound.midi.MidiMessage;
import javax.sound.midi.MidiSystem;
import javax.sound.midi.Sequence;
import javax.sound.midi.ShortMessage;
import javax.sound.midi.Track;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class MidiSongImporter {
    private static final int DEFAULT_TEMPO_MPQ = 500_000;
    private static final int MINECRAFT_TICKS_PER_SECOND = 20;
    private static final int MAX_RAW_NOTE_EVENTS_PER_SONG = 25_000;
    private static final int MAX_SOURCE_LAYERS_PER_SONG = 32;
    private static final int MAX_NOTES_PER_SONG_TICK = 256;
    private static final int PERCUSSION_CHANNEL = 9;
    private static final int CENTER_PLAYABLE_MIDI_NOTE = 66;

    private MidiSongImporter() {
    }

    static Song importSong(String title, InputStream inputStream)
            throws IOException, InvalidMidiDataException {
        return importSong(title, inputStream, true);
    }

    static Song importSong(String title, InputStream inputStream, boolean addPercussion)
            throws IOException, InvalidMidiDataException {
        Sequence sequence;
        try (BufferedInputStream bufferedInputStream = new BufferedInputStream(inputStream)) {
            sequence = MidiSystem.getSequence(bufferedInputStream);
        }

        List<TempoChange> tempoChanges = readTempoChanges(sequence);
        Map<LayerKey, List<Song.SongNoteEvent>> eventsByLayer = new HashMap<>();
        int durationTicks = Math.max(1, toMinecraftTick(sequence.getTickLength(), sequence, tempoChanges) + 1);
        List<Song.SongNoteEvent> rhythmCandidates = new ArrayList<>();
        boolean hasOriginalPercussion = readTracks(sequence, tempoChanges, eventsByLayer, rhythmCandidates);

        List<SourceLayer> sourceLayers = buildSourceLayers(eventsByLayer);
        List<Song.SongLayer> layers = buildPerformanceLayers(sourceLayers);
        if (layers.isEmpty()) {
            throw new InvalidMidiDataException("MIDI file has no playable note events");
        }
        validatePerformanceDensity(layers);
        if (addPercussion && !hasOriginalPercussion) layers = withPercussionFallback(layers, rhythmCandidates);

        return new Song(title, layers, durationTicks);
    }

    static String titleFromFileName(Path path) {
        String fileName = path.getFileName().toString();
        int dot = fileName.lastIndexOf('.');
        if (dot > 0) fileName = fileName.substring(0, dot);
        String[] words = fileName.replace('_', ' ').replace('-', ' ').trim().split("\\s+");
        List<String> titleWords = new ArrayList<>();
        for (String word : words) {
            if (word.isBlank()) continue;
            titleWords.add(word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1));
        }
        return titleWords.isEmpty() ? "Untitled MIDI" : String.join(" ", titleWords);
    }

    private static boolean readTracks(
            Sequence sequence,
            List<TempoChange> tempoChanges,
            Map<LayerKey, List<Song.SongNoteEvent>> eventsByLayer,
            List<Song.SongNoteEvent> rhythmCandidates
    ) throws InvalidMidiDataException {
        MidiFluteArticulation articulation = new MidiFluteArticulation(sequence);
        MidiChannelState[] channels = new MidiChannelState[16];
        java.util.Arrays.setAll(channels, ignored -> new MidiChannelState());
        Track[] tracks = sequence.getTracks();
        String[] trackNames = new String[tracks.length];
        List<TrackEvent> orderedEvents = new ArrayList<>();
        for (int trackIndex = 0; trackIndex < tracks.length; trackIndex++) {
            trackNames[trackIndex] = "Track " + (trackIndex + 1);
            Track track = tracks[trackIndex];
            for (int i = 0; i < track.size(); i++) {
                MidiEvent event = track.get(i);
                if (event.getMessage() instanceof MetaMessage meta && meta.getType() == 0x03) {
                    String name = new String(meta.getData(), java.nio.charset.StandardCharsets.UTF_8).trim();
                    if (!name.isBlank()) trackNames[trackIndex] = name;
                }
                if (event.getMessage() instanceof ShortMessage
                        || event.getMessage() instanceof MetaMessage meta && meta.getType() == 0x58)
                    orderedEvents.add(new TrackEvent(trackIndex, event));
            }
        }
        // Channel state belongs to the whole sequence, even when controls and notes use different tracks.
        orderedEvents.sort(Comparator.comparingLong(event -> event.event().getTick()));
        boolean hasOriginalPercussion = orderedEvents.stream().anyMatch(event ->
                event.event().getMessage() instanceof ShortMessage message
                        && message.getChannel() == PERCUSSION_CHANNEL
                        && message.getCommand() == ShortMessage.NOTE_ON && message.getData2() > 0);
        int rawNoteEventCount = 0;
        long meterStart = 0;
        int beatsPerBar = 4;
        int denominator = 4;
        for (TrackEvent source : orderedEvents) {
            if (source.event().getMessage() instanceof MetaMessage meta) {
                byte[] data = meta.getData();
                if (data.length == 4 && (data[0] & 0xff) > 0 && (data[1] & 0xff) <= 7) {
                    beatsPerBar = data[0] & 0xff;
                    denominator = 1 << (data[1] & 0xff);
                    meterStart = source.event().getTick();
                }
                continue;
            }
            ShortMessage message = (ShortMessage) source.event().getMessage();
            int channel = message.getChannel();
            MidiChannelState state = channels[channel];
            articulation.acceptControl(message);
            if (state.accept(message)) continue;
            // Emit only attacks. Note-off, sustain and held notes must never synthesize new attacks.
            if (message.getCommand() != ShortMessage.NOTE_ON || message.getData2() == 0) continue;
            if (rawNoteEventCount++ >= MAX_RAW_NOTE_EVENTS_PER_SONG)
                throw new InvalidMidiDataException("MIDI exceeds " + MAX_RAW_NOTE_EVENTS_PER_SONG
                        + " note attacks; refusing to truncate the arrangement");
            int velocity = state.velocity(message.getData2());
            if (velocity == 0) continue;
            int program = channel == PERCUSSION_CHANNEL ? 128 : state.program;
            int tick = toMinecraftTick(source.event().getTick(), sequence, tempoChanges);
            LayerKey key = new LayerKey(source.trackIndex(), channel, program, trackNames[source.trackIndex()]);
            double bend = channel == PERCUSSION_CHANNEL ? 0.0 : state.bend();
            boolean continuation = articulation.continuesHeldNote(source.trackIndex(), channel, program,
                    source.event(), velocity, bend);
            eventsByLayer.computeIfAbsent(key, ignored -> new ArrayList<>()).add(new Song.SongNoteEvent(
                    tick, message.getData1(), velocity, bend, continuation));
            // Only add rhythm on actual, audible attacks that land on the MIDI beat grid.
            // SMPTE files do not supply a musical beat grid, so do not guess one.
            if (channel != PERCUSSION_CHANNEL && sequence.getDivisionType() == Sequence.PPQ) {
                long beatUnits = (source.event().getTick() - meterStart) * denominator;
                long unitsPerBeat = sequence.getResolution() * 4L;
                if (beatUnits % unitsPerBeat == 0) {
                    long beat = beatUnits / unitsPerBeat;
                    rhythmCandidates.add(new Song.SongNoteEvent(tick,
                            beat % beatsPerBar == 0 ? 54 : 70, Math.max(1, Math.round(velocity * 0.45f))));
                }
            }
        }
        return hasOriginalPercussion;
    }

    private record TrackEvent(int trackIndex, MidiEvent event) {
    }

    private static List<SourceLayer> buildSourceLayers(Map<LayerKey, List<Song.SongNoteEvent>> eventsByLayer)
            throws InvalidMidiDataException {
        if (eventsByLayer.size() > MAX_SOURCE_LAYERS_PER_SONG)
            throw new InvalidMidiDataException("MIDI exceeds " + MAX_SOURCE_LAYERS_PER_SONG
                    + " instrument parts; refusing to omit parts");
        List<Map.Entry<LayerKey, List<Song.SongNoteEvent>>> entries = new ArrayList<>(eventsByLayer.entrySet());
        entries.sort(Comparator.comparingInt((Map.Entry<LayerKey, List<Song.SongNoteEvent>> entry) -> entry.getKey().trackIndex())
                .thenComparingInt(entry -> entry.getKey().channel())
                .thenComparingInt(entry -> entry.getKey().program()));

        List<SourceLayer> layers = new ArrayList<>();
        for (Map.Entry<LayerKey, List<Song.SongNoteEvent>> entry : entries) {
            boolean percussion = entry.getKey().program() == 128;
            List<Song.SongNoteEvent> normalizedEvents = sortedEvents(entry.getValue());
            String preferredInstrumentName = percussion ? "percussion" : mapProgramToInstrumentName(entry.getKey().program());
            if (percussion) normalizedEvents = normalizePercussionEvents(normalizedEvents);
            if (normalizedEvents.isEmpty()) continue;
            layers.add(new SourceLayer(
                    entry.getKey().displayName(),
                    preferredInstrumentName,
                    normalizedEvents
            ));
        }
        return List.copyOf(layers);
    }

    private static List<Song.SongLayer> buildPerformanceLayers(List<SourceLayer> sourceLayers) {
        List<Song.SongLayer> layers = new ArrayList<>();

        SourceLayer leadSourceLayer = bestLeadSourceLayer(sourceLayers);
        List<Song.SongNoteEvent> lead = leadSourceLayer == null ? List.of() : buildLeadLayer(leadSourceLayer);
        if (leadSourceLayer != null && !lead.isEmpty()) {
            layers.add(new Song.SongLayer("Lead", leadSourceLayer.preferredInstrumentName(), lead));
        }

        layers.addAll(buildPercussionLayers(sourceLayers));

        // Keep each source part and its mapped instrument, including unisons and quiet accompaniment.
        for (SourceLayer source : sourceLayers) {
            if (source == leadSourceLayer || source.preferredInstrumentName().equals("percussion")) continue;
            String name = source.preferredInstrumentName().equals("bass-guitar") ? "Bass" : source.name();
            layers.add(new Song.SongLayer(name, source.preferredInstrumentName(), sortedEvents(source.events())));
        }
        return List.copyOf(layers);
    }

    private static List<Song.SongLayer> buildPercussionLayers(List<SourceLayer> sourceLayers) {
        List<Song.SongNoteEvent> percussion = mergeEventsForRole(sourceLayers, "percussion", ignored -> true);
        if (percussion.isEmpty()) return List.of();

        List<Song.SongNoteEvent> coreBeat = new ArrayList<>();
        List<Song.SongNoteEvent> highBeat = new ArrayList<>();
        List<Song.SongNoteEvent> fills = new ArrayList<>();

        for (Song.SongNoteEvent event : percussion) {
            switch (event.midiNote()) {
                case 66, 70 -> highBeat.add(event);
                case 58 -> fills.add(event);
                default -> coreBeat.add(event);
            }
        }

        List<Song.SongLayer> layers = new ArrayList<>();
        addPercussionLayer(layers, "Percussion", coreBeat);
        addPercussionLayer(layers, "Percussion Hats", highBeat);
        addPercussionLayer(layers, "Percussion Fills", fills);

        if (layers.isEmpty()) layers.add(new Song.SongLayer("Percussion", "percussion", percussion));
        return List.copyOf(layers);
    }

    private static void addPercussionLayer(List<Song.SongLayer> layers, String name, List<Song.SongNoteEvent> events) {
        List<Song.SongNoteEvent> normalizedEvents = sortedEvents(events);
        if (normalizedEvents.isEmpty()) return;
        layers.add(new Song.SongLayer(name, "percussion", normalizedEvents));
    }

    private static SourceLayer bestLeadSourceLayer(List<SourceLayer> sourceLayers) {
        SourceLayer bestLayer = null;
        int bestScore = Integer.MIN_VALUE;
        for (SourceLayer sourceLayer : sourceLayers) {
            if (!isMelodicLeadCandidate(sourceLayer)) continue;

            int score = leadSourceScore(sourceLayer);
            if (score > bestScore) {
                bestLayer = sourceLayer;
                bestScore = score;
            }
        }

        if (bestLayer != null) return bestLayer;
        for (SourceLayer sourceLayer : sourceLayers) {
            if (!sourceLayer.preferredInstrumentName().equals("percussion")) return sourceLayer;
        }
        return null;
    }

    private static boolean isMelodicLeadCandidate(SourceLayer sourceLayer) {
        String preferredInstrumentName = sourceLayer.preferredInstrumentName();
        return !preferredInstrumentName.equals("percussion")
                && !preferredInstrumentName.equals("bass-guitar")
                && !preferredInstrumentName.equals("didgeridoo")
                && !sourceLayer.events().isEmpty();
    }

    private static int leadSourceScore(SourceLayer sourceLayer) {
        LayerRange range = centralSourceRange(sourceLayer.events());
        int score = Math.min(sourceLayer.events().size(), 600);
        score -= Math.abs(range.center() - CENTER_PLAYABLE_MIDI_NOTE) * 8;
        score -= Math.max(0, 58 - range.center()) * 20;

        String name = sourceLayer.name().toLowerCase(Locale.ROOT);
        if (name.contains("melody") || name.contains("lead") || name.contains("vocal") || name.contains("main"))
            score += 500;
        if (name.contains("right") || name.contains("treble")) score += 150;
        if (name.contains("chord") || name.contains("harmony") || name.contains("pad")) score -= 250;
        if (name.contains("arp") || name.contains("arpeggio")) score -= 350;

        return score;
    }

    private static List<Song.SongNoteEvent> buildLeadLayer(SourceLayer leadSourceLayer) {
        return sortedEvents(leadSourceLayer.events());
    }

    private static List<Song.SongNoteEvent> mergeEventsForRole(
            List<SourceLayer> sourceLayers,
            String preferredInstrumentName,
            java.util.function.Predicate<Song.SongNoteEvent> predicate
    ) {
        List<Song.SongNoteEvent> events = new ArrayList<>();
        for (SourceLayer sourceLayer : sourceLayers) {
            if (!sourceLayer.preferredInstrumentName().equals(preferredInstrumentName)) continue;
            for (Song.SongNoteEvent event : sourceLayer.events()) {
                if (predicate.test(event)) events.add(event);
            }
        }
        return sortedEvents(events);
    }

    private static List<Song.SongLayer> withPercussionFallback(
            List<Song.SongLayer> layers, List<Song.SongNoteEvent> candidates) {
        if (layers.stream().anyMatch(layer -> layer.preferredInstrumentName().equals("percussion"))) return layers;
        // At most one soft hit per beat, and at least 100 ms apart even in extreme tempo files.
        Map<Integer, Song.SongNoteEvent> byTick = new java.util.TreeMap<>();
        Map<Integer, Integer> audibleCounts = new HashMap<>();
        for (Song.SongLayer layer : layers) {
            for (Song.SongNoteEvent event : layer.events()) audibleCounts.merge(event.tick(), 1, Integer::sum);
        }
        for (Song.SongNoteEvent event : candidates) {
            if (!audibleCounts.containsKey(event.tick()) || audibleCounts.get(event.tick()) >= MAX_NOTES_PER_SONG_TICK) continue;
            byTick.merge(event.tick(), event, (a, b) -> a.velocity() >= b.velocity() ? a : b);
        }
        List<Song.SongNoteEvent> rhythm = new ArrayList<>();
        int lastTick = -2;
        for (Song.SongNoteEvent event : byTick.values()) {
            if (event.tick() - lastTick < 2) continue;
            rhythm.add(event);
            lastTick = event.tick();
        }
        if (rhythm.isEmpty()) return layers;
        List<Song.SongLayer> result = new ArrayList<>(layers);
        result.add(new Song.SongLayer("Rhythm Fallback", "percussion", rhythm));
        return List.copyOf(result);
    }

    private static void validatePerformanceDensity(List<Song.SongLayer> layers) throws InvalidMidiDataException {
        Map<Integer, Integer> counts = new HashMap<>();
        for (Song.SongLayer layer : layers) {
            for (Song.SongNoteEvent event : layer.events()) {
                if (counts.merge(event.tick(), 1, Integer::sum) > MAX_NOTES_PER_SONG_TICK)
                    throw new InvalidMidiDataException("MIDI exceeds " + MAX_NOTES_PER_SONG_TICK
                            + " attacks at tick " + event.tick() + "; refusing to simplify its chords");
            }
        }
    }

    private static LayerRange centralSourceRange(List<Song.SongNoteEvent> events) {
        List<Integer> notes = events.stream()
                .map(Song.SongNoteEvent::midiNote)
                .sorted()
                .toList();
        int lowIndex = Math.max(0, Math.round((notes.size() - 1) * 0.10f));
        int highIndex = Math.max(lowIndex, Math.round((notes.size() - 1) * 0.90f));
        return new LayerRange(
                notes.get(lowIndex),
                notes.get(highIndex),
                notes.get(notes.size() / 2)
        );
    }

    private static List<Song.SongNoteEvent> normalizePercussionEvents(List<Song.SongNoteEvent> events) {
        List<Song.SongNoteEvent> normalizedEvents = new ArrayList<>();
        for (Song.SongNoteEvent event : events) {
            normalizedEvents.add(new Song.SongNoteEvent(
                    event.tick(),
                    mapPercussionMidiNote(event.midiNote()),
                    event.velocity()
            ));
        }
        return List.copyOf(normalizedEvents);
    }

    private static int mapPercussionMidiNote(int midiNote) {
        return switch (midiNote) {
            case 35, 36 -> 54;
            case 38, 40 -> 62;
            case 37, 39, 75, 76, 77 -> 66;
            case 42, 44, 46, 49, 51, 52, 55, 57, 59 -> 70;
            case 41, 43, 45, 47, 48, 50 -> 58;
            default -> 66;
        };
    }

    private static List<Song.SongNoteEvent> sortedEvents(List<Song.SongNoteEvent> events) {
        // Preserve every attack, including unisons and separate attacks quantized to the same game tick.
        List<Song.SongNoteEvent> sorted = new ArrayList<>(events);
        sorted.sort(Comparator.comparingInt(Song.SongNoteEvent::tick));
        return List.copyOf(sorted);
    }

    private static List<TempoChange> readTempoChanges(Sequence sequence) {
        List<TempoChange> changes = new ArrayList<>();
        changes.add(new TempoChange(0, DEFAULT_TEMPO_MPQ, 0));
        if (sequence.getDivisionType() != Sequence.PPQ) return List.copyOf(changes);

        for (Track track : sequence.getTracks()) {
            for (int eventIndex = 0; eventIndex < track.size(); eventIndex++) {
                MidiEvent event = track.get(eventIndex);
                MidiMessage message = event.getMessage();
                if (!(message instanceof MetaMessage metaMessage) || metaMessage.getType() != 0x51) continue;
                byte[] data = metaMessage.getData();
                if (data.length != 3) continue;
                int tempoMpq = ((data[0] & 0xFF) << 16) | ((data[1] & 0xFF) << 8) | (data[2] & 0xFF);
                if (tempoMpq > 0) changes.add(new TempoChange(event.getTick(), tempoMpq, 0));
            }
        }

        changes.sort(Comparator.comparingLong(TempoChange::midiTick));
        List<TempoChange> normalized = new ArrayList<>();
        long lastMidiTick = 0;
        long timeNumerator = 0;
        int lastTempoMpq = DEFAULT_TEMPO_MPQ;
        for (TempoChange change : changes) {
            if (!normalized.isEmpty() && change.midiTick() == lastMidiTick) {
                normalized.set(normalized.size() - 1, new TempoChange(change.midiTick(), change.tempoMpq(), timeNumerator));
                lastTempoMpq = change.tempoMpq();
                continue;
            }

            timeNumerator = Math.addExact(timeNumerator, Math.multiplyExact(change.midiTick() - lastMidiTick, (long) lastTempoMpq));
            normalized.add(new TempoChange(change.midiTick(), change.tempoMpq(), timeNumerator));
            lastMidiTick = change.midiTick();
            lastTempoMpq = change.tempoMpq();
        }
        return List.copyOf(normalized);
    }

    private static int toMinecraftTick(long midiTick, Sequence sequence, List<TempoChange> tempoChanges) {
        long micros;
        if (sequence.getDivisionType() == Sequence.PPQ) {
            // Tempo-dense files must not scan the whole tempo map for every attack.
            int low = 0;
            int high = tempoChanges.size() - 1;
            while (low < high) {
                int middle = (low + high + 1) >>> 1;
                if (tempoChanges.get(middle).midiTick() <= midiTick) low = middle;
                else high = middle - 1;
            }
            TempoChange activeTempo = tempoChanges.get(low);
            // Keep the PPQ denominator until the final conversion. Rounding each tempo
            // segment to microseconds can move a note across a 25 ms tick boundary.
            long numerator = Math.addExact(activeTempo.timeNumerator(),
                    Math.multiplyExact(midiTick - activeTempo.midiTick(), (long) activeTempo.tempoMpq()));
            long denominator = (1_000_000L / MINECRAFT_TICKS_PER_SECOND) * sequence.getResolution();
            long roundedTicks = numerator / denominator + (numerator % denominator >= denominator / 2 ? 1 : 0);
            return Math.max(0, Math.toIntExact(roundedTicks));
        } else {
            micros = Math.round((midiTick * 1_000_000.0) / (sequence.getDivisionType() * sequence.getResolution()));
        }

        return Math.max(0, (int) Math.round(micros / (1_000_000.0 / MINECRAFT_TICKS_PER_SECOND)));
    }

    private static String mapProgramToInstrumentName(int program) {
        if (program == 128) return "sticks";
        if (program <= 7) return "piano";
        if (program <= 15) return "bell";
        if (program <= 23) return "chime";
        if (program <= 31) return "guitar";
        if (program <= 39) return "bass-guitar";
        if (program == 46) return "harp";
        if (program <= 47) return "xylophone";
        if (program <= 55) return "flute";
        if (program <= 63) return "trumpet";
        if (program <= 71) return "flute";
        if (program <= 79) return "flute";
        if (program <= 87) return "bit";
        if (program <= 95) return "pling";
        if (program <= 103) return "pling";
        if (program <= 111) return "banjo";
        if (program <= 119) return "cow-bell";
        return "didgeridoo";
    }

    private record LayerKey(int trackIndex, int channel, int program, String trackName) {
        private String displayName() {
            if (program == 128) return trackName + " Percussion";
            return trackName + " Ch " + (channel + 1);
        }
    }

    private record SourceLayer(String name, String preferredInstrumentName, List<Song.SongNoteEvent> events) {
    }

    private record TempoChange(long midiTick, int tempoMpq, long timeNumerator) {
    }

    private record LayerRange(int min, int max, int center) {
    }
}
