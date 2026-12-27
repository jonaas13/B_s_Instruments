package biraw.online.bSInstruments;

import org.bukkit.configuration.MemoryConfiguration;
import org.junit.Test;

import static org.junit.Assert.*;

public class CombatBuffsTest {
    @Test
    public void contributionsScaleIndependently() {
        int[] totals = new int[BattleMusic.STATS.length];
        BattleMusic.forName("guitar").addTo(totals, 3);
        BattleMusic.forName("piano").addTo(totals, 3);
        BattleMusic.forName("flute").addTo(totals, 3);
        assertEquals("+1.5 damage · +3% attack speed · +4% speed", BattleMusic.describe(totals));
        for (int i = 0; i < 10; i++) BattleMusic.forName("guitar").addTo(totals, 3);
        BattleMusic.forName("piano").addTo(totals, 3);
        assertEquals("+3 damage · +6% attack speed · +4% speed", BattleMusic.describe(totals));
    }

    @Test
    public void uniqueProfilesAcrossAllOctaves() {
        var descriptions = new java.util.HashSet<String>();
        for (Instrument item : InstrumentSongPitchTest.createInstruments()) {
            assertNotNull(item.sname, item.battleMusic);
            assertEquals(BattleMusic.forName(item.sname), item.battleMusic);
            if (item.octave == 0) assertTrue(item.sname, descriptions.add(item.battleMusic.description()));
        }
        assertEquals(21, descriptions.size());
    }

    @Test
    public void reloadChangesTeamRuleAndRadius() {
        CombatBuffs buffs = new CombatBuffs();
        MemoryConfiguration config = new MemoryConfiguration();
        buffs.configure(config);
        assertTrue(buffs.reaches(256, true));
        assertFalse(buffs.reaches(257, true));
        assertFalse(buffs.reaches(1, false));
        config.set("combat-buffs.same-team-only", false);
        config.set("combat-buffs.radius-blocks", 10);
        buffs.configure(config);
        assertTrue(buffs.reaches(100, false));
        assertFalse(buffs.reaches(101, true));
    }

    @Test
    public void shortRestsCountUntilTwoSecondsAfterLastNote() {
        assertTrue(CombatBuffs.recent(139, 100));
        assertFalse(CombatBuffs.recent(140, 100));
    }
}
