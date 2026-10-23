package biraw.online.bSInstruments;

import java.util.*;

/** Selects a whole MIDI part; never creates, removes or retimes its notes. */
final class SongLayerAssignment {
    static int choose(Song song, Instrument instrument, Map<Integer,Integer> occupancy, int currentLayer, int songTick) {
        int best=-1, bestUsers=Integer.MAX_VALUE, bestScore=-1;
        int[] scores = candidateScores(song, instrument, songTick);
        for(int layer=0;layer<song.layerCount();layer++) {
            int score=scores[layer];
            if(score<0) continue;
            int users=occupancy.getOrDefault(layer,0);
            // Keep an exclusive matching part stable across input refreshes.
            if(layer==currentLayer && users==0) score+=1000;
            if(users<bestUsers || users==bestUsers && score>bestScore) {
                best=layer;bestUsers=users;bestScore=score;
            }
        }
        return best;
    }

    // Compare actual playable attack times, so chords and held-note continuations
    // cannot make a tiny accent part look like a full performance part.
    static int[] candidateScores(Song song, Instrument instrument, int songTick) {
        int[] scores = new int[song.layerCount()];
        int[] attacks = new int[song.layerCount()];
        int busiest = 0;
        var tuning = instrument.createSongPlaybackTuning();
        for (int layer = 0; layer < song.layerCount(); layer++) {
            scores[layer] = score(song.layer(layer), instrument, songTick, song.durationTicks());
            if (scores[layer] < 0) continue;
            Set<Integer> ticks = new HashSet<>();
            for (var event : instrument.songNotesForPlayback(song.layer(layer).events())) {
                if (event.continuesHeldFluteNote()) continue;
                var sound = instrument.getSongSoundNote(event.midiNote(), event.velocity(), event.pitchOffsetSemitones(), tuning);
                if (!sound.octaveAdjusted() || BSInstruments.shouldFoldOutOfRangeSongNotes()) ticks.add(event.tick());
            }
            attacks[layer] = ticks.size();
            busiest = Math.max(busiest, attacks[layer]);
        }
        // Keep short songs playable too. Only exclude accents when a substantially
        // fuller part exists; sharing that part is preferable to near silence.
        int minimum = Math.min(16, (busiest + 3) / 4);
        for (int layer = 0; layer < scores.length; layer++) {
            if (attacks[layer] < minimum) scores[layer] = -1;
        }
        return scores;
    }

    static int score(Song.SongLayer layer, Instrument instrument, int songTick, int duration) {
        int match=instrument.songLayerMatchScore(layer);
        if(match==0 && !instrument.canUseSongLayerAsFallback(layer)) return -1;
        var events=instrument.songNotesForPlayback(layer.events());
        if(events.isEmpty()) return -1;
        int playable=0, percussionFit=0;
        double registerFit=0;
        Set<Integer> ticks=new HashSet<>(), soon=new HashSet<>();
        var tuning=instrument.createSongPlaybackTuning();
        for(var event:events) {
            var sound=instrument.getSongSoundNote(event.midiNote(),event.velocity(),event.pitchOffsetSemitones(),tuning);
            if(sound.octaveAdjusted() && !BSInstruments.shouldFoldOutOfRangeSongNotes()) continue;
            playable++; ticks.add(event.tick());
            if(Math.floorMod(event.tick()-songTick,duration)<80) soon.add(event.tick());
            registerFit += Math.max(0, 24 - Math.abs(event.midiNote() + event.pitchOffsetSemitones()
                    - instrument.songRegisterCenter()));
            if(instrument.sname.equals("bass-drum") && event.midiNote()==54
                    || instrument.sname.equals("snare-drum") && event.midiNote()==62
                    || instrument.sname.equals("sticks") && (event.midiNote()==66 || event.midiNote()==70)) percussionFit++;
        }
        if(playable==0) return -1;
        return match + playable*200/events.size() + Math.min(80,ticks.size())
                + Math.min(40,soon.size()) + (int)Math.round(registerFit*160/(24*playable)) + percussionFit*100/playable;
    }
}
