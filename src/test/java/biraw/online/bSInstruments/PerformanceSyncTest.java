package biraw.online.bSInstruments;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.*;
import java.lang.reflect.*;
import java.util.*;
import static org.junit.Assert.*;

public class PerformanceSyncTest {
    private Object originalServer;
    private int tick = 100;
    @Before public void setUp() throws Exception {
        originalServer = field(Bukkit.class, "server").get(null);
        field(Bukkit.class, "server").set(null, proxy(Server.class, (p,m,a) -> {
            if (m.getName().equals("getCurrentTick")) return tick;
            throw new AssertionError(m.getName());
        }));
    }
    @After public void tearDown() throws Exception {
        SongPlayer.stopAll();
        field(Bukkit.class, "server").set(null, originalServer);
    }

    @Test public void alreadyPlayingInviteeMustSwitchToTheDirectorsClock() throws Exception {
        Song song = new Song("Shared", List.of(new Song.SongLayer("Lead", "piano",
                List.of(new Song.SongNoteEvent(0, 66, 96)))), 200);
        Instrument instrument = new Instrument("Piano", null, 0, Material.STICK, "block.note_block.harp");
        Player invitee = player(); Player director = player();
        Object oldPerformance = performance(song, 0);
        Object directorsPerformance = performance(song, 40);
        Object oldParticipant = add(oldPerformance, invitee, instrument, song);
        add(directorsPerformance, director, instrument, song);
        assertTrue(SongPlayer.tryJoinDirectorPerformance(invitee, instrument, song, director));
        Object joined = activePlayers().get(invitee.getUniqueId());
        Object actualPerformance = field(joined.getClass(), "performance").get(joined);
        assertSame("Accepted players must share the director's clock", directorsPerformance, actualPerformance);
        assertNotSame(oldParticipant, joined);
        assertFalse(((Map<?,?>)field(oldPerformance.getClass(), "participants").get(oldPerformance)).containsKey(invitee.getUniqueId()));
        assertEquals(59, field(joined.getClass(), "lastSongTick").get(joined));
    }

    @Test public void arrivingSpecialistCanTakeItsPartWithoutRestartingTheFallbackPlayer() throws Exception {
        Song song = new Song("Parts",List.of(
                new Song.SongLayer("Flute","flute",List.of(new Song.SongNoteEvent(0,78,96))),
                new Song.SongLayer("Piano","piano",List.of(new Song.SongNoteEvent(0,66,96)))),200);
        Object performance=performance(song,40);
        Instrument piano=new Instrument("Piano",null,0,null,"block.note_block.harp");
        Object owner=add(performance,player(),piano,song);
        field(owner.getClass(),"lastSongTick").set(owner,59);
        Method choose=performance.getClass().getDeclaredMethod("nextAvailableLayer",Player.class,Instrument.class);
        choose.setAccessible(true);
        assertEquals(0,choose.invoke(performance,player(),new Instrument("Flute",null,0,null,"block.note_block.flute")));
        assertEquals(1,field(owner.getClass(),"layer").get(owner));
        assertEquals(59,field(owner.getClass(),"lastSongTick").get(owner));
        assertSame(performance,field(owner.getClass(),"performance").get(owner));
    }

    @Test public void anotherMatchingPlayerUsesUnusedPartWithoutDisplacingExistingPlayer() throws Exception {
        Song song=new Song("Parts",List.of(
                new Song.SongLayer("Flute","flute",List.of(new Song.SongNoteEvent(0,78,96))),
                new Song.SongLayer("Piano","piano",List.of(new Song.SongNoteEvent(0,66,96)))),200);
        Object performance=performance(song,40);
        Instrument flute=new Instrument("Flute",null,0,null,"block.note_block.flute");
        Object owner=add(performance,player(),flute,song);
        Method choose=performance.getClass().getDeclaredMethod("nextAvailableLayer",Player.class,Instrument.class);
        choose.setAccessible(true);
        assertEquals(1,choose.invoke(performance,player(),flute));
        assertEquals(0,field(owner.getClass(),"layer").get(owner));
    }

    @Test public void leavingPlayerFreesItsPartForSomeoneWhoWasDuplicatingAnother() throws Exception {
        Song song=new Song("Parts",List.of(
                new Song.SongLayer("One","piano",List.of(new Song.SongNoteEvent(0,66,96))),
                new Song.SongLayer("Two","piano",List.of(new Song.SongNoteEvent(0,70,96)))),200);
        Object performance=performance(song,40);
        Instrument piano=new Instrument("Piano",null,0,null,"block.note_block.harp");
        Object first=add(performance,player(),piano,song), second=add(performance,player(),piano,song);
        Object leaving=add(performance,player(),piano,song);
        field(leaving.getClass(),"layer").set(leaving,1);
        Method remove=performance.getClass().getDeclaredMethod("remove",leaving.getClass());remove.setAccessible(true);
        remove.invoke(performance,leaving);
        assertNotEquals(field(first.getClass(),"layer").get(first),field(second.getClass(),"layer").get(second));
        assertEquals(-1,field(first.getClass(),"lastSongTick").get(first));
        assertEquals(-1,field(second.getClass(),"lastSongTick").get(second));
    }

