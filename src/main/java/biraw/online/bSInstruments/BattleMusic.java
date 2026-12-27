package biraw.online.bSInstruments;

import java.util.StringJoiner;

import static biraw.online.bSInstruments.BattleMusic.Stat.*;

// Each musician contributes two half-levels, either focused or split.
record BattleMusic(Stat first, Stat second) {
    enum Stat {
        DAMAGE("damage", 0.5, false), ATTACK("attack speed", 0.03, true),
        SPEED("speed", 0.02, true), ARMOR("armor", 1, false),
        TOUGHNESS("toughness", 1, false), STEADY("knockback resistance", 0.05, true);

        final String label;
        final double amount;
        final boolean percent;

        Stat(String label, double amount, boolean percent) {
            this.label = label;
            this.amount = amount;
            this.percent = percent;
        }
    }

    static final Stat[] STATS = Stat.values();

    static BattleMusic forName(String name) {
        return switch (name) {
            case "guitar" -> new BattleMusic(DAMAGE, DAMAGE);
            case "snare-drum" -> new BattleMusic(ATTACK, ATTACK);
            case "flute" -> new BattleMusic(SPEED, SPEED);
            case "bell" -> new BattleMusic(ARMOR, ARMOR);
            case "iron-xylophone" -> new BattleMusic(TOUGHNESS, TOUGHNESS);
            case "bass-drum" -> new BattleMusic(STEADY, STEADY);
            case "piano" -> new BattleMusic(DAMAGE, ATTACK);
            case "banjo" -> new BattleMusic(ATTACK, SPEED);
            case "bass-guitar" -> new BattleMusic(DAMAGE, STEADY);
            case "harp" -> new BattleMusic(SPEED, ARMOR);
            case "chime" -> new BattleMusic(ARMOR, TOUGHNESS);
            case "sticks" -> new BattleMusic(ATTACK, STEADY);
            case "xylophone" -> new BattleMusic(ATTACK, TOUGHNESS);
            case "cow-bell" -> new BattleMusic(ARMOR, STEADY);
            case "didgeridoo" -> new BattleMusic(TOUGHNESS, STEADY);
            case "bit" -> new BattleMusic(SPEED, STEADY);
            case "pling" -> new BattleMusic(SPEED, TOUGHNESS);
            case "trumpet" -> new BattleMusic(DAMAGE, SPEED);
            case "exposed-trumpet" -> new BattleMusic(DAMAGE, ARMOR);
            case "weathered-trumpet" -> new BattleMusic(DAMAGE, TOUGHNESS);
            case "oxidized-trumpet" -> new BattleMusic(ATTACK, ARMOR);
            default -> null;
        };
    }

    void addTo(int[] totals, int maxLevel) {
        int a = first.ordinal(), b = second.ordinal();
        totals[a] = Math.min(2 * maxLevel, totals[a] + 1);
        totals[b] = Math.min(2 * maxLevel, totals[b] + 1);
    }

    String description() {
        int[] totals = new int[STATS.length];
        addTo(totals, 1);
        return describe(totals);
    }

    static String describe(int[] totals) {
        StringJoiner text = new StringJoiner(" · ");
        for (Stat stat : STATS) {
            int units = totals[stat.ordinal()];
            if (units == 0) continue;
            double value = stat.percent ? Math.round(units * stat.amount * 100) : units * stat.amount;
            String number = value == Math.rint(value) ? Long.toString(Math.round(value)) : Double.toString(value);
            text.add("+" + number + (stat.percent ? "% " : " ") + stat.label);
        }
        return text.toString();
    }
}
