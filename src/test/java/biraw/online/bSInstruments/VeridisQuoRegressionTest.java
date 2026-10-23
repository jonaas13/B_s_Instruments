package biraw.online.bSInstruments;

import org.junit.Before;
import org.junit.Test;
import org.junit.Assume;
import javax.sound.midi.*;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

/** Optional local-file regression: mvn -Dmidi.test.file=/path/to/VeridisQuo-DaftPunk.mid test */
public class VeridisQuoRegressionTest {
    private Sequence sequence;
    private Song song;
    @Before public void load() throws Exception {
        Path path = Path.of(System.getProperty("midi.test.file", "target/midi-audit.mid"));
        Assume.assumeTrue("Supply the user's Veridis Quo MIDI with -Dmidi.test.file", Files.isRegularFile(path));
        sequence = MidiSystem.getSequence(path.toFile());
        try (var input = Files.newInputStream(path)) {
            song = MidiSongImporter.importSong("Veridis Quo", input, true);
        }
    }

    @Test public void everyMelodicAttackMatchesTheSourcePitchVelocityAndTime() {
        assertEquals(384, sequence.getResolution());
        assertEquals(7, sequence.getTracks().length);
        List<String> expected = new ArrayList<>();
        double maxTimingErrorMs = 0;
        int identicalSourceAttacks = 0;
        Set<String> seen = new HashSet<>();
        for (Track track : sequence.getTracks()) {
            for (int i = 0; i < track.size(); i++) {
                MidiEvent event = track.get(i);
                if (!(event.getMessage() instanceof ShortMessage message) || message.getCommand() != ShortMessage.NOTE_ON
                        || message.getData2() == 0 || message.getChannel() == 9) continue;
                double millis = event.getTick() * 540540.0 / 384 / 1000;
                int tick = (int)Math.round(millis / 50);
                maxTimingErrorMs = Math.max(maxTimingErrorMs, Math.abs(tick * 50 - millis));
                expected.add(key(tick, message.getData1(), message.getData2()));
                if (!seen.add(message.getChannel() + ":" + event.getTick() + ":" + message.getData1())) identicalSourceAttacks++;
            }
        }
        List<String> actual = new ArrayList<>();
        for (int layer = 0; layer < song.layerCount(); layer++) {
            if (song.layer(layer).preferredInstrumentName().equals("percussion")) continue;
            for (Song.SongNoteEvent event : song.layer(layer).events()) actual.add(key(event.tick(), event.midiNote(), event.velocity()));
        }
        expected.sort(String::compareTo); actual.sort(String::compareTo);
        assertEquals(expected, actual);
        assertTrue(maxTimingErrorMs <= 25.00001);
        assertEquals(2438, actual.size());
    }

    @Test public void bassNotesRemainExactlyThe64SourceAttacks() {
        Song.SongLayer bass = null;
        for (int layer = 0; layer < song.layerCount(); layer++) {
            if (song.layer(layer).preferredInstrumentName().equals("bass-guitar")) bass = song.layer(layer);
            assertNotEquals("Rhythm Fallback", song.layer(layer).name());
        }
        assertNotNull(bass);
        assertEquals(64, bass.events().size());
        assertEquals(List.of(38, 43, 45, 41), bass.events().subList(0, 4).stream().map(Song.SongNoteEvent::midiNote).toList());
        for (int i = 1; i < bass.events().size(); i++) {
            int gap = bass.events().get(i).tick() - bass.events().get(i - 1).tick();
            assertTrue(gap == 43 || gap == 44);
        }
    }

