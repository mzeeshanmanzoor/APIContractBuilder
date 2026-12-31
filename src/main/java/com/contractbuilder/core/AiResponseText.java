package com.contractbuilder.core;

import java.util.regex.Pattern;

/** Strip only one complete JSON code fence, never salvage a substring from arbitrary prose. */
public final class AiResponseText {
    private AiResponseText(){}
    private static final String FENCE_MARKER=String.valueOf((char)96).repeat(3);
    private static final Pattern FENCE=Pattern.compile("(?is)^"+FENCE_MARKER+"(?:json)?[ \\t]*\\R(.*?)\\R?[ \\t]*"+FENCE_MARKER+"$");
    public static String normalize(String content){
        String trimmed=content.strip();
        var m=FENCE.matcher(trimmed);
        return m.matches()?m.group(1).strip():trimmed;
    }
}
