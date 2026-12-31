package com.contractbuilder.service;

import com.contractbuilder.core.AiHttpTransport;
import com.contractbuilder.core.AiResponseText;
import com.fasterxml.jackson.databind.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** One JSON protocol, timeout, retry and safe logging policy for all AI requests. */
@Service
public class AiGateway {
    private static final Logger LOG=LoggerFactory.getLogger(AiGateway.class);
    private final ObjectMapper mapper,canonical;
    private final AiHttpTransport transport=new AiHttpTransport();
    private final String endpoint,model,key;
    private final int timeoutSeconds,retries,jobSeconds;
    private final boolean jsonMode;
    private final Semaphore slot=new Semaphore(1,true);
    public static final class Failure extends Exception {
        private final String code;
        private final boolean retryable,stop;
        Failure(String code,String message,boolean retryable,boolean stop){super(message);this.code=code;this.retryable=retryable;this.stop=stop;}
        public String code(){return code;} public boolean stop(){return stop;}
    }
    public AiGateway(ObjectMapper mapper,
                     @Value("$"+"{builder.ai.endpoint}") String endpoint,
                     @Value("$"+"{builder.ai.model}") String model,
                     @Value("$"+"{builder.ai.api-key:}") String key,
                     @Value("$"+"{builder.ai.timeout-seconds:300}") int timeoutSeconds,
                     @Value("$"+"{builder.ai.retries:1}") int retries,
                     @Value("$"+"{builder.ai.job-timeout-seconds:1800}") int jobSeconds,
                     @Value("$"+"{builder.ai.json-mode:true}") boolean jsonMode){
        this.mapper=mapper;this.canonical=mapper.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .disable(SerializationFeature.INDENT_OUTPUT);
        this.endpoint=endpoint;this.model=model;this.key=key;
        this.timeoutSeconds=Math.max(5,Math.min(900,timeoutSeconds));
        this.retries=Math.max(0,Math.min(2,retries));this.jobSeconds=Math.max(30,Math.min(7200,jobSeconds));
        this.jsonMode=jsonMode;
    }
    public int timeoutSeconds(){return timeoutSeconds;}
    public int retries(){return retries;}
    public int jobSeconds(){return jobSeconds;}
    public boolean jsonMode(){return jsonMode;}
    public long deadline(){return System.nanoTime()+TimeUnit.SECONDS.toNanos(jobSeconds);}
    public static boolean expired(long deadline){return deadline-System.nanoTime()<=0;}
    /** Cache contains hashes and validated drafts, not URL/token/prompt text. */
    public String cacheKey(String scope,String kind,Object evidence,Object fingerprint){
        try{
            byte[] input=canonical.writeValueAsBytes(List.of("ai-v6.1",scope,kind,endpoint,model,jsonMode,evidence,fingerprint));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input));
        }catch(Exception e){throw new IllegalStateException("Could not compute AI cache key.",e);}
    }
    public int inputBytes(Object value){
        try{return canonical.writeValueAsBytes(value).length;}
        catch(Exception e){return Integer.MAX_VALUE;}
    }
    public JsonNode complete(String system,Object input,String requiredArray,long deadline)throws Failure {
        URI uri;
        String request;
        try{
            uri=URI.create(endpoint);
            if(uri.getHost()==null||uri.getUserInfo()!=null||uri.getFragment()!=null||
                    !Set.of("http","https").contains(uri.getScheme())||model.isBlank())throw new IllegalArgumentException();
            Map<String,Object> body=new LinkedHashMap<>();
            body.put("model",model);body.put("stream",false);body.put("temperature",0.2);
            body.put("messages",List.of(Map.of("role","system","content",system),
                    Map.of("role","user","content",canonical.writeValueAsString(input))));
            if(jsonMode)body.put("response_format",Map.of("type","json_object"));
            request=canonical.writeValueAsString(body);
        }catch(Exception e){throw new Failure("CONFIGURATION","AI endpoint/model configuration is invalid.",false,true);}
        if(request.getBytes(StandardCharsets.UTF_8).length>48_000)throw new Failure("INPUT_LIMIT","AI batch exceeds safe input size.",false,false);
        boolean acquired=false;
        try{
            long remaining=remainingMillis(deadline);
            if(remaining==0)throw budget();
            acquired=slot.tryAcquire(Math.min(remaining,5000),TimeUnit.MILLISECONDS);
            if(!acquired)throw new Failure("BUSY","Another model request is running. Retry when it completes.",false,true);
            Failure last=null;
            for(int attempt=1;attempt<=retries+1;attempt++){
                remaining=remainingMillis(deadline);if(remaining==0)throw budget();
                long millis=Math.min(TimeUnit.SECONDS.toMillis(timeoutSeconds),remaining);
                long started=System.nanoTime();
                try{
                    var reply=transport.post(uri,key,request,millis,1_000_000);
                    if(reply.status()/100!=2)throw httpFailure(reply.status());
                    JsonNode result=parseCompletion(reply.body(),requiredArray);
                    LOG.info("AI request completed: attempt={}, elapsedMs={}",attempt,elapsed(started));
                    return result;
                }catch(AiHttpTransport.Failure e){last=transportFailure(e.code());}
                catch(Failure e){last=e;}
                LOG.warn("AI request failed: code={}, attempt={}/{}, elapsedMs={}",last.code(),attempt,retries+1,elapsed(started));
                if(!last.retryable||attempt>retries)throw last;
                remaining=remainingMillis(deadline);if(remaining<=500)throw budget();
                Thread.sleep(Math.min(500L*attempt,remaining-1));
            }
            throw last;
        }catch(InterruptedException e){Thread.currentThread().interrupt();throw new Failure("INTERRUPTED","AI processing interrupted.",false,true);}
        finally{if(acquired)slot.release();}
    }
    /** Accept an object or one complete Markdown JSON fence, never arbitrary surrounding text. */
    JsonNode parseCompletion(byte[] body,String requiredArray)throws Failure{
        try {
            ObjectReader strict=mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
            JsonNode envelope=strict.readTree(new java.io.ByteArrayInputStream(body));
            JsonNode first=envelope.path("choices").path(0);
            if("length".equals(first.path("finish_reason").asText()))
                throw new Failure("TRUNCATED","AI output was truncated; reduce batch size.",true,false);
            JsonNode raw=first.path("message").path("content");
            if(!raw.isTextual()||raw.asText().isBlank())throw new Failure("RESPONSE_FORMAT","AI returned no JSON message.",true,false);
            String content=AiResponseText.normalize(raw.asText());
            JsonNode parsed=strict.readTree(content);
            if(parsed==null||!parsed.isObject()||!parsed.path(requiredArray).isArray())
                throw new Failure("RESPONSE_SHAPE","AI JSON is missing the expected "+requiredArray+" array.",true,false);
            return parsed;
        }catch(Failure e){throw e;}
        catch(Exception e){throw new Failure("JSON_PARSE","AI returned invalid JSON. Use JSON mode or a smaller batch.",true,false);}
    }
    private Failure transportFailure(String code){
        return switch(code){
            case "TIMEOUT" -> new Failure(code,"AI request timed out (limit "+timeoutSeconds+"s or remaining job budget). Reduce batch size or increase BUILDER_AI_TIMEOUT_SECONDS.",true,false);
            case "CONNECTION" -> new Failure(code,"Could not connect to AI provider. Check Ollama, model endpoint and network.",true,true);
            case "RESPONSE_LIMIT" -> new Failure(code,"AI response exceeded 1 MB. Reduce batch size.",false,false);
            case "INTERRUPTED" -> new Failure(code,"AI processing interrupted.",false,true);
            default -> new Failure(code,"AI endpoint configuration is invalid.",false,true);
        };
    }
    private static Failure httpFailure(int status){
        boolean retry=status==408||status==429||status>=500;
        String detail=switch(status){
            case 401,403 -> "Check provider API credentials and access.";
            case 404 -> "Check endpoint and installed model (ollama list).";
            case 400,422 -> "Check model parameter support. If required by your provider, disable BUILDER_AI_JSON_MODE.";
            case 429 -> "Provider rate limit or quota exceeded.";
            default -> "Check provider availability.";
        };
        return new Failure("HTTP_"+status,"AI endpoint returned HTTP "+status+". "+detail,retry,!retry||status==429||status>=500);
    }
    private static Failure budget(){return new Failure("JOB_BUDGET","AI job time budget reached. Retry remaining items.",false,true);}
    private static long remainingMillis(long deadline){return Math.max(0,TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime()));}
    private static long elapsed(long start){return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);}
}