    @Test public void pianoBassAndFlutePreserveSourcePitches() {
        for (int layer = 0; layer < song.layerCount(); layer++) {
            Song.SongLayer part = song.layer(layer);
            boolean bass = part.preferredInstrumentName().equals("bass-guitar");
            boolean flute = part.preferredInstrumentName().equals("flute");
            boolean piano = part.preferredInstrumentName().equals("piano");
            if (!bass && !flute && !piano) continue;
            String soundBase = "block.note_block." + (bass ? "bass" : flute ? "flute" : "harp");
            int nativePitch = bass ? 42 : flute ? 78 : 66;
            Instrument instrument = new Instrument(bass ? "Bass Guitar" : flute ? "Flute" : "Piano", null, 0, null, soundBase);
            for (Song.SongNoteEvent event : part.events()) {
                Instrument.SoundNote sound = instrument.getSongSoundNote(event.midiNote(), event.velocity(), 0,
                        instrument.createSongPlaybackTuning());
                String suffix = sound.sound().substring(soundBase.length());
                int octave = suffix.isEmpty() ? 0 : Integer.parseInt(suffix.substring(1));
                double actualMidiNote = nativePitch + octave * 12 + 12 * Math.log(sound.pitch()) / Math.log(2);
                assertEquals(part.name(), event.midiNote(), actualMidiNote, 0.00001);
            }
        }
    }

    @Test public void onlySynthNotesBeyondAllSamplesNeedOctaveAdjustment() {
        Instrument instrument = new Instrument("Bit", null, 0, null, "block.note_block.bit");
        int checked = 0;
        for (int layer = 0; layer < song.layerCount(); layer++) {
            Song.SongLayer part = song.layer(layer);
            if (!part.preferredInstrumentName().equals("bit")) continue;
            for (Song.SongNoteEvent event : part.events()) {
                if (event.midiNote() >= 30) continue;
                Instrument.SoundNote sound = instrument.getSongSoundNote(event.midiNote(), event.velocity(), 0,
                        instrument.createSongPlaybackTuning());
                assertEquals("block.note_block.bit_-2", sound.sound());
                double actual = 42 + 12 * Math.log(sound.pitch()) / Math.log(2);
                assertTrue(actual >= 30 - 0.00001 && actual <= 54 + 0.00001);
                double octaveShift = (actual - event.midiNote()) / 12;
                assertEquals(Math.rint(octaveShift), octaveShift, 0.00001);
                checked++;
            }
        }
        assertTrue("Exercise the low synth notes in the supplied MIDI", checked > 0);
    }

    @Test public void deliberateDrumEntryOffsetIsPreservedAndPianoAndSynthStartTogether() {
        Map<String, Integer> starts = new HashMap<>();
        for (int i = 0; i < song.layerCount(); i++) {
            Song.SongLayer layer = song.layer(i);
            starts.put(layer.name(), layer.events().getFirst().tick());
        }
        assertEquals(Integer.valueOf(0), starts.get("Grand Piano Ch 2"));
        assertEquals(Integer.valueOf(0), starts.get("Synthesizer Ch 6"));
        assertEquals(Integer.valueOf(692), starts.get("Bass"));
        assertEquals(Integer.valueOf(697), starts.get("Percussion"));
    }

    @Test public void everyOriginalDrumHitKeepsItsTimeVelocityAndMappedVoice() {
        List<String> expected = new ArrayList<>();
        for (Track track : sequence.getTracks()) {
            for (int i = 0; i < track.size(); i++) {
                MidiEvent event = track.get(i);
                if (!(event.getMessage() instanceof ShortMessage message)
                        || message.getChannel() != 9 || message.getCommand() != ShortMessage.NOTE_ON
                        || message.getData2() == 0) continue;
                int mapped = switch (message.getData1()) {
                    case 36 -> 54;
                    case 38 -> 62;
                    case 42, 44 -> 70;
                    default -> throw new AssertionError("Unexpected source drum: " + message.getData1());
                };
                int tick = (int) Math.round(event.getTick() * 540540.0 / 384 / 50000);
                expected.add(key(tick, mapped, message.getData2()));
            }
        }
        List<String> actual = new ArrayList<>();
        for (int layer = 0; layer < song.layerCount(); layer++) {
            if (!song.layer(layer).preferredInstrumentName().equals("percussion")) continue;
            for (Song.SongNoteEvent event : song.layer(layer).events()) {
                actual.add(key(event.tick(), event.midiNote(), event.velocity()));
                assertEquals(0, event.pitchOffsetSemitones(), 0);
            }
        }
        expected.sort(String::compareTo);
        actual.sort(String::compareTo);
        assertEquals(414, expected.size());
        assertEquals(expected, actual);
    }

    private static String key(int tick, int note, int velocity) { return tick + ":" + note + ":" + velocity; }
}
