"""Run with server.jar fastutil.jar arena.jar and JAVA_HOME pointing to JDK 25."""
import os, pathlib, subprocess, sys, tempfile

server, fast, agent = sys.argv[1:]
jdk = pathlib.Path(os.environ['JAVA_HOME']) / 'bin'
with tempfile.TemporaryDirectory() as tmp:
    path = pathlib.Path(tmp)
    cp = os.pathsep.join([tmp, server, fast])
    (path / 'ServerPlayer.java').write_text("""
package net.minecraft.server.level;
public class ServerPlayer {
    public boolean equals(Object o) { return o instanceof ServerPlayer; }
    public int hashCode() { return 1; }
}
""")
    (path / 'Check.java').write_text("""
import net.minecraft.server.level.ServerPlayer;
import ca.spottedleaf.moonrise.common.list.ReferenceList;
class Check {
    static final ServerPlayer[] empty = {};
    static final Object[] keep = new Object[50000];
    static final ServerPlayer a = new ServerPlayer(), b = new ServerPlayer();
    static void cycle() {
        for (int i=0; i<keep.length; i++) {
            var l = new ReferenceList<>(empty);
            l.add(a); l.add(b); l.remove(a); l.remove(b);
            keep[i] = l;
        }
    }
    public static void main(String[] args) throws Exception {
        var field = ReferenceList.class.getDeclaredField("referenceToIndex");
        field.setAccessible(true);
        assert field.get(new ReferenceList<>()) != null;
        var l = new ReferenceList<>(empty);
        assert l.add(a) && l.add(b) && !l.add(a) && !l.contains(new ServerPlayer());
        assert l.add(null) && l.contains(null) && l.add(new ServerPlayer());
        assert (field.get(l)==null) == Boolean.parseBoolean(args[0]);
        var small = l.copy();
        assert l.add(new ServerPlayer()) && field.get(l)!=null && l.size()==5;
        var big = l.copy();
        var last = big.getChecked(4);
        assert big.remove(a) && big.getChecked(0)==last && big.remove(last);
        assert big.remove(null) && !big.remove(null);
        l.clear();
        assert l.size()==0 && !l.contains(a) && l.add(a);
        assert small.size()==4 && small.getRawDataUnchecked().getClass()==empty.getClass();
        assert small.remove(null);
        var it = small.iterator();
        while(it.hasNext()) { it.next(); it.remove(); }
        assert small.size()==0 && !small.contains(a);
        small.add(a); small.clear(); assert small.add(a);
        cycle();
        var bean = (com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        long start = bean.getCurrentThreadAllocatedBytes();
        cycle();
        long used = bean.getCurrentThreadAllocatedBytes()-start;
        System.out.println("passed patched="+args[0]+" bytes/list="+used/keep.length);
    }
}
""")
    subprocess.run([jdk/'javac','-proc:none','-cp',cp,'-d',tmp,path/'ServerPlayer.java',path/'Check.java'],check=True)
    for flags in ([], ['-javaagent:'+agent]):
        subprocess.run([jdk/'java','-ea',*flags,'-cp',cp,'Check',str(bool(flags)).lower()],check=True)
