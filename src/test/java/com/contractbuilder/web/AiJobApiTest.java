package com.contractbuilder.web;

import com.contractbuilder.service.*;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:ai-job-test;DB_CLOSE_DELAY=-1",
        "builder.ai.enabled=true","builder.ai.examples-enabled=false","builder.ai.cache-enabled=false",
        "builder.mongo.enabled=false","builder.allowed-root=","builder.watch-interval-ms=99999999"})
@AutoConfigureMockMvc
class AiJobApiTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @MockitoBean AiGateway gateway;
    @TempDir Path local;
    @Test void backgroundJobKeepsBaseAvailablePublishesOnlyCurrentRevision()throws Exception{
        CountDownLatch running=new CountDownLatch(1),release=new CountDownLatch(1);
        when(gateway.deadline()).thenAnswer(i->System.nanoTime()+TimeUnit.SECONDS.toNanos(30));
        when(gateway.cacheKey(anyString(),anyString(),any(),any())).thenReturn("cache-key");
        when(gateway.inputBytes(any())).thenReturn(100);
        when(gateway.complete(anyString(),any(),eq("operations"),anyLong())).thenAnswer(i->{
            running.countDown();if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("test timed out");
            @SuppressWarnings("unchecked") Map<String,Object> data=i.getArgument(1);
            JsonNode op=mapper.valueToTree(data.get("operations"));
            var body=mapper.createObjectNode();var items=body.putArray("operations");
            for(JsonNode entry:op)items.addObject().put("operationId",entry.path("operationId").asText()).put("summary","AI draft").put("description","Verify behavior.");
            return body;
        });
        Path file=local.resolve("Controller.java");
        Files.writeString(file,"@RestController class Controller { @GetMapping(\"/hello\") String hello(){return \"ok\";} }");
        var scan=scan();String id=scan.path("projectId").asText();
        String job=start(id,1);
        try{
            assertTrue(running.await(5,TimeUnit.SECONDS));
            assertEquals(job,start(id,1),"duplicate active job must be reused");
            mvc.perform(get("/api/projects/"+id+"/openapi.json").header("Host","localhost")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.paths['/hello'].get.description").doesNotExist());
        }finally{release.countDown();}
        JsonNode done=waitJob(job);
        assertEquals("ENRICHED",done.path("state").asText());assertEquals(2,done.path("resultRevision").asInt());
        mvc.perform(get("/api/projects/"+id+"/versions/2/openapi.json").header("Host","localhost")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/hello'].get.description").value("Verify behavior."));
        mvc.perform(get("/api/projects/"+id+"/versions/1/openapi.json").header("Host","localhost")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/hello'].get.description").doesNotExist());
        // A later change can be scanned while model work is pending; stale AI cannot become latest.
        Files.writeString(file,"@RestController class Controller { @GetMapping(\"/changed\") String hello(){return \"ok\";} }");
        assertEquals(3,scan().path("revision").asInt());
        CountDownLatch secondRunning=new CountDownLatch(1),secondRelease=new CountDownLatch(1);
        when(gateway.complete(anyString(),any(),eq("operations"),anyLong())).thenAnswer(i->{
            secondRunning.countDown();if(!secondRelease.await(10,TimeUnit.SECONDS))throw new IllegalStateException("test timed out");
            @SuppressWarnings("unchecked") Map<String,Object> data=i.getArgument(1);
            var body=mapper.createObjectNode();var items=body.putArray("operations");
            for(JsonNode entry:mapper.<JsonNode>valueToTree(data.get("operations")))items.addObject().put("operationId",entry.path("operationId").asText()).put("summary","Draft").put("description","Verify.");
            return body;
        });
        String stale=start(id,3);
        try{
            assertTrue(secondRunning.await(5,TimeUnit.SECONDS));
            Files.writeString(file,"@RestController class Controller { @GetMapping(\"/latest\") String hello(){return \"ok\";} }");
            assertEquals(4,scan().path("revision").asInt());
        }finally{secondRelease.countDown();}
        assertEquals("STALE",waitJob(stale).path("state").asText());
        mvc.perform(get("/api/projects/"+id+"/versions").header("Host","localhost")).andExpect(status().isOk()).andExpect(jsonPath("$[0].revision").value(4));
    }
    private JsonNode scan()throws Exception{
        return mapper.readTree(mvc.perform(post("/api/scan").header("Host","localhost").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("sourceType","LOCAL","path",local.toString(),"ai",false))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
    private String start(String id,int revision)throws Exception{
        return mapper.readTree(mvc.perform(post("/api/projects/"+id+"/versions/"+revision+"/ai-jobs").header("Host","localhost")
                .contentType(MediaType.APPLICATION_JSON).content("{\"requested\":true}"))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).path("id").asText();
    }
    private JsonNode waitJob(String id)throws Exception{
        for(int i=0;i<100;i++){
            var job=mapper.readTree(mvc.perform(get("/api/ai/jobs/"+id).header("Host","localhost")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            if(!Set.of("QUEUED","RUNNING").contains(job.path("state").asText()))return job;
            Thread.sleep(100);
        }
        throw new AssertionError("AI job did not finish");
    }
}
