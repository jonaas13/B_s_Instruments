package biraw.online.bSInstruments;

import org.junit.*;
import javax.sound.midi.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

public class FluteArticulationTest {
    private java.lang.reflect.Field mergeField;
    private boolean previousMerge;
    @Before public void enableOptionalMerging() throws Exception {
        mergeField=BSInstruments.class.getDeclaredField("mergeOverlappingFluteNotes");
        mergeField.setAccessible(true); previousMerge=mergeField.getBoolean(null); mergeField.setBoolean(null,true);
    }
    @After public void restore() throws Exception { mergeField.setBoolean(null,previousMerge); }
    @Test public void disabledMergingPreservesBothOverlappingAttacks() throws Exception {
        mergeField.setBoolean(null,false);
        Sequence sequence=sequence(); Track track=flute(sequence,0);
        note(track,0,0,71,96); note(track,480,0,71,96); off(track,960,0,71); off(track,1440,0,71);
        assertAllAttacks(read(sequence),2);
    }

    @Test public void identicalOverlappingKeysPlayOneAttackButRemainInImportedData() throws Exception {
        Sequence sequence = sequence(); Track track = flute(sequence,0);
        note(track,0,0,71,96); note(track,480,0,71,96);
        off(track,960,0,71); off(track,1440,0,71);
        List<Song.SongNoteEvent> events = events(read(sequence));
        assertEquals(2, events.size());
        assertFalse(events.getFirst().continuesHeldFluteNote());
        assertTrue(events.getLast().continuesHeldFluteNote());
        assertEquals(1, fluteInstrument().songNotesForPlayback(events).size());
        assertEquals(2, new Instrument("Piano",null,0,null).songNotesForPlayback(events).size());
    }
    @Test public void releaseAndRestrikeRemainSeparateEvenWithPedalHeld() throws Exception {
        Sequence sequence=sequence(); Track track=flute(sequence,0);
        msg(track,0,ShortMessage.CONTROL_CHANGE,0,64,127);
        note(track,0,0,71,96); off(track,480,0,71);
        note(track,480,0,71,96); off(track,960,0,71);
        assertAllAttacks(read(sequence),2);
    }
    @Test public void sameTickUnisonsAndDifferentChordNotesRemainSeparate() throws Exception {
        Sequence sequence=sequence(); Track track=flute(sequence,0);
        note(track,0,0,71,96); note(track,0,0,71,96); note(track,0,0,74,96);
        off(track,960,0,71); off(track,960,0,71); off(track,960,0,74);
        assertAllAttacks(read(sequence),3);
    }
    @Test public void changedDynamicsAndBendsKeepTheirAttacks() throws Exception {
        Sequence sequence=sequence(); Track track=flute(sequence,0);
        note(track,0,0,71,96); note(track,120,0,71,80);
        msg(track,240,ShortMessage.PITCH_BEND,0,0,96); note(track,240,0,71,80);
        off(track,960,0,71); off(track,1080,0,71); off(track,1200,0,71);
        assertAllAttacks(read(sequence),3);
    }
    @Test public void independentTracksAndChannelsDoNotSuppressEachOther() throws Exception {
        Sequence sequence=sequence(); Track first=flute(sequence,0), second=flute(sequence,0), third=flute(sequence,1);
        note(first,0,0,71,96); off(first,960,0,71);
        note(second,480,0,71,96); off(second,1440,0,71);
        note(third,480,1,71,96); off(third,1440,1,71);
        assertAllAttacks(read(sequence),3);
    }
    @Test public void missingNoteOffsAndPercussionNeverGetSuppressed() throws Exception {
        Sequence sequence=sequence(); Track track=flute(sequence,0);
        note(track,0,0,71,96); note(track,480,0,71,96);
        note(track,0,9,42,96); note(track,480,9,42,96);
        off(track,960,9,42); off(track,1440,9,42);
        assertAllAttacks(read(sequence),4);
    }
    @Test public void overlappingChainEndsBeforeTheNextSeparateAttack() throws Exception {
        Sequence sequence=sequence(); Track track=flute(sequence,0);
        note(track,0,0,71,96); note(track,480,0,71,96); off(track,960,0,71);
        note(track,1080,0,71,96); off(track,1440,0,71); off(track,1560,0,71);
        note(track,1560,0,71,96); off(track,1800,0,71);
        var audible=fluteInstrument().songNotesForPlayback(events(read(sequence)));
        assertEquals(List.of(0,33),audible.stream().map(Song.SongNoteEvent::tick).toList());
    }
    @Test public void veridisQuoOpeningHeldFluteNoteHasOneAudibleAttack() throws Exception {
        Path path=Path.of(System.getProperty("midi.test.file","target/midi-audit.mid"));
        org.junit.Assume.assumeTrue(Files.isRegularFile(path));
        Song song; try(var input=Files.newInputStream(path)) { song=MidiSongImporter.importSong("Veridis",input,false); }
        List<Song.SongNoteEvent> flute=new ArrayList<>();
        for(int i=0;i<song.layerCount();i++) if(song.layer(i).preferredInstrumentName().equals("flute")) flute.addAll(song.layer(i).events());
        var firstPhrase=flute.stream().filter(e->e.midiNote()==71 && e.tick()<98).toList();
        assertEquals(5,firstPhrase.size());
        assertEquals(1,fluteInstrument().songNotesForPlayback(firstPhrase).size());
        assertEquals(1217,flute.size());
    }
    @Test public void channelStopOnAnotherTrackAllowsTheNextAttack() throws Exception {
        for (int controller : new int[]{120,123}) {
            Sequence sequence=sequence(); Track notes=flute(sequence,0), controls=sequence.createTrack();
            note(notes,0,0,71,96); note(notes,480,0,71,96);
            off(notes,960,0,71); off(notes,1440,0,71);
            msg(controls,240,ShortMessage.CONTROL_CHANGE,0,controller,0);
            assertAllAttacks(read(sequence),2);
        }
    }
    @Test public void zeroVelocityNoteOnReleasesTheKey() throws Exception {
        Sequence sequence=sequence(); Track track=flute(sequence,0);
        note(track,0,0,71,96); note(track,480,0,71,0);
        note(track,480,0,71,96); off(track,960,0,71);
        assertAllAttacks(read(sequence),2);
    }

