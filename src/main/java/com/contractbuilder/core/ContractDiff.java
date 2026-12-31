package com.contractbuilder.core;

import java.util.*;

/**
 * Conservative source-level contract comparison.
 * BREAKING = definite or likely client incompatibility; REVIEW = needs human review.
 * A comparison is not a substitute for consumer contract tests.
 */
public final class ContractDiff {
    private static final Set<String> VERBS = Set.of("get","post","put","patch","delete","head","options","trace");
    public record Change(String severity, String category, String location, String message) {}
    public record Report(int breaking, int review, int nonBreaking, List<Change> changes) {}

    public Report compare(Map<String,Object> previous, Map<String,Object> current) {
        List<Change> changes = new ArrayList<>();
        if (previous == null) return new Report(0,0,0,List.of());
        Map<String,Map<String,Object>> oldOps=operations(previous), newOps=operations(current);
        for(String key:oldOps.keySet()) {
            if(!newOps.containsKey(key)) change(changes,"BREAKING","OPERATION_REMOVED",key,"HTTP operation removed");
            else compareOperation(key,oldOps.get(key),newOps.get(key),changes);
        }
        for(String key:newOps.keySet()) if(!oldOps.containsKey(key))
            change(changes,"NON_BREAKING","OPERATION_ADDED",key,"HTTP operation added");

        Map<String,Object> oldSchemas=map(map(previous.get("components")).get("schemas"));
        Map<String,Object> newSchemas=map(map(current.get("components")).get("schemas"));
        for(String key:oldSchemas.keySet()) {
            String loc="schema:"+key;
            if(!newSchemas.containsKey(key)) change(changes,"REVIEW","SCHEMA_REMOVED",loc,"Schema no longer generated; inspect affected operations");
            else compareSchema(loc,map(oldSchemas.get(key)),map(newSchemas.get(key)),changes);
        }
        for(String key:newSchemas.keySet()) if(!oldSchemas.containsKey(key))
            change(changes,"NON_BREAKING","SCHEMA_ADDED","schema:"+key,"New schema");
        if(!Objects.equals(map(map(previous.get("components")).get("securitySchemes")),map(map(current.get("components")).get("securitySchemes"))))
            change(changes,"REVIEW","SECURITY_SCHEMES_CHANGED","components.securitySchemes","Security scheme definitions changed; review client authentication");
        if(!Objects.equals(previous.get("servers"),current.get("servers")))
            change(changes,"REVIEW","SERVER_CHANGED","servers","Server URL changed");
        if(!Objects.equals(previous.get("info"),current.get("info")))
            change(changes,"REVIEW","INFO_CHANGED","info","API title or version changed");
        if(changes.isEmpty() && !Objects.equals(previous,current))
            change(changes,"REVIEW","DOCUMENTATION_CHANGED","contract","Documentation or unclassified metadata changed");
        return new Report((int)changes.stream().filter(c->c.severity.equals("BREAKING")).count(),
                (int)changes.stream().filter(c->c.severity.equals("REVIEW")).count(),
                (int)changes.stream().filter(c->c.severity.equals("NON_BREAKING")).count(),List.copyOf(changes));
    }

    private void compareOperation(String loc,Map<String,Object> before,Map<String,Object> after,List<Change> changes) {
        if(!Objects.equals(before.get("security"),after.get("security")))
            change(changes,"REVIEW","SECURITY_REQUIREMENTS_CHANGED",loc,"Documented security requirements changed; review authentication compatibility");
        if(!Objects.equals(before.get("x-security-evidence"),after.get("x-security-evidence")))
            change(changes,"REVIEW","SECURITY_EVIDENCE_CHANGED",loc,"Source authorization annotation evidence changed");
        Map<String,Map<String,Object>> oldParams=params(before),newParams=params(after);
        for(String key:oldParams.keySet()) {
            String target=loc+" "+key;
            if(!newParams.containsKey(key)) change(changes,"REVIEW","PARAMETER_REMOVED",target,"Parameter removed; client behavior may change");
            else {
                Map<String,Object> o=oldParams.get(key),n=newParams.get(key);
                if(!Boolean.TRUE.equals(o.get("required")) && Boolean.TRUE.equals(n.get("required")))
                    change(changes,"BREAKING","PARAMETER_REQUIRED",target,"Previously optional parameter is now required");
                if(!Objects.equals(o.get("schema"),n.get("schema")))
                    change(changes,"REVIEW","PARAMETER_SCHEMA_CHANGED",target,"Parameter schema, default or constraints changed");
            }
        }
        for(String key:newParams.keySet()) if(!oldParams.containsKey(key))
            change(changes,Boolean.TRUE.equals(newParams.get(key).get("required"))?"BREAKING":"NON_BREAKING","PARAMETER_ADDED",loc+" "+key,"New parameter");
        Map<String,Object> oldBody=map(before.get("requestBody")),newBody=map(after.get("requestBody"));
        if(!Boolean.TRUE.equals(oldBody.get("required")) && Boolean.TRUE.equals(newBody.get("required")))
            change(changes,"BREAKING","BODY_REQUIRED",loc,"Request body is now required");
        if(!structuralContent(oldBody.get("content")).equals(structuralContent(newBody.get("content")))) {
            Map<String,Object> oc=structuralContent(oldBody.get("content")),nc=structuralContent(newBody.get("content"));
            for(String media:oc.keySet()) if(!nc.containsKey(media))
                change(changes,"BREAKING","REQUEST_MEDIA_REMOVED",loc+" "+media,"Previously accepted request media type removed");
            if(!oc.equals(nc)) change(changes,"REVIEW","REQUEST_CONTENT_CHANGED",loc,"Request content schema or media types changed");
        }
        Map<String,Object> oldResponses=map(before.get("responses")),newResponses=map(after.get("responses"));
        for(String code:oldResponses.keySet()) {
            if(!newResponses.containsKey(code)) change(changes,"BREAKING","RESPONSE_REMOVED",loc+" "+code,"Documented response status removed");
            else {
                Map<String,Object> oc=structuralContent(map(oldResponses.get(code)).get("content")),nc=structuralContent(map(newResponses.get(code)).get("content"));
                if(!oc.equals(nc)) change(changes,"REVIEW","RESPONSE_CONTENT_CHANGED",loc+" "+code,"Response content schema or media types changed");
            }
        }
        for(String code:newResponses.keySet()) if(!oldResponses.containsKey(code))
            change(changes,"REVIEW","RESPONSE_ADDED",loc+" "+code,"Documented response status added");
        if(!Objects.equals(before.get("summary"),after.get("summary")) || !Objects.equals(before.get("description"),after.get("description")))
            change(changes,"REVIEW","DESCRIPTION_CHANGED",loc,"Source documentation changed");
    }

