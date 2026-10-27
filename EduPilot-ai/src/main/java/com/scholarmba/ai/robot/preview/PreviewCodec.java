package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.databind.*;
import org.springframework.stereotype.Component;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

@Component
public class PreviewCodec {
    private final ObjectMapper json;
    public PreviewCodec(ObjectMapper mapper) {
        json = mapper.copy().findAndRegisterModules()
                .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true)
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
                .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);
    }
    public String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (Exception e) { throw new PreviewException(409, "PREVIEW_CONTENT_INVALID"); }
    }
    public <T> T decode(String value, Class<T> type) {
        try { return json.readValue(value, type); }
        catch (Exception e) { throw new PreviewException(409, "PREVIEW_CONTENT_INVALID"); }
    }
    public String hash(Object value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(encode(value).getBytes(StandardCharsets.UTF_8))); }
        catch (PreviewException e) { throw e; }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
}
