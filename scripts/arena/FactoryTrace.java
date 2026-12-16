import java.nio.file.Path;
import java.util.*;
import jdk.jfr.consumer.*;

/** Trace SlimeChunkConverter::deserializeSlimeChunk and PalettedContainerFactory::create
 * at zero threshold. Include a world load as a positive control for factory events. */
class FactoryTrace {
    record Span(long start, long end, boolean factory) {}

    public static void main(String[] args) throws Exception {
        for (String path : args) {
            var spans = new ArrayList<Span>();
            try (var input = new RecordingFile(Path.of(path))) {
                while (input.hasMoreEvents()) {
                    var event = input.readEvent();
                    if (!event.getEventType().getName().equals("jdk.MethodTrace") || event.getThread() == null
                            || !"Server thread".equals(event.getThread().getJavaName())) continue;
                    RecordedMethod method = event.getValue("method");
                    if (method == null) continue;
                    String name = method.getType().getName() + "." + method.getName();
                    boolean factory = name.equals("net.minecraft.world.level.chunk.PalettedContainerFactory.create");
                    if (!factory && !name.equals("com.infernalsuite.asp.level.chunk.SlimeChunkConverter.deserializeSlimeChunk"))
                        continue;
                    var time = event.getStartTime();
                    long start = time.getEpochSecond()*1_000_000_000L + time.getNano();
                    spans.add(new Span(start, start + event.getDuration().toNanos(), factory));
                }
            }
            spans.sort(Comparator.comparingLong(Span::start).thenComparing(Span::factory));
            long end = 0;
            int chunks = 0, inside = 0, outside = 0;
            for (var span : spans) {
                if (!span.factory) {
                    chunks++;
                    end = Math.max(end, span.end);
                } else if (span.end <= end) inside++;
                else outside++;
            }
            if (chunks == 0 || outside == 0)
                throw new IllegalArgumentException("Missing chunk or independent factory events in " + path);
            System.out.printf("%s chunks=%d factoriesInside=%d factoriesOutside=%d%n",
                    Path.of(path).getFileName(), chunks, inside, outside);
        }
    }
}
