package com.contractbuilder.web;

import com.contractbuilder.core.ContractDiff;
import com.contractbuilder.core.ContractQuality;
import com.contractbuilder.service.ContractDocuments;
import org.springframework.web.multipart.MultipartFile;
import com.contractbuilder.service.ContractService;
import com.contractbuilder.service.ContractStore;
import com.contractbuilder.service.GitHubSource;
import com.contractbuilder.service.AiAdvisor;
import com.contractbuilder.service.AiGateway;
import com.contractbuilder.service.AiEnricher;
import com.contractbuilder.service.DesktopFolderPicker;
import java.util.LinkedHashMap;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class ContractController {
    private final ContractService service;
    private final ContractDocuments documents;
    private final AiAdvisor advisor;
    private final DesktopFolderPicker picker;
    private final AiGateway gateway;
    private final AiEnricher ai;
    public ContractController(ContractService service,ContractDocuments documents,AiAdvisor advisor,DesktopFolderPicker picker,AiGateway gateway,AiEnricher ai) { this.service=service;this.documents=documents;this.advisor=advisor;this.picker=picker;this.gateway=gateway;this.ai=ai; }

    @GetMapping("/settings")
    public Map<String,Object> settings() { var settings=new LinkedHashMap<>(service.settings()); settings.put("aiReviewEnabled",advisor.enabled()); settings.put("localBrowseEnabled",picker.enabled());
        settings.put("aiTimeoutSeconds",gateway.timeoutSeconds());settings.put("aiRetries",gateway.retries());
        settings.put("aiJsonMode",gateway.jsonMode());settings.put("aiBatchSize",ai.batchSize());
        settings.put("aiJobTimeoutSeconds",gateway.jobSeconds());settings.put("aiCacheEnabled",ai.cacheEnabled());return settings; }

    @Operation(summary="Scan a local Spring Boot project")
    @PostMapping(path="/scan",consumes=MediaType.APPLICATION_JSON_VALUE)
    public ContractService.ScanResult scan(@RequestBody ContractService.ScanRequest request) throws IOException {
        return service.scan(request);
    }

    @Operation(summary="Load GitHub repository default branch and branch options")
    @PostMapping(value="/github/repository",consumes=MediaType.APPLICATION_JSON_VALUE)
    public GitHubSource.RepositoryInfo githubRepository(@RequestBody GitHubRepositoryRequest request) throws IOException {
        if(request==null)throw new IllegalArgumentException("Repository is required.");
        return service.githubRepository(request.repository());
    }

    @GetMapping("/projects")
    public List<ContractStore.Project> projects() { return service.projects(); }

    @GetMapping("/projects/{id}")
    public ContractStore.Project project(@PathVariable String id) { return service.getProject(id); }

    @PostMapping(path="/projects/{id}/rescan",consumes=MediaType.APPLICATION_JSON_VALUE)
    public ContractService.ScanResult rescan(@PathVariable String id,@RequestBody RescanRequest request) throws IOException {
        return service.rescan(id,Boolean.TRUE.equals(request.ai()));
    }

    @PutMapping(path="/projects/{id}/watch",consumes=MediaType.APPLICATION_JSON_VALUE)
    public Map<String,Object> watch(@PathVariable String id,@RequestBody WatchRequest request) {
        if(request.enabled()==null) throw new IllegalArgumentException("enabled is required.");
        service.watch(id,request.enabled());
        return Map.of("id",id,"watch",request.enabled());
    }

    @GetMapping("/projects/{id}/versions")
    public List<ContractStore.Revision> versions(@PathVariable String id) { return service.history(id); }

    @GetMapping("/projects/{id}/versions/{revision}")
    public ContractService.SnapshotDetail detail(@PathVariable String id,@PathVariable int revision) {
        return service.detail(id,revision);
    }

    @GetMapping(value="/projects/{id}/versions/{revision}/openapi.json",produces=MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> spec(@PathVariable String id,@PathVariable int revision) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(service.getSnapshot(id,revision).openApiJson());
    }

    @GetMapping(value="/projects/{id}/openapi.json",produces=MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> latest(@PathVariable String id) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(service.latest(id).openApiJson());
    }

    @GetMapping(value="/projects/{id}/versions/{revision}/openapi.yaml",produces="application/yaml")
    public ResponseEntity<String> yaml(@PathVariable String id,@PathVariable int revision) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/yaml"))
                .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=openapi-r"+revision+".yaml")
                .body(documents.exportYaml(id,revision));
    }
    @GetMapping("/projects/{id}/versions/{revision}/validation")
    public ContractQuality.Report validate(@PathVariable String id,@PathVariable int revision) {
        return documents.validate(id,revision);
    }
    @PostMapping(path="/projects/{id}/versions/{revision}/compare-baseline",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public ContractDocuments.Comparison compareBaseline(@PathVariable String id,@PathVariable int revision,@RequestPart("file") MultipartFile file) throws IOException {
        return documents.compare(id,revision,file);
    }

    @GetMapping("/projects/{id}/compare")
    public ContractDiff.Report compare(@PathVariable String id,@RequestParam int from,@RequestParam int to) {
        return service.compare(id,from,to);
    }
    public record GitHubRepositoryRequest(String repository) {}
    public record RescanRequest(Boolean ai) {}
    public record WatchRequest(Boolean enabled) {}
}
