import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import jdk.jfr.consumer.*;

/** Attribute each main-thread execution sample once within a traced player registration. */
class NearbyTrace {
    record Window(Instant begin, Instant end) {}
    static final List<String> buckets = List.of("request", "list", "table", "area", "callback", "other");

    static String bucket(RecordedStackTrace trace) {
        if (trace == null) return "other";
        String result = "other";
        for (var frame : trace.getFrames()) {
            var m = frame.getMethod();
            if (m == null) continue;
            String owner = m.getType().getName();
            if (m.getName().equals("moonrise$requestChunkData")) return "request";
            if (!result.equals("other")) continue;
            if (owner.endsWith(".ReferenceList") || owner.endsWith("NearbyPlayers$TrackedChunk")) result = "list";
            else if (owner.endsWith(".Long2ReferenceOpenHashMap")) result = "table";
            else if (owner.endsWith("NearbyPlayers$TrackedPlayer")) result = "callback";
            else if (owner.endsWith(".SingleUserAreaMap")) result = "area";
        }
        return result;
    }

    public static void main(String[] files) throws Exception {
        System.out.println("file,join,ms,samples," + String.join(",", buckets));
        for (String file : files) {
            var windows = new ArrayList<Window>();
            var samples = new TreeMap<Instant,List<String>>();
            try (var input = new RecordingFile(Path.of(file))) {
                while (input.hasMoreEvents()) {
                    var e = input.readEvent();
                    String kind = e.getEventType().getName();
                    if (kind.equals("jdk.ExecutionSample")) {
                        var t = e.getThread("sampledThread");
                        if (t != null && "Server thread".equals(t.getJavaName()))
                            samples.computeIfAbsent(e.getStartTime(), k -> new ArrayList<>()).add(bucket(e.getStackTrace()));
                    } else if (kind.equals("jdk.MethodTrace") && e.getThread() != null
                            && "Server thread".equals(e.getThread().getJavaName())) {
                        RecordedMethod m = e.getValue("method");
                        if (m != null && m.getType().getName().equals("ca.spottedleaf.moonrise.common.misc.NearbyPlayers")
                                && m.getName().equals("addPlayer")) windows.add(new Window(e.getStartTime(), e.getEndTime()));
                    }
                }
            }
            if (windows.isEmpty() || samples.isEmpty()) throw new IllegalArgumentException("Missing events in " + file);
            windows.sort(Comparator.comparing(Window::begin));
            int i = 0;
            for (var w : windows) {
                var hits = samples.subMap(w.begin, w.end).values().stream().flatMap(List::stream).toList();
                System.out.printf(Locale.ROOT, "%s,%d,%.3f,%d", Path.of(file).getFileName(), ++i,
                        java.time.Duration.between(w.begin,w.end).toNanos()/1e6, hits.size());
                for (var key : buckets) System.out.print("," + Collections.frequency(hits, key));
                System.out.println();
            }
        }
    }
}
