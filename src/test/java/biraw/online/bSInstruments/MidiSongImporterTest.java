package biraw.online.bSInstruments;

import org.junit.Test;
import javax.sound.midi.*;
import java.io.*;
import java.util.List;
import static org.junit.Assert.*;

public class MidiSongImporterTest {
    @Test public void heldNotesAndSustainDoNotCreateRepeatedAttacks() throws Exception {
        Sequence sequence = new Sequence(Sequence.PPQ, 480);
        Track track = sequence.createTrack();
        event(track, 0, ShortMessage.NOTE_ON, 0, 66, 96);
        event(track, 240, ShortMessage.CONTROL_CHANGE, 0, 64, 127);
        event(track, 3840, ShortMessage.NOTE_OFF, 0, 66, 0);
        event(track, 4800, ShortMessage.CONTROL_CHANGE, 0, 64, 0);
        Song song = read(sequence, 0);
        assertEquals(1, song.layer(0).events().size());
        assertEquals(101, song.durationTicks());
        assertTrue(song.eventsBetweenTicks(0, 0, 0).isEmpty());
        assertTrue(song.eventsBetweenTicks(0, 0, 99).isEmpty());
        assertEquals(1, song.eventsBetweenTicks(0, 100, 0).size());
        assertEquals(1, song.eventsBetweenTicks(0, -1, 0).size());
    }

    @Test public void repeatedNotesRemainAndZeroVelocityMeansRelease() throws Exception {
        Sequence sequence = new Sequence(Sequence.PPQ, 96);
        Track track = sequence.createTrack();
        event(track, 0, ShortMessage.NOTE_ON, 0, 66, 96);
        event(track, 96, ShortMessage.NOTE_ON, 0, 66, 0);
        event(track, 192, ShortMessage.NOTE_ON, 0, 66, 80);
        assertEquals(List.of(0, 20), read(sequence, 0).layer(0).events().stream().map(Song.SongNoteEvent::tick).toList());
    }

    @Test public void programChangesAreSharedAcrossTracksAndOrderedByTime() throws Exception {
        Sequence sequence = new Sequence(Sequence.PPQ, 480);
        Track controls = sequence.createTrack();
        Track notes = sequence.createTrack();
        event(controls, 0, ShortMessage.PROGRAM_CHANGE, 0, 24, 0);
        event(controls, 960, ShortMessage.PROGRAM_CHANGE, 0, 0, 0);
        event(notes, 480, ShortMessage.NOTE_ON, 0, 66, 96);
        assertEquals("guitar", read(sequence, 1).layer(0).preferredInstrumentName());
    }

    @Test public void resolutionsAndTempoChangesKeepTiming() throws Exception {
        for (int resolution : new int[]{24, 96, 480, 960, 9600}) {
            Sequence sequence = new Sequence(Sequence.PPQ, resolution);
            Track track = sequence.createTrack();
            tempo(track, 0, 500000);
            event(track, resolution, ShortMessage.NOTE_ON, 0, 66, 96);
            tempo(track, resolution, 1000000);
            event(track, resolution * 2L, ShortMessage.NOTE_ON, 0, 67, 96);
            assertEquals(List.of(10, 30), read(sequence, 0).layer(0).events().stream().map(Song.SongNoteEvent::tick).toList());
        }
    }

    @Test public void smpteTimingIgnoresTempo() throws Exception {
        for (float division : new float[]{Sequence.SMPTE_24, Sequence.SMPTE_25, Sequence.SMPTE_30, Sequence.SMPTE_30DROP}) {
            Sequence sequence = new Sequence(division, 80);
            Track track = sequence.createTrack();
            tempo(track, 0, 1000000);
            event(track, Math.round(division * 80), ShortMessage.NOTE_ON, 0, 66, 96);
            assertEquals(20, read(sequence, 0).layer(0).events().getFirst().tick());
        }
    }

    @Test public void wideRangesPreserveExactSourcePitches() throws Exception {
        Sequence sequence = new Sequence(Sequence.PPQ, 480);
        Track track = sequence.createTrack();
        int[] pitches = {0, 24, 53, 66, 78, 108, 127};
        for (int i = 0; i < pitches.length; i++) event(track, i * 480, ShortMessage.NOTE_ON, 0, pitches[i], 96);
        List<Song.SongNoteEvent> notes = read(sequence, 0).layer(0).events();
        assertEquals(pitches.length, notes.size());
        for (int i = 0; i < pitches.length; i++) {
            assertEquals(pitches[i], notes.get(i).midiNote());
        }
    }

    @Test public void bassOnlyFileDoesNotDuplicateLeadIntoBass() throws Exception {
        Sequence sequence = new Sequence(Sequence.PPQ, 480);
        Track track = sequence.createTrack();
        event(track, 0, ShortMessage.PROGRAM_CHANGE, 0, 32, 0);
        event(track, 0, ShortMessage.NOTE_ON, 0, 60, 96);
        Song song = read(sequence, 0);
        assertEquals(2, song.layerCount()); // Lead plus the existing percussion fallback.
        assertEquals("bass-guitar", song.layer(0).preferredInstrumentName());
    }

    @Test public void highBassNotesAreRetainedAlongsideMelody() throws Exception {
        Sequence sequence = new Sequence(Sequence.PPQ, 480);
        Track melody = sequence.createTrack();
        Track bass = sequence.createTrack();
        event(melody, 0, ShortMessage.NOTE_ON, 0, 66, 96);
        event(bass, 0, ShortMessage.PROGRAM_CHANGE, 1, 32, 0);
        event(bass, 0, ShortMessage.NOTE_ON, 1, 66, 96);
        event(bass, 480, ShortMessage.NOTE_ON, 1, 72, 96);
        Song song = read(sequence, 1);
        Song.SongLayer bassLayer = null;
        for (int i = 0; i < song.layerCount(); i++) {
            if (song.layer(i).name().equals("Bass")) bassLayer = song.layer(i);
        }
        assertNotNull(bassLayer);
        assertEquals(2, bassLayer.events().size());
    }

