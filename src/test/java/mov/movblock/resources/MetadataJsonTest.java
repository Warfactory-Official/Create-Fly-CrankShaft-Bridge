package mov.movblock.resources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import net.fabricmc.loader.impl.lib.gson.JsonReader;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.Reader;

class MetadataJsonTest {
    @Test
    void retainsTheParseFailureWhenClosingTheReaderAlsoFails() {
        try {
            MetadataJson.useReader(FailingReader.class);
            var failure =
                    assertThrows(IllegalArgumentException.class, () -> MetadataJson.read("\"x\""));
            assertEquals("parse failure", failure.getCause().getMessage());
            assertEquals(1, failure.getCause().getSuppressed().length);
            assertEquals("close failure", failure.getCause().getSuppressed()[0].getMessage());
        } finally {
            MetadataJson.useReader(JsonReader.class);
        }
    }

    public static final class FailingReader extends JsonReader {
        public FailingReader(Reader reader) {
            super(reader);
        }

        @Override
        public String nextString() throws IOException {
            throw new IOException("parse failure");
        }

        @Override
        public void close() throws IOException {
            throw new IOException("close failure");
        }
    }
}
