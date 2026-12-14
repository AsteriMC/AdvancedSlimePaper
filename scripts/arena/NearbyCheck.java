import ca.spottedleaf.moonrise.common.misc.NearbyPlayers;
import it.unimi.dsi.fastutil.longs.Long2ReferenceOpenHashMap;

// Run with -ea and the server classpath, first unmodified (false), then with arena.jar (true).
class NearbyCheck {
    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        var index = new NearbyPlayers(null);
        var field = NearbyPlayers.class.getDeclaredField("byChunk");
        field.setAccessible(true);
        var map = (Long2ReferenceOpenHashMap<Object>)field.get(index);
        var capacity = Long2ReferenceOpenHashMap.class.getDeclaredField("n");
        capacity.setAccessible(true);
        int radius = NearbyPlayers.GENERAL_AREA_VIEW_DISTANCE_BLOCKS / 16;
        assert radius == 33;
        map.ensureCapacity(67*67);
        int changes = 0, previous = capacity.getInt(map);
        assert previous == 8192;
        for (int cycle=0; cycle<3; cycle++) {
            for (int pass=0; pass<2; pass++) {
                for (int x=-radius; x<=radius; x++) for (int z=-radius; z<=radius; z++) {
                    long key = ((long)z << 32) | (x & 0xffffffffL);
                    if (pass==0) { assert map.put(key,index)==null; }
                    else { assert map.remove(key)==index; }
                    int now = capacity.getInt(map);
                    if (now!=previous) changes++;
                    previous=now;
                }
                assert map.size()==(pass==0?4489:0);
            }
        }
        assert (changes==0)==Boolean.parseBoolean(args[0]);
        System.out.println("resizes="+changes+" final capacity="+previous);
    }
}
