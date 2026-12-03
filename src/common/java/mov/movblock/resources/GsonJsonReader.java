package mov.movblock.resources;

import com.google.gson.stream.JsonReader;

import java.io.IOException;
import java.io.Reader;

/** Reads metadata with Gson's streaming API. */
public final class GsonJsonReader implements MetadataJson.Input {
    private final JsonReader reader;

    public GsonJsonReader(Reader reader) {
        this.reader = new JsonReader(reader);
    }

    @Override
    public String peek() throws IOException {
        return reader.peek().name();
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
