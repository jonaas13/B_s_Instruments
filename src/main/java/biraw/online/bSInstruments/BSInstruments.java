package biraw.online.bSInstruments;

import biraw.online.bSInstruments.Obtaining.CommandManager;
import biraw.online.bSInstruments.Obtaining.BSRecipe;
import biraw.online.bSInstruments.Obtaining.LootSpawning;
import biraw.online.bSInstruments.Obtaining.RegisterRecipes;
import io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation;
import org.bukkit.NamespacedKey;
import org.bukkit.command.PluginCommand;
import org.bukkit.event.Listener;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

public final class BSInstruments extends JavaPlugin {

    private static BSInstruments instance;
    private static NamespacedKey itemKey;

    private static int lastRecipeId = 1;
    private static int songPitchOffsetSemitones;
    private static boolean mergeOverlappingFluteNotes;
    private static boolean foldOutOfRangeSongNotes;
    private static InstrumentSampleLayout instrumentSampleLayout = InstrumentSampleLayout.STANDARD;
    private static double songHearingRadiusSquared;
    private static boolean registerSongRecipes;
    private static boolean addSongPercussion = true;
    private static ItemUseAnimation instrumentUseAnimation;
    private static int directorStartCountdownSeconds;
    private CompletableFuture<Integer> songReload;
    private final CombatBuffs combatBuffs = new CombatBuffs();

    static void recordInstrumentNote(Player player, Instrument instrument) {
        instance.combatBuffs.note(player, instrument);
    }

    public static BSInstruments getInstance() {
        return instance;
    }

    public static NamespacedKey getItemKey() {
        return itemKey;
    }

    public static int nextRecipeId() {
        return ++lastRecipeId;
    }

    public static int getSongPitchOffsetSemitones() {
        return songPitchOffsetSemitones;
    }

    static boolean shouldMergeOverlappingFluteNotes() { return mergeOverlappingFluteNotes; }

    static boolean shouldFoldOutOfRangeSongNotes() { return foldOutOfRangeSongNotes; }

    static InstrumentSampleLayout getInstrumentSampleLayout() {
        return instrumentSampleLayout;
    }

    public static double getSongHearingRadiusSquared() {
        return songHearingRadiusSquared;
    }

    public static boolean shouldAddSongPercussion() {
        return addSongPercussion;
    }

    public static boolean shouldRegisterSongRecipes() {
        return registerSongRecipes;
    }

    public static ItemUseAnimation getInstrumentUseAnimation() {
        return instrumentUseAnimation;
    }

    public static int getDirectorStartCountdownSeconds() {
        return directorStartCountdownSeconds;
    }

    @Override
    public void onEnable() {
        instance = this;
        itemKey = new NamespacedKey(this, "bsi");
        saveDefaultConfig();
        loadSettings();

        CommandManager commandManager = new CommandManager();
        PluginCommand instrumentCommand = Objects.requireNonNull(
                getCommand("instrument"),
                "instrument command is missing from plugin.yml"
        );
        instrumentCommand.setExecutor(commandManager);
        instrumentCommand.setTabCompleter(commandManager);

        AllInstruments.registerListeners(getServer().getPluginManager(), this);
        registerListeners(
                new MissingItemReplacement(),
                new LootSpawning(),
                new RegisterRecipes(),
                new PlayerStateCleanup(),
                combatBuffs,
                new SongBookMenu(),
                new DirectorMode()
        );

        getServer().getScheduler().runTaskTimer(this, combatBuffs::refresh, 10L, 10L);

        EntityMusicProvider entityMusic = new EntityMusicProvider();
        getServer().getServicesManager().register(biraw.online.bSInstruments.api.EntityMusicService.class,
                entityMusic, this, org.bukkit.plugin.ServicePriority.Normal);
        registerListeners(entityMusic);
        getLogger().info("MinearchyInstruments loaded successfully.");
    }

    @Override
    public void onDisable() {
        if (songReload != null) songReload.cancel(false);
        getServer().getServicesManager().unregisterAll(this);
        SongPlayer.stopAll();
        DirectorMode.clearAll();
        combatBuffs.clear();
        Instrument.clearAllPlayerState();
        MuteManager.clearAll();
        BSRecipe.unregisterAll();
        AllSongs.clearCache();
        lastRecipeId = 1;
        instance = null;
        itemKey = null;
    }

    public CompletableFuture<Integer> reloadSongs() {
        if (songReload != null && !songReload.isDone()) return songReload;
        // Refresh cached settings on the server thread before the background importer reads them.
        reloadConfig();
        loadSettings();
        CompletableFuture<Integer> result = new CompletableFuture<>();
        songReload = result;
        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            try {
                AllSongs.LoadedSongs loaded = AllSongs.load(this);
                if (result.isDone()) return;
                getServer().getScheduler().runTask(this, () -> {
                    if (result.isDone()) return;
                    try {
                        SongPlayer.stopAll();
                        DirectorMode.clearAll();
                        int count = AllSongs.install(loaded);
                        SongBookMenu.refreshOpenMenus();
                        RegisterRecipes.reloadSongRecipes().whenComplete((ignored, failure) -> {
                            if (failure == null) result.complete(count);
                            else result.completeExceptionally(failure);
                        });
                    } catch (RuntimeException exception) {
                        result.completeExceptionally(exception);
                    }
                });
            } catch (RuntimeException exception) {
                if (!result.isDone() && isEnabled()) {
                    getServer().getScheduler().runTask(this, () -> result.completeExceptionally(exception));
                }
            }
        });
        return result;
    }

    private void loadSettings() {
        combatBuffs.configure(getConfig());
        songPitchOffsetSemitones = getConfig().getInt("song-pitch-offset-semitones", 0);
        mergeOverlappingFluteNotes = getConfig().getBoolean("song-merge-overlapping-flute-notes", false);
        foldOutOfRangeSongNotes = "octave".equalsIgnoreCase(getConfig().getString("song-out-of-range-notes", "skip"));
        String layout = getConfig().getString("instrument-sample-layout", "rp-26.3");
        instrumentSampleLayout = "standard".equalsIgnoreCase(layout)
                ? InstrumentSampleLayout.STANDARD : InstrumentSampleLayout.RP_26_3;
        double songHearingRadiusBlocks = Math.max(1.0, getConfig().getDouble("song-hearing-radius-blocks", 48.0));
        songHearingRadiusSquared = songHearingRadiusBlocks * songHearingRadiusBlocks;
        addSongPercussion = getConfig().getBoolean("song-add-percussion", true);
        registerSongRecipes = getConfig().getBoolean("register-song-recipes", true);
        instrumentUseAnimation = parseInstrumentUseAnimation(getConfig().getString("instrument-use-animation", "TOOT_HORN"));
        directorStartCountdownSeconds = Math.max(0, getConfig().getInt("director-start-countdown-seconds", 3));
    }

    private ItemUseAnimation parseInstrumentUseAnimation(String configuredAnimation) {
        if (configuredAnimation == null || configuredAnimation.isBlank()) return ItemUseAnimation.TOOT_HORN;

        try {
            return ItemUseAnimation.valueOf(configuredAnimation.trim().toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException exception) {
            getLogger().warning("Unknown instrument-use-animation '" + configuredAnimation + "'. Falling back to TOOT_HORN.");
            return ItemUseAnimation.TOOT_HORN;
        }
    }

    private void registerListeners(Listener... listeners) {
        for (Listener listener : listeners) {
            getServer().getPluginManager().registerEvents(listener, this);
        }
    }
}
