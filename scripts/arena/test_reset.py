"""Run the actual ASP reset method with controllable holder and level lifetimes."""
from pathlib import Path
import tempfile,subprocess
root=Path(__file__).resolve().parents[2]
source=(root/'aspaper-server/src/main/java/com/infernalsuite/asp/level/SlimeInMemoryWorld.java').read_text('utf8')
method=source[source.index('    public int restoreTransientChunks'):source.index('    @Override\n    public String getName()')]
assert 'this.discardingTransientChunks || FastChunkPruner.canBePruned' in source
method=method.replace('org.bukkit.Bukkit','Check').replace('Long2ObjectMap<SlimeChunk>', 'Map<Long,SlimeChunk>').replace('Long2ObjectOpenHashMap<>','HashMap<>')
code="""
import java.util.*;
class Check {
 static boolean main=true;
 static Check current;
 static boolean isPrimaryThread(){return main;}
 static Check getWorld(String name){return current;}
 boolean readOnly=true, fail=false;
 int holders, ticks;
 Check instance=this,chunkHolderManager=this;
 List<String> players=new ArrayList<>();
 Map<Long,SlimeChunk> chunkStorage=new HashMap<>();
 Check moonrise$getChunkTaskScheduler(){return this;}
 int size(){return holders;}
 void processUnloads(){
   assert discardingTransientChunks;
   if(fail)throw new IllegalStateException();
   holders--;
 }
 Check getWorld(){return this;}
 List<String> players(){return players;}
 List<String> getEntities(){return List.of();}
 List<String> getForceLoadedChunks(){return List.of();}
 Check getBlockTicks(){return this;}
 Check getFluidTicks(){return this;}
 int count(){return ticks;}
 String getName(){return "arena";}
 record SlimeChunk(int getX,int getZ){}
 record SlimeWorld(boolean isReadOnly,String getName,List<SlimeChunk> getChunkStorage) implements SlimeWorldInstanceBase {}
 interface SlimeWorldInstanceBase {}
 static class Util {static long chunkPosition(int x,int z){return ((long)x<<32)|(z&0xffffffffL);}}
 static void denied(Runnable r){
    try{r.run();throw new AssertionError();}catch(IllegalStateException expected){}
 }
""" + method.replace('template instanceof SlimeWorldInstance','((Object) template) instanceof Check') + """
 public static void main(String[] args){
    Check c=current=new Check();
    var seed=new SlimeWorld(true,"arena",List.of(new SlimeChunk(1,0)));
    c.chunkStorage.put(0L,new SlimeChunk(0,0));
    c.holders=1;
    main=false;denied(()->c.restoreTransientChunks(seed));main=true;
    c.readOnly=false;denied(()->c.restoreTransientChunks(seed));c.readOnly=true;
    c.players.add("test");denied(()->c.restoreTransientChunks(seed));c.players.clear();
    c.fail=true;denied(()->c.restoreTransientChunks(seed));c.fail=false;
    assert !c.discardingTransientChunks;
    assert c.restoreTransientChunks(seed)==1;
    assert !c.discardingTransientChunks && c.chunkStorage.containsKey(0L);
    c.ticks=1;denied(()->c.restoreTransientChunks(seed));c.ticks=0;
    assert c.restoreTransientChunks(seed)==0;
    assert !c.chunkStorage.containsKey(0L) && c.chunkStorage.size()==1;
    System.out.println("PASS transient drain, safety checks, exception cleanup and replacement");
 }
}
"""
with tempfile.TemporaryDirectory() as tmp:
 p=Path(tmp)/'Check.java'
 p.write_text(code,'utf8')
 subprocess.run(['java','-ea',p],check=True)
