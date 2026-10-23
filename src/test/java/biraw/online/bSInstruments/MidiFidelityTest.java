package biraw.online.bSInstruments;

import org.junit.Test;
import javax.sound.midi.*;
import java.io.*;
import java.util.*;
import static org.junit.Assert.*;

public class MidiFidelityTest {
    @Test public void accompanimentKeepsItsInstrumentQuietNotesAndUnisons() throws Exception {
        Sequence sequence = sequence();
        for (int channel = 0; channel < 3; channel++) {
            Track track = sequence.createTrack();
            message(track, 0, ShortMessage.PROGRAM_CHANGE, channel, new int[]{0, 24, 73}[channel], 0);
            message(track, 0, ShortMessage.NOTE_ON, channel, 66, channel == 2 ? 20 : 96);
        }
        Song song = read(sequence, false);
        assertEquals(3, song.layerCount());
        assertEquals(Set.of("piano", "guitar", "flute"), instruments(song));
        assertEquals(3, song.totalEventCount());
        assertTrue(allNotes(song).stream().anyMatch(note -> note.velocity() == 20));
    }

    @Test public void controllersAreSharedAcrossTracksButIsolatedByChannel() throws Exception {
        Sequence sequence = sequence();
        Track controls = sequence.createTrack();
        Track notes = sequence.createTrack();
        cc(controls, 0, 0, 7, 64);
        cc(controls, 0, 0, 11, 64);
        message(notes, 0, ShortMessage.NOTE_ON, 0, 66, 100);
        message(notes, 480, ShortMessage.NOTE_ON, 1, 66, 100);
        List<Song.SongNoteEvent> events = allNotes(read(sequence, false));
        assertEquals(25, at(events, 0).velocity());
        assertEquals(100, at(events, 10).velocity());
    }

    @Test public void mutedAttacksAreSilentAndControllerResetRestoresExpressionOnly() throws Exception {
        Sequence sequence = sequence(); Track track = sequence.createTrack();
        cc(track, 0, 0, 7, 64); cc(track, 0, 0, 11, 0);
        message(track, 0, ShortMessage.NOTE_ON, 0, 66, 100);
        cc(track, 480, 0, 121, 0);
        message(track, 480, ShortMessage.NOTE_ON, 0, 66, 100);
        cc(track, 960, 0, 7, 0);
        message(track, 960, ShortMessage.NOTE_ON, 0, 66, 100);
        Song song = read(sequence, true);
        List<Song.SongNoteEvent> melody = song.layer(0).events();
        assertEquals(1, melody.size());
        assertEquals(50, melody.getFirst().velocity());
        assertEquals(10, melody.getFirst().tick());
        assertEquals(List.of(10), rhythm(song).stream().map(Song.SongNoteEvent::tick).toList());
    }

    @Test public void pitchWheelAndRegisteredBendRangeAreAppliedAtAttacks() throws Exception {
        Sequence sequence = sequence(); Track track = sequence.createTrack();
        message(track, 0, ShortMessage.PITCH_BEND, 0, 0, 96); // + half wheel: one semitone by default
        message(track, 0, ShortMessage.NOTE_ON, 0, 66, 96);
        cc(track, 480, 0, 101, 0); cc(track, 480, 0, 100, 0);
        cc(track, 480, 0, 6, 12); cc(track, 480, 0, 38, 50);
        message(track, 480, ShortMessage.NOTE_ON, 0, 66, 96);
        cc(track, 960, 0, 101, 127); cc(track, 960, 0, 100, 127);
        cc(track, 960, 0, 6, 2); // Null RPN must ignore data entry.
        message(track, 960, ShortMessage.NOTE_ON, 0, 66, 96);
        cc(track, 1440, 0, 121, 0);
        message(track, 1440, ShortMessage.NOTE_ON, 0, 66, 96);
        List<Song.SongNoteEvent> notes = allNotes(read(sequence, false));
        assertEquals(List.of(1.0, 6.25, 6.25, 0.0), notes.stream().map(Song.SongNoteEvent::pitchOffsetSemitones).toList());
    }

    @Test public void controlsDuringAHeldNoteDoNotRetriggerIt() throws Exception {
        Sequence sequence = sequence(); Track track = sequence.createTrack();
        message(track, 0, ShortMessage.NOTE_ON, 0, 66, 96);
        for (int i = 1; i <= 100; i++) {
            message(track, i * 48, ShortMessage.PITCH_BEND, 0, i, 70);
            cc(track, i * 48, 0, 11, i);
        }
        assertEquals(1, read(sequence, false).totalEventCount());
    }

