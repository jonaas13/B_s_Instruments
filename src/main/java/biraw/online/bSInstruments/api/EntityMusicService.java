package biraw.online.bSInstruments.api;

import org.bukkit.plugin.Plugin;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Optional Bukkit service. All methods, including handles, require the server thread.
 * Performs one song pass at most; does not equip, navigate or mutate entity inventories.
 * Clients must resolve this service again after provider reload/disable.
 */
public interface EntityMusicService {
    int API_VERSION = 1;
    int apiVersion();
    List<String> songs();
    List<String> instruments();
    /** Fresh visual-only item, or null if unsupported/unknown. Never equips or transfers an item. */
    default org.bukkit.inventory.ItemStack visualItem(String instrumentId) { return null; }
    default org.bukkit.inventory.ItemStack songItem(String songId) { return null; }
    StartResult start(Request request);
    /** Explicit ensemble arrangement may assign several musicians to the same part. */
    default StartResult startEnsemble(Request request) { return start(request); }
    int stopOwned(Plugin owner);

    record Part(int layer, String instrumentId) {}
    default List<Part> arrangement(String songId) { return List.of(); }
    /** Varied, playable instruments for a requested band size, with shared parts if needed. */
    default List<Part> ensemble(String songId, int count) {
        var parts = arrangement(songId);
        if (parts.isEmpty()) return List.of();
        return java.util.stream.IntStream.range(0, Math.min(64, Math.max(0, count)))
            .mapToObj(i -> parts.get(i % parts.size())).toList();
    }
    record Performer(UUID entityId, String instrumentId, int layer) {
        public Performer(UUID entityId, String instrumentId) { this(entityId, instrumentId, -1); }
        public Performer { Objects.requireNonNull(entityId); Objects.requireNonNull(instrumentId); if(layer < -1) throw new IllegalArgumentException("Invalid layer"); }
    }
    record Request(Plugin owner, UUID occasionId, String songId, List<Performer> performers,
                   int maxTicks, double radius, float volume) {
        public Request {
            Objects.requireNonNull(owner); Objects.requireNonNull(occasionId); Objects.requireNonNull(songId);
            performers = List.copyOf(performers);
            if (performers.isEmpty() || performers.size() > 64 || maxTicks < 1 || maxTicks > 12000
                    || !Double.isFinite(radius) || radius <= 0 || radius > 128
                    || !Float.isFinite(volume) || volume <= 0 || volume > 1)
                throw new IllegalArgumentException("Invalid entity performance bounds");
        }
    }
    enum Rejection { PROVIDER_UNAVAILABLE, OWNER_DISABLED, UNKNOWN_SONG, UNKNOWN_INSTRUMENT,
        INVALID_ENTITY, DIFFERENT_WORLD, DUPLICATE_ENTITY, ENTITY_BUSY, DUPLICATE_OCCASION,
        NO_DISTINCT_LAYER, CAPACITY }
    enum EndReason { COMPLETED, STOPPED, NO_PERFORMERS, OWNER_DISABLED, PROVIDER_RESET }
    record StartResult(Handle handle, Rejection rejection) {
        public StartResult {
            if ((handle == null) == (rejection == null)) throw new IllegalArgumentException("Expected handle or rejection");
        }
        public boolean accepted() { return handle != null; }
    }
    interface Handle {
        UUID id();
        boolean active();
        /** Null while active. Retained on this handle after completion or provider shutdown. */
        EndReason endReason();
        boolean remove(UUID performerId);
        void stop();
    }
}
