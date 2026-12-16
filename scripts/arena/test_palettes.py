"""Run with a JDK 25 server classpath argfile. Exercise actual NMS storage and cache code."""
from pathlib import Path
import subprocess,sys,tempfile
src=next((Path(__file__).resolve().parents[2]/'aspaper-server').rglob('SlimeChunkConverter.java')).read_text('utf8')
body=src[src.index('    // Each world'):src.index('    public static SlimeChunkLevel deserializeSlimeChunk')]
with tempfile.TemporaryDirectory() as tmp:
    test=Path(tmp)/'PaletteTest.java'
    test.write_text("""
import com.infernalsuite.asp.Converter;
import com.infernalsuite.asp.api.world.*;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.level.chunk.*;
import net.minecraft.core.IdMapper;
import com.mojang.serialization.*;
import java.util.*;
class PaletteTest {
    static class Block { static final Object BLOCK_STATE_REGISTRY = new Object(); }
    static class World {
        final Object registry;
        World(Object registry) {this.registry=registry;}
        Object globalMap(){return registry;}
        World palettedContainerFactory() {return this;}
        World blockStatesStrategy() {return this;}
    }
""" + body.replace('SlimeLevelInstance','World').replace('SlimeChunkConverter.class','PaletteTest.class') + """
    static <T> DataResult<PalettedContainer<T>> decodePalette(Codec<PalettedContainer<T>> codec,
            NbtOps ops,CompoundBinaryTag tag,World world,Object kind) {
        return decodePalette(codec,ops,tag,world,kind,0);
    }
    public static void main(String[] args) {
        World world=new World(new Object()), other=new World(new Object());
        World a=new World(Block.BLOCK_STATE_REGISTRY), b=new World(Block.BLOCK_STATE_REGISTRY);
        IdMapper<String> ids=new IdMapper<>();
        for (int i=0;i<128;i++) ids.add(("v"+i).intern());
        for (var strategy : List.of(Strategy.createForBlockStates(ids), Strategy.createForBiomes(ids))) {
            String[] mutable={"v2","v3"};
            var preset=presetCodec(Codec.STRING,strategy,"v0",mutable);
            mutable[0]="v4";
            assert presetCodec(Codec.STRING,strategy,"v0",new String[]{"v2","v3"})==preset;
            assert presetCodec(Codec.STRING,strategy,"v0",mutable)!=preset;
            var changed=presetCodec(Codec.STRING,strategy,"v0",mutable);
            assert presetCodec(Codec.STRING,strategy,"v1",mutable)!=changed;
            var initial=new PalettedContainer<>("v0",strategy,null);
            initial.set(0,0,0,"v1");
            var codec=MapCodec.unit(initial).codec();
            var tag=CompoundBinaryTag.empty();
            var ops=NbtOps.INSTANCE;
            var first=decodePalette(codec,ops,tag,world,null).getOrThrow();
            first.set(0,0,0,"v2");
            var next=decodePalette(codec,ops,tag,world,null).getOrThrow();
            assert next!=first && next.get(0,0,0)=="v1";
            for (int i=0;i<64;i++) next.set(i%4,(i/4)%4,i/16,ids.byId(i));
            assert decodePalette(codec,ops,tag,world,null).getOrThrow().get(0,0,0)=="v1";
            assert decodePalette(codec,ops,tag,other,null).getOrThrow()==initial;
            assert decodePalette(codec,ops,tag,world,Boolean.TRUE).getOrThrow()==initial;
            assert decodePalette(codec,ops,tag,world,new String[]{"preset"}).getOrThrow()==initial;
            assert decodePalette(codec,ops,tag.putInt("i",1),world,null).getOrThrow()==initial;
            assert decodePalette(codec,ops,tag.putInt("i",1),world,null).getOrThrow()!=initial;
            var invalid=Codec.INT.xmap(i -> initial, ignored -> 0);
            int size=paletteCaches.get(world).size();
            assert decodePalette(invalid,ops,tag.putInt("bad",1),world,null).error().isPresent();
            assert paletteCaches.get(world).size()==size;
            for (int i=0;i<300;i++) decodePalette(codec,ops,tag.putInt("i",i),world,null);
            assert paletteCaches.get(world).size()==256;
            var saved=decodePalette(codec,ops,tag,a,null).getOrThrow();
            saved.set(0,0,0,"v3");
            var reused=decodePalette(codec,ops,tag,b,null).getOrThrow();
            assert reused!=saved && reused.get(0,0,0)=="v2";
            assert decodePalette(codec,ops,tag,a,Boolean.TRUE).getOrThrow()==initial;
            assert decodePalette(codec,ops,tag,b,Boolean.TRUE).getOrThrow()==initial;
            assert decodePalette(codec,ops,tag,a,new String[]{"x","y"}).getOrThrow()==initial;
            assert decodePalette(codec,ops,tag,b,new String[]{"x","y"}).getOrThrow()!=initial;
            assert decodePalette(codec,ops,tag,b,new String[]{"y","x"}).getOrThrow()==initial;
            for(int i=0;i<4100;i++)decodePalette(codec,ops,tag.putInt("i",i),a,null);
            assert paletteCaches.get(Block.BLOCK_STATE_REGISTRY).size()==4096;
            paletteCaches.clear();
            structuralKeys = new LinkedHashMap<>(16, 0.75f, true);
            tagKeys = new it.unimi.dsi.fastutil.objects.Reference2ObjectLinkedOpenHashMap<>();
            var left = tag.putString("k","Aa");
            var equal = tag.putString("k","Aa");
            var different = tag.putString("k","BB");
            assert left != equal && left.equals(equal) && left.hashCode()==different.hashCode();
            indexPalette(left); indexPalette(equal); indexPalette(different);
            assert tagKeys.get(left)==tagKeys.get(equal) && tagKeys.get(left)!=tagKeys.get(different);
            assert decodePalette(codec,ops,left,a,null).getOrThrow()==initial;
            assert decodePalette(codec,ops,equal,b,null).getOrThrow()!=initial;
            assert decodePalette(codec,ops,different,b,null).getOrThrow()==initial;
            for(int i=0;i<17000;i++) indexPalette(tag.putInt("n",i));
            assert tagKeys.size()==16384 && structuralKeys.size()==8192 && !tagKeys.containsKey(left);
            assert decodePalette(codec,ops,left,a,null).getOrThrow()==initial;
            paletteCaches.clear();
        }
        var strategy = Strategy.createForBlockStates(ids);
        var mode = new String[]{"v17","v18"};
        var codec = presetCodec(Codec.STRING, strategy, "v0", mode);
        var ops = NbtOps.INSTANCE;
        var tags = new ArrayList<CompoundBinaryTag>();
        for (int n=0; n<192; n++) {
            var blocks = new PalettedContainer<>("v0", strategy, null);
            for(int i=0; i<4096; i++) blocks.set(i&15,i>>8,(i>>4)&15,ids.byId((i+n+(i==n?1:0))%16));
            CompoundBinaryTag raw = Converter.convertTag(codec.encodeStart(ops,blocks).getOrThrow());
            indexPalette(raw);
            tags.add(raw);
        }
        var sample=tags.get(0);
        decodePalette(codec,ops,sample,a,mode,4).getOrThrow();
        var cache=paletteCaches.get(Block.BLOCK_STATE_REGISTRY);
        assert !prepareBlockPalette(sample,indexPalette(sample),4);
        assert !prepareBlockPalette(sample,indexPalette(sample),64);
        assert !prepareBlockPalette(sample,indexPalette(sample),5);
        assert !prepareBlockPalette(CompoundBinaryTag.empty(),new Object(),4);
        var times=new long[2][7];
        for(int pass=0;pass<14;pass++){
            int warm=(pass^(pass/2))&1;
            cache.clear();
            if(warm==1) {
                java.util.concurrent.CompletableFuture.runAsync(() -> {
                    for(var tag:tags) assert prepareBlockPalette(tag,indexPalette(tag),4);
                }).join();
                assert cache.size()==tags.size();
            }
            var results=new ArrayList<PalettedContainer<String>>();
            long start=System.nanoTime();
            for(var tag:tags) results.add(decodePalette(codec,ops,tag,b,mode,4).getOrThrow());
            times[warm][pass/2]=System.nanoTime()-start;
            for(int n=0;n<tags.size();n++){
                var copy=results.get(n);
                for(int i=0;i<4096;i++) assert copy.get(i&15,i>>8,(i>>4)&15)==ids.byId((i+n+(i==n?1:0))%16);
                copy.set(0,0,0,"v70");
                assert decodePalette(codec,ops,tags.get(n),a,mode,4).getOrThrow().get(0,0,0)!="v70";
            }
        }
        int before=cache.size();
        decodePalette(codec,ops,sample,b,new String[]{"v18","v17"},4).getOrThrow();
        assert cache.size()==before+1;
        Arrays.sort(times[0]);Arrays.sort(times[1]);
        System.out.println("192 sections median foreground ms: ordinary="+times[0][3]/1e6+" prepared="+times[1][3]/1e6);
        System.out.println("PASS: copy isolation, resize, world, preset, biome, eviction, worker preparation");
    }
}
""",'utf8')
    subprocess.run(['java','-ea','@'+sys.argv[1],test],check=True)
