import os,sys,subprocess,zipfile
from pathlib import Path
here=Path(__file__).resolve().parent
repo=here.parents[1]
server,classpath,out=map(Path,sys.argv[1:])
out.mkdir(exist_ok=True,parents=True)
source='aspaper-server/src/main/java/com/infernalsuite/asp/level/SlimeInMemoryWorld.java'
# Runtime is older than main. Backport the reset method alone, preserving its PDC.
old=subprocess.check_output(['git','-C',repo,'show','b09dd36:'+source]).decode()
current=(repo/source).read_text('utf8')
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
subprocess.run([java/'javac','@'+str(classpath),'-proc:none','-d',out,src,here/'ArenaAgent.java',here/'ReferenceList.java'],check=True)
subprocess.run([java/'java','@'+str(classpath),here/'ArenaPatch.java',server,out],check=True)
with zipfile.ZipFile(out/'arena.jar','w') as jar:
    jar.writestr('META-INF/MANIFEST.MF','Manifest-Version: 1.0\r\nPremain-Class: ArenaAgent\r\n\r\n')
    jar.write(out/'ArenaAgent.class','ArenaAgent.class')
    bins=list(out.glob('*.bin'))
    assert len(bins)==5
    for p in bins: jar.write(p,p.name)