    @Test public void bentUnisonsWithinOneTickRemainDistinct() throws Exception {
        Sequence sequence = sequence(); Track track = sequence.createTrack();
        message(track, 0, ShortMessage.NOTE_ON, 0, 66, 96);
        message(track, 1, ShortMessage.PITCH_BEND, 0, 0, 96);
        message(track, 1, ShortMessage.NOTE_ON, 0, 66, 96);
        assertEquals(2, read(sequence, false).totalEventCount());
    }

    @Test public void generatedRhythmFollowsMeterTempoAndAttacks() throws Exception {
        Sequence sequence = sequence(); Track track = sequence.createTrack();
        track.add(new MidiEvent(new MetaMessage(0x58, new byte[]{3, 2, 24, 8}, 4), 0));
        for (int i = 0; i < 6; i++) message(track, i * 480, ShortMessage.NOTE_ON, 0, 66, 100);
        // Offbeat attacks must not shift the rhythm's accents.
        message(track, 240, ShortMessage.NOTE_ON, 0, 67, 100);
        track.add(new MidiEvent(new MetaMessage(0x51, new byte[]{15, 66, 64}, 3), 1440)); // 1,000,000 us
        List<Song.SongNoteEvent> drums = rhythm(read(sequence, true));
        assertEquals(List.of(0, 10, 20, 30, 50, 70), drums.stream().map(Song.SongNoteEvent::tick).toList());
        assertEquals(List.of(54, 70, 70, 54, 70, 70), drums.stream().map(Song.SongNoteEvent::midiNote).toList());
        assertTrue(drums.stream().allMatch(note -> note.velocity() == 45));
    }

    @Test public void meterChangesAndEighthNoteBeatsAreRespected() throws Exception {
        Sequence sequence = sequence(); Track track = sequence.createTrack();
        message(track, 0, ShortMessage.NOTE_ON, 0, 66, 96);
        track.add(new MidiEvent(new MetaMessage(0x58, new byte[]{6, 3, 36, 8}, 4), 480));
        for (int i = 0; i <= 6; i++) message(track, 480 + i * 240, ShortMessage.NOTE_ON, 0, 66, 96);
        List<Song.SongNoteEvent> drums = rhythm(read(sequence, true));
        assertEquals(List.of(0, 10, 15, 20, 25, 30, 35, 40), drums.stream().map(Song.SongNoteEvent::tick).toList());
        assertEquals(54, at(drums, 40).midiNote());
    }

    @Test public void fallbackCanBeDisabledAndDoesNotGuessOffbeatOrSmpteRhythms() throws Exception {
        Sequence sequence = sequence(); Track track = sequence.createTrack();
        message(track, 0, ShortMessage.NOTE_ON, 0, 66, 96);
        assertTrue(rhythm(read(sequence, false)).isEmpty());
        Sequence offbeat = sequence();
        message(offbeat.createTrack(), 240, ShortMessage.NOTE_ON, 0, 66, 96);
        assertTrue(rhythm(read(offbeat, true)).isEmpty());
        Sequence smpte = new Sequence(Sequence.SMPTE_25, 80);
        message(smpte.createTrack(), 0, ShortMessage.NOTE_ON, 0, 66, 96);
        assertTrue(rhythm(read(smpte, true)).isEmpty());
    }

    @Test public void originalDrumsAreNotSupplementedEvenWhenMuted() throws Exception {
        Sequence sequence = sequence(); Track track = sequence.createTrack();
        message(track, 0, ShortMessage.NOTE_ON, 0, 66, 96);
        cc(track, 0, 9, 7, 0);
        message(track, 0, ShortMessage.NOTE_ON, 9, 36, 96);
        assertEquals(1, read(sequence, true).totalEventCount());
        cc(track, 480, 9, 7, 127);
        message(track, 480, ShortMessage.PITCH_BEND, 9, 0, 96);
        message(track, 480, ShortMessage.NOTE_ON, 9, 36, 96);
        Song song = read(sequence, true);
        assertEquals(2, song.totalEventCount());
        assertTrue(rhythm(song).isEmpty());
        assertEquals(0.0, at(allNotes(song), 10).pitchOffsetSemitones(), 0.0);
    }

