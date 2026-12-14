import ca.spottedleaf.moonrise.common.misc.NearbyPlayers;
import ca.spottedleaf.moonrise.common.misc.NearbyPlayers.NearbyMapType;
import ca.spottedleaf.moonrise.common.misc.NearbyPlayers.TrackedChunk;
import it.unimi.dsi.fastutil.longs.Long2ReferenceOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import java.util.Arrays;

/** Run with assertions and R53 (false), then R66 (true). No player or level is registered. */
class GeneralIndexCheck {
    static void verify(NearbyPlayers index, int x, int z, NearbyMapType type, Object expected) {
        int bx = x * 16 + 15, bz = z * 16 + 1;
        assert index.getPlayersByChunk(x,z,type) == expected;
        assert index.getPlayersByBlock(bx,bz,type) == expected;
        assert index.getPlayers(new ChunkPos(x,z),type) == expected;
        assert index.getPlayers(new BlockPos(bx,-60,bz),type) == expected;
    }
    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        boolean patched = Boolean.parseBoolean(args[0]);
        if (args.length > 1 && args[1].equals("reverse")) Class.forName(TrackedChunk.class.getName());
        var index = new NearbyPlayers(null);
        var field = NearbyPlayers.class.getDeclaredField("byChunk");
        field.setAccessible(true);
        var all = (Long2ReferenceOpenHashMap<TrackedChunk>)field.get(index);
        field = NearbyPlayers.class.getDeclaredField("directByChunk");
        field.setAccessible(true);
        var direct = (Long2ReferenceOpenHashMap<?>[])field.get(index);
        var general = NearbyMapType.GENERAL;
        if (args.length > 1 && args[1].equals("stub")) {
            // Test-only classpath supplies an inert ServerPlayer with a public zero-arg constructor.
            var constructor = net.minecraft.server.level.ServerPlayer.class.getConstructor();
            var one = constructor.newInstance();
            var two = constructor.newInstance();
            var chunk = new TrackedChunk(0L,index);
            all.put(0L,chunk);
            chunk.addPlayer(one,general);
            chunk.addPlayer(two,general);
            var list = chunk.getPlayers(general);
            assert list.size()==2 && list.getChecked(0)==one && list.getChecked(1)==two;
            chunk.removePlayer(one,general);
            assert list.size()==1 && list.getChecked(0)==two;
            verify(index,0,0,general,list);
            chunk.removePlayer(two,general);
            assert chunk.isEmpty();
            verify(index,0,0,general,null);
            all.remove(0L);
        }
        for (int x : new int[]{-331,-1,0,1,34}) for (int z : new int[]{0,-17,5}) {
            var key = ((long)z << 32) | (x & 0xffffffffL);
            verify(index,x,z,general,null);
            var chunk = new TrackedChunk(key,index);
            all.put(key,chunk);
            for (var type : NearbyMapType.values()) {
                verify(index,x,z,type,null);
                chunk.addPlayer(null,type);
                var list = chunk.getPlayers(type);
                assert list != null && list.size()==1;
                verify(index,x,z,type,list);
                assert direct[type.ordinal()].isEmpty() == (patched && type==general);
            }
            for (var type : NearbyMapType.values()) {
                chunk.removePlayer(null,type);
                verify(index,x,z,type,null);
                assert direct[type.ordinal()].isEmpty();
                assert chunk.isEmpty() == (type.ordinal()==NearbyMapType.values().length-1);
            }
            all.remove(key);
        }
        direct[general.ordinal()] = new Long2ReferenceOpenHashMap<>(4489);
        long[] times = new long[90];
        for (int n=-30;n<times.length;n++) {
            long start=System.nanoTime();
            for (int x=-33;x<=33;x++) for(int z=-33;z<=33;z++) {
                long key=((long)z << 32) | (x & 0xffffffffL);
                var chunk=new TrackedChunk(key,index);
                all.put(key,chunk);
                chunk.addPlayer(null,general);
            }
            assert direct[general.ordinal()].size()==(patched?0:4489);
            for (int x=-33;x<=33;x++) for(int z=-33;z<=33;z++) {
                assert index.getPlayersByChunk(x,z,general).size()==1;
                long key=((long)z << 32) | (x & 0xffffffffL);
                all.get(key).removePlayer(null,general);
                all.remove(key);
            }
            if(n>=0) times[n]=System.nanoTime()-start;
            assert all.isEmpty() && direct[general.ordinal()].isEmpty();
        }
        Arrays.sort(times);
        System.out.println("PASS patched="+patched+" medianNs="+times[45]+" p95Ns="+times[85]);
    }
}
