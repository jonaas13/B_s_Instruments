package biraw.online.bSInstruments;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.LivingEntity;
import org.bukkit.plugin.Plugin;
import biraw.online.bSInstruments.api.EntityMusicService;
import static biraw.online.bSInstruments.api.EntityMusicService.*;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class SongPlayer {
    private static final double SYNC_RADIUS_BLOCKS = 24.0;
    private static final double SYNC_RADIUS_SQUARED = SYNC_RADIUS_BLOCKS * SYNC_RADIUS_BLOCKS;
    private static final Set<Performance> ACTIVE_PERFORMANCES = new HashSet<>();
    private static final Map<UUID, Participant> ACTIVE_PLAYERS = new HashMap<>();
    private static final Map<UUID, Participant> ACTIVE_ENTITIES = new HashMap<>();

    static StartResult startEntities(Request request, java.util.function.Function<String, Instrument> instrumentLookup) {
        EntityMusicProvider.requireThread();
        if (BSInstruments.getInstance() == null || !BSInstruments.getInstance().isEnabled()) return rejected(Rejection.PROVIDER_UNAVAILABLE);
        if (!request.owner().isEnabled()) return rejected(Rejection.OWNER_DISABLED);
        if (ACTIVE_PERFORMANCES.stream().anyMatch(p -> p.owner == request.owner() && request.occasionId().equals(p.occasionId)))
            return rejected(Rejection.DUPLICATE_OCCASION);
        if (ACTIVE_PERFORMANCES.stream().filter(p -> p.owner != null).count() >= 64) return rejected(Rejection.CAPACITY);
        Song song = AllSongs.getSongByName(request.songId());
        if (song == null) return rejected(Rejection.UNKNOWN_SONG);
        Map<LivingEntity, Instrument> actors = new java.util.LinkedHashMap<>();
        Set<UUID> seen = new HashSet<>();
        UUID world = null;
        for (Performer performer : request.performers()) {
            if (!seen.add(performer.entityId())) return rejected(Rejection.DUPLICATE_ENTITY);
            if (ACTIVE_ENTITIES.containsKey(performer.entityId())) return rejected(Rejection.ENTITY_BUSY);
            var raw = Bukkit.getEntity(performer.entityId());
            if (!(raw instanceof LivingEntity entity) || raw instanceof Player || !entity.isValid() || entity.isDead())
                return rejected(Rejection.INVALID_ENTITY);
            if (world != null && !world.equals(entity.getWorld().getUID())) return rejected(Rejection.DIFFERENT_WORLD);
            world = entity.getWorld().getUID();
            Instrument instrument = instrumentLookup.apply(performer.instrumentId());
            if (instrument == null) return rejected(Rejection.UNKNOWN_INSTRUMENT);
            actors.put(entity, instrument);
        }
        Performance performance = new Performance(song, Bukkit.getCurrentTick() + 1);
        performance.owner = request.owner();
        performance.occasionId = request.occasionId();
        performance.maxTicks = Math.min(request.maxTicks(), song.durationTicks());
        performance.radius = request.radius();
        performance.volume = request.volume();
        for (var entry : actors.entrySet()) {
            int layer = performance.nextAvailableLayer(entry.getKey().getUniqueId(), entry.getValue());
            if (layer < 0 || !performance.isLayerAvailable(layer)) return rejected(Rejection.NO_DISTINCT_LAYER);
            performance.add(new Participant(entry.getKey(), entry.getValue(), song, layer));
        }
        performance.setTask(Bukkit.getScheduler().runTaskTimer(BSInstruments.getInstance(), performance, 0L, 1L));
        ACTIVE_PERFORMANCES.add(performance);
        performance.participants.values().forEach(p -> ACTIVE_ENTITIES.put(p.playerId(), p));
        return new StartResult(performance, null);
    }

    private static StartResult rejected(Rejection reason) { return new StartResult(null, reason); }

    static int stopOwned(Plugin owner) {
        return stopOwned(owner, EndReason.STOPPED);
    }

    static int stopOwned(Plugin owner, EndReason reason) {
        EntityMusicProvider.requireThread();
        java.util.Objects.requireNonNull(owner);
        int stopped = 0;
        for (Performance p : List.copyOf(ACTIVE_PERFORMANCES)) {
            if (p.owner == owner) { p.finish(reason); stopped++; }
        }
        return stopped;
    }

    public static boolean tryStart(Player player, Instrument instrument) {
        Song song = AllSongs.getSongFromItem(player.getInventory().getItemInMainHand());
        if (song == null) return false;
        if (DirectorMode.tryStartDirectorSession(player, instrument, song)) return true;

        return tryStart(player, instrument, song);
    }

    static boolean tryJoinDirectorPerformance(Player player, Instrument instrument, Song song, Player director) {
        if (song == null || director == null) return false;

        Participant directorParticipant = ACTIVE_PLAYERS.get(director.getUniqueId());
        if (directorParticipant == null || directorParticipant.song() != song) return false;

        return tryStart(player, instrument, song, false, false, directorParticipant.performance());
    }

    static boolean startDirectorPerformance(Player director, Instrument directorInstrument, Song song, Map<Player, Instrument> invitedPlayers) {
        if (song == null || directorInstrument == null) return false;

        if (!tryStart(director, directorInstrument, song)) return false;

        for (Map.Entry<Player, Instrument> entry : invitedPlayers.entrySet()) {
            Player invitedPlayer = entry.getKey();
            Instrument invitedInstrument = entry.getValue();
            if (invitedPlayer == null || invitedInstrument == null) continue;
            if (!invitedPlayer.isOnline()) continue;

            tryJoinDirectorPerformance(invitedPlayer, invitedInstrument, song, director);
        }
        return true;
    }

    private static boolean tryStart(Player player, Instrument instrument, Song song) {
        return tryStart(player, instrument, song, true, true, null);
    }

    private static boolean tryStart(Player player, Instrument instrument, Song song, boolean requiresSheetMusic, boolean createIfMissing, Performance forcedPerformance) {
        UUID playerId = player.getUniqueId();
        Participant activeParticipant = ACTIVE_PLAYERS.get(playerId);
        if (activeParticipant != null) {
            // A director invite selects a specific clock, even if this player already plays the same song.
            if ((forcedPerformance == null || activeParticipant.performance() == forcedPerformance)
                    && activeParticipant.isValid() && activeParticipant.song() == song) {
                activeParticipant.setInstrument(instrument);
                return true;
            }

            activeParticipant.performance().remove(activeParticipant);
        }

        Performance performance = forcedPerformance != null ? forcedPerformance : findNearbyPerformance(player, song);
        if (performance == null && !createIfMissing) return false;
        if (performance == null) {
            performance = new Performance(song, Bukkit.getCurrentTick() + 1);
            ACTIVE_PERFORMANCES.add(performance);
            performance.setTask(Bukkit.getScheduler().runTaskTimer(BSInstruments.getInstance(), performance, 0L, 1L));
        }

        int layer = performance.nextAvailableLayer(player, instrument);
        Participant participant = new Participant(player, instrument, song, layer, performance.nextSongTickForJoining(), requiresSheetMusic);
        performance.add(participant);
        ACTIVE_PLAYERS.put(playerId, participant);

        player.sendActionBar(songLayerActionBar(song, layer));
        return true;
    }

    public static boolean stop(Player player) {
        Participant participant = ACTIVE_PLAYERS.remove(player.getUniqueId());
        if (participant == null) return false;

        participant.performance().remove(participant);
        return true;
    }

    public static int stopNearbyPerformance(Player player, Song song) {
        Performance performance = null;
        Participant activeParticipant = ACTIVE_PLAYERS.get(player.getUniqueId());
        if (activeParticipant != null && activeParticipant.song() == song) {
            performance = activeParticipant.performance();
        }

        if (performance == null) {
            performance = findNearbyPerformance(player, song);
        }
        if (performance == null) return 0;

        return performance.stopParticipants();
    }

    public static boolean isActive(Player player) {
        return ACTIVE_PLAYERS.containsKey(player.getUniqueId());
    }

    public static void stopAll() {
        for (Performance performance : List.copyOf(ACTIVE_PERFORMANCES)) {
            performance.finish(EndReason.PROVIDER_RESET);
        }
        ACTIVE_PERFORMANCES.clear();
        ACTIVE_PLAYERS.clear();
        ACTIVE_ENTITIES.clear();
    }

    private static Performance findNearbyPerformance(Player player, Song song) {
        Performance nearest = null;
        double nearestDistanceSquared = Double.MAX_VALUE;
        for (Performance performance : ACTIVE_PERFORMANCES) {
            if (!performance.isJoinableBy(player, song)) continue;

            double distanceSquared = performance.nearestDistanceSquared(player);
            if (distanceSquared < nearestDistanceSquared) {
                nearestDistanceSquared = distanceSquared;
                nearest = performance;
            }
        }
        return nearest;
    }

    private static class Performance implements Runnable, EntityMusicService.Handle {
        private final UUID id = UUID.randomUUID();
        private Plugin owner;
        private UUID occasionId;
        private int maxTicks;
        private double radius;
        private float volume;
        private EndReason ended;
        public UUID id() { EntityMusicProvider.requireThread(); return id; }
        public boolean active() { EntityMusicProvider.requireThread(); return ended == null; }
        public EndReason endReason() { EntityMusicProvider.requireThread(); return ended; }
        public void stop() { EntityMusicProvider.requireThread(); finish(EndReason.STOPPED); }
        public boolean remove(UUID performerId) {
            EntityMusicProvider.requireThread();
            Participant p = participants.get(performerId);
            if (p == null) return false;
            remove(p); return true;
        }
        private final Song song;
        private final int startTick;
        private final Map<UUID, Participant> participants = new HashMap<>();
        private final Map<UUID, Integer> rememberedLayers = new HashMap<>();
        private BukkitTask task;
        private int lastRunTick = Integer.MIN_VALUE;

        private Performance(Song song, int startTick) {
            this.song = song;
            this.startTick = startTick;
        }

        private void setTask(BukkitTask task) {
            this.task = task;
        }

        @Override
        public void run() {
            if (ended != null) return;
            if (owner != null) {
                if (!owner.isEnabled()) { finish(EndReason.OWNER_DISABLED); return; }
                int elapsed = Bukkit.getCurrentTick() - startTick;
                if (elapsed < 0) return;
                if (elapsed >= maxTicks) { finish(EndReason.COMPLETED); return; }
            }
            if (song.durationTicks() <= 0) {
                finish();
                return;
            }

            lastRunTick = Bukkit.getCurrentTick();
            int songTick = currentSongTick();
            for (Participant participant : List.copyOf(participants.values())) {
                if (!participant.isValid()) {
                    remove(participant);
                    continue;
                }

                participant.playDueNote(songTick);
            }

            if (participants.isEmpty()) finish();
        }

        private int currentSongTick() {
            int elapsedTicks = Bukkit.getCurrentTick() - startTick;
            if (elapsedTicks <= 0) return 0;
            return elapsedTicks % song.durationTicks();
        }

        private void add(Participant participant) {
            participant.setPerformance(this);
            participants.put(participant.playerId(), participant);
        }

        private int nextSongTickForJoining() {
            int songTick = currentSongTick();
            // Join the scheduler's next unplayed tick. Never replay a beat after the group has sent it.
            // Returning durationTicks at the end of a loop intentionally initializes the cursor to its last tick.
            return lastRunTick == Bukkit.getCurrentTick() ? songTick + 1 : songTick;
        }

        private void remove(Participant participant) {
            participants.remove(participant.playerId());
            rememberedLayers.put(participant.playerId(), participant.layer());
            ACTIVE_PLAYERS.remove(participant.playerId(), participant);
            ACTIVE_ENTITIES.remove(participant.playerId(), participant);
            // Fill newly freed parts only from players who are currently duplicating
            // another part; leave exclusive assignments and their rests untouched.
            for (Participant remaining : List.copyOf(participants.values())) {
                boolean shared = participants.values().stream().anyMatch(other -> other != remaining
                        && remaining.layer() >= 0 && other.layer() == remaining.layer());
                if (shared) remaining.reassignLayerForInstrument();
            }
            if (participants.isEmpty()) finish();
        }

        private int nextAvailableLayer(Player player, Instrument instrument) {
            return nextAvailableLayer(player.getUniqueId(), instrument);
        }

        private int nextAvailableLayer(UUID playerId, Instrument instrument) {
            Integer rememberedLayer = rememberedLayers.get(playerId);
            if (rememberedLayer != null && rememberedLayer >= 0
                    && isLayerAvailable(rememberedLayer)
                    && instrument.matchesSongLayer(song.layer(rememberedLayer))) {
                return bestLayerFor(instrument, rememberedLayer, null);
            }

            int chosen = bestLayerFor(instrument, -1, null);
            // Let an arriving specialist take its part if the current fallback player
            // can move to an unused playable part. Never displace an equally good match.
            int chosenMatch = chosen < 0 ? -1 : instrument.songLayerMatchScore(song.layer(chosen));
            int[] candidateScores = SongLayerAssignment.candidateScores(song, instrument, currentSongTick());
            for (int layer = 0; layer < song.layerCount(); layer++) {
                int match = instrument.songLayerMatchScore(song.layer(layer));
                if (match <= chosenMatch || candidateScores[layer] < 0) continue;
                Participant owner = null;
                int users = 0;
                Map<Integer,Integer> occupancy = new HashMap<>();
                for (Participant participant : participants.values()) {
                    occupancy.merge(participant.layer(), 1, Integer::sum);
                    if (participant.layer() == layer) { owner = participant; users++; }
                }
                if (users != 1 || owner == null || owner.instrument.songLayerMatchScore(song.layer(layer)) >= match) continue;
                occupancy.put(layer, Integer.MAX_VALUE);
                int alternative = SongLayerAssignment.choose(song, owner.instrument, occupancy, -1, currentSongTick());
                if (alternative < 0 || occupancy.getOrDefault(alternative, 0) != 0) continue;
                // Both players retain the existing performance clock and note cursors.
                owner.assignLayer(alternative);
                return layer;
            }
            return chosen;
        }

        private boolean isLayerAvailable(int layer) {
            for (Participant participant : participants.values()) {
                if (participant.layer() == layer) return false;
            }
            return true;
        }

        private int bestLayerFor(Instrument instrument, int currentLayer, UUID currentPlayerId) {
            Map<Integer,Integer> occupancy = new HashMap<>();
            for (Participant participant : participants.values()) {
                if (participant.playerId().equals(currentPlayerId) || participant.layer() < 0) continue;
                occupancy.merge(participant.layer(), 1, Integer::sum);
            }
            return SongLayerAssignment.choose(song, instrument, occupancy, currentLayer, currentSongTick());
        }

        private boolean isJoinableBy(Player joiningPlayer, Song joiningSong) {
            return owner == null && song == joiningSong
                    && !participants.isEmpty()
                    && nearestDistanceSquared(joiningPlayer) <= SYNC_RADIUS_SQUARED;
        }

        private double nearestDistanceSquared(Player player) {
            double nearestDistanceSquared = Double.MAX_VALUE;
            for (Participant participant : participants.values()) {
                if (!participant.player().isOnline()) continue;
                if (!participant.player().getWorld().equals(player.getWorld())) continue;

                Location participantLocation = participant.player().getLocation();
                double distanceSquared = participantLocation.distanceSquared(player.getLocation());
                if (distanceSquared < nearestDistanceSquared) nearestDistanceSquared = distanceSquared;
            }
            return nearestDistanceSquared;
        }

        private void finish() { finish(EndReason.NO_PERFORMERS); }

        private void finish(EndReason reason) {
            if (ended != null) return;
            ended = reason;
            for (Participant participant : List.copyOf(participants.values())) {
                ACTIVE_PLAYERS.remove(participant.playerId(), participant);
                ACTIVE_ENTITIES.remove(participant.playerId(), participant);
            }
            participants.clear();
            ACTIVE_PERFORMANCES.remove(this);
            cancel();
        }

        private void cancel() {
            if (task != null) task.cancel();
        }

        private int stopParticipants() {
            int stopped = participants.size();
            for (Participant participant : List.copyOf(participants.values())) {
                ACTIVE_PLAYERS.remove(participant.playerId(), participant);
                ACTIVE_ENTITIES.remove(participant.playerId(), participant);
            }
            participants.clear();
            finish();
            return stopped;
        }
    }

    private static class Participant {
        private final Player player;
        private final LivingEntity entity;
        private final UUID initialWorld;
        private Instrument instrument;
        private final Song song;
        private int layer;
        private Instrument.SongPlaybackTuning tuning;
        private Performance performance;
        private int lastSongTick = -1;
        private int lastPlaybackServerTick = Integer.MIN_VALUE;
        private final boolean requiresSheetMusic;

        private Participant(Player player, Instrument instrument, Song song, int layer, int songTick, boolean requiresSheetMusic) {
            this.player = player;
            this.entity = player;
            this.initialWorld = null;
            this.instrument = instrument;
            this.song = song;
            this.layer = layer;
            this.tuning = instrument.createSongPlaybackTuning();
            this.lastSongTick = songTick - 1;
            this.requiresSheetMusic = requiresSheetMusic;
        }

        private Participant(LivingEntity entity, Instrument instrument, Song song, int layer) {
            this.player = null;
            this.entity = entity;
            this.initialWorld = entity.getWorld().getUID();
            this.instrument = instrument;
            this.song = song;
            this.layer = layer;
            this.tuning = instrument.createSongPlaybackTuning();
            this.requiresSheetMusic = false;
        }

        private UUID playerId() {
            return entity.getUniqueId();
        }

        private Player player() {
            return player;
        }

        private int layer() {
            return layer;
        }

        private Song song() {
            return song;
        }

        private void setInstrument(Instrument instrument) {
            if (this.instrument == instrument) return;
            this.instrument = instrument;
            this.tuning = instrument.createSongPlaybackTuning();
            reassignLayerForInstrument(true);
        }

        private Performance performance() {
            return performance;
        }

        private void setPerformance(Performance performance) {
            this.performance = performance;
        }

        private void reassignLayerForInstrument() {
            reassignLayerForInstrument(false);
        }

        private void reassignLayerForInstrument(boolean changedInstrument) {
            if (performance == null) return;

            int nextLayer = performance.bestLayerFor(instrument, changedInstrument ? -1 : layer, playerId());
            if (nextLayer == layer) return;

            assignLayer(nextLayer);
        }

        private void assignLayer(int nextLayer) {
            layer = nextLayer;
            tuning = instrument.createSongPlaybackTuning();
            if (player != null) player.sendActionBar(songLayerActionBar(song, layer));
        }

        private boolean isValid() {
            if (player == null) return entity.isValid() && !entity.isDead()
                    && entity.getWorld().getUID().equals(initialWorld);
            if (!player.isOnline()) return false;

            Instrument currentInstrument = AllInstruments.getInstrumentFromItem(player.getInventory().getItemInOffHand());
            if (currentInstrument != null && currentInstrument != instrument) setInstrument(currentInstrument);

            return currentInstrument != null
                    && (!requiresSheetMusic || AllSongs.isSameSong(player.getInventory().getItemInMainHand(), song));
        }

        private void playDueNote(int songTick) {
            int serverTick = Bukkit.getCurrentTick();
            if (lastPlaybackServerTick == serverTick) return;
            lastPlaybackServerTick = serverTick;
            int previousSongTick = lastSongTick;
            lastSongTick = songTick;

            if (layer < 0) return;
            List<Song.SongNoteEvent> notes = song.durationTicks() == 1 ? song.eventsAtTick(layer, 0)
                    : song.eventsBetweenTicks(layer, previousSongTick, songTick);
            if (initialWorld == null) instrument.playSongNotes(player, notes, tuning);
            else instrument.playEntitySongNotes(entity.getLocation(), notes, tuning, performance.radius, performance.volume);
        }
    }

    private static Component songLayerActionBar(Song song, int layer) {
        return Component.text("♪ " + song.title() + " · Layer " + (layer + 1) + " ♪", NamedTextColor.LIGHT_PURPLE);
    }
}
