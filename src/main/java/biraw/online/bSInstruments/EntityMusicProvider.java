package biraw.online.bSInstruments;

import biraw.online.bSInstruments.api.EntityMusicService;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;
import java.util.List;

final class EntityMusicProvider implements EntityMusicService, Listener {
    private final java.util.function.Function<String, Instrument> instrumentLookup;
    EntityMusicProvider() { this(AllInstruments::getInstrumentByName); }
    EntityMusicProvider(java.util.function.Function<String, Instrument> instrumentLookup) {
        this.instrumentLookup = java.util.Objects.requireNonNull(instrumentLookup);
    }
    static void requireThread() {
        if (!Bukkit.isPrimaryThread()) throw new IllegalStateException("Entity music requires the server thread");
    }
    public int apiVersion() { requireThread(); return API_VERSION; }
    private final java.util.Map<Song,List<Part>> arrangements = new java.util.WeakHashMap<>();
    public List<Part> arrangement(String songId) {
        requireThread();
        var song = AllSongs.getSongByName(songId);
        if (song == null) return List.of();
        return arrangements.computeIfAbsent(song, value -> {
            var parts = new java.util.ArrayList<Part>();
            for (int layer = 0; layer < Math.min(64, value.layerCount()); layer++) {
                var candidates = choices(value, layer);
                if (!candidates.isEmpty()) parts.add(new Part(layer, candidates.getFirst().id()));
            }
            return List.copyOf(parts);
        });
    }
    private record Choice(String id, String family, int score) {}
    private final java.util.Map<Song,java.util.Map<Integer,List<Choice>>> choices = new java.util.WeakHashMap<>();
    public List<Part> ensemble(String songId, int count) {
        requireThread();
        if (count < 1 || count > 64) throw new IllegalArgumentException("Invalid ensemble size");
        Song song = AllSongs.getSongByName(songId);
        if (song == null) return List.of();
        var base = arrangement(songId);
        if (base.isEmpty()) return List.of();
        var used = new java.util.HashMap<String,Integer>();
        var result = new java.util.ArrayList<Part>();
        for (int index = 0; index < count; index++) {
            Part part = base.get(index % base.size());
            var candidates = choices(song, part.layer());
            if (candidates.isEmpty()) { result.add(part); continue; }
            Choice selected = candidates.stream().min(java.util.Comparator
                .comparingInt((Choice choice) -> used.getOrDefault(choice.family(), 0))
                .thenComparing(java.util.Comparator.comparingInt(Choice::score).reversed())).orElseThrow();
            used.merge(selected.family(), 1, Integer::sum);
            result.add(new Part(part.layer(), selected.id()));
        }
        return List.copyOf(result);
    }
    /** Shared by arrangement and ensemble: inspect each base instrument once per song part. */
    private List<Choice> choices(Song song, int layer) {
        return choices.computeIfAbsent(song, ignored -> new java.util.HashMap<>()).computeIfAbsent(layer, ignored -> {
            var candidates = new java.util.ArrayList<Choice>();
            for (String id : instruments()) {
                Instrument instrument = instrumentLookup.apply(id);
                if (instrument == null || instrument.octave != 0) continue;
                int score = SongLayerAssignment.score(song.layer(layer), instrument, 0, song.durationTicks());
                if (score >= 0) candidates.add(new Choice(id, instrument.sname, score));
            }
            int best = candidates.stream().mapToInt(Choice::score).max().orElse(0);
            return candidates.stream().filter(choice -> choice.score() >= best - 140)
                .sorted(java.util.Comparator.comparingInt(Choice::score).reversed()).toList();
        });
    }
    public List<String> songs() { requireThread(); return List.copyOf(AllSongs.getAllSongNames()); }
    public List<String> instruments() { requireThread(); return List.copyOf(AllInstruments.getAllInstrumentNames()); }
    public org.bukkit.inventory.ItemStack visualItem(String instrumentId) {
        requireThread();
        var instrument = instrumentLookup.apply(instrumentId);
        return instrument == null ? null : instrument.getItem();
    }
    public org.bukkit.inventory.ItemStack songItem(String songId) {
        requireThread(); var song = AllSongs.getSongByName(songId);
        return song == null ? null : song.getItem();
    }
    public StartResult start(Request request) { requireThread(); return SongPlayer.startEntities(request, instrumentLookup); }
    public StartResult startEnsemble(Request request) { requireThread(); return SongPlayer.startEntities(request, instrumentLookup, true); }
    public int stopOwned(Plugin owner) { requireThread(); return SongPlayer.stopOwned(owner); }
    @EventHandler public void disabled(PluginDisableEvent event) {
        SongPlayer.stopOwned(event.getPlugin(), EndReason.OWNER_DISABLED);
    }
}
