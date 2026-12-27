package biraw.online.bSInstruments;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;

import static org.bukkit.attribute.AttributeModifier.Operation.ADD_NUMBER;
import static org.bukkit.attribute.AttributeModifier.Operation.MULTIPLY_SCALAR_1;

final class CombatBuffs implements Listener {
    private static final NamespacedKey KEY = new NamespacedKey("minearchyinstruments", "combat_buff");
    private record Activity(Instrument instrument, int tick) {}
    private final Map<UUID, Activity> musicians = new HashMap<>();
    private static final int[] NONE = new int[BattleMusic.STATS.length];
    private record Nearby(org.bukkit.Location location, org.bukkit.scoreboard.Team team) {}
    private Map<Player, int[]> levels = new HashMap<>();
    private boolean enabled;
    private boolean sameTeamOnly;
    private double radius;
    private int maxLevel;

    void configure(ConfigurationSection config) {
        clear();
        enabled = config.getBoolean("combat-buffs.enabled", true);
        sameTeamOnly = config.getBoolean("combat-buffs.same-team-only", true);
        radius = Math.clamp(config.getDouble("combat-buffs.radius-blocks", 16), 1, 64);
        maxLevel = Math.clamp(config.getInt("combat-buffs.max-level", 3), 1, 5);
    }

    void note(Player player, Instrument instrument) {
        if (enabled && instrument.battleMusic != null) musicians.put(player.getUniqueId(), new Activity(instrument, Bukkit.getCurrentTick()));
    }

    static boolean recent(int now, int lastNote) {
        return now - lastNote < 40;
    }

    boolean reaches(double distanceSquared, boolean sameTeam) {
        return distanceSquared <= radius * radius && (!sameTeamOnly || sameTeam);
    }

    private static boolean eligible(Player player) {
        return player != null && player.isOnline() && !player.isDead() && player.getGameMode() != GameMode.SPECTATOR;
    }

    void refresh() {
        if (musicians.isEmpty() && levels.isEmpty()) return;
        int now = Bukkit.getCurrentTick();
        var board = Bukkit.getScoreboardManager().getMainScoreboard();
        Map<Player, Nearby> nearby = new HashMap<>();
        Map<Player, int[]> next = new HashMap<>();
        var entries = musicians.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            Player source = Bukkit.getPlayer(entry.getKey());
            Activity activity = entry.getValue();
            if (!eligible(source) || !recent(now, activity.tick())
                    || !activity.instrument().isThisInstrument(source.getInventory().getItemInOffHand())) {
                entries.remove();
                continue;
            }
            var origin = source.getLocation();
            var team = sameTeamOnly ? board.getEntryTeam(source.getName()) : null;
            for (Player target : origin.getNearbyPlayers(radius)) {
                if (!eligible(target)) continue;
                Nearby snapshot = nearby.get(target);
                if (snapshot == null) {
                    snapshot = new Nearby(target.getLocation(), sameTeamOnly ? board.getEntryTeam(target.getName()) : null);
                    nearby.put(target, snapshot);
                }
                if (!reaches(origin.distanceSquared(snapshot.location()), Objects.equals(team, snapshot.team()))) continue;
                int[] totals = next.computeIfAbsent(target, ignored -> new int[BattleMusic.STATS.length]);
                activity.instrument().battleMusic.addTo(totals, maxLevel);
            }
        }
        levels.forEach((player, old) -> {
            if (!next.containsKey(player)) apply(player, old, NONE);
        });
        next.forEach((player, totals) -> {
            int[] old = levels.getOrDefault(player, NONE);
            if (!Arrays.equals(old, totals)) {
                apply(player, old, totals);
                player.sendActionBar(Component.text(BattleMusic.describe(totals), NamedTextColor.GOLD));
            }
        });
        levels = next;
    }

    private static void apply(Player player, int[] old, int[] totals) {
        for (BattleMusic.Stat stat : BattleMusic.STATS) {
            int i = stat.ordinal();
            if (old[i] == totals[i]) continue;
            Attribute attribute = switch (stat) {
                case DAMAGE -> Attribute.ATTACK_DAMAGE;
                case ATTACK -> Attribute.ATTACK_SPEED;
                case SPEED -> Attribute.MOVEMENT_SPEED;
                case ARMOR -> Attribute.ARMOR;
                case TOUGHNESS -> Attribute.ARMOR_TOUGHNESS;
                case STEADY -> Attribute.KNOCKBACK_RESISTANCE;
            };
            var operation = switch (stat) {
                case ATTACK, SPEED -> MULTIPLY_SCALAR_1;
                default -> ADD_NUMBER;
            };
            modify(player, attribute, totals[i] * stat.amount, operation);
        }
    }

    private static void modify(Player player, Attribute attribute, double amount, AttributeModifier.Operation operation) {
        var instance = player.getAttribute(attribute);
        if (instance == null) return;
        instance.removeModifier(KEY);
        if (amount > 0) instance.addTransientModifier(new AttributeModifier(KEY, amount, operation));
    }

    void clear() {
        musicians.clear();
        levels.forEach((player, old) -> apply(player, old, NONE));
        levels.clear();
    }

    private void forget(Player player) {
        musicians.remove(player.getUniqueId());
        int[] old = levels.remove(player);
        if (old != null) apply(player, old, NONE);
    }

    @EventHandler public void onQuit(PlayerQuitEvent event) { forget(event.getPlayer()); }
    @EventHandler public void onDeath(PlayerDeathEvent event) { forget(event.getEntity()); }
    @EventHandler public void onWorldChange(PlayerChangedWorldEvent event) { forget(event.getPlayer()); }
}
