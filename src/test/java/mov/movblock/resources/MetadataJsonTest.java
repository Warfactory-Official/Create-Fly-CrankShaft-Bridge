package mov.movblock.resources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import mov.movblock.bootstrap.FabricJsonReader;
import net.fabricmc.loader.impl.lib.gson.JsonReader;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.Reader;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Map;

class MetadataJsonTest {
    @Test
    void retainsExactNumbersAndMixedArrayValues() {
        var value =
                (Map<?, ?>)
                        MetadataJson.read(
                                "{\"values\":[null,true,false,12345678901234567890.01234567890123456789,\"text\"]}");
        assertEquals(
                Arrays.asList(
                        null,
                        true,
                        false,
                        new BigDecimal("12345678901234567890.01234567890123456789"),
                        "text"),
                value.get("values"));
        assertThrows(IllegalArgumentException.class, () -> MetadataJson.read("{} []"));
    }

    @Test
    void retainsTheParseFailureWhenClosingTheReaderAlsoFails() {
        try {
            MetadataJson.useReader(reader -> new FabricJsonReader(new FailingReader(reader)));
            var failure =
                    assertThrows(IllegalArgumentException.class, () -> MetadataJson.read("\"x\""));
            assertEquals("parse failure", failure.getCause().getMessage());
            assertEquals(1, failure.getCause().getSuppressed().length);
            assertEquals("close failure", failure.getCause().getSuppressed()[0].getMessage());
        } finally {
            MetadataJson.useReader(FabricJsonReader::new);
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
