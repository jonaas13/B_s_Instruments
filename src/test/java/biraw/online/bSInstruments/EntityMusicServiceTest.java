package biraw.online.bSInstruments;

import biraw.online.bSInstruments.api.EntityMusicService.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.plugin.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.*;
import org.junit.*;
import java.lang.reflect.*;
import java.util.*;
import static org.junit.Assert.*;

public class EntityMusicServiceTest {
    private final Map<Field,Object> original = new HashMap<>();
    private final Map<UUID,LivingEntity> entities = new HashMap<>();
    private final Set<UUID> dead = new HashSet<>();
    private final List<Runnable> tasks = new ArrayList<>();
    private final List<Player> listeners = new ArrayList<>();
    private final Map<UUID,List<Integer>> heard = new HashMap<>();
    private World world;
    private Plugin owner, other;
    private boolean enabled = true, primary = true;
    private int tick;
    private final EntityMusicProvider service = new EntityMusicProvider(id -> id.equals("piano")
            ? new Instrument("Piano",null,0,null,"block.note_block.harp") : null);

    @Test public void unknownVisualItemIsOptionalAndThreadConfined() {
        assertNull(service.visualItem("missing"));
        primary=false;
        assertThrows(IllegalStateException.class,()->service.visualItem("missing"));
    }
    @Before public void setup() throws Exception {
        world = world(); owner = owner(); other = owner();
        BukkitScheduler scheduler = proxy(BukkitScheduler.class, (p,m,a) -> {
            if (m.getName().equals("runTaskTimer")) {
                tasks.add((Runnable)a[1]);
                return proxy(BukkitTask.class,(x,y,z)->null);
            }
            throw new AssertionError(m.getName());
        });
        replace(Bukkit.class,"server", proxy(Server.class,(p,m,a)->switch(m.getName()) {
            case "isPrimaryThread" -> primary;
            case "getCurrentTick" -> tick;
            case "getEntity" -> entities.get(a[0]);
            case "getScheduler" -> scheduler;
            case "getOnlinePlayers" -> listeners;
            default -> throw new AssertionError(m.getName());
        }));
        Class<?> unsafeType=Class.forName("sun.misc.Unsafe");
        Object unsafe=field(unsafeType,"theUnsafe").get(null);
        var plugin=(BSInstruments)unsafeType.getMethod("allocateInstance",Class.class).invoke(unsafe,BSInstruments.class);
        field(JavaPlugin.class,"isEnabled").set(plugin,true);
        replace(BSInstruments.class,"instance",plugin);
        replace(BSInstruments.class,"songHearingRadiusSquared",48.0*48.0);
        Song song = new Song("NPC test",List.of(
            new Song.SongLayer("One","piano",List.of(new Song.SongNoteEvent(0,66,96),new Song.SongNoteEvent(2,68,96))),
            new Song.SongLayer("Two","piano",List.of(new Song.SongNoteEvent(1,70,96)))),4);
        replace(AllSongs.class,"allSongs",List.of(song));
        replace(AllSongs.class,"songsByName",Map.of("npc_test",song));
        replace(AllSongs.class,"songNames",List.of("npc_test"));
    }
    @After public void cleanup() throws Exception {
        primary=true; SongPlayer.stopAll(); MuteManager.clearAll();
        for(var entry:original.entrySet())entry.getKey().set(null,entry.getValue());
    }
    private Plugin owner() { return proxy(Plugin.class,(p,m,a)->m.getName().equals("isEnabled")?enabled:identity(p,m,a)); }
    private World world() {
        UUID id=UUID.randomUUID();
        return proxy(World.class,(p,m,a)->m.getName().equals("getUID")?id:identity(p,m,a));
    }
    private LivingEntity entity(World w) {
        UUID id=UUID.randomUUID();
        LivingEntity entity=proxy(LivingEntity.class,(p,m,a)->switch(m.getName()) {
            case "getUniqueId" -> id;
            case "getWorld" -> w;
            case "getLocation" -> new Location(w,0,70,0);
            case "isValid" -> !dead.contains(id);
            case "isDead" -> dead.contains(id);
            default -> identity(p,m,a); // Any inventory/equipment/teleport call is an error.
        });
        entities.put(id,entity); return entity;
    }
    private Player listener(World w, int distance) {
        UUID id=UUID.randomUUID(); heard.put(id,new ArrayList<>());
        Player player=proxy(Player.class,(p,m,a)->switch(m.getName()) {
            case "getUniqueId" -> id;
            case "getWorld" -> w;
            case "getLocation" -> new Location(w,distance,70,0);
            case "playSound" -> { heard.get(id).add(tick); yield null; }
            default -> identity(p,m,a);
        });listeners.add(player);return player;
    }
    private Request request(Plugin owner, UUID occasion, LivingEntity... actors) {
        return new Request(owner,occasion,"npc_test",Arrays.stream(actors).map(e->new Performer(e.getUniqueId(),"piano")).toList(),80,32,0.5F);
    }
    private void advance(int to) { for(;tick<=to;tick++)for(Runnable task:List.copyOf(tasks))task.run(); }

