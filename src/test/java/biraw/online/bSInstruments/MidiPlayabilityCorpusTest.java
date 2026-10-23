package biraw.online.bSInstruments;

import org.junit.Assume;
import org.junit.Test;
import javax.sound.midi.InvalidMidiDataException;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

/** Optional assignment audit of every MIDI supplied via midi.corpus.dir. */
public class MidiPlayabilityCorpusTest {
    @Test public void fullCorpusAvoidsIsolatedAccentsForEveryInstrumentType() throws Exception {
        String directory = System.getProperty("midi.corpus.dir");
        Assume.assumeNotNull(directory);
        int imported=0, rejected=0, sparseParts=0;
        List<String> examples=new ArrayList<>();
        try (var files=Files.list(Path.of(directory))) {
            for (Path file:files.filter(p->p.toString().toLowerCase(Locale.ROOT).endsWith(".mid")).sorted().toList()) {
                Song song;
                try (var input=Files.newInputStream(file)) {
                    song=MidiSongImporter.importSong(file.getFileName().toString(),input,false);
                } catch (InvalidMidiDataException e) {
                    rejected++;
                    System.out.println("CORPUS rejected "+file.getFileName()+": "+e.getMessage());
                    continue;
                }
                imported++;
                for (String name:List.of("Piano","Guitar","Bass Guitar","Flute","Trumpet","Xylophone","Bass Drum","Snare Drum","Sticks")) {
                    Instrument instrument=new Instrument(name,null,0,null,"block.note_block.harp");
                    int[] attacks=new int[song.layerCount()];
                    int busiest=0;
                    var tuning=instrument.createSongPlaybackTuning();
                    for(int layer=0;layer<song.layerCount();layer++) {
                        var part=song.layer(layer);
                        if (!instrument.matchesSongLayer(part) && !instrument.canUseSongLayerAsFallback(part)) continue;
                        Set<Integer> ticks=new HashSet<>();
                        for(var event:instrument.songNotesForPlayback(part.events())) {
                            var sound=instrument.getSongSoundNote(event.midiNote(),event.velocity(),event.pitchOffsetSemitones(),tuning);
                            if(!event.continuesHeldFluteNote() && (!sound.octaveAdjusted() || BSInstruments.shouldFoldOutOfRangeSongNotes())) ticks.add(event.tick());
                        }
                        attacks[layer]=ticks.size();
                        busiest=Math.max(busiest,attacks[layer]);
                    }
                    if(busiest==0) continue;
                    int chosen=SongLayerAssignment.choose(song,instrument,Map.of(),-1,0);
                    assertTrue(file+" / "+name,chosen>=0);
                    assertTrue(file+" / "+name+" selected a sparse accent",attacks[chosen]>=Math.min(16,(busiest+3)/4));
                    if(name.equals("Piano")) {
                        for(int count:attacks) if(count>0 && count<Math.min(16,(busiest+3)/4)) {
                            sparseParts++;
                            if(examples.size()<8) examples.add(file.getFileName()+" ("+count+" vs "+busiest+" attacks)");
                        }
                    }
                }
            }
        }
        assertTrue("Corpus must contain importable MIDI files",imported>0);
        System.out.println("PLAYABILITY imported="+imported+" rejected="+rejected+" sparse melodic parts="+sparseParts+" examples="+examples);
    }
}
