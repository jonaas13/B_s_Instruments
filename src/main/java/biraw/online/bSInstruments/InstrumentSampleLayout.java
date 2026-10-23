package biraw.online.bSInstruments;

/** Actual audio pitch offsets, independent of the octave printed on an instrument item. */
enum InstrumentSampleLayout {
    STANDARD,
    RP_26_3;

    int offset(String instrument, int sampleOctave) {
        if (this == STANDARD) return sampleOctave * 12;
        if (sampleOctave <= 0) return sampleOctave * 24;
        // These two short cowbell samples retain the base pitch in rp-26.3-1.zip.
        if (instrument.equals("cow-bell")) return 0;
        return switch (instrument) {
            case "bass-guitar", "snare-drum", "trumpet", "exposed-trumpet",
                    "weathered-trumpet", "oxidized-trumpet" -> sampleOctave * 24;
            // Most _2 assets repeat the pitch of _1, rather than adding another octave.
            default -> 24;
        };
    }
}
