package biraw.online.bSInstruments;

import io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation;
import org.bukkit.Server;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.lang.reflect.*;
import java.nio.file.Files;
import java.util.*;
import static org.junit.Assert.*;

public class ConfigReloadTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private final Map<Field, Object> settings = new HashMap<>();
    private int jobs;
    @Before public void snapshot() throws Exception {
        for (String name : List.of("songPitchOffsetSemitones", "songHearingRadiusSquared", "registerSongRecipes",
                "addSongPercussion", "instrumentUseAnimation", "directorStartCountdownSeconds", "instrumentSampleLayout", "mergeOverlappingFluteNotes", "foldOutOfRangeSongNotes")) {
            Field field = field(BSInstruments.class, name);
            settings.put(field, field.get(null));
        }
        field(BSInstruments.class, "songPitchOffsetSemitones").set(null, 0);
    }
    @After public void restore() throws Exception {
        for (var entry : settings.entrySet()) entry.getKey().set(null, entry.getValue());
    }

    @Test public void reloadReadsDiskAndAppliesSettingsBeforeSchedulingTheImport() throws Exception {
        var file = temporary.newFile("config.yml").toPath();
        Files.writeString(file, "song-pitch-offset-semitones: 0\n");
        BSInstruments plugin = plugin(file.toFile());
        CombatBuffs buffs = new CombatBuffs();
        field(BSInstruments.class, "combatBuffs").set(plugin, buffs);
        assertEquals(0, plugin.getConfig().getInt("song-pitch-offset-semitones")); // Cache the old disk config.
        Files.writeString(file, """
                song-pitch-offset-semitones: 3
                song-hearing-radius-blocks: 24
                song-add-percussion: false
                register-song-recipes: false
                instrument-use-animation: BOW
                director-start-countdown-seconds: 7
                combat-buffs:
                  radius-blocks: 8
                """);
        var first = plugin.reloadSongs();
        int appliedPitch = BSInstruments.getSongPitchOffsetSemitones();
        assertEquals(3, appliedPitch);
        assertFalse(buffs.reaches(100, true));
        assertFalse(BSInstruments.shouldMergeOverlappingFluteNotes());
        assertFalse(BSInstruments.shouldFoldOutOfRangeSongNotes());
        assertEquals(InstrumentSampleLayout.RP_26_3, BSInstruments.getInstrumentSampleLayout());
        assertEquals(576, BSInstruments.getSongHearingRadiusSquared(), 0.0);
        assertFalse(BSInstruments.shouldAddSongPercussion());
        assertFalse(BSInstruments.shouldRegisterSongRecipes());
        assertEquals(ItemUseAnimation.BOW, BSInstruments.getInstrumentUseAnimation());
        assertEquals(7, BSInstruments.getDirectorStartCountdownSeconds());
        assertEquals(1, jobs);
        assertSame(first, plugin.reloadSongs());
        assertEquals(1, jobs);
        first.complete(0);
        Files.writeString(file, "song-pitch-offset-semitones: -1\nsong-add-percussion: true\ninstrument-sample-layout: standard\nsong-merge-overlapping-flute-notes: true\nsong-out-of-range-notes: octave\n");
        plugin.reloadSongs();
        assertEquals(-1, BSInstruments.getSongPitchOffsetSemitones());
        assertEquals(InstrumentSampleLayout.STANDARD, BSInstruments.getInstrumentSampleLayout());
        assertTrue(BSInstruments.shouldAddSongPercussion());
        assertEquals(2, jobs);
        assertTrue(buffs.reaches(100, true));
        assertTrue(BSInstruments.shouldMergeOverlappingFluteNotes());
        assertTrue(BSInstruments.shouldFoldOutOfRangeSongNotes());
    }

    private BSInstruments plugin(java.io.File config) throws Exception {
        // Bypass the server-owned plugin constructor; exercise real reloadConfig against a temporary YAML file.
        Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
        Object unsafe = field(unsafeType, "theUnsafe").get(null);
        BSInstruments plugin = (BSInstruments)unsafeType.getMethod("allocateInstance", Class.class).invoke(unsafe, BSInstruments.class);
        field(JavaPlugin.class, "configFile").set(plugin, config);
        field(JavaPlugin.class, "classLoader").set(plugin, BSInstruments.class.getClassLoader());
        BukkitTask task = proxy(BukkitTask.class, (p, m, a) -> null);
        BukkitScheduler scheduler = proxy(BukkitScheduler.class, (p, m, a) -> {
            if (m.getName().equals("runTaskAsynchronously")) { jobs++; return task; }
            throw new AssertionError(m.getName());
        });
        field(JavaPlugin.class, "server").set(plugin, proxy(Server.class, (p, m, a) -> {
            if (m.getName().equals("getScheduler")) return scheduler;
            throw new AssertionError(m.getName());
        }));
        return plugin;
    }
    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name); field.setAccessible(true); return field;
    }
    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
