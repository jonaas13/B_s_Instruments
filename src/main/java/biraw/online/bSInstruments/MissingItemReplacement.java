package biraw.online.bSInstruments;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.function.Function;

public final class MissingItemReplacement implements Listener {
    private final Function<ItemStack, Replacement> resolver;

    public MissingItemReplacement() {
        this(MissingItemReplacement::findReplacement);
    }

    MissingItemReplacement(Function<ItemStack, Replacement> resolver) {
        this.resolver = resolver;
    }

    // Run before instrument playback and song unlocking, including vanilla-cancelled air clicks.
    @EventHandler(priority = EventPriority.LOWEST)
    void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK && event.isCancelled()) return;
        if (event.getHand() != EquipmentSlot.HAND && event.getHand() != EquipmentSlot.OFF_HAND) return;

        Player player = event.getPlayer();
        replace(player, EquipmentSlot.HAND);
        replace(player, EquipmentSlot.OFF_HAND);
    }

    private void replace(Player player, EquipmentSlot hand) {
        ItemStack original = player.getInventory().getItem(hand);
        Replacement replacement = resolver.apply(original);
        if (replacement == null) return;
        if (replacement.item() != null) {
            replacement.item().setAmount(original.getAmount());
            player.getInventory().setItem(hand, replacement.item());
        }
        player.sendMessage(replacement.message());
    }

    private static Replacement findReplacement(ItemStack item) {
        if (item == null || (item.getType() != Material.PAPER && item.getType() != Material.STICK)) return null;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return null;
        String key = meta.getPersistentDataContainer().get(BSInstruments.getItemKey(), PersistentDataType.STRING);
        if (key == null) return null;

        if (item.getType() == Material.PAPER && key.startsWith("song_")) {
            if (AllSongs.getSongByName(key.substring("song_".length())) != null) return null;
            Song song = AllSongs.getRandomSong();
            if (song == null) {
                return new Replacement(null, "§eThis sheet's song is unavailable and no replacement songs are loaded. Your sheet has been kept.");
            }
            return new Replacement(song.getItem(), "§eThis sheet's song is unavailable. Replaced it with " + song.title() + ".");
        }

        if (item.getType() == Material.STICK && key.startsWith("instrument_")) {
            if (AllInstruments.getInstrumentFromItem(item) != null) return null;
            Instrument instrument = AllInstruments.getInstrumentByName("piano");
            return new Replacement(instrument.getItem(), "§eThis instrument is unavailable. Replaced it with a Piano.");
        }
        return null;
    }

    record Replacement(ItemStack item, String message) {
    }
}
