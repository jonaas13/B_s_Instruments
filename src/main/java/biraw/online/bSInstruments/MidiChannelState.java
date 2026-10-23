package biraw.online.bSInstruments;

import javax.sound.midi.ShortMessage;

/** Channel controls are sampled at note-on; updating a held sample would retrigger its attack. */
final class MidiChannelState {
    int program;
    // Preserve historical loudness for files without an explicit volume controller.
    private int volume = 127;
    private int expression = 127;
    private int pitchWheel = 8192;
    private int bendSemitones = 2;
    private int bendCents;
    private int rpnMsb = 127;
    private int rpnLsb = 127;

    boolean accept(ShortMessage message) {
        switch (message.getCommand()) {
            case ShortMessage.PROGRAM_CHANGE -> program = message.getData1();
            case ShortMessage.PITCH_BEND -> pitchWheel = message.getData1() | (message.getData2() << 7);
            case ShortMessage.CONTROL_CHANGE -> control(message.getData1(), message.getData2());
            default -> { return false; }
        }
        return true;
    }

    private void control(int controller, int value) {
        switch (controller) {
            case 7 -> volume = value;
            case 11 -> expression = value;
            case 101 -> rpnMsb = value;
            case 100 -> rpnLsb = value;
            case 99, 98 -> { rpnMsb = 127; rpnLsb = 127; } // NRPN cancels RPN selection.
            case 6 -> { if (rpnMsb == 0 && rpnLsb == 0) bendSemitones = value; }
            case 38 -> { if (rpnMsb == 0 && rpnLsb == 0) bendCents = Math.min(99, value); }
            case 96 -> { if (rpnMsb == 0 && rpnLsb == 0) bendSemitones = Math.min(127, bendSemitones + 1); }
            case 97 -> { if (rpnMsb == 0 && rpnLsb == 0) bendSemitones = Math.max(0, bendSemitones - 1); }
            case 121 -> {
                expression = 127;
                pitchWheel = 8192;
                rpnMsb = 127;
                rpnLsb = 127;
            }
            default -> { }
        }
    }

    int velocity(int noteVelocity) {
        if (volume == 0 || expression == 0) return 0;
        return Math.max(1, (int) Math.round(noteVelocity * (volume / 127.0) * (expression / 127.0)));
    }

    double bend() {
        return (pitchWheel - 8192) / 8192.0 * (bendSemitones + bendCents / 100.0);
    }
}
