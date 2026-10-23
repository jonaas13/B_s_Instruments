package biraw.online.bSInstruments;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import javax.sound.midi.*;
import java.io.*;
import java.lang.reflect.*;
import java.util.*;
import static org.junit.Assert.*;

public class SongPlaybackTest {
    private Field serverField;
    private Object originalServer;
    private int serverTick;
    private final RecordingInstrument instrument = new RecordingInstrument();

    @Before public void setUp() throws Exception {
        serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        originalServer = serverField.get(null);
        serverField.set(null, Proxy.newProxyInstance(Server.class.getClassLoader(), new Class<?>[]{Server.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getCurrentTick")) return serverTick;
                    throw new AssertionError(method.getName());
                }));
    }
    @After public void tearDown() throws Exception { serverField.set(null, originalServer); }

    @Test public void longMidiNoteTriggersOnceThroughoutItsDuration() throws Exception {
        Song song = heldNoteSong();
        Object participant = participant(song, 0);
        for (int tick = 0; tick < song.durationTicks(); tick++) {
            serverTick = tick;
            play(participant, tick);
            play(participant, tick); // Multiple scheduler/input calls in the same server tick.
        }
        assertEquals(List.of(0), instrument.attackTicks);
    }

    @Test public void repeatedInputDoesNotRestartAHeldNote() throws Exception {
        Song song = heldNoteSong();
        Object participant = participant(song, 0);
        Method change = participant.getClass().getDeclaredMethod("setInstrument", Instrument.class);
        change.setAccessible(true);
        for (int tick = 0; tick < song.durationTicks(); tick++) {
            serverTick = tick;
            change.invoke(participant, instrument); // Active-player input path refreshes the instrument.
            play(participant, tick);
        }
        assertEquals(List.of(0), instrument.attackTicks);
    }

    @Test public void joiningDuringAHeldNoteDoesNotReplayItsAttack() throws Exception {
        Song song = heldNoteSong();
        Object participant = participant(song, 20);
        for (int tick = 20; tick < song.durationTicks(); tick++) {
            serverTick = tick;
            play(participant, tick);
        }
        assertTrue(instrument.attackTicks.isEmpty());
    }

    @Test public void onlyTheWholeSongLoopRetriggersTheLongNote() throws Exception {
        Song song = heldNoteSong();
        Object participant = participant(song, 0);
        for (int tick = 0; tick <= song.durationTicks() * 2; tick++) {
            serverTick = tick;
            play(participant, tick % song.durationTicks());
        }
        assertEquals(List.of(0, song.durationTicks(), song.durationTicks() * 2), instrument.attackTicks);
    }

    @Test public void startupAtTheSameSongTickOnTwoServerTicksDoesNotRepeat() throws Exception {
        Object participant = participant(heldNoteSong(), 0);
        serverTick = 0; play(participant, 0);
        serverTick = 1; play(participant, 0);
        assertEquals(List.of(0), instrument.attackTicks);
    }

    @Test public void separateSourceAttacksAreStillPlayed() throws Exception {
        Song song = new Song("Repeated", List.of(new Song.SongLayer("Lead", "piano", List.of(
                new Song.SongNoteEvent(0, 66, 96), new Song.SongNoteEvent(20, 66, 96)))), 80);
        Object participant = participant(song, 0);
        for (int tick = 0; tick < 80; tick++) { serverTick = tick; play(participant, tick); }
        assertEquals(List.of(0, 20), instrument.attackTicks);
    }

    @Test public void suppliedMidiDispatchesEveryLayerAttackExactlyOnItsImportedTick() throws Exception {
        java.nio.file.Path path = java.nio.file.Path.of(System.getProperty("midi.test.file", "target/midi-audit.mid"));
        org.junit.Assume.assumeTrue("Supply Veridis Quo with -Dmidi.test.file", java.nio.file.Files.isRegularFile(path));
        Song song;
        try (var input = java.nio.file.Files.newInputStream(path)) {
            song = MidiSongImporter.importSong("Veridis Quo", input, true);
        }
        for (int layer = 0; layer < song.layerCount(); layer++) {
            instrument.attackTicks.clear();
            Object participant = participant(song, 0);
            Field field = participant.getClass().getDeclaredField("layer");
            field.setAccessible(true); field.set(participant, layer);
            for (int tick = 0; tick < song.durationTicks(); tick++) {
                serverTick = tick;
                play(participant, tick);
            }
            assertEquals(song.layer(layer).name(),
                    song.layer(layer).events().stream().map(Song.SongNoteEvent::tick).toList(), instrument.attackTicks);
        }
    }

    @Test public void joiningAfterTheBeatDoesNotReplayItOnTheNextSchedulerTick() throws Exception {
        Song song = joinTestSong();
        serverTick = 20;
        Object performance = performance(song, 0, 20);
        Object newcomer = participant(song, joinTick(performance));
        serverTick = 21;
        play(newcomer, 21);
        assertEquals("Only tick 21 is new; the existing group already played tick 20", List.of(21), instrument.attackTicks);
    }

    @Test public void joiningBeforeTheBeatStillPlaysThatBeat() throws Exception {
        Song song = joinTestSong();
        serverTick = 20;
        Object newcomer = participant(song, joinTick(performance(song, 0, 19)));
        play(newcomer, 20);
        serverTick = 21; play(newcomer, 21);
        assertEquals(List.of(20, 21), instrument.attackTicks);
    }

