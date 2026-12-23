"""Run the exact arena agent against the server classpath and compare every index."""
from pathlib import Path
import subprocess, sys, tempfile
cp, agent = sys.argv[1:]
code = """
import net.minecraft.util.SimpleBitStorage;
import java.util.*;
class Check {
    public static void main(String[] args) {
        var r = new Random(154);
        int cases = 0;
        for (int bits : new int[]{1,3,4,5,6,7,10,15}) {
            for (int size : new int[]{1,64,4095,4096,257}) {
                for (int round = 0; round < 24; round++) {
                    int[] input = new int[size];
                    int mask = (1 << bits) - 1;
                    for (int i=0; i<size; i++) {
                        input[i] = switch (round) {
                            case 0 -> 0;
                            case 1 -> mask;
                            case 2 -> (i/16) & mask;
                            case 3 -> i == size-1 ? mask : 0;
                            default -> r.nextInt(mask+1);
                        };
                    }
                    var storage = new SimpleBitStorage(bits,size,input);
                    var original = storage.getRaw().clone();
                    var map = storage.moonrise$countEntries();
                    int total = 0;
                    for (var entry : map.int2ObjectEntrySet()) {
                        int last = -1;
                        for (short pos : entry.getValue()) {
                            if (pos <= last || input[pos] != entry.getIntKey()) throw new AssertionError();
                            last = pos;
                            total++;
                        }
                    }
                    if (total != size || !Arrays.equals(original, storage.getRaw())) throw new AssertionError();
                    var again = storage.moonrise$countEntries();
                    map.get(input[0]).clear();
                    if (again.get(input[0]).isEmpty()) throw new AssertionError();
                    cases++;
                }
            }
        }
        System.out.println("PASS "+cases+" storage cases, exact positions, sorted, fresh lists and fallback");
    }
}
"""
with tempfile.TemporaryDirectory() as tmp:
    f=Path(tmp)/'Check.java'
    f.write_text(code,'utf8')
    for args in [[], ['-javaagent:'+agent]]:
        out=subprocess.check_output(['java',*args,'@'+cp,str(f)],text=True)
        print(out)
        if args and '[Arena] Applied net/minecraft/util/SimpleBitStorage 58e76604' not in out:
            raise RuntimeError('Patch not active')