    private void compareSchema(String loc,Map<String,Object> before,Map<String,Object> after,List<Change> changes) {
        Map<String,Object> oldProps=map(before.get("properties")),newProps=map(after.get("properties"));
        Set<String> oldReq=strings(before.get("required")),newReq=strings(after.get("required"));
        for(String field:oldProps.keySet()) {
            if(!newProps.containsKey(field)) change(changes,"REVIEW","FIELD_REMOVED",loc+"."+field,"Property removed; potentially breaking for consumers reading it");
            else if(!Objects.equals(oldProps.get(field),newProps.get(field)))
                change(changes,"REVIEW","FIELD_SCHEMA_CHANGED",loc+"."+field,"Property type, format or constraints changed");
        }
        for(String field:newProps.keySet()) if(!oldProps.containsKey(field))
            change(changes,newReq.contains(field)?"REVIEW":"NON_BREAKING","FIELD_ADDED",loc+"."+field,"New "+(newReq.contains(field)?"required ":"optional ")+"property");
        for(String field:newReq) if(!oldReq.contains(field))
            change(changes,"REVIEW","FIELD_REQUIRED",loc+"."+field,"Property is now required; potentially breaking for request clients");
        for(String field:oldReq) if(!newReq.contains(field))
            change(changes,"REVIEW","FIELD_OPTIONAL",loc+"."+field,"Property no longer required; inspect response guarantees");
        Set<String> oe=strings(before.get("enum")),ne=strings(after.get("enum"));
        if(!oe.equals(ne)) change(changes,"REVIEW","ENUM_CHANGED",loc,"Allowed enum values changed: "+oe+" → "+ne);
        if(!Objects.equals(before.get("type"),after.get("type")))
            change(changes,"REVIEW","SCHEMA_TYPE_CHANGED",loc,"Component schema type changed");
    }

    private static Map<String,Object> structuralContent(Object raw) {
        Map<String,Object> result=new TreeMap<>();
        map(raw).forEach((media,value)->{
            Map<String,Object> copy=new LinkedHashMap<>(map(value));
            copy.remove("example");copy.remove("examples");copy.remove("x-example-source");
            result.put(media,copy);
        });
        return result;
    }

    private static void change(List<Change> c,String severity,String category,String loc,String msg) {
        c.add(new Change(severity,category,loc,msg));
    }
    @SuppressWarnings("unchecked")
    private static Map<String,Object> map(Object o) { return o instanceof Map<?,?> m?(Map<String,Object>)m:Map.of(); }
    private static Set<String> strings(Object o) {
        Set<String> result=new TreeSet<>();
        if(o instanceof Collection<?> c) c.forEach(v->result.add(String.valueOf(v)));
        return result;
    }
    private static Map<String,Map<String,Object>> operations(Map<String,Object> root) {
        Map<String,Map<String,Object>> result=new TreeMap<>();
        map(root.get("paths")).forEach((path,item)->map(item).forEach((verb,op)->{
            if(VERBS.contains(verb)) {
                Map<String,Object> normalized=new LinkedHashMap<>(map(op));
                Map<String,Map<String,Object>> parameters=new LinkedHashMap<>();
                for(Object group:new Object[]{map(item).get("parameters"),normalized.get("parameters")}) if(group instanceof Collection<?> c)
                    for(Object raw:c) {
                        Map<String,Object> param=ContractQuality.resolveObject(root,raw);
                        parameters.put(param.get("in")+":"+param.get("name"),param);
                    }
                normalized.put("parameters",new ArrayList<>(parameters.values()));
                if(!normalized.containsKey("security")) normalized.put("security",root.getOrDefault("security",List.of()));
                if(normalized.containsKey("requestBody")) normalized.put("requestBody",ContractQuality.resolveObject(root,normalized.get("requestBody")));
                Map<String,Object> responses=new TreeMap<>();
                map(normalized.get("responses")).forEach((code,raw)->responses.put(code,ContractQuality.resolveObject(root,raw)));
                normalized.put("responses",responses);
                result.put(verb.toUpperCase(Locale.ROOT)+" "+path,normalized);
            }
        }));
        return result;
    }
    private static Map<String,Map<String,Object>> params(Map<String,Object> op) {
        Map<String,Map<String,Object>> result=new TreeMap<>();
        if(op.get("parameters") instanceof Collection<?> c) for(Object item:c) {
            Map<String,Object> p=map(item);
            result.put(p.get("in")+":"+p.get("name"),p);
        }
        return result;
    }
}