    @Test public void chordsKeepEveryAttackIncludingDuplicatePitches() throws Exception {
        Sequence sequence = new Sequence(Sequence.PPQ, 480);
        Track track = sequence.createTrack();
        for (int pitch : new int[]{54, 58, 62, 66, 70, 74, 78}) event(track, 0, ShortMessage.NOTE_ON, 0, pitch, 60);
        event(track, 0, ShortMessage.NOTE_ON, 0, 66, 127);
        List<Song.SongNoteEvent> notes = read(sequence, 0).layer(0).events();
        assertEquals(8, notes.size());
        assertTrue(notes.stream().anyMatch(n -> n.midiNote() == 54));
        assertTrue(notes.stream().anyMatch(n -> n.midiNote() == 78));
        assertTrue(notes.stream().anyMatch(n -> n.midiNote() == 66 && n.velocity() == 127));
    }

    @Test public void percussionUsesDrumMappingAndNoExtraFallback() throws Exception {
        Sequence sequence = new Sequence(Sequence.PPQ, 480);
        Track track = sequence.createTrack();
        event(track, 0, ShortMessage.NOTE_ON, 9, 36, 96);
        event(track, 480, ShortMessage.NOTE_ON, 9, 42, 96);
        Song song = read(sequence, 0);
        assertEquals(2, song.totalEventCount());
        assertEquals(54, song.layer(0).events().getFirst().midiNote());
        assertEquals(70, song.layer(1).events().getFirst().midiNote());
    }

    @Test public void zeroTempoIsIgnored() throws Exception {
        Sequence sequence = new Sequence(Sequence.PPQ, 480);
        Track track = sequence.createTrack();
        tempo(track, 0, 0);
        event(track, 480, ShortMessage.NOTE_ON, 0, 66, 96);
        assertEquals(10, read(sequence, 0).layer(0).events().getFirst().tick());
    }

    @Test(expected = InvalidMidiDataException.class) public void emptyFileIsRejected() throws Exception {
        Sequence sequence = new Sequence(Sequence.PPQ, 480);
        sequence.createTrack();
        read(sequence, 0);
    }

    @Test public void timingRoundsOnlyOnceAtTheGameTickBoundary() throws Exception {
        Sequence sequence = new Sequence(Sequence.PPQ, 20);
        Track track = sequence.createTrack();
        tempo(track, 0, 499999);
        event(track, 1, ShortMessage.NOTE_ON, 0, 66, 96); // 24,999.95 us: before the 25 ms midpoint.
        Song song = read(sequence, 0);
        assertEquals(0, song.layer(0).events().getFirst().tick());
    }

    @Test public void denseTempoChangesKeepFractionalTimeUntilFinalRounding() throws Exception {
        for (int resolution : new int[]{24, 96, 480, 9600}) {
            Sequence sequence = new Sequence(Sequence.PPQ, resolution);
            Track track = sequence.createTrack();
            long numerator = 0;
            int previousTempo = 500000;
            for (int tick = 0; tick < 1000; tick++) {
                if (tick > 0) numerator += previousTempo * 37L;
                int nextTempo = 250001 + (tick * 7919) % 750000;
                tempo(track, tick * 37L, nextTempo);
                event(track, tick * 37L, ShortMessage.NOTE_ON, 0, 60, 96);
                previousTempo = nextTempo;
            }
            Song song = read(sequence, 0);
            var notes = song.layer(0).events();
            assertEquals(1000, notes.size());
            numerator = 0;
            previousTempo = 500000;
            long denominator = resolution * 50000L;
            for (int tick = 0; tick < 1000; tick++) {
                if (tick > 0) numerator += previousTempo * 37L;
                int expected = (int)((numerator + denominator / 2) / denominator);
                assertEquals("PPQ " + resolution + " source tick " + tick, expected, notes.get(tick).tick());
                previousTempo = 250001 + (tick * 7919) % 750000;
            }
        }
    }

    @Test public void exactHalfTickRoundsUpAndItsNeighborsStayOnTheirSide() throws Exception {
        for (int tempoValue : new int[]{499999,500000,500001}) {
            Sequence sequence = new Sequence(Sequence.PPQ,20);
            Track track = sequence.createTrack();
            tempo(track,0,tempoValue);
            event(track,1,ShortMessage.NOTE_ON,0,66,96);
            assertEquals(tempoValue<500000 ? 0 : 1,read(sequence,0).layer(0).events().getFirst().tick());
        }
    }

    private static Song read(Sequence sequence, int type) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        assertTrue(MidiSystem.write(sequence, type, bytes) > 0);
        return MidiSongImporter.importSong("Test", new ByteArrayInputStream(bytes.toByteArray()));
    }
    private static void event(Track track, long tick, int command, int channel, int data1, int data2) throws Exception {
        track.add(new MidiEvent(new ShortMessage(command, channel, data1, data2), tick));
    }
    private static void tempo(Track track, long tick, int mpq) throws Exception {
        byte[] data = {(byte)(mpq >> 16), (byte)(mpq >> 8), (byte)mpq};
        track.add(new MidiEvent(new MetaMessage(0x51, data, 3), tick));
    }
}
