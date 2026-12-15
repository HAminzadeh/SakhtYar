package com.sakhtyar.airuntime.mcp;

import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.Map;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import static com.sakhtyar.airuntime.mcp.McpContract.*;

/** Existing Jackson 3 dependency; restricted independent parser, no default typing. */
public final class McpJsonCodec {
    private final JsonMapper mapper=JsonMapper.builder(JsonFactory.builder()
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(12).maxStringLength(4096).maxNumberLength(32).build())
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    public Map<?,?> decode(byte[] bytes){
        if(bytes==null||bytes.length==0||bytes.length>MAX_BYTES)throw fail(Code.OUTPUT_LIMIT);
        try{
            String text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            return object(mapper.readValue(text,Map.class));
        }catch(Failure e){throw e;}catch(Exception e){throw fail(Code.INVALID_RESPONSE);}
    }
    public byte[] encode(Map<?,?> value){try{byte[] bytes=mapper.writeValueAsBytes(value);if(bytes.length>MAX_BYTES)throw fail(Code.OUTPUT_LIMIT);return bytes;}catch(Failure e){throw e;}catch(Exception e){throw fail(Code.INVALID_RESPONSE);}}
}
