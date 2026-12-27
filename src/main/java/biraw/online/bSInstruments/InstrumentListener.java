package biraw.online.bSInstruments;

import io.papermc.paper.event.player.PlayerArmSwingEvent;
import io.papermc.paper.event.player.PlayerStopUsingItemEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;

/** Resolve the held instrument once per event across all types and octaves. */
final class InstrumentListener implements Listener {
    private static Instrument held(Player player) {
        return AllInstruments.getInstrumentFromItem(player.getInventory().getItemInOffHand());
    }

    private static Instrument controlling(Player player) {
        Instrument instrument = held(player);
        if (instrument == null || instrument.isInstrumentControlMode(player)) return instrument;
        SongPlayer.stop(player);
        return null;
    }

    @EventHandler
    public void interact(PlayerInteractEvent event) {
        Instrument instrument = held(event.getPlayer());
        if (instrument != null) instrument.playerPlayEvent(event);
    }

    @EventHandler
    public void animate(PlayerAnimationEvent event) {
        Instrument instrument = held(event.getPlayer());
        if (instrument != null) instrument.playerLeftClickEvent(event);
    }

    @EventHandler
    public void swing(PlayerArmSwingEvent event) {
        Instrument instrument = held(event.getPlayer());
        if (instrument != null) instrument.playerAirLeftClickRefreshEvent(event);
    }

    @EventHandler
    public void damageBlock(BlockDamageEvent event) {
        Instrument instrument = controlling(event.getPlayer());
        if (instrument == null) return;
        event.setCancelled(true);
        instrument.resetBlockDamage(event.getPlayer(), event.getBlock());
    }

    @EventHandler
    public void breakBlock(BlockBreakEvent event) {
        Instrument instrument = controlling(event.getPlayer());
        if (instrument == null) return;
        event.setCancelled(true);
        instrument.resetBlockDamage(event.getPlayer(), event.getBlock());
    }

    @EventHandler
    public void interactEntity(PlayerInteractEntityEvent event) {
        if (controlling(event.getPlayer()) != null) event.setCancelled(true);
    }

    @EventHandler
    public void damageEntity(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player player && controlling(player) != null) event.setCancelled(true);
    }

    @EventHandler
    public void consume(PlayerItemConsumeEvent event) {
        if (AllInstruments.getInstrumentFromItem(event.getItem()) != null) event.setCancelled(true);
    }

    @EventHandler
    public void stopUsing(PlayerStopUsingItemEvent event) {
        Instrument instrument = held(event.getPlayer());
        if (instrument != null && instrument.isThisInstrument(event.getItem())) {
            instrument.stopRightClickRepeat(event.getPlayer());
        }
    }
}
