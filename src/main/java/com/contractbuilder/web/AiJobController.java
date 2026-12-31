package com.contractbuilder.web;

import com.contractbuilder.service.AiJobService;
import com.contractbuilder.service.AiGateway;
import com.contractbuilder.service.AiEnricher;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api")
public class AiJobController {
    private final AiJobService jobs;
    private final AiGateway gateway;
    private final AiEnricher ai;
    public AiJobController(AiJobService jobs,AiGateway gateway,AiEnricher ai){this.jobs=jobs;this.gateway=gateway;this.ai=ai;}
    public record StartRequest(Boolean requested){}
    @PostMapping(value="/projects/{id}/versions/{revision}/ai-jobs",consumes=MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<AiJobService.Job> start(@PathVariable String id,@PathVariable int revision,@RequestBody StartRequest request){
        if(request==null||!Boolean.TRUE.equals(request.requested()))throw new IllegalArgumentException("Explicit AI opt-in (requested:true) is required.");
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(jobs.submit(id,revision));
    }
    @PostMapping(value="/ai/test",consumes=MediaType.APPLICATION_JSON_VALUE)
    public Map<String,Object> test(@RequestBody StartRequest request){
        if(request==null||!Boolean.TRUE.equals(request.requested()))throw new IllegalArgumentException("Explicit AI opt-in (requested:true) is required.");
        if(!ai.enabled())return Map.of("ok",false,"code","DISABLED","message","Enable BUILDER_AI_ENABLED and restart.");
        long started=System.nanoTime();
        try{
            gateway.complete("Return exactly one JSON object with an empty operations array. No other text.",
                    Map.of("operations",List.of()),"operations",gateway.deadline());
            return Map.of("ok",true,"code","OK","message","AI provider returned a valid JSON object. No project data was sent.",
                    "elapsedMs",TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started));
        }catch(AiGateway.Failure e){
            return Map.of("ok",false,"code",e.code(),"message",e.getMessage(),"elapsedMs",TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started));
        }
    }
    @GetMapping("/ai/jobs") public List<AiJobService.Job> list(){return jobs.list();}
    @GetMapping("/ai/jobs/{id}") public AiJobService.Job get(@PathVariable String id){return jobs.get(id);}
}