    @Test public void generatedRhythmContinuesPast512Beats() throws Exception {
        Sequence sequence = sequence(); Track track = sequence.createTrack();
        for (int i = 0; i < 600; i++) message(track, i * 480, ShortMessage.NOTE_ON, 0, 66, 96);
        assertEquals(600, rhythm(read(sequence, true)).size());
    }

    @Test public void denseChordsKeepAllVoicesAndOriginalVoicing() throws Exception {
        Sequence sequence = sequence();
        List<Integer> pitches = List.of(36, 48, 60, 61, 63, 64, 66, 67, 69, 70, 72, 84);
        Track track = sequence.createTrack();
        for (int pitch : pitches) message(track, 0, ShortMessage.NOTE_ON, 0, pitch, 96);
        message(track, 1, ShortMessage.NOTE_ON, 0, 60, 40);
        message(track, 2, ShortMessage.NOTE_ON, 0, 60, 80);
        Song song = read(sequence, false);
        List<Integer> expected = new ArrayList<>(pitches);
        expected.add(60); expected.add(60); expected.sort(Integer::compareTo);
        assertEquals(expected, allNotes(song).stream().map(Song.SongNoteEvent::midiNote).sorted().toList());
        assertEquals(14, song.eventsAtTick(0, 0).size());
    }

    @Test(expected = InvalidMidiDataException.class)
    public void excessiveDensityIsRejectedRatherThanSilentlyRewritten() throws Exception {
        Sequence sequence = sequence();
        for (int i = 0; i < 32; i++) {
            Track track = sequence.createTrack();
            for (int note = 54; note <= 78; note++) message(track, 0, ShortMessage.NOTE_ON, 0, note, 96);
        }
        read(sequence, false);
    }

    @Test public void simultaneousPartsAreNotPrunedByTheOldGlobalLimit() throws Exception {
        Sequence sequence = sequence();
        for (int i = 0; i < 10; i++) {
            Track track = sequence.createTrack();
            for (int note = 54; note < 74; note++) message(track, 0, ShortMessage.NOTE_ON, 0, note, 96);
        }
        Song song = read(sequence, false);
        assertEquals(200, song.totalEventCount());
        assertEquals(10, song.layerCount());
    }

    @Test(expected = InvalidMidiDataException.class)
    public void excessPartsAreRejectedInsteadOfOmitted() throws Exception {
        Sequence sequence = sequence();
        for (int i = 0; i < 33; i++) message(sequence.createTrack(), i * 480, ShortMessage.NOTE_ON, 0, 66, 96);
        read(sequence, false);
    }

    @Test public void veryFastFallbackHasABoundedRate() throws Exception {
        Sequence sequence = sequence(); Track track = sequence.createTrack();
        track.add(new MidiEvent(new MetaMessage(0x51, new byte[]{0, 39, 16}, 3), 0)); // 10 ms / quarter
        for (int i = 0; i < 100; i++) message(track, i * 480, ShortMessage.NOTE_ON, 0, 66, 96);
        List<Song.SongNoteEvent> drums = rhythm(read(sequence, true));
        for (int i = 1; i < drums.size(); i++) assertTrue(drums.get(i).tick() - drums.get(i - 1).tick() >= 2);
    }

    @Test public void soloPlayerChoosesTheMatchingPartInsteadOfAnUnrelatedLead() throws Exception {
        Song song = new Song("Parts", List.of(
                new Song.SongLayer("Lead", "flute", List.of(new Song.SongNoteEvent(0, 66, 96))),
                new Song.SongLayer("Guitar", "guitar", List.of(new Song.SongNoteEvent(0, 66, 96)))), 20);
        Instrument guitar = new Instrument("Guitar", null, 0, null, "block.note_block.guitar");
        assertEquals(1, SongLayerAssignment.choose(song, guitar, Map.of(), -1, 0));
    }

    @Test public void noteAndTempoDenseFilesRemainBoundedAndKeepTiming() throws Exception {
        Sequence sequence = sequence(); Track track = sequence.createTrack();
        for (int i = 0; i < 24000; i++) {
            if (i % 2 == 0) track.add(new MidiEvent(new MetaMessage(0x51, new byte[]{7, (byte)161, 32}, 3), i * 48L));
            message(track, i * 48L, ShortMessage.NOTE_ON, 0, 66, 96);
        }
        Song song = read(sequence, false);
        assertEquals(24000, song.totalEventCount());
        assertEquals(23999, song.layer(0).events().getLast().tick());
    }

