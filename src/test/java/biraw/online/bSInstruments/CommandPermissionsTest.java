package biraw.online.bSInstruments;

import biraw.online.bSInstruments.Obtaining.CommandManager;
import org.bukkit.command.Command;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.Test;

import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

public class CommandPermissionsTest {
    private static final String PREFIX = "minearchyinstruments.instrument.";
    private final CommandManager manager = new CommandManager();
    private final Command command = new Command("instrument") {
        @Override
        public boolean execute(org.bukkit.command.CommandSender sender, String label, String[] args) {
            return manager.onCommand(sender, this, label, args);
        }
    };

    @Test
    public void permissionDefaultsProtectProgression() throws Exception {
        Map<String, Permission> permissions = permissions();
        assertEquals(PermissionDefault.FALSE, permissions.get(PREFIX + "song").getDefault());
        assertEquals(PermissionDefault.FALSE, permissions.get(PREFIX + "songs.all").getDefault());
        for (String node : List.of("get", "all", "reload")) {
            assertEquals(PermissionDefault.OP, permissions.get(PREFIX + node).getDefault());
        }
        for (String node : List.of("songbook", "director", "mute")) {
            assertEquals(PermissionDefault.TRUE, permissions.get(PREFIX + node).getDefault());
        }
    }

    @Test
    public void defaultsDenySongCheatsForPlayersAndOperators() throws Exception {
        for (boolean op : List.of(false, true)) {
            List<String> messages = new ArrayList<>();
            Player player = player(op, Map.of(), messages);
            for (String alias : List.of("instrument", "instruments", "inst")) {
                assertTrue(manager.onCommand(player, command, alias, new String[]{"SoNgS", "ALL"}));
                assertTrue(manager.onCommand(player, command, alias, new String[]{"SoNg", "example"}));
            }
            assertEquals(6, messages.size());
            assertTrue(messages.stream().allMatch(message -> message.contains("don't have permission")));
            assertFalse(complete(player, "").contains("song"));
            assertTrue(complete(player, "").contains("songs"));
            assertTrue(complete(player, "songs", "").isEmpty());
            assertTrue(complete(player, "song", "").isEmpty());
        }
    }

    @Test
    public void sheetMusicGrantDoesNotGrantBulkUnlock() throws Exception {
        List<String> messages = new ArrayList<>();
        Player player = player(false, Map.of(PREFIX + "song", true), messages);
        assertTrue(complete(player, "").contains("song"));
        assertTrue(complete(player, "songs", "").isEmpty());
        assertTrue(manager.onCommand(player, command, "instrument", new String[]{"songs", "all"}));
        assertEquals(1, messages.size());
        assertTrue(messages.getFirst().contains("don't have permission"));
    }

    @Test
    public void bulkUnlockGrantDoesNotGrantSheetMusic() throws Exception {
        List<String> messages = new ArrayList<>();
        Player player = player(false, Map.of(PREFIX + "songs.all", true, PREFIX + "songbook", false), messages);
        assertTrue(complete(player, "").contains("songs"));
        assertEquals(List.of("all"), complete(player, "SoNgS", "a"));
        assertFalse(complete(player, "").contains("song"));
        assertTrue(manager.onCommand(player, command, "instrument", new String[]{"song", "example"}));
        assertEquals(1, messages.size());
        assertTrue(messages.getFirst().contains("don't have permission"));
    }

    @Test
    public void reloadRequiresPermissionAndOffersCompletionToOperators() throws Exception {
        List<String> messages = new ArrayList<>();
        Player player = player(false, Map.of(), messages);
        assertTrue(manager.onCommand(player, command, "instrument", new String[]{"ReLoAd"}));
        assertEquals(1, messages.size());
        assertTrue(messages.getFirst().contains("don't have permission"));
        assertTrue(complete(player, "rel").isEmpty());
        assertEquals(List.of("reload"), complete(player(true, Map.of(), new ArrayList<>()), "ReL"));
    }

    private List<String> complete(Player player, String... args) {
        return manager.onTabComplete(player, command, "instrument", args);
    }

    private static Map<String, Permission> permissions() throws Exception {
        try (InputStream input = CommandPermissionsTest.class.getResourceAsStream("/plugin.yml")) {
            assertNotNull(input);
            return new PluginDescriptionFile(input).getPermissions().stream()
                    .collect(Collectors.toMap(Permission::getName, Function.identity()));
        }
    }

    private static Player player(boolean op, Map<String, Boolean> grants, List<String> messages) throws Exception {
        Map<String, Permission> permissions = permissions();
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("hasPermission")) {
                        String node = (String) args[0];
                        assertTrue("Undeclared permission: " + node, permissions.containsKey(node));
                        return grants.getOrDefault(node, permissions.get(node).getDefault().getValue(op));
                    }
                    if (method.getName().equals("sendMessage") && args[0] instanceof String message) {
                        messages.add(message);
                        return null;
                    }
                    throw new AssertionError("Unexpected player access: " + method.getName());
                });
    }
}
