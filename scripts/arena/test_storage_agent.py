"""Check the exact storage-only agent against the pinned ASP runtime classpath."""
import hashlib
from pathlib import Path
import subprocess
import sys
import tempfile
import zipfile

agent, classpath = map(Path, sys.argv[1:])
target = 'com.infernalsuite.asp.level.SlimeInMemoryWorld'
digest = 'fd811100d01b80038a28dbc0e8f8f320c9f4e70d5cd5f87e245b63856fa9209c'
with zipfile.ZipFile(agent) as jar:
    assert sorted(jar.namelist()) == sorted(['META-INF/MANIFEST.MF', 'ArenaAgent.class', digest+'.bin'])
    assert hashlib.sha256(jar.read(digest+'.bin')).hexdigest() != digest

source = """
class Check {
    public static void main(String[] args) throws Exception {
        var type = Class.forName("com.infernalsuite.asp.level.SlimeInMemoryWorld", false, Check.class.getClassLoader());
        var method = type.getDeclaredMethod("chunkSnapshot");
        assert java.lang.reflect.Modifier.isPrivate(method.getModifiers());
        assert java.util.Arrays.stream(type.getDeclaredMethods())
                .noneMatch(m -> m.getName().equals("restoreTransientChunks"));
    }
}
"""
with tempfile.TemporaryDirectory() as tmp:
    check = Path(tmp) / 'Check.java'
    check.write_text(source, 'utf8')
    result = subprocess.run(['java','-ea',f'-javaagent:{agent}=storage','@'+str(classpath),check],
                            check=True, capture_output=True, text=True)
    applied = [line for line in result.stdout.splitlines() if '[Arena]' in line]
    assert applied == ['[Arena] Applied '+target.replace('.','/')+' '+digest], applied
print('PASS storage-only packaging, exact runtime class and unchanged reset API')
