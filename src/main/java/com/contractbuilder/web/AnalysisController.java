package com.contractbuilder.web;

import com.contractbuilder.core.*;
import com.contractbuilder.service.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.util.*;

@RestController
@RequestMapping("/api")
public class AnalysisController {
    public record BrowseRequest(String initialPath){}
    public record ReviewRequest(Boolean ai){}
    private final DesktopFolderPicker picker;
    private final ContractService contracts;
    private final ObjectMapper mapper;
    private final AiAdvisor advisor;
    public AnalysisController(DesktopFolderPicker picker,ContractService contracts,ObjectMapper mapper,AiAdvisor advisor){
        this.picker=picker;this.contracts=contracts;this.mapper=mapper;this.advisor=advisor;
    }
    @PostMapping(value="/local/browse",consumes=MediaType.APPLICATION_JSON_VALUE)
    public DesktopFolderPicker.Choice browse(@RequestBody BrowseRequest request){return picker.choose(request==null?null:request.initialPath());}
    @PostMapping(value="/projects/{id}/versions/{revision}/review",consumes=MediaType.APPLICATION_JSON_VALUE)
    public AiAdvisor.Review review(@PathVariable String id,@PathVariable int revision,@RequestBody ReviewRequest request)throws IOException{
        var snapshot=contracts.getSnapshot(id,revision);
        Map<String,Object> contract=mapper.readValue(snapshot.baselineJson(),new TypeReference<Map<String,Object>>(){});
        var diff=mapper.readValue(snapshot.diffJson(),ContractDiff.Report.class);
        var warnings=mapper.readValue(snapshot.warningsJson(),new TypeReference<List<String>>(){});
        return advisor.review(ReviewPlanner.build(contract,diff,ContractQuality.validate(contract),warnings.size()),request!=null&&Boolean.TRUE.equals(request.ai()));
    }
    @PostMapping(value="/projects/{id}/versions/{revision}/runtime-mappings",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public RuntimeMappingCompare.Result runtimeMappings(@PathVariable String id,@PathVariable int revision,
            @RequestParam("file") MultipartFile file,@RequestParam(defaultValue="") String packagePrefix)throws IOException{
        if(file.isEmpty()||file.getSize()>2*1024*1024)throw new IllegalArgumentException("Provide an Actuator mappings JSON export up to 2 MB.");
        var snapshot=contracts.getSnapshot(id,revision);
        var contract=mapper.readValue(snapshot.baselineJson(),new TypeReference<Map<String,Object>>(){});
        Map<String,Object> export;
        try(var input=file.getInputStream()){
            export=mapper.readerFor(new TypeReference<Map<String,Object>>(){}).with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readValue(input);
        }catch(IOException e){throw new IllegalArgumentException("Invalid Actuator mappings JSON export.");}
        if(export==null)throw new IllegalArgumentException("Invalid Actuator mappings JSON export.");
        var result=RuntimeMappingCompare.compare(contract,export,packagePrefix);
        return result;
    }
}
