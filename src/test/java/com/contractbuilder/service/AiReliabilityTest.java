package com.contractbuilder.service;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiReliabilityTest {
    private final ObjectMapper mapper=new ObjectMapper();
    private HttpServer server;
    @AfterEach void stop(){if(server!=null)server.stop(0);}
    @Test void structuredOutputInvalidJsonRetryAndStrictParsing()throws Exception {
        AtomicInteger requests=new AtomicInteger();
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/v1/chat/completions",x->{
            try{
                JsonNode req=mapper.readTree(x.getRequestBody());
                if(!"json_object".equals(req.path("response_format").path("type").asText())){x.sendResponseHeaders(400,-1);x.close();return;}
                String json=requests.incrementAndGet()==1?"not JSON":String.valueOf((char)96).repeat(3)+"json\n{\"operations\":[]}\n"+String.valueOf((char)96).repeat(3);
                send(x,json);
            }catch(Exception e){x.close();}
        });server.start();
        AiGateway g=gateway(1);
        assertTrue(g.complete("JSON only",Map.of("operations",List.of()),"operations",g.deadline()).path("operations").isArray());
        assertEquals(2,requests.get());
        var bad=assertThrows(AiGateway.Failure.class,()->g.parseCompletion(envelope("{\"operations\":[]} trailing"),"operations"));
        assertEquals("JSON_PARSE",bad.code());
        assertEquals("RESPONSE_SHAPE",assertThrows(AiGateway.Failure.class,()->g.parseCompletion(envelope("{\"other\":[]}"),"operations")).code());
    }
    @Test void batchesCacheAndPreservationOfAuthoredDocumentation()throws Exception {
        AtomicInteger requests=new AtomicInteger(),maxBatch=new AtomicInteger();
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/v1/chat/completions",x->{
            try{
                JsonNode req=mapper.readTree(x.getRequestBody());
                JsonNode user=mapper.readTree(req.path("messages").path(1).path("content").asText());
                JsonNode ops=user.path("operations");
                requests.incrementAndGet();maxBatch.accumulateAndGet(ops.size(),Math::max);
                ObjectNode output=mapper.createObjectNode();
                ArrayNode items=output.putArray("operations");
                for(JsonNode item:ops){
                    var row=items.addObject();row.put("operationId",item.path("operationId").asText());row.put("summary","Draft summary");row.put("description","Review the runtime behavior.");
                }
                items.addObject().put("operationId","fabricated").put("summary","Not allowed").put("description","Not allowed");
                output.putArray("examples");
                send(x,mapper.writeValueAsString(output));
            }catch(Exception e){x.close();}
        });server.start();
        AiGateway g=gateway(0);
        Map<String,JsonNode> values=new HashMap<>();
        AiCache cache=mock(AiCache.class);
        when(cache.enabled()).thenReturn(true);
        when(cache.get(anyString())).thenAnswer(i->Optional.ofNullable(values.get(i.getArgument(0))));
        doAnswer(i->{values.put(i.getArgument(0),i.getArgument(1));return null;}).when(cache).put(anyString(),any(JsonNode.class));
        AiEnricher enricher=new AiEnricher(mapper,g,cache,true,false,2,100,20);
        var first=spec();
        var second=spec();
        var result=enricher.enrich(first,true,"project-a",p->{});
        assertEquals("ENRICHED",result.status());assertEquals(5,result.accepted());assertEquals(0,result.cacheHits());
        assertEquals(3,requests.get());assertEquals(2,maxBatch.get());
        assertEquals("Authored",operation(first,"/known").get("description"));
        assertEquals("Review the runtime behavior.",operation(first,"/route0").get("description"));
        assertFalse(operation(first,"/route0").containsKey("fabricated"));
        var cached=enricher.enrich(second,true,"project-a",p->{});
        assertEquals(5,cached.cacheHits());assertEquals("ENRICHED",cached.status());assertEquals(3,requests.get());
        var third=spec();operation(third,"/route1").put("summary","Changed fingerprint");
        var changed=enricher.enrich(third,true,"project-a",p->{});
        assertEquals(4,changed.cacheHits());assertEquals(4,requests.get());
        var isolated=enricher.enrich(spec(),true,"project-b",p->{});
        assertEquals(0,isolated.cacheHits());assertEquals(7,requests.get());
    }
    @Test void laterBatchFailureDoesNotDiscardAcceptedDrafts()throws Exception {
        AtomicInteger requests=new AtomicInteger();
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/v1/chat/completions",x->{
            try{
                JsonNode req=mapper.readTree(x.getRequestBody());
                if(requests.incrementAndGet()>1){x.sendResponseHeaders(503,-1);x.close();return;}
                String id=mapper.readTree(req.path("messages").path(1).path("content").asText()).path("operations").path(0).path("operationId").asText();
                ObjectNode out=mapper.createObjectNode();
                out.putArray("operations").addObject().put("operationId",id).put("summary","Draft").put("description","Verify.");
                send(x,mapper.writeValueAsString(out));
            }catch(Exception e){x.close();}
        });server.start();
        AiCache cache=mock(AiCache.class);when(cache.get(anyString())).thenReturn(Optional.empty());
        var enricher=new AiEnricher(mapper,gateway(0),cache,true,false,1,100,20);
        var spec=spec();var result=enricher.enrich(spec,true,"partial",p->{});
        assertEquals("PARTIAL",result.status());assertEquals(1,result.accepted());
        assertEquals("Verify.",operation(spec,"/route0").get("description"));
        assertFalse(operation(spec,"/route1").containsKey("description"));
    }
    @SuppressWarnings("unchecked") private static Map<String,Object> operation(Map<String,Object> spec,String path){
        return (Map<String,Object>)((Map<String,Object>)((Map<String,Object>)spec.get("paths")).get(path)).get("get");
    }
    private static Map<String,Object> spec(){
        Map<String,Object> paths=new LinkedHashMap<>();
        for(int i=0;i<5;i++)paths.put("/route"+i,Map.of("get",new LinkedHashMap<>(Map.of("operationId","op"+i,"summary","Source summary"))));
        paths.put("/known",Map.of("get",new LinkedHashMap<>(Map.of("operationId","known","description","Authored"))));
        return new LinkedHashMap<>(Map.of("paths",paths));
    }
    private AiGateway gateway(int retries){
        return new AiGateway(mapper,"http://127.0.0.1:"+server.getAddress().getPort()+"/v1/chat/completions","test-model","",5,retries,30,true);
    }
    private byte[] envelope(String content)throws Exception{
        return mapper.writeValueAsBytes(Map.of("choices",List.of(Map.of("message",Map.of("content",content),"finish_reason","stop"))));
    }
    private void send(com.sun.net.httpserver.HttpExchange x,String content)throws Exception{
        byte[] body=envelope(content);x.sendResponseHeaders(200,body.length);try(var out=x.getResponseBody()){out.write(body);}
    }
}
