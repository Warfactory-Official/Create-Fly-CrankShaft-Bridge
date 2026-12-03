package mov.movblock.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import mov.movblock.resources.GsonJsonReader;
import mov.movblock.resources.MetadataJson;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Map;

class NeoForgeJsonInputTest {
    @Test
    void retainsExactNumbersAndRejectsAmbiguousDocuments() {
        MetadataJson.useReader(GsonJsonReader::new);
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
        assertThrows(
                IllegalArgumentException.class, () -> MetadataJson.read("{\"x\":null,\"x\":2}"));
        assertThrows(IllegalArgumentException.class, () -> MetadataJson.read("{} []"));
    }
}
