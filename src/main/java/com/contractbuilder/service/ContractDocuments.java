package com.contractbuilder.service;

import com.contractbuilder.core.ContractQuality;
import com.contractbuilder.core.ContractDiff;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.yaml.snakeyaml.LoaderOptions;

import java.io.IOException;
import java.util.Map;
import java.util.Locale;

/** Local document comparison. Uploaded baselines are bounded, parsed as data only and never stored or fetched. */
@Service
public class ContractDocuments {
    private static final int MAX_BYTES=2*1024*1024;
    private static final TypeReference<Map<String,Object>> OBJECT=new TypeReference<>() {};
    private final ObjectMapper yaml;
    private final ObjectMapper json;
    private final ContractService service;

    public record Comparison(ContractQuality.Report baselineValidation,ContractQuality.Report generatedValidation,
                             ContractDiff.Report diff) {}

    public ContractDocuments(ContractService service) {
        this.service=service;
        LoaderOptions options=new LoaderOptions();
        options.setMaxAliasesForCollections(20);
        options.setNestingDepthLimit(80);
        options.setCodePointLimit(MAX_BYTES);
        yaml=configure(new ObjectMapper(YAMLFactory.builder().loaderOptions(options).build()));
        json=configure(new ObjectMapper());
    }
    private static ObjectMapper configure(ObjectMapper mapper) {
        mapper.getFactory().setStreamReadConstraints(StreamReadConstraints.builder()
                .maxNestingDepth(80).maxStringLength(1_000_000).maxNumberLength(128).build());
        mapper.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
        mapper.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        return mapper;
    }

    public ContractQuality.Report validate(String id,int revision) {
        return ContractQuality.validate(snapshot(id,revision));
    }
    public String exportYaml(String id,int revision) {
        try { return yaml.writeValueAsString(snapshot(id,revision)); }
        catch(IOException e) {throw new IllegalStateException("YAML export failed.",e);}
    }
    public Comparison compare(String id,int revision,MultipartFile upload) throws IOException {
        if(upload==null||upload.isEmpty()||upload.getSize()>MAX_BYTES) throw new IllegalArgumentException("Upload a nonempty OpenAPI JSON/YAML file of at most 2 MB.");
        String name=String.valueOf(upload.getOriginalFilename()).toLowerCase(Locale.ROOT);
        ObjectMapper parser;
        if(name.endsWith(".json")) parser=json;
        else if(name.endsWith(".yaml")||name.endsWith(".yml")) parser=yaml;
        else throw new IllegalArgumentException("Use a .json, .yaml or .yml OpenAPI 3.0 file.");
        Map<String,Object> baseline;
        byte[] bytes=upload.getBytes();
        if(bytes.length>MAX_BYTES) throw new IllegalArgumentException("Baseline exceeds 2 MB.");
        try { baseline=parser.readValue(bytes,OBJECT); }
        catch(Exception e) {throw new IllegalArgumentException("Invalid or unsupported JSON/YAML baseline. Check syntax, duplicate keys and document limits.");}
        if(baseline==null) throw new IllegalArgumentException("Baseline is empty.");
        Map<String,Object> current=snapshot(id,revision);
        ContractQuality.Report checked=ContractQuality.validate(baseline), generated=ContractQuality.validate(current);
        // Avoid comparing unresolved external references or invalid documents.
        return new Comparison(checked,generated,checked.valid()&&generated.valid()?new ContractDiff().compare(baseline,current):null);
    }
    private Map<String,Object> snapshot(String id,int revision) {
        try { return json.readValue(service.getSnapshot(id,revision).openApiJson(),OBJECT); }
        catch(IOException e) {throw new IllegalStateException("Cannot read saved contract.",e);}
    }
}
