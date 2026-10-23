package biraw.online.bSInstruments;

import org.junit.*;
import java.lang.reflect.Field;
import java.util.*;
import static org.junit.Assert.*;

public class SongPlaybackOptionsTest {
    private final Map<Field,Object> original=new HashMap<>();
    @Before public void defaults() throws Exception {
        for(String name:List.of("mergeOverlappingFluteNotes","foldOutOfRangeSongNotes","instrumentSampleLayout")) {
            Field field=field(name); original.put(field,field.get(null));
        }
        field("mergeOverlappingFluteNotes").setBoolean(null,false);
        field("foldOutOfRangeSongNotes").setBoolean(null,false);
    }
    @After public void restore() throws Exception { for(var entry:original.entrySet()) entry.getKey().set(null,entry.getValue()); }
    @Test public void skipOmitsOnlyUnplayablePitchesAndOctaveOptionRetainsTheirAttacks() throws Exception {
        var events=List.of(new Song.SongNoteEvent(0,0,96),new Song.SongNoteEvent(1,42,64),
                new Song.SongNoteEvent(2,66,96),new Song.SongNoteEvent(3,90,110),new Song.SongNoteEvent(4,127,96));
        for(var layout:InstrumentSampleLayout.values()) {
            field("instrumentSampleLayout").set(null,layout);
            Instrument piano=new Instrument("Piano",null,0,null,"block.note_block.harp");
            field("foldOutOfRangeSongNotes").setBoolean(null,false);
            var skipped=piano.songSoundsForPlayback(events,piano.createSongPlaybackTuning());
            assertEquals(3,skipped.size());
            assertTrue(skipped.stream().noneMatch(Instrument.SoundNote::octaveAdjusted));
            assertEquals(List.of(64,96,110),skipped.stream().map(Instrument.SoundNote::velocity).toList());
            field("foldOutOfRangeSongNotes").setBoolean(null,true);
            var folded=piano.songSoundsForPlayback(events,piano.createSongPlaybackTuning());
            assertEquals(5,folded.size());
            assertEquals(2,folded.stream().filter(Instrument.SoundNote::octaveAdjusted).count());
            assertEquals(skipped,folded.subList(1,4));
            assertEquals(List.of(0,42,66,90,127),events.stream().map(Song.SongNoteEvent::midiNote).toList());
        }
    }
    @Test public void mergingIsOptInAndOnlyChangesFlutePlayback() throws Exception {
        var events=List.of(new Song.SongNoteEvent(0,71,96),new Song.SongNoteEvent(10,71,96,0,true));
        Instrument flute=new Instrument("Flute",null,0,null,"block.note_block.flute");
        Instrument piano=new Instrument("Piano",null,0,null,"block.note_block.harp");
        assertEquals(2,flute.songSoundsForPlayback(events,flute.createSongPlaybackTuning()).size());
        field("mergeOverlappingFluteNotes").setBoolean(null,true);
        assertEquals(1,flute.songSoundsForPlayback(events,flute.createSongPlaybackTuning()).size());
        assertEquals(2,piano.songSoundsForPlayback(events,piano.createSongPlaybackTuning()).size());
    }
    @Test public void fallbackAlsoRespectsSkipAndManualPlayingIsUnaffected() throws Exception {
        Instrument fallback=new Instrument("Piano",null,0,null);
        var low=List.of(new Song.SongNoteEvent(0,0,96));
        assertTrue(fallback.songSoundsForPlayback(low,fallback.createSongPlaybackTuning()).isEmpty());
        Instrument piano=new Instrument("Piano",null,0,null,"block.note_block.harp");
        var before=piano.getManualSoundNote(12);
        field("foldOutOfRangeSongNotes").setBoolean(null,true);
        assertEquals(1,fallback.songSoundsForPlayback(low,fallback.createSongPlaybackTuning()).size());
        assertEquals(before,piano.getManualSoundNote(12));
    }
    private static Field field(String name) throws Exception {
        Field result=BSInstruments.class.getDeclaredField(name);result.setAccessible(true);return result;
    }
}
