package com.contractbuilder.core;

import java.util.*;

/** Bounded local findings and executable test ideas. No AI service is required for this evidence. */
public final class ReviewPlanner {
    private ReviewPlanner(){}
    private static final Set<String> METHODS=Set.of("get","post","put","patch","delete","head","options","trace");
    public record Finding(String id,String priority,String category,String location,String action,String testIdea) {}
    public record Plan(int endpointCount,int breaking,int review,int nonBreaking,int validationErrors,int validationWarnings,
                       int sourceWarnings,List<Finding> findings,boolean truncated) {}

    public static Plan build(Map<String,Object> contract,ContractDiff.Report diff,ContractQuality.Report quality,int sourceWarnings) {
        List<Finding> items=new ArrayList<>();
        List<ContractDiff.Change> changes=new ArrayList<>(diff.changes());
        changes.sort(Comparator.comparingInt(c->priority(c.severity())));
        boolean truncated=false;
        for(var c:changes) {
            if(items.size()>=30){truncated=true;break;}
            String category=c.category(),location=bound(c.location(),240);
            String action,test;
            switch(category) {
                case "OPERATION_REMOVED" -> {action="Find consumers of the removed route and retain a compatible endpoint or coordinate migration.";test="Run existing consumer tests against the candidate and verify the old operation remains callable or has an approved replacement.";}
                case "PARAMETER_REQUIRED","BODY_REQUIRED","FIELD_REQUIRED" -> {action="Check old client requests for the newly required input and agree on compatibility handling.";test="Replay a previously valid request omitting the new input; compare behavior with the base contract, then test with the input supplied.";}
                case "PARAMETER_ADDED" -> {action="Confirm whether the new parameter is required and assess existing client compatibility.";test="Replay an old request without the new parameter and a request with it; compare status and response behavior.";}
                case "FIELD_REMOVED","FIELD_SCHEMA_CHANGED","PARAMETER_SCHEMA_CHANGED","REQUEST_CONTENT_CHANGED","SCHEMA_TYPE_CHANGED","ENUM_CHANGED" -> {action="Inspect payload compatibility and serialization constraints before versioning the API.";test="Run old and new representative payloads through request/response schema and consumer tests, including boundary and enum values.";}
                case "RESPONSE_REMOVED","RESPONSE_CONTENT_CHANGED","RESPONSE_ADDED" -> {action="Check downstream handling of changed response statuses and bodies.";test="Exercise the affected response paths and assert the documented status/body against both existing and candidate clients.";}
                case "REQUEST_MEDIA_REMOVED" -> {action="Confirm whether clients still send the previously supported content type.";test="Send the old documented content type with a valid fixture and compare base versus candidate behavior.";}
                case "SECURITY_REQUIREMENTS_CHANGED","SECURITY_EVIDENCE_CHANGED","SECURITY_SCHEMES_CHANGED" -> {action="Review authentication compatibility and actual Spring filter-chain configuration.";test="Test authorized, missing-credential and insufficient-permission requests using approved test credentials; verify runtime behavior.";}
                case "OPERATION_ADDED" -> {action="Confirm request/response documentation and intended authorization for the new operation.";test="Run a valid request and a relevant invalid-input case in a non-production test environment; assert documented responses.";}
                default -> {action="Review the source-derived change against the runtime contract and affected consumers.";test="Compare the base and candidate contract behavior with a focused integration or consumer test.";}
            }
            add(items,c.severity(),category,location,action,test);
        }
        for(var issue:quality.issues()) {
            if(items.size()>=42){truncated=true;break;}
            add(items,issue.severity().equals("ERROR")?"BREAKING":"REVIEW","VALIDATION_"+issue.severity(),
                    bound(issue.location(),240),"Resolve the reported offline validation issue or record a verified exception.",
                    "Regenerate the contract after correction and run the supported structural validation checks.");
        }
        if(sourceWarnings>0)add(items,"REVIEW","SOURCE_INFERENCE","source",
                "Review "+sourceWarnings+" parser/inference warning(s), especially dynamic status, inherited mappings and unresolved types.",
                "Compare the generated routes and statuses against runtime Spring mappings or application integration tests.");
        int total=0,operationIdeas=0;
        for(var path:ContractQuality.map(contract.get("paths")).entrySet())for(var method:ContractQuality.map(path.getValue()).entrySet()){
            if(!METHODS.contains(method.getKey()))continue;
            total++;
            if(operationIdeas>=12){truncated=true;continue;}
            var operation=ContractQuality.map(method.getValue());
            String location=method.getKey().toUpperCase(Locale.ROOT)+" "+path.getKey();
            List<String> statuses=ContractQuality.map(operation.get("responses")).keySet().stream().limit(12).toList();
            boolean requiredInput=ContractQuality.map(operation.get("requestBody")).get("required")==Boolean.TRUE;
            if(operation.get("parameters") instanceof List<?> list)
                requiredInput|=list.stream().anyMatch(raw->Boolean.TRUE.equals(ContractQuality.map(raw).get("required")));
            String action="Verify a representative "+method.getKey().toUpperCase(Locale.ROOT)+" operation against its source-derived contract.";
            String idea="Use a valid synthetic fixture and assert documented response "+(statuses.isEmpty()?"status and schema":String.join(", ",statuses))+
                    (requiredInput?"; also test omitted required input.":".")+
                    " Confirm actual status and payload; do not assume undocumented business behavior.";
            add(items,"TEST","OPERATION_TEST",bound(location,240),action,idea);operationIdeas++;
        }
        return new Plan(total,diff.breaking(),diff.review(),diff.nonBreaking(),quality.errors(),quality.warnings(),sourceWarnings,List.copyOf(items),truncated);
    }
    static String bound(String value,int max){
        if(value==null)return "";
        String clean=value.replaceAll("[\\p{Cntrl}&&[^\\n\\t]]"," ").replace('\n',' ').replace('\t',' ');
        return clean.length()>max?clean.substring(0,max):clean;
    }
    private static int priority(String severity){return "BREAKING".equals(severity)?0:"REVIEW".equals(severity)?1:2;}
    private static void add(List<Finding> list,String priority,String category,String location,String action,String test){
        list.add(new Finding("F"+(list.size()+1),priority,category,location,action,test));
    }
}
