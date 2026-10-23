package biraw.online.bSInstruments;

import org.junit.*;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import javax.sound.midi.*;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

/** Optional real-file corpus: -Dmidi.corpus.dir=/path/to/songs */
@RunWith(Parameterized.class)
public class MidiCorpusRegressionTest {
    @Parameterized.Parameters(name="{0} / {1}") public static Collection<Object[]> files() {
        return List.of(new Object[]{"ZeldasLullaby-KojiKondo.mid"}, new Object[]{"Africa-Toto.mid"}, new Object[]{"AllOfMe-JohnLegend.mid"},
                new Object[]{"ArabesqueNo1-ClaudeDebussy.mid"}, new Object[]{"BlindingLights-TheWeeknd.mid"},
                new Object[]{"BFGDivision-MickGordon.mid"}, new Object[]{"BohemianRhapsody-Queen.mid"},
                new Object[]{"BillieJean-MichaelJackson.mid"}, new Object[]{"BadApple-Touhou.mid"},
                new Object[]{"BrahmsLullaby-JohannesBrahms.mid"}, new Object[]{"CanonInD-JohannPachelbel.mid"},
                new Object[]{"HotelCalifornia-Eagles.mid"}, new Object[]{"MoonlightSonataFirstMovement-LudwigVanBeethoven.mid"},
                new Object[]{"MoonlightSonataThirdMovement-LudwigVanBeethoven.mid"},
                new Object[]{"PiratesOfTheCaribbeanMedley.mid"}, new Object[]{"SubwooferLullaby-C418.mid"}).stream()
                .flatMap(file -> Arrays.stream(InstrumentSampleLayout.values())
                        .map(layout -> new Object[]{file[0], layout})).toList();
    }
    private final String file;
    private final InstrumentSampleLayout layout;
    private InstrumentSampleLayout originalLayout;
    private java.lang.reflect.Field layoutField;
    private Sequence sequence;
    private Song song;
    public MidiCorpusRegressionTest(String file, InstrumentSampleLayout layout) { this.file = file; this.layout = layout; }
    @Before public void load() throws Exception {
        String directory = System.getProperty("midi.corpus.dir");
        Assume.assumeNotNull(directory);
        Path path = Path.of(directory, file);
        assertTrue("Missing corpus sample " + path, Files.isRegularFile(path));
        layoutField = BSInstruments.class.getDeclaredField("instrumentSampleLayout");
        layoutField.setAccessible(true);
        originalLayout = (InstrumentSampleLayout) layoutField.get(null);
        layoutField.set(null, layout);
        sequence = MidiSystem.getSequence(path.toFile());
        try (var stream = Files.newInputStream(path)) {
            song = MidiSongImporter.importSong(file, stream, false);
        }
    }
    @After public void restoreLayout() throws Exception {
        if (layoutField != null) layoutField.set(null, originalLayout);
    }
    // Independent expected offsets measured from rp-26.3-1.zip audio, not the renderer's mapping.
    private int sampleOffset(String name, int variant) {
        if (layout == InstrumentSampleLayout.STANDARD) return variant * 12;
        if (variant <= 0) return variant * 24;
        if (name.equals("cow-bell")) return 0;
        return Set.of("bass-guitar", "snare-drum", "trumpet", "exposed-trumpet",
                "weathered-trumpet", "oxidized-trumpet").contains(name) ? variant * 24 : 24;
    }