    @Test public void joiningAfterTheLastTickStartsCleanlyAtTheLoopBoundary() throws Exception {
        Song song = new Song("Loop", List.of(new Song.SongLayer("Lead", "piano", List.of(
                new Song.SongNoteEvent(0, 66, 96), new Song.SongNoteEvent(39, 67, 96)))), 40);
        serverTick = 39;
        Object newcomer = participant(song, joinTick(performance(song, 0, 39)));
        serverTick = 40; play(newcomer, 0);
        assertEquals(List.of(40), instrument.attackTicks);
    }

    @Test public void sparseSchedulerCallsCatchUpOnceAcrossLoopBoundary() throws Exception {
        Song song = new Song("Catch up", List.of(new Song.SongLayer("Lead", "piano", List.of(
                new Song.SongNoteEvent(0,60,96), new Song.SongNoteEvent(3,62,96),
                new Song.SongNoteEvent(8,64,96), new Song.SongNoteEvent(9,65,96)))),10);
        Object participant=participant(song,0);
        serverTick=0; play(participant,0);
        serverTick=5; play(participant,5); play(participant,5);
        serverTick=12; play(participant,2); play(participant,2);
        assertEquals(List.of(0,5,12,12,12),instrument.attackTicks);
    }

    @Test public void changingInstrumentsDoesNotReplayAlreadyDispatchedChord() throws Exception {
        Song song=new Song("Chord",List.of(new Song.SongLayer("Lead","piano",List.of(
                new Song.SongNoteEvent(0,60,96),new Song.SongNoteEvent(0,64,96),
                new Song.SongNoteEvent(0,67,96),new Song.SongNoteEvent(20,69,96)))),40);
        Object participant=participant(song,0);
        serverTick=0; play(participant,0);
        RecordingInstrument replacement=new RecordingInstrument();
        Method change=participant.getClass().getDeclaredMethod("setInstrument",Instrument.class);
        change.setAccessible(true); change.invoke(participant,replacement);
        play(participant,0);
        for(int tick=1;tick<=20;tick++) { serverTick=tick; play(participant,tick); }
        assertEquals(List.of(0,0,0),instrument.attackTicks);
        assertEquals(List.of(20),replacement.attackTicks);
    }

    @Test public void aOneTickSongPlaysOncePerServerTickEvenWithRepeatedCalls() throws Exception {
        Song song=new Song("Short",List.of(new Song.SongLayer("Lead","piano",List.of(
                new Song.SongNoteEvent(0,66,96)))),1);
        Object participant=participant(song,0);
        for(int tick=0;tick<5;tick++) { serverTick=tick; play(participant,0); play(participant,0); }
        assertEquals(List.of(0,1,2,3,4),instrument.attackTicks);
    }

    private Song joinTestSong() {
        return new Song("Join", List.of(new Song.SongLayer("Lead", "piano", List.of(
                new Song.SongNoteEvent(20, 66, 96), new Song.SongNoteEvent(21, 67, 96)))), 40);
    }
    private Object performance(Song song, int startTick, int lastRunTick) throws Exception {
        Class<?> type = Class.forName("biraw.online.bSInstruments.SongPlayer$Performance");
        Constructor<?> constructor = type.getDeclaredConstructor(Song.class, int.class);
        constructor.setAccessible(true);
        Object result = constructor.newInstance(song, startTick);
        Field field = type.getDeclaredField("lastRunTick"); field.setAccessible(true); field.set(result, lastRunTick);
        return result;
    }
    private int joinTick(Object performance) throws Exception {
        Method method = performance.getClass().getDeclaredMethod("nextSongTickForJoining");
        method.setAccessible(true);
        return (int)method.invoke(performance);
    }

    private Song heldNoteSong() throws Exception {
        Sequence sequence = new Sequence(Sequence.PPQ, 480);
        Track track = sequence.createTrack();
        track.add(new MidiEvent(new ShortMessage(ShortMessage.NOTE_ON, 0, 66, 96), 0));
        track.add(new MidiEvent(new ShortMessage(ShortMessage.CONTROL_CHANGE, 0, 64, 127), 480));
        track.add(new MidiEvent(new ShortMessage(ShortMessage.NOTE_OFF, 0, 66, 0), 7680));
        track.add(new MidiEvent(new ShortMessage(ShortMessage.CONTROL_CHANGE, 0, 64, 0), 9600));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        MidiSystem.write(sequence, 0, bytes);
        return MidiSongImporter.importSong("Held", new ByteArrayInputStream(bytes.toByteArray()), false);
    }
    private Object participant(Song song, int tick) throws Exception {
        Class<?> type = Class.forName("biraw.online.bSInstruments.SongPlayer$Participant");
        Constructor<?> constructor = type.getDeclaredConstructor(Player.class, Instrument.class, Song.class,
                int.class, int.class, boolean.class);
        constructor.setAccessible(true);
        return constructor.newInstance(null, instrument, song, 0, tick, false);
    }
    private void play(Object participant, int tick) throws Exception {
        Method method = participant.getClass().getDeclaredMethod("playDueNote", int.class);
        method.setAccessible(true);
        method.invoke(participant, tick);
    }
    private class RecordingInstrument extends Instrument {
        final List<Integer> attackTicks = new ArrayList<>();
        RecordingInstrument() { super("Piano", null, 0, null, "block.note_block.harp"); }
        @Override void playSongNotes(Player player, List<Song.SongNoteEvent> events, SongPlaybackTuning tuning) {
            for (Song.SongNoteEvent event : events) attackTicks.add(serverTick);
        }
    }
}
