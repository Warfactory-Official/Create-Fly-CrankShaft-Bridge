package mov.movblock.bootstrap;

import mov.movblock.resources.MetadataJson;
import net.fabricmc.loader.impl.lib.gson.JsonReader;

import java.io.IOException;
import java.io.Reader;

/** Uses Fabric's early JSON reader without loading game libraries. */
public final class FabricJsonReader implements MetadataJson.Input {
    private final JsonReader reader;

    public FabricJsonReader(Reader input) {
        this(new JsonReader(input));
    }

    public FabricJsonReader(JsonReader reader) {
        this.reader = reader;
    }

    @Override
    public String peek() throws IOException {
        return reader.peek().toString();
    }

    @Override
    public void beginObject() throws IOException {
        reader.beginObject();
    }

    @Override
    public void endObject() throws IOException {
        reader.endObject();
    }

    @Override
    public void beginArray() throws IOException {
        reader.beginArray();
    }

    @Override
    public void endArray() throws IOException {
        reader.endArray();
    }

    @Override
    public boolean hasNext() throws IOException {
        return reader.hasNext();
    }

    @Override
    public String nextName() throws IOException {
        return reader.nextName();
    }

    @Override
    public String nextString() throws IOException {
        return reader.nextString();
    }

    @Override
    public boolean nextBoolean() throws IOException {
        return reader.nextBoolean();
    }

    @Override
    public void nextNull() throws IOException {
        reader.nextNull();
    }

    @Override
    public void close() throws IOException {
        reader.close();
    }
}