    private List<MidiEvent> timeline() {
        List<MidiEvent> timeline = new ArrayList<>();
        for (Track track : sequence.getTracks()) for (int i=0;i<track.size();i++) timeline.add(track.get(i));
        timeline.sort(Comparator.comparingLong(MidiEvent::getTick));
        return timeline;
    }
    @Test public void attacksTimingAndDynamicsMatchIndependentSourceTimeline() {
        assertEquals(Sequence.PPQ, sequence.getDivisionType(), 0);
        List<String> expected = new ArrayList<>();
        int[] volume = new int[16], expression = new int[16];
        Arrays.fill(volume,127); Arrays.fill(expression,127);
        long timeNumerator = 0;
        long previousTick = 0;
        int tempo = 500000;
        for (MidiEvent event : timeline()) {
            timeNumerator += (event.getTick()-previousTick) * tempo;
            previousTick = event.getTick();
            if (event.getMessage() instanceof MetaMessage meta && meta.getType()==0x51) {
                byte[] data=meta.getData();
                if(data.length==3) tempo=(data[0]&255)*65536+(data[1]&255)*256+(data[2]&255);
            }
            if (!(event.getMessage() instanceof ShortMessage message)) continue;
            int channel=message.getChannel(), a=message.getData1(), b=message.getData2();
            if(message.getCommand()==ShortMessage.CONTROL_CHANGE) {
                if(a==7) volume[channel]=b;
                if(a==11) expression[channel]=b;
                if(a==121) expression[channel]=127;
            }
            if(message.getCommand()!=ShortMessage.NOTE_ON || b==0 || volume[channel]==0 || expression[channel]==0) continue;
            int velocity=Math.max(1,(int)Math.round(b*(volume[channel]/127.0)*(expression[channel]/127.0)));
            int note=channel==9 ? drum(a) : a;
            expected.add(key((int)((timeNumerator + 25000L * sequence.getResolution()) / (50000L * sequence.getResolution())),note,velocity));
        }
        List<String> actual=new ArrayList<>();
        for(int layer=0;layer<song.layerCount();layer++) for(var e:song.layer(layer).events()) actual.add(key(e.tick(),e.midiNote(),e.velocity()));
        Collections.sort(expected); Collections.sort(actual);
        Map<String,Integer> delta=new TreeMap<>();
        expected.forEach(k->delta.merge(k,1,Integer::sum));
        actual.forEach(k->delta.merge(k,-1,Integer::sum));
        var differences=delta.entrySet().stream().filter(e->e.getValue()!=0).toList();
        assertTrue("Source/import differences (positive=missing): " + differences.stream().limit(12).toList()
                + " total=" + differences.size(), differences.isEmpty());
    }
    @Test public void eachAttackDispatchesOnceAndPitchFoldingIsMeasured() {
        int sourceCount=0, shifted=0, changedIntervals=0;
        for(int layer=0;layer<song.layerCount();layer++) {
            var part=song.layer(layer);
            List<Song.SongNoteEvent> dispatched=new ArrayList<>();
            for(int tick=0;tick<song.durationTicks();tick++) {
                dispatched.addAll(song.eventsBetweenTicks(layer,tick-1,tick));
                assertTrue(song.eventsBetweenTicks(layer,tick,tick).isEmpty());
            }
            assertEquals(part.events(),dispatched);
            if(part.preferredInstrumentName().equals("percussion")) continue;
            int center=switch(part.preferredInstrumentName()) {
                case "bass-guitar","didgeridoo" -> 42;
                case "guitar" ->54;
                case "flute","cow-bell" ->78;
                case "bell","chime","xylophone" ->90;
                default ->66;
            };
            Instrument instrument=new Instrument(part.preferredInstrumentName(),null,0,null,"audit.sample");
            if (file.startsWith("Zeldas")) System.out.println("ZELDA part="+part.name()+" instrument="+part.preferredInstrumentName()+" min="+part.events().stream().mapToInt(Song.SongNoteEvent::midiNote).min().orElse(0)+" max="+part.events().stream().mapToInt(Song.SongNoteEvent::midiNote).max().orElse(0));
            Double previousShift=null;
            for(var event:part.events()) {
                var rendered=instrument.getSongSoundNote(event.midiNote(),event.velocity(),event.pitchOffsetSemitones(),instrument.createSongPlaybackTuning());
                int octave=rendered.sound().equals("audit.sample") ? 0 : Integer.parseInt(rendered.sound().substring("audit.sample_".length()));
                double actual=center+sampleOffset(part.preferredInstrumentName(),octave)+12*Math.log(rendered.pitch())/Math.log(2);
                double requested=event.midiNote()+event.pitchOffsetSemitones();
                double shift=Math.rint((actual-requested)/12);
                assertEquals(shift,(actual-requested)/12,0.00001);
                assertTrue(rendered.pitch()>=0.5 && rendered.pitch()<=2);
                if(requested>=center+sampleOffset(part.preferredInstrumentName(),-2)-12 && requested<=center+sampleOffset(part.preferredInstrumentName(),2)+12) assertEquals(requested,actual,0.00001);
                if(file.startsWith("Zeldas")) assertEquals("Zelda must preserve every original pitch",requested,actual,0.00001);
                if(shift!=0) shifted++;
                if(previousShift!=null && shift!=previousShift) changedIntervals++;
                previousShift=shift; sourceCount++;
            }
        }
        System.out.printf(Locale.ROOT,"CORPUS %s / %s tracks=%d layers=%d attacks=%d melodic=%d octaveShifted=%d shiftChanges=%d%n",file,layout,sequence.getTracks().length,song.layerCount(),song.totalEventCount(),sourceCount,shifted,changedIntervals);
    }
    @Test public void everyOctaveVariantPreservesAllPitchesThatItsSamplesCanReach() {
        for (int layer=0;layer<song.layerCount();layer++) {
            var part=song.layer(layer);
            if(part.preferredInstrumentName().equals("percussion")) continue;
            int center=switch(part.preferredInstrumentName()) {
                case "bass-guitar","didgeridoo" ->42; case "guitar" ->54;
                case "flute","cow-bell" ->78; case "bell","chime","xylophone" ->90;
                default ->66;
            };
            for(int variant=-2;variant<=2;variant++) {
                Instrument instrument=new Instrument(part.preferredInstrumentName(),null,variant,null,"audit.sample");
                var tuning=instrument.createSongPlaybackTuning();
                for(var event:part.events()) {
                    var sound=instrument.getSongSoundNote(event.midiNote(),event.velocity(),event.pitchOffsetSemitones(),tuning);
                    int sample=sound.sound().equals("audit.sample") ? 0 : Integer.parseInt(sound.sound().substring("audit.sample_".length()));
                    assertTrue(sound.pitch()>=0.5 && sound.pitch()<=2);
                    double actual=center+sampleOffset(part.preferredInstrumentName(),sample)+12*Math.log(sound.pitch())/Math.log(2);
                    double expected=event.midiNote()+variant*12+event.pitchOffsetSemitones();
                    if(expected>=center+sampleOffset(part.preferredInstrumentName(),-2)-12 && expected<=center+sampleOffset(part.preferredInstrumentName(),2)+12) assertEquals(expected,actual,0.00001);
                    else assertEquals(Math.rint((actual-expected)/12),(actual-expected)/12,0.00001);
                    assertEquals(3f*event.velocity()/96f,sound.volume(),0.00001);
                }
            }
        }
    }

