"""Run with a fastutil jar. Exercise the actual storage code without a server."""
from pathlib import Path
import sys, tempfile, subprocess

root = Path(__file__).resolve().parents[2]
source = (root/'aspaper-server/src/main/java/com/infernalsuite/asp/level/SlimeInMemoryWorld.java').read_text('utf8')
field = source.index('    private final Long2ObjectMap<SlimeChunk> chunkStorage =')
methods = source.index('    public SlimeChunk getChunk(int x, int z)')
reset = source.index('        synchronized (this.chunkStorage)', source.index('public int restoreTransientChunks'))
fixture = """
import java.util.*;
import java.util.concurrent.*;
import it.unimi.dsi.fastutil.longs.*;
class Check {
    record SlimeChunk(int x) {}
    static class Util { static long chunkPosition(int x, int z) {return x;} }
""" + source[field:source.index(';',field)+1] + source[methods:source.index('    @Override',source.index('    public Collection<SlimeChunk> getChunkStorage()',methods))].replace('@Override','') + """
    void reset(Long2ObjectMap<SlimeChunk> replacement) {
""" + source[reset:source.index('        return 0;',reset)] + """
    }
    public static void main(String[] args) throws Exception {
        var c = new Check();
        var seed = new Long2ObjectOpenHashMap<SlimeChunk>();
        seed.put(0L,new SlimeChunk(0));
        c.reset(seed);
        var snapshot = c.getChunkStorage();
        var map = c.chunkSnapshot();
        var gate = new CyclicBarrier(4);
        try (var pool = Executors.newFixedThreadPool(4)) {
            List<Future<?>> tasks = new ArrayList<>();
            for (int r=0;r<3;r++) tasks.add(pool.submit(() -> {
                gate.await();
                for (int i=0;i<120000;i++) {
                    assert c.getChunk(0,0).x()==0;
                    var chunk = c.getChunk(i%1024,0);
                    assert chunk==null || chunk.x()==i%1024;
                    if (i%512==0) {
                        for (var entry:c.chunkSnapshot().long2ObjectEntrySet())
                            assert entry.getLongKey()==entry.getValue().x();
                        for (var v:c.getChunkStorage()) assert v!=null;
                    }
                }
                return null;
            }));
            tasks.add(pool.submit(() -> {
                gate.await();
                for (int n=0;n<128;n++) {
                    for (int i=1;i<=1024;i++) c.chunkStorage.put((long)i,new SlimeChunk(i));
                    for (int i=1024;i>0;i--) c.chunkStorage.remove((long)i);
                    c.reset(seed);
                }
                return null;
            }));
            for (var f:tasks) f.get();
        }
        c.chunkStorage.put(5L,new SlimeChunk(5));
        assert snapshot.size()==1 && map.size()==1 && c.getChunkStorage().size()==2;
        System.out.println("PASS chunk resize, reads, reset and snapshot iteration");
    }
}
"""
with tempfile.TemporaryDirectory() as tmp:
    path=Path(tmp)/'Check.java'
    path.write_text(fixture,'utf8')
    subprocess.run(['java','-ea','-cp',sys.argv[1],path],check=True,timeout=45)