    private static Instrument fluteInstrument() { return new Instrument("Flute",null,0,null,"block.note_block.flute"); }
    private static Sequence sequence() throws Exception { return new Sequence(Sequence.PPQ,480); }
    private static Track flute(Sequence s,int channel) throws Exception { Track t=s.createTrack(); msg(t,0,ShortMessage.PROGRAM_CHANGE,channel,73,0); return t; }
    private static void note(Track t,long tick,int channel,int pitch,int velocity) throws Exception { msg(t,tick,ShortMessage.NOTE_ON,channel,pitch,velocity); }
    private static void off(Track t,long tick,int channel,int pitch) throws Exception { msg(t,tick,ShortMessage.NOTE_OFF,channel,pitch,0); }
    private static void msg(Track t,long tick,int cmd,int ch,int a,int b) throws Exception { t.add(new MidiEvent(new ShortMessage(cmd,ch,a,b),tick)); }
    private static Song read(Sequence s) throws Exception { var bytes=new ByteArrayOutputStream(); MidiSystem.write(s,1,bytes); return MidiSongImporter.importSong("Flute",new ByteArrayInputStream(bytes.toByteArray()),false); }
    private static List<Song.SongNoteEvent> events(Song s) { var events=new ArrayList<Song.SongNoteEvent>(); for(int i=0;i<s.layerCount();i++) events.addAll(s.layer(i).events()); events.sort(Comparator.comparingInt(Song.SongNoteEvent::tick)); return events; }
    private static void assertAllAttacks(Song s,int count) { var events=events(s); assertEquals(count,events.size()); assertEquals(count,fluteInstrument().songNotesForPlayback(events).size()); }
}