    @Test public void mixedEnsemblesCoverUnusedPlayablePartsBeforeSharing() {
        for (int variant : new int[]{-2,-1,0,1,2}) {
        Map<Integer,Integer> occupancy=new HashMap<>();
        String[][] players={{"Piano","harp"},{"Flute","flute"},{"Bass Guitar","bass"},
                {"Guitar","guitar"},{"Sticks","click"},{"Snare Drum","snare"},
                {"Bass Drum","basedrum"},{"Trumpet","trumpet"},{"Piano","harp"},{"Flute","flute"}};
        for(var player:players) {
            Instrument instrument=new Instrument(player[0],null,variant,null,"block.note_block."+player[1]);
            int choice=SongLayerAssignment.choose(song,instrument,occupancy,-1,0);
            boolean unusedPlayable=false;
            int[] candidates=SongLayerAssignment.candidateScores(song,instrument,0);
            for(int layer=0;layer<song.layerCount();layer++) {
                if(!occupancy.containsKey(layer) && candidates[layer]>=0)
                    unusedPlayable=true;
            }
            if(unusedPlayable) {
                assertTrue(player[0]+" should have an unused playable part",choice>=0);
                assertFalse(player[0]+" must not duplicate while a suitable part is free",occupancy.containsKey(choice));
            }
            if(choice>=0) {
                assertFalse(instrument.songSoundsForPlayback(song.layer(choice).events(),instrument.createSongPlaybackTuning()).isEmpty());
                occupancy.merge(choice,1,Integer::sum);
            }
        }
        }
    }

    @Test public void addedPercussionKeepsEveryOriginalPartAndUsesOnlySourceAttackTimes() throws Exception {
        Song withRhythm;
        try (var input = Files.newInputStream(Path.of(System.getProperty("midi.corpus.dir"), file))) {
            withRhythm = MidiSongImporter.importSong(file, input, true);
        }
        assertTrue(withRhythm.layerCount() >= song.layerCount());
        Set<Integer> attackTicks = new HashSet<>();
        boolean hasDrums = false;
        for (int layer=0;layer<song.layerCount();layer++) {
            var original = song.layer(layer);
            assertEquals(original.preferredInstrumentName(), withRhythm.layer(layer).preferredInstrumentName());
            assertEquals(original.events(), withRhythm.layer(layer).events());
            hasDrums |= original.preferredInstrumentName().equals("percussion");
            original.events().forEach(e->attackTicks.add(e.tick()));
        }
        if (hasDrums) assertEquals(song.layerCount(),withRhythm.layerCount());
        for (int layer=song.layerCount();layer<withRhythm.layerCount();layer++) {
            var added=withRhythm.layer(layer);
            assertEquals("percussion",added.preferredInstrumentName());
            int previous=-2;
            for (var e:added.events()) {
                assertTrue(attackTicks.contains(e.tick()));
                assertTrue(e.tick()-previous>=2);
                previous=e.tick();
            }
        }
    }

    private static String key(int tick,int note,int velocity) { return tick+":"+note+":"+velocity; }
    private static int drum(int note) {
        return switch(note) {
            case 35,36 ->54; case 38,40 ->62;
            case 42,44,46,49,51,52,55,57,59 ->70;
            case 41,43,45,47,48,50 ->58;
            default ->66;
        };
    }
}
