import os,sys,subprocess,zipfile
from pathlib import Path
here=Path(__file__).resolve().parent
repo=here.parents[1]
storage_only = sys.argv[1:2] == ['--storage-only']
server,classpath,out=map(Path,sys.argv[2:] if storage_only else sys.argv[1:])
out.mkdir(exist_ok=True,parents=True)
source='aspaper-server/src/main/java/com/infernalsuite/asp/level/SlimeInMemoryWorld.java'
# Backport the reset and storage changes to the pinned runtime, preserving its PDC.
old=subprocess.check_output(['git','-C',repo,'show','b09dd36:'+source]).decode()
current=(repo/source).read_text('utf8')
field='    private final Long2ObjectMap<SlimeChunk> chunkStorage ='
getter='    public Collection<SlimeChunk> getChunkStorage()'
for start,end in ((field,';'),(getter,'    @Override')):
    assert old.count(start)==current.count(start)==1
    old=old[:old.index(start)]+current[current.index(start):current.index(end,current.index(start))]+old[old.index(end,old.index(start)):]
entries='this.chunkStorage.long2ObjectEntrySet()'
assert old.count(entries)==1
old=old.replace(entries,'chunkSnapshot().long2ObjectEntrySet()')
if storage_only:
    # Only the synchronized map and snapshot readers. Preserve the pinned runtime's
    # original world lifecycle, conversion, lighting and transient chunk behaviour.
    import hashlib
    if hashlib.sha256(server.read_bytes()).hexdigest() != '06465272dcf3ae351077e3848cd3c5f3b8ab6b4e104e22441f17f3e225a2d948':
        raise ValueError('Unknown ASP server build')
    target='com/infernalsuite/asp/level/SlimeInMemoryWorld.class'
    with zipfile.ZipFile(server) as original:
        digest=hashlib.sha256(original.read(target)).hexdigest()
    if digest != 'fd811100d01b80038a28dbc0e8f8f320c9f4e70d5cd5f87e245b63856fa9209c':
        raise ValueError('Unknown ASP storage implementation')
    src=out/'SlimeInMemoryWorld.java'
    src.write_text(old,'utf8')
    subprocess.run([Path(os.environ['JAVA_HOME'])/'bin/javac','@'+str(classpath),'-proc:none','-d',out,src,here/'ArenaAgent.java'],check=True)
    with zipfile.ZipFile(out/'asp-storage.jar','w') as jar:
        jar.writestr('META-INF/MANIFEST.MF','Manifest-Version: 1.0\r\nPremain-Class: ArenaAgent\r\n\r\n')
        jar.write(out/'ArenaAgent.class','ArenaAgent.class')
        jar.write(out/target,digest+'.bin')
    sys.exit(0)
anchor='    @Override\n    public String getName()'
method=current[current.index('    /**\n     * Re-seed'):current.index(anchor)]
assert old.count(anchor)==1
prune='        if (FastChunkPruner.canBePruned(this, providedChunk, slices)) {'
discard=next(line for line in current.splitlines() if '|| FastChunkPruner.canBePruned' in line)
assert old.count(prune)==1
old=old.replace(prune,discard)
java=Path(os.environ['JAVA_HOME'])/'bin'
src=out/'SlimeInMemoryWorld.java'
src.write_text(old.replace(anchor,method+anchor),'utf8')
# Compile only the palette helper. Keep each runtime's own lighting and tick conversion.
converter=repo/source.replace('SlimeInMemoryWorld.java','chunk/SlimeChunkConverter.java')
text=converter.read_text('utf8')
helper=out/'SlimeChunkConverter.java'
helper.write_text(text[:text.index('    private static final Codec')] +
                  text[text.index('    // Each world'):text.index('    public static SlimeChunkLevel deserializeSlimeChunk')] + '}','utf8')
subprocess.run([java/'javac','@'+str(classpath),'-proc:none','-d',out,src,here/'ArenaAgent.java',here/'ReferenceList.java',here/'SimpleBitStorage.java'],check=True)
subprocess.run([java/'javac','@'+str(classpath),'-proc:none','-d',out,helper],check=True)
subprocess.run([java/'java','@'+str(classpath),here/'ArenaPatch.java',server,out],check=True)
with zipfile.ZipFile(out/'arena.jar','w') as jar:
    jar.writestr('META-INF/MANIFEST.MF','Manifest-Version: 1.0\r\nPremain-Class: ArenaAgent\r\n\r\n')
    jar.write(out/'ArenaAgent.class','ArenaAgent.class')
    bins=list(out.glob('*.bin'))
    assert len(bins)==8
    for p in bins: jar.write(p,p.name)
