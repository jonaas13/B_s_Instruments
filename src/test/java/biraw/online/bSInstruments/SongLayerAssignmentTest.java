package biraw.online.bSInstruments;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class SongLayerAssignmentTest {
    private Instrument instrument(String name,String sound) { return new Instrument(name,null,0,null,"block.note_block."+sound); }
    private Song.SongLayer layer(String name,int pitch,int count) {
        var events=new ArrayList<Song.SongNoteEvent>();
        for(int i=0;i<count;i++) events.add(new Song.SongNoteEvent(i*10,pitch,96));
        return new Song.SongLayer(name,name,events);
    }
    private Song song(Song.SongLayer... layers) { return new Song("Parts",List.of(layers),2000); }
    private int choose(Song song,Instrument instrument,Map<Integer,Integer> used) {
        return SongLayerAssignment.choose(song,instrument,used,-1,0);
    }
    @Test public void unusedMelodyWinsOverDuplicatingAnOccupiedBassPart() {
        var song=song(layer("bass-guitar",42,20),layer("piano",54,20));
        assertEquals(1,choose(song,instrument("Bass Guitar","bass"),Map.of(0,1)));
    }
    @Test public void equallyMatchedPartsPreferUsefulActivityOverOneIsolatedNote() {
        var song=song(layer("piano",66,1),layer("piano",66,30));
        assertEquals(1,choose(song,instrument("Piano","harp"),Map.of()));
    }
    @Test public void exactInstrumentMatchWinsOverUnrelatedDenseAccompaniment() {
        var song=song(layer("piano",66,50),layer("flute",78,20));
        assertEquals(1,choose(song,instrument("Flute","flute"),Map.of()));
    }
    @Test public void fullyUnplayablePartIsNeverChosen() {
        var song=song(layer("piano",127,30),layer("piano",66,10));
        assertEquals(1,choose(song,instrument("Piano","harp"),Map.of()));
    }
    @Test public void extraPlayersShareTheLeastOccupiedCompatiblePart() {
        var song=song(layer("piano",66,30),layer("piano",70,10));
        assertEquals(1,choose(song,instrument("Piano","harp"),Map.of(0,3,1,1)));
    }
    @Test public void percussionDoesNotFallBackToAnUnrelatedMelody() {
        assertEquals(-1,choose(song(layer("piano",66,30)),instrument("Bass Drum","basedrum"),Map.of()));
    }
    @Test public void percussionChoosesTheAppropriateDrumPart() {
        var song=song(layer("percussion",54,20),layer("percussion",70,20),layer("percussion",62,20));
        assertEquals(0,choose(song,instrument("Bass Drum","basedrum"),Map.of()));
        assertEquals(1,choose(song,instrument("Sticks","click"),Map.of()));
        assertEquals(2,choose(song,instrument("Snare Drum","snare"),Map.of()));
    }
    @Test public void exclusiveCurrentMatchingPartStaysStableAcrossSongSections() {
        var song=song(layer("piano",66,20),layer("piano",66,30));
        assertEquals(0,SongLayerAssignment.choose(song,instrument("Piano","harp"),Map.of(),0,500));
    }
    @Test public void sparseExactMatchDoesNotLockPlayerToAnAccentPart() {
        var song=song(layer("flute",78,1),layer("piano",78,40));
        assertEquals(1,choose(song,instrument("Flute","flute"),Map.of()));
        assertEquals(1,SongLayerAssignment.choose(song,instrument("Flute","flute"),Map.of(),0,500));
    }
    @Test public void shareAFullPartBeforeAssigningAnUnusedAccent() {
        var song=song(layer("piano",66,1),layer("piano",66,40));
        assertEquals(1,choose(song,instrument("Piano","harp"),Map.of(1,1)));
    }
    @Test public void shortSongsStillHaveAPlayablePart() {
        assertEquals(0,choose(song(layer("piano",66,1)),instrument("Flute","flute"),Map.of()));
    }
    @Test public void aLargeChordIsStillOnlyOneAttack() {
        var chord = new ArrayList<Song.SongNoteEvent>();
        for (int pitch=60;pitch<80;pitch++) chord.add(new Song.SongNoteEvent(0,pitch,96));
        var song=song(new Song.SongLayer("Accent","piano",chord),layer("guitar",66,40));
        assertEquals(1,choose(song,instrument("Piano","harp"),Map.of()));
    }
    @Test public void unrelatedPercussionCannotMakeAShortMelodyIneligible() {
        var song=song(layer("piano",66,1),layer("percussion",54,100));
        assertEquals(0,choose(song,instrument("Piano","harp"),Map.of()));
    }
    @Test public void melodicInstrumentsCanPlayOtherInstrumentParts() {
        for (String name : List.of("Piano", "Guitar", "Flute", "Trumpet", "Bass Guitar", "Xylophone")) {
            assertEquals(name,0,choose(song(layer("piano",66,40)),instrument(name,"harp"),Map.of()));
        }
    }
    @Test public void ensembleUsesAllSuitablePartsBeforeDuplicatingAny() {
        var song=song(layer("piano",66,30),layer("flute",78,10),layer("bass-guitar",42,20));
        var counts=new HashMap<Integer,Integer>();
        for(var instrument:List.of(instrument("Piano","harp"),instrument("Piano","harp"),instrument("Piano","harp"))) {
            int selected=choose(song,instrument,counts);
            assertFalse(counts.containsKey(selected));counts.merge(selected,1,Integer::sum);
        }
        assertEquals(3,counts.size());
    }
    @Test public void lowNormalAndHighVariantsPreferTheirCorrespondingRegisters() {
        var parts=song(layer("piano",54,20),layer("piano",66,20),layer("piano",78,20));
        for(int octave:new int[]{-1,0,1}) {
            Instrument piano=new Instrument("Piano",null,octave,null,"block.note_block.harp");
            assertEquals(octave+1,choose(parts,piano,Map.of()));
        }
    }
    @Test public void nativeInstrumentRootsDetermineRegisterRatherThanASharedPianoRoot() {
        var parts=song(layer("bass-guitar",42,20),layer("bass-guitar",66,20));
        assertEquals(0,choose(parts,instrument("Bass Guitar","bass"),Map.of()));
        var fluteParts=song(layer("flute",54,20),layer("flute",78,20));
        assertEquals(1,choose(fluteParts,instrument("Flute","flute"),Map.of()));
    }
    @Test public void registerRankingDoesNotDependOnMisleadingSampleNames() throws Exception {
        var field=BSInstruments.class.getDeclaredField("instrumentSampleLayout");field.setAccessible(true);
        Object saved=field.get(null);
        try {
            Instrument high=new Instrument("Piano",null,2,null,"block.note_block.harp");
            for(var layout:InstrumentSampleLayout.values()) {
                field.set(null,layout);
                // At +2 the 90 part exceeds standard sample range, so only test
                // representable registers here; rp-26.3's duplicate _2 must not bias toward 66.
                var representable=song(layer("piano",54,20),layer("piano",78,20));
                assertEquals(1,choose(representable,high,Map.of()));
            }
        } finally {field.set(null,saved);}
    }

}