    @Test public void changingOctaveReconsidersRegisterWithoutResettingPlaybackCursor() throws Exception {
        Song song=new Song("Registers",List.of(
                new Song.SongLayer("Middle","piano",List.of(new Song.SongNoteEvent(0,66,96))),
                new Song.SongLayer("High","piano",List.of(new Song.SongNoteEvent(0,78,96)))),200);
        Object performance=performance(song,40);
        Instrument normal=new Instrument("Piano",null,0,null,"block.note_block.harp");
        Object participant=add(performance,player(),normal,song);
        field(participant.getClass(),"lastSongTick").set(participant,59);
        Method change=participant.getClass().getDeclaredMethod("setInstrument",Instrument.class);change.setAccessible(true);
        Instrument high=new Instrument("Piano",null,1,null,"block.note_block.harp");
        change.invoke(participant,high);
        assertEquals(1,field(participant.getClass(),"layer").get(participant));
        assertEquals(59,field(participant.getClass(),"lastSongTick").get(participant));
        change.invoke(participant,high);
        assertEquals(1,field(participant.getClass(),"layer").get(participant));
        assertEquals(59,field(participant.getClass(),"lastSongTick").get(participant));
        change.invoke(participant,normal);
        assertEquals(0,field(participant.getClass(),"layer").get(participant));
    }

    @Test public void incompatibleInstrumentCannotReserveASilentParticipant() throws Exception {
        Song song=new Song("Melody",List.of(new Song.SongLayer("Piano","piano",
                List.of(new Song.SongNoteEvent(0,66,96)))),200);
        Object performance=performance(song,40);
        Instrument piano=new Instrument("Piano",null,0,null,"block.note_block.harp");
        Player resident=player(), joining=player();
        add(performance,resident,piano,song);
        assertFalse(startOn(performance,joining,new Instrument("Snare Drum",null,0,null,"block.note_block.snare"),song));
        assertFalse(activePlayers().containsKey(joining.getUniqueId()));
        assertEquals(1,((Map<?,?>)field(performance.getClass(),"participants").get(performance)).size());
    }

    @Test public void unplayableSoloDoesNotCreateAnEmptyPerformance() throws Exception {
        Song song=new Song("Melody",List.of(new Song.SongLayer("Piano","piano",
                List.of(new Song.SongNoteEvent(0,66,96)))),200);
        Player player=player();
        Class<?> type=Class.forName("biraw.online.bSInstruments.SongPlayer$Performance");
        Method start=SongPlayer.class.getDeclaredMethod("tryStart",Player.class,Instrument.class,Song.class,
                boolean.class,boolean.class,type);
        start.setAccessible(true);
        assertEquals(false,start.invoke(null,player,new Instrument("Snare Drum",null,0,null,"block.note_block.snare"),song,false,true,null));
        assertTrue(activePlayers().isEmpty());
        assertTrue(((Set<?>)field(SongPlayer.class,"ACTIVE_PERFORMANCES").get(null)).isEmpty());
    }

    private boolean startOn(Object performance,Player player,Instrument instrument,Song song) throws Exception {
        Method start=SongPlayer.class.getDeclaredMethod("tryStart",Player.class,Instrument.class,Song.class,
                boolean.class,boolean.class,performance.getClass());
        start.setAccessible(true);
        return (Boolean)start.invoke(null,player,instrument,song,false,false,performance);
    }

    private Object performance(Song song, int start) throws Exception {
        Class<?> type = Class.forName("biraw.online.bSInstruments.SongPlayer$Performance");
        var constructor = type.getDeclaredConstructor(Song.class, int.class); constructor.setAccessible(true);
        Object result = constructor.newInstance(song, start);
        ((Set<Object>)field(SongPlayer.class, "ACTIVE_PERFORMANCES").get(null)).add(result);
        return result;
    }
    private Object add(Object performance, Player player, Instrument instrument, Song song) throws Exception {
        Class<?> type = Class.forName("biraw.online.bSInstruments.SongPlayer$Participant");
        var constructor = type.getDeclaredConstructor(Player.class, Instrument.class, Song.class, int.class, int.class, boolean.class);
        constructor.setAccessible(true);
        Object participant = constructor.newInstance(player, instrument, song, 0, 0, false);
        var add = performance.getClass().getDeclaredMethod("add", type); add.setAccessible(true); add.invoke(performance, participant);
        activePlayers().put(player.getUniqueId(), participant);
        return participant;
    }
    private Map<UUID,Object> activePlayers() throws Exception {
        return (Map<UUID,Object>)field(SongPlayer.class,"ACTIVE_PLAYERS").get(null);
    }
    private Player player() {
        UUID id = UUID.randomUUID();
        PersistentDataContainer data = proxy(PersistentDataContainer.class, (p,m,a) -> "instrument_piano_0");
        CustomModelDataComponent model = proxy(CustomModelDataComponent.class, (p,m,a) -> List.of(16f));
        ItemMeta meta = proxy(ItemMeta.class, (p,m,a) -> switch(m.getName()) {
            case "hasCustomModelDataComponent" -> true;
            case "getCustomModelDataComponent" -> model;
            case "getPersistentDataContainer" -> data;
            default -> throw new AssertionError(m.getName());
        });
        ItemStack stack = new ItemStack() {
            @Override public Material getType() { return Material.STICK; }
            @Override public ItemMeta getItemMeta() { return meta; }
        };
        PlayerInventory inventory = proxy(PlayerInventory.class, (p,m,a) -> stack);
        return proxy(Player.class, (p,m,a) -> switch(m.getName()) {
            case "getUniqueId" -> id;
            case "isOnline" -> true;
            case "isDead" -> false;
            case "getInventory" -> inventory;
            case "sendActionBar" -> null;
            default -> throw new AssertionError(m.getName());
        });
    }
    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name); field.setAccessible(true); return field;
    }
    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
