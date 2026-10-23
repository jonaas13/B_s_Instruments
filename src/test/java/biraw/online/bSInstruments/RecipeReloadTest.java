package biraw.online.bSInstruments;

import biraw.online.bSInstruments.Obtaining.BSRecipe;
import biraw.online.bSInstruments.Obtaining.RegisterRecipes;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class RecipeReloadTest {
    private final List<NamespacedKey> removed = new ArrayList<>();
    private Field serverField;
    private Server originalServer;
    private Runnable tick;
    private boolean cancelled;
    private boolean failRemoval;
    private boolean originalRegisterSongRecipes;
    private List<Song> originalSongs;

    @Before
    public void setUp() throws Exception {
        serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        originalServer = (Server) serverField.get(null);
        originalRegisterSongRecipes = (boolean) field(BSInstruments.class, "registerSongRecipes").get(null);
        originalSongs = currentSongs();
        field(BSInstruments.class, "registerSongRecipes").set(null, false);
        BukkitTask task = proxy(BukkitTask.class, (method, args) -> {
            if (method.equals("getTaskId")) return 1;
            throw new AssertionError(method);
        });
        BukkitScheduler scheduler = proxy(BukkitScheduler.class, (method, args) -> {
            if (method.equals("runTaskTimer")) {
                assertEquals(1L, args[2]);
                assertEquals(1L, args[3]);
                tick = (Runnable) args[1];
                return task;
            }
            if (method.equals("cancelTask")) {
                cancelled = true;
                return null;
            }
            throw new AssertionError(method);
        });
        serverField.set(null, proxy(Server.class, (method, args) -> switch (method) {
            case "getScheduler" -> scheduler;
            case "isStopping" -> true;
            case "removeRecipe" -> {
                if (failRemoval) throw new IllegalStateException("Recipe failure");
                removed.add((NamespacedKey) args[0]);
                yield true;
            }
            default -> throw new AssertionError(method);
        }));
    }

    @After
    public void tearDown() throws Exception {
        BSRecipe.unregisterAll();
        definitions().clear();
        field(BSInstruments.class, "registerSongRecipes").set(null, originalRegisterSongRecipes);
        field(AllSongs.class, "allSongs").set(null, originalSongs);
        serverField.set(null, originalServer);
    }

    @Test
    public void yieldsBetweenRemovalsAndPreservesInstrumentRecipes() {
        NamespacedKey instrument = key("recipe_2");
        NamespacedKey first = key("song_recipe_3");
        NamespacedKey second = key("song_recipe_4");
        BSRecipe.track(instrument);
        BSRecipe.track(first);
        BSRecipe.track(second);
        var completion = RegisterRecipes.reloadSongRecipes();
        assertTrue(removed.isEmpty());
        assertFalse(completion.isDone());
        tick.run();
        assertEquals(List.of(first), removed);
        assertFalse(completion.isDone());
        tick.run();
        assertEquals(List.of(first, second), removed);
        assertEquals(List.of(instrument), BSRecipe.keys());
        assertTrue(completion.isDone());
        assertFalse(completion.isCompletedExceptionally());
        assertTrue(cancelled);
    }

    @Test
    public void failedRemovalStopsJobAndKeepsKeyForRetry() {
        NamespacedKey song = key("song_recipe_3");
        BSRecipe.track(song);
        failRemoval = true;
        var completion = RegisterRecipes.reloadSongRecipes();
        tick.run();
        assertTrue(completion.isCompletedExceptionally());
        assertTrue(cancelled);
        assertEquals(List.of(song), BSRecipe.keys());
    }

    @Test
    public void emptyReloadCompletesWithoutScheduling() {
        assertTrue(RegisterRecipes.reloadSongRecipes().isDone());
        assertNull(tick);
    }

    @Test
    public void unchangedLibraryDoesNotMutateOrScheduleRecipes() throws Exception {
        List<Song> songs = new ArrayList<>();
        for (int i = 0; i < 750; i++) {
            Song song = song("Song " + i);
            songs.add(song);
            remember(key("song_recipe_" + i), song);
        }
        enableSongs(songs);
        assertTrue(RegisterRecipes.reloadSongRecipes().isDone());
        assertNull(tick);
        assertTrue(removed.isEmpty());
        assertEquals(750, BSRecipe.keys().size());
    }

    @Test
    public void removingSongLeavesOtherRecipesRegistered() throws Exception {
        Song kept = song("Kept");
        NamespacedKey keptKey = key("song_recipe_1");
        NamespacedKey removedKey = key("song_recipe_2");
        remember(keptKey, kept);
        remember(removedKey, song("Removed"));
        enableSongs(List.of(kept));
        var completion = RegisterRecipes.reloadSongRecipes();
        tick.run();
        assertTrue(completion.isDone());
        assertEquals(List.of(removedKey), removed);
        assertEquals(List.of(keptKey), BSRecipe.keys());
        tick = null;
        assertTrue(RegisterRecipes.reloadSongRecipes().isDone());
        assertNull(tick);
    }

    @Test
    public void addingSongDoesNotRemoveExistingRecipes() throws Exception {
        Song kept = song("Kept");
        remember(key("song_recipe_1"), kept);
        enableSongs(List.of(song("Added before kept"), kept));
        assertFalse(RegisterRecipes.reloadSongRecipes().isDone());
        assertNotNull(tick);
        assertTrue(removed.isEmpty());
        assertEquals(1, BSRecipe.keys().size());
    }

    @Test
    public void changedSheetMusicTitleReplacesRecipe() throws Exception {
        NamespacedKey key = key("song_recipe_1");
        remember(key, song("Song"));
        enableSongs(List.of(song("SONG")));
        var completion = RegisterRecipes.reloadSongRecipes();
        tick.run();
        assertEquals(List.of(key), removed);
        assertFalse(completion.isDone());
        assertTrue(BSRecipe.keys().isEmpty());
    }

    private static Song song(String title) {
        return new Song(title, List.of(new Song.SongLayer("Piano", "piano", List.of())), 20);
    }

    private static void enableSongs(List<Song> songs) throws Exception {
        field(BSInstruments.class, "registerSongRecipes").set(null, true);
        field(AllSongs.class, "allSongs").set(null, songs);
    }

    private static void remember(NamespacedKey key, Song song) throws Exception {
        Class<?> pairType = Class.forName(RegisterRecipes.class.getName() + "$MaterialPair");
        var pairConstructor = pairType.getDeclaredConstructor(Material.class, Material.class);
        pairConstructor.setAccessible(true);
        Object pair = pairConstructor.newInstance(Material.FEATHER, Material.FEATHER);
        Class<?> definitionType = Class.forName(RegisterRecipes.class.getName() + "$SongRecipeDefinition");
        var constructor = definitionType.getDeclaredConstructor(String.class, String.class, pairType);
        constructor.setAccessible(true);
        definitions().put(key, constructor.newInstance(song.id(), song.title(), pair));
        BSRecipe.track(key);
    }

    @SuppressWarnings("unchecked")
    private static Map<NamespacedKey, Object> definitions() throws Exception {
        return (Map<NamespacedKey, Object>) field(RegisterRecipes.class, "SONG_RECIPES").get(null);
    }

    @SuppressWarnings("unchecked")
    private static List<Song> currentSongs() throws Exception {
        return (List<Song>) field(AllSongs.class, "allSongs").get(null);
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static NamespacedKey key(String key) {
        return new NamespacedKey("minearchyinstruments", key);
    }

    private interface Invocation {
        Object call(String method, Object[] args);
    }

    private static <T> T proxy(Class<T> type, Invocation invocation) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> invocation.call(method.getName(), args)));
    }
}
