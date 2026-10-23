package biraw.online.bSInstruments;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class MissingItemReplacementTest {
    @Test
    public void cancelledAirClickReplacesBothHandsAndPreservesStacks() {
        Fixture fixture = new Fixture();
        ItemStack sheet = new Stack(Material.PAPER, 12);
        ItemStack instrument = new Stack(Material.STICK, 3);
        ItemStack newSheet = new Stack(Material.PAPER, 1);
        ItemStack newInstrument = new Stack(Material.STICK, 1);
        fixture.items.put(EquipmentSlot.HAND, sheet);
        fixture.items.put(EquipmentSlot.OFF_HAND, instrument);
        MissingItemReplacement listener = new MissingItemReplacement(item -> {
            if (item == sheet) return new MissingItemReplacement.Replacement(newSheet, "song replaced");
            if (item == instrument) return new MissingItemReplacement.Replacement(newInstrument, "instrument replaced");
            return null;
        });

        listener.onInteract(fixture.event(Action.RIGHT_CLICK_AIR, true));
        listener.onInteract(fixture.event(Action.RIGHT_CLICK_AIR, true));

        assertSame(newSheet, fixture.items.get(EquipmentSlot.HAND));
        assertSame(newInstrument, fixture.items.get(EquipmentSlot.OFF_HAND));
        assertEquals(12, newSheet.getAmount());
        assertEquals(3, newInstrument.getAmount());
        assertEquals(List.of("song replaced", "instrument replaced"), fixture.messages);
    }

    @Test
    public void emptySongLibraryKeepsOriginalSheet() {
        Fixture fixture = new Fixture();
        ItemStack sheet = new Stack(Material.PAPER, 8);
        fixture.items.put(EquipmentSlot.HAND, sheet);
        MissingItemReplacement listener = new MissingItemReplacement(item -> item == sheet
                ? new MissingItemReplacement.Replacement(null, "no songs loaded") : null);

        listener.onInteract(fixture.event(Action.RIGHT_CLICK_AIR, true));

        assertSame(sheet, fixture.items.get(EquipmentSlot.HAND));
        assertEquals(8, sheet.getAmount());
        assertEquals(List.of("no songs loaded"), fixture.messages);
    }

    @Test
    public void cancelledBlockAndLeftClicksDoNotResolveOrReplaceItems() {
        Fixture fixture = new Fixture();
        MissingItemReplacement listener = new MissingItemReplacement(item -> {
            fail("Should not resolve items for this interaction");
            return null;
        });
        listener.onInteract(fixture.event(Action.RIGHT_CLICK_BLOCK, true));
        listener.onInteract(fixture.event(Action.LEFT_CLICK_AIR, false));
        listener.onInteract(fixture.event(Action.LEFT_CLICK_BLOCK, false));
    }

    @Test
    public void ordinaryBlockClickProcessesReplacement() {
        Fixture fixture = new Fixture();
        ItemStack sheet = new Stack(Material.PAPER, 2);
        ItemStack replacement = new Stack(Material.PAPER, 1);
        fixture.items.put(EquipmentSlot.HAND, sheet);
        MissingItemReplacement listener = new MissingItemReplacement(item -> item == sheet
                ? new MissingItemReplacement.Replacement(replacement, "replaced") : null);

        listener.onInteract(fixture.event(Action.RIGHT_CLICK_BLOCK, false));

        assertSame(replacement, fixture.items.get(EquipmentSlot.HAND));
        assertEquals(2, replacement.getAmount());
    }

    private static final class Fixture {
        final Map<EquipmentSlot, ItemStack> items = new EnumMap<>(EquipmentSlot.class);
        final List<String> messages = new ArrayList<>();
        final PlayerInventory inventory = (PlayerInventory) Proxy.newProxyInstance(
                PlayerInventory.class.getClassLoader(), new Class<?>[]{PlayerInventory.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getItem")) return items.get(args[0]);
                    if (method.getName().equals("setItem")) {
                        items.put((EquipmentSlot) args[0], (ItemStack) args[1]);
                        return null;
                    }
                    throw new AssertionError(method.getName());
                });
        final Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
                new Class<?>[]{Player.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getInventory")) return inventory;
                    if (method.getName().equals("sendMessage")) {
                        messages.add((String) args[0]);
                        return null;
                    }
                    throw new AssertionError(method.getName());
                });

        PlayerInteractEvent event(Action action, boolean cancelled) {
            PlayerInteractEvent event = new PlayerInteractEvent(player, action, null, null, null, EquipmentSlot.HAND);
            event.setCancelled(cancelled);
            return event;
        }
    }

    // These tests exercise inventory replacement without a running Bukkit item factory.
    private static final class Stack extends ItemStack {
        private final Material material;
        private int amount;

        Stack(Material material, int amount) {
            this.material = material;
            this.amount = amount;
        }

        @Override public Material getType() { return material; }
        @Override public int getAmount() { return amount; }
        @Override public void setAmount(int amount) { this.amount = amount; }
    }
}