    @Test(expected = InvalidMidiDataException.class)
    public void excessiveLengthIsRejectedInsteadOfTruncated() throws Exception {
        Sequence sequence = sequence(); Track track = sequence.createTrack();
        for (int i = 0; i < 25001; i++) message(track, i * 48L, ShortMessage.NOTE_ON, 0, 66, 96);
        read(sequence, false);
    }

    @Test public void importedWideVoicingKeepsEveryAttackAndOriginalPitch() throws Exception {
        Sequence sequence = sequence(); Track track = sequence.createTrack();
        int[] pitches = {30, 36, 48, 60, 61, 63, 66, 72, 84, 96, 102};
        for (int pitch : pitches) message(track, 0, ShortMessage.NOTE_ON, 0, pitch, 96);
        Song song = read(sequence, false);
        Instrument piano = new Instrument("Piano", null, 0, null, "block.note_block.harp");
        int[] expectedPitches = {30, 36, 48, 60, 61, 63, 66, 72, 84, 96, 102};
        int index = 0;
        for (Song.SongNoteEvent event : song.layer(0).events()) {
            assertEquals(pitches[index], event.midiNote());
            assertEquals(0, event.tick());
            Instrument.SoundNote rendered = piano.getSongSoundNote(event.midiNote(), event.velocity(),
                    event.pitchOffsetSemitones(), piano.createSongPlaybackTuning());
            String suffix = rendered.sound().substring("block.note_block.harp".length());
            int octave = suffix.isEmpty() ? 0 : Integer.parseInt(suffix.substring(1));
            double actualPitch = 66 + octave * 12 + 12 * Math.log(rendered.pitch()) / Math.log(2);
            assertEquals(expectedPitches[index++], actualPitch, 0.00001);
            assertTrue(rendered.pitch() >= 0.5f && rendered.pitch() <= 2.0f);
        }
        assertEquals(pitches.length, song.totalEventCount());
    }

    @Test public void generatedDrumsNeverDisplaceAnOriginalChordAtTheSafetyLimit() throws Exception {
        Sequence sequence = sequence();
        for (int i = 0; i < 16; i++) {
            Track track = sequence.createTrack();
            for (int note = 54; note < 70; note++) message(track, 0, ShortMessage.NOTE_ON, 0, note, 96);
        }
        Song song = read(sequence, true);
        assertEquals(256, song.totalEventCount());
        assertTrue(rhythm(song).isEmpty());
    }

    private static Sequence sequence() throws Exception { return new Sequence(Sequence.PPQ, 480); }
    private static void cc(Track track, long tick, int channel, int control, int value) throws Exception {
        message(track, tick, ShortMessage.CONTROL_CHANGE, channel, control, value);
    }
    private static void message(Track track, long tick, int command, int channel, int a, int b) throws Exception {
        track.add(new MidiEvent(new ShortMessage(command, channel, a, b), tick));
    }
    private static Song read(Sequence sequence, boolean percussion) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        MidiSystem.write(sequence, 1, bytes);
        return MidiSongImporter.importSong("Fidelity", new ByteArrayInputStream(bytes.toByteArray()), percussion);
    }
    private static Set<String> instruments(Song song) {
        Set<String> result = new HashSet<>();
        for (int i = 0; i < song.layerCount(); i++) result.add(song.layer(i).preferredInstrumentName());
        return result;
    }
    private static List<Song.SongNoteEvent> allNotes(Song song) {
        List<Song.SongNoteEvent> result = new ArrayList<>();
        for (int i = 0; i < song.layerCount(); i++) result.addAll(song.layer(i).events());
        result.sort(Comparator.comparingInt(Song.SongNoteEvent::tick));
        return result;
    }
    private static List<Song.SongNoteEvent> rhythm(Song song) {
        for (int i = 0; i < song.layerCount(); i++)
            if (song.layer(i).name().equals("Rhythm Fallback")) return song.layer(i).events();
        return List.of();
    }
    private static Song.SongNoteEvent at(List<Song.SongNoteEvent> notes, int tick) {
        return notes.stream().filter(note -> note.tick() == tick).findFirst().orElseThrow();
    }
}
