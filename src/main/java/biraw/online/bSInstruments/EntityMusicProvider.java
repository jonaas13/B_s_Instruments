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
    public List<String> songs() { requireThread(); return List.copyOf(AllSongs.getAllSongNames()); }
    public List<String> instruments() { requireThread(); return List.copyOf(AllInstruments.getAllInstrumentNames()); }
    public org.bukkit.inventory.ItemStack visualItem(String instrumentId) {
        requireThread();
        var instrument = instrumentLookup.apply(instrumentId);
        return instrument == null ? null : instrument.getItem();
    }
    public StartResult start(Request request) { requireThread(); return SongPlayer.startEntities(request, instrumentLookup); }
    public int stopOwned(Plugin owner) { requireThread(); return SongPlayer.stopOwned(owner); }
    @EventHandler public void disabled(PluginDisableEvent event) {
        SongPlayer.stopOwned(event.getPlugin(), EndReason.OWNER_DISABLED);
    }
}
