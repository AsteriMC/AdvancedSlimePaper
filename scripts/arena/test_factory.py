"""Run the LevelChunk constructor transform against matching and foreign registries."""
from pathlib import Path
import subprocess
import tempfile

sources = {
    "RegistryAccess": "package net.minecraft.core; public class RegistryAccess {}",
    "PalettedContainerFactory": """
package net.minecraft.world.level.chunk;
import net.minecraft.core.RegistryAccess;
public record PalettedContainerFactory(RegistryAccess registry) {
    public static PalettedContainerFactory create(RegistryAccess r) {
        return new PalettedContainerFactory(r);
    }
}""",
    "Level": """
package net.minecraft.world.level;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
public record Level(RegistryAccess registryAccess, PalettedContainerFactory palettedContainerFactory) {}
""",
    "Check": """
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
class Base {
    final PalettedContainerFactory result;
    Base(Level level, PalettedContainerFactory factory) { result = factory; }
}
class Chunk extends Base {
    Chunk(Level level, RegistryAccess server) {
        super(level, PalettedContainerFactory.create(server));
    }
}
class Check {
    public static void main(String[] args) {
        var a = new RegistryAccess();
        var b = new RegistryAccess();
        var world = new Level(a, PalettedContainerFactory.create(a));
        assert new Chunk(world, a).result == world.palettedContainerFactory();
        assert new Chunk(world, b).result.registry() == b;
        assert new Chunk(world, b).result != new Chunk(world, b).result;
        System.out.println("PASS factory identity and fallback");
    }
}""",
    "Patch": """
import java.nio.file.*;
class Patch {
    public static void main(String[] args) throws Exception {
        Path file = Path.of("Chunk.class");
        Files.write(file, ArenaPatch.chunkFactory(Files.readAllBytes(file)));
    }
}"""
}
with tempfile.TemporaryDirectory() as tmp:
    for name, body in sources.items():
        (Path(tmp)/(name+".java")).write_text(body, "utf8")
    patch = Path(__file__).resolve().with_name("ArenaPatch.java")
    subprocess.run(["javac", "-d", tmp, patch, *(name+".java" for name in sources)], cwd=tmp, check=True)
    for name in ("Patch", "Check"):
        subprocess.run(["java", "-Xverify:all", "-ea", "-cp", tmp, name], cwd=tmp, check=True)
