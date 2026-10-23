package biraw.online.bSInstruments;

import org.junit.*;
import java.lang.reflect.Field;
import java.util.*;
import java.nio.file.*;
import java.util.zip.ZipFile;
import com.google.gson.*;
import static org.junit.Assert.*;

public class ResourcePackPitchTest {
    private Field field;
    private Object previous;
    @Before public void useMeasuredPack() throws Exception {
        field=BSInstruments.class.getDeclaredField("instrumentSampleLayout"); field.setAccessible(true);
        previous=field.get(null); field.set(null,InstrumentSampleLayout.RP_26_3);
    }
    @After public void restore() throws Exception { field.set(null,previous); }
    private static final String[][] DEFINITIONS={
            {"Piano","harp","66"},{"Harp","harp","66"},{"Bass Guitar","bass","42"},
            {"Guitar","guitar","54"},{"Flute","flute","78"},{"Bell","bell","90"},
            {"Chime","chime","90"},{"Xylophone","xylophone","90"},
            {"Iron Xylophone","iron_xylophone","66"},{"Cow Bell","cow_bell","78"},
            {"Didgeridoo","didgeridoo","42"},{"Bit","bit","66"},{"Banjo","banjo","66"},
            {"Pling","pling","66"},{"Trumpet","trumpet","66"},{"Exposed Trumpet","trumpet_exposed","66"},
            {"Weathered Trumpet","trumpet_weathered","66"},{"Oxidized Trumpet","trumpet_oxidized","66"},
            {"Bass Drum","basedrum","66"},{"Snare Drum","snare","66"},{"Sticks","click","66"}};
    private int measuredOffset(String name,int octave) {
        if(octave<=0) return octave*24;
        if(name.equals("Cow Bell")) return 0;
        return Set.of("Bass Guitar","Snare Drum","Trumpet","Exposed Trumpet","Weathered Trumpet","Oxidized Trumpet")
                .contains(name) ? octave*24 : 24;
    }
    private double actualPitch(String[] definition,Instrument.SoundNote sound) {
        String base="block.note_block."+definition[1];
        int sample=sound.sound().equals(base)||sound.sound().equals("block.note_block.hat") ? 0
                : Integer.parseInt(sound.sound().substring((base+"_").length()));
        assertTrue(sound.pitch()>=0.5 && sound.pitch()<=2);
        return Integer.parseInt(definition[2])+measuredOffset(definition[0],sample)+12*Math.log(sound.pitch())/Math.log(2);
    }
    @Test public void everyMidiNoteUsesTheActualSamplePitchForEveryInstrumentVariant() {
        for(var definition:DEFINITIONS) for(int variant=-2;variant<=2;variant++) {
            Instrument instrument=new Instrument(definition[0],null,variant,null,"block.note_block."+definition[1]);
            int center=Integer.parseInt(definition[2]);
            for(int midi=0;midi<128;midi++) for(double bend:new double[]{-0.25,0,0.25}) {
                var sound=instrument.getSongSoundNote(midi,96,bend,instrument.createSongPlaybackTuning());
                double actual=actualPitch(definition,sound), wanted=midi+variant*12+bend;
                double shift=(actual-wanted)/12;
                assertEquals(Math.rint(shift),shift,0.00001);
                if(wanted>=center-60 && wanted<=center+measuredOffset(definition[0],2)+12)
                    assertEquals(definition[0]+" variant="+variant+" MIDI="+midi,wanted,actual,0.00001);
            }
        }
    }
    @Test public void manualAndSongOctavesAgreeForTheSameIntendedPitch() {
        for(var definition:DEFINITIONS) for(int variant=-2;variant<=2;variant++) {
            Instrument instrument=new Instrument(definition[0],null,variant,null,"block.note_block."+definition[1]);
            int center=Integer.parseInt(definition[2]);
            for(int noteId=0;noteId<=24;noteId++) {
                var manual=instrument.getManualSoundNote(noteId);
                var song=instrument.getSongSoundNote(center+noteId-12,96,0,instrument.createSongPlaybackTuning());
                assertEquals(manual,song);
            }
        }
    }
    @Test public void fluteAndPianoDoNotJumpAtSampleBoundaries() {
        for(var definition:DEFINITIONS) {
            if(!Set.of("Flute","Piano").contains(definition[0])) continue;
            Instrument instrument=new Instrument(definition[0],null,0,null,"block.note_block."+definition[1]);
            int center=Integer.parseInt(definition[2]);
            for(int midi=center-59;midi<=center+36;midi++) {
                var sound=instrument.getSongSoundNote(midi,96,0,instrument.createSongPlaybackTuning());
                assertEquals(midi,actualPitch(definition,sound),0.00001);
            }
        }
    }
    @Test public void exportRendererValuesForIndependentAudioVerification() throws Exception {
        Assume.assumeNotNull(System.getProperty("instrument.pack.file"));
        JsonArray rows=new JsonArray();
        for(var definition:DEFINITIONS) {
            if(!Set.of("Piano","Flute","Bell","Bit").contains(definition[0])) continue;
            int center=Integer.parseInt(definition[2]);
            for(int variant=-2;variant<=2;variant++) {
                Instrument instrument=new Instrument(definition[0],null,variant,null,"block.note_block."+definition[1]);
                for(int midi=0;midi<128;midi++) {
                    int expected=midi+variant*12;
                    if(expected<center-60 || expected>center+36) continue;
                    var rendered=instrument.getSongSoundNote(midi,96,0,instrument.createSongPlaybackTuning());
                    JsonObject row=new JsonObject(); row.addProperty("sound",rendered.sound());
                    row.addProperty("pitch",rendered.pitch()); row.addProperty("expectedMidi",expected);
                    rows.add(row);
                }
            }
        }
        Files.writeString(Path.of("target/pack-render-audit.json"),new Gson().toJson(rows));
    }

    @Test public void suppliedPackContainsAllReferencedOctaveEventsAndAudioFiles() throws Exception {
        String pack=System.getProperty("instrument.pack.file"); Assume.assumeNotNull(pack);
        try(var zip=new ZipFile(Path.of(pack).toFile())) {
            JsonObject sounds=JsonParser.parseReader(new java.io.InputStreamReader(zip.getInputStream(
                    zip.getEntry("assets/minecraft/sounds.json")),java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            for(var definition:DEFINITIONS) for(int octave:new int[]{-2,-1,1,2}) {
                String key="block.note_block."+definition[1]+"_"+octave;
                assertTrue("Missing sound event "+key,sounds.has(key));
                for(var sound:sounds.getAsJsonObject(key).getAsJsonArray("sounds")) {
                    String name=sound.isJsonPrimitive()?sound.getAsString():sound.getAsJsonObject().get("name").getAsString();
                    assertNotNull("Missing audio "+name,zip.getEntry("assets/minecraft/sounds/"+name+".ogg"));
                }
            }
        }
    }
}