    @Test public void sharedClockPlaysDistinctPartsOnceAndCompletesWithoutLooping() {
        Player near=listener(world,2), far=listener(world,33), muted=listener(world,2), elsewhere=listener(world(),2);
        MuteManager.setMuted(muted,true);
        var result=service.start(request(owner,UUID.randomUUID(),entity(world),entity(world)));
        assertTrue(result.accepted());advance(10);
        assertEquals(List.of(1,2,3),heard.get(near.getUniqueId()));
        for(Player p:List.of(far,muted,elsewhere))assertTrue(heard.get(p.getUniqueId()).isEmpty());
        assertFalse(result.handle().active());assertEquals(EndReason.COMPLETED,result.handle().endReason());
    }
    @Test public void duplicateOccasionAndBusyActorAreRejectedWithoutAnotherTask() {
        LivingEntity actor=entity(world);UUID occasion=UUID.randomUUID();
        var first=service.start(request(owner,occasion,actor));assertTrue(first.accepted());
        assertEquals(Rejection.DUPLICATE_OCCASION,service.start(request(owner,occasion,entity(world))).rejection());
        assertEquals(Rejection.ENTITY_BUSY,service.start(request(other,UUID.randomUUID(),actor)).rejection());
        assertEquals(1,tasks.size());first.handle().stop();
        assertTrue(service.start(request(other,UUID.randomUUID(),actor)).accepted());
    }
    @Test public void rejectionDoesNotReserveAnyPerformerOrSchedulePartialBand() {
        LivingEntity a=entity(world),b=entity(world),c=entity(world);
        assertEquals(Rejection.NO_DISTINCT_LAYER,service.start(request(owner,UUID.randomUUID(),a,b,c)).rejection());
        assertTrue(tasks.isEmpty());assertTrue(service.start(request(owner,UUID.randomUUID(),a,b)).accepted());
    }
    @Test public void rejectsCrossWorldDuplicateAndUnknownPerformers() {
        LivingEntity a=entity(world);
        assertEquals(Rejection.DUPLICATE_ENTITY,service.start(request(owner,UUID.randomUUID(),a,a)).rejection());
        assertEquals(Rejection.DIFFERENT_WORLD,service.start(request(owner,UUID.randomUUID(),a,entity(world()))).rejection());
        entities.remove(a.getUniqueId());
        assertEquals(Rejection.INVALID_ENTITY,service.start(request(owner,UUID.randomUUID(),a)).rejection());
        assertTrue(tasks.isEmpty());
    }
    @Test public void stopsOnlyPerformancesOwnedByTheRequestedPlugin() {
        var a=service.start(request(owner,UUID.randomUUID(),entity(world))).handle();
        var b=service.start(request(other,UUID.randomUUID(),entity(world))).handle();
        assertEquals(1,service.stopOwned(owner));assertFalse(a.active());assertTrue(b.active());
        assertEquals(0,service.stopOwned(owner));
        SongPlayer.stopAll();assertEquals(EndReason.PROVIDER_RESET,b.endReason());assertFalse(b.active());
    }
    @Test public void removedOrDeadEntitiesReleaseTheirReservation() {
        LivingEntity a=entity(world);var handle=service.start(request(owner,UUID.randomUUID(),a)).handle();
        dead.add(a.getUniqueId());advance(2);
        assertEquals(EndReason.NO_PERFORMERS,handle.endReason());
        dead.clear();assertTrue(service.start(request(owner,UUID.randomUUID(),a)).accepted());
    }
    @Test public void explicitRemovalAndOwnerDisableStopSessions() {
        LivingEntity a=entity(world);var handle=service.start(request(owner,UUID.randomUUID(),a)).handle();
        assertFalse(handle.remove(UUID.randomUUID()));assertTrue(handle.remove(a.getUniqueId()));
        assertEquals(EndReason.NO_PERFORMERS,handle.endReason());
        var next=service.start(request(owner,UUID.randomUUID(),a)).handle();enabled=false;advance(2);
        assertEquals(EndReason.OWNER_DISABLED,next.endReason());
        assertEquals(Rejection.OWNER_DISABLED,service.start(request(owner,UUID.randomUUID(),a)).rejection());
    }
    @Test public void requestsRejectUnboundedValuesAndOffThreadCalls() {
        LivingEntity a=entity(world);var req=request(owner,UUID.randomUUID(),a);
        assertThrows(IllegalArgumentException.class,()->new Request(owner,UUID.randomUUID(),"npc_test",req.performers(),0,32,1));
        assertThrows(IllegalArgumentException.class,()->new Request(owner,UUID.randomUUID(),"npc_test",req.performers(),20,Double.NaN,1));
        assertThrows(IllegalArgumentException.class,()->new Request(owner,UUID.randomUUID(),"npc_test",req.performers(),20,32,2));
        primary=false;assertThrows(IllegalStateException.class,()->service.start(req));assertTrue(tasks.isEmpty());
    }
    private Player joiningPlayer(World w, int distance) {
        UUID id = UUID.randomUUID();
        return proxy(Player.class, (p,m,a) -> switch(m.getName()) {
            case "getUniqueId" -> id;
            case "getWorld" -> w;
            case "getLocation" -> new Location(w,distance,70,0);
            case "sendActionBar" -> null;
            default -> identity(p,m,a); // Joining must not require or mutate any inventory.
        });
    }
    @Test public void nearbyPlayerJoinsSettlerClockWithoutSheetOrExtraScheduler() throws Exception {
        var result=service.start(request(owner,UUID.randomUUID(),entity(world),entity(world)));
        Instrument piano=new Instrument("Piano",null,0,null,"block.note_block.harp");
        advance(2);
        Player player=joiningPlayer(world,24);
        assertTrue(SongPlayer.tryJoinNearbyEntities(player,piano));
        assertEquals(1,tasks.size());
        Map<?,?> active=(Map<?,?>)field(SongPlayer.class,"ACTIVE_PLAYERS").get(null);
        Object participant=active.get(player.getUniqueId());
        assertSame(result.handle(),field(participant.getClass(),"performance").get(participant));
        assertEquals(1,field(participant.getClass(),"lastSongTick").get(participant));
        assertEquals(false,field(participant.getClass(),"requiresSheetMusic").get(participant));
        assertEquals(0,SongPlayer.stopNearbyPerformance(player,AllSongs.getSongByName("npc_test")));
        assertTrue(result.handle().active());
        assertTrue(SongPlayer.stop(player));assertTrue(result.handle().active());
        advance(8);assertEquals(EndReason.COMPLETED,result.handle().endReason());
    }
    @Test public void distantAndCrossWorldPlayersCannotJoinOrExtendTownRadius() {
        var result=service.start(request(owner,UUID.randomUUID(),entity(world)));
        Instrument piano=new Instrument("Piano",null,0,null,"block.note_block.harp");
        assertTrue(SongPlayer.tryJoinNearbyEntities(joiningPlayer(world,24),piano));
        assertFalse(SongPlayer.tryJoinNearbyEntities(joiningPlayer(world,25),piano));
        assertFalse(SongPlayer.tryJoinNearbyEntities(joiningPlayer(world(),0),piano));
        assertEquals(1,tasks.size());result.handle().stop();
    }
    @Test public void explicitPartsRejectDuplicatesAndOutOfRangeWithoutReservingActors() {
        LivingEntity a=entity(world),b=entity(world);
        for(int bad : new int[]{0,2}) {
            var request=new Request(owner,UUID.randomUUID(),"npc_test",List.of(
                new Performer(a.getUniqueId(),"piano",0),new Performer(b.getUniqueId(),"piano",bad)),80,32,.5f);
            assertEquals(Rejection.NO_DISTINCT_LAYER,service.start(request).rejection());
        }
        assertTrue(tasks.isEmpty());
        assertTrue(service.start(new Request(owner,UUID.randomUUID(),"npc_test",List.of(
            new Performer(a.getUniqueId(),"piano",1),new Performer(b.getUniqueId(),"piano",0)),80,32,.5f)).accepted());
    }
    @Test public void explicitEnsembleCanDoublePartsWithoutChangingNormalAdmission() {
        var a=entity(world);var b=entity(world);var c=entity(world);
        var request=new Request(owner,UUID.randomUUID(),"npc_test",List.of(
            new Performer(a.getUniqueId(),"piano",0),new Performer(b.getUniqueId(),"piano",1),
            new Performer(c.getUniqueId(),"piano",0)),80,32,.25f);
        assertEquals(Rejection.NO_DISTINCT_LAYER,service.start(request).rejection());
        assertTrue(service.startEnsemble(request).accepted());
        assertEquals(1,tasks.size());
        assertEquals(Rejection.ENTITY_BUSY,service.start(request(other,UUID.randomUUID(),a)).rejection());
    }
    private void replace(Class<?> type,String name,Object value)throws Exception {Field f=field(type,name);original.put(f,f.get(null));f.set(null,value);}
    private static Field field(Class<?> type,String name)throws Exception {Field f=type.getDeclaredField(name);f.setAccessible(true);return f;}
    @SuppressWarnings("unchecked") private static <T>T proxy(Class<T> type,InvocationHandler handler){return (T)Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},handler);}
    private static Object identity(Object p,Method m,Object[] a) {
        return switch(m.getName()) {case "equals"->p==a[0];case "hashCode"->System.identityHashCode(p);case "toString"->"fixture";default->throw new AssertionError(m.getName());};
    }
}
