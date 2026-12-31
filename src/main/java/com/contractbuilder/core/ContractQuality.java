package com.contractbuilder.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;

/** Bounded, offline checks and synthetic examples for the supported OpenAPI 3.0 subset. */
public final class ContractQuality {
    private ContractQuality() {}
    private static final Set<String> VERBS=Set.of("get","post","put","patch","delete","head","options","trace");
    private static final Pattern VARIABLE=Pattern.compile("\\{([^{}]+)}");
    private static final Object OMIT=new Object();
    public record Issue(String severity,String location,String message) {}
    public record Report(boolean valid,int errors,int warnings,List<Issue> issues) {}
    public record Target(String id,String location,boolean request,Map<String,Object> schema,Map<String,Object> media) {}

    public static Report validate(Map<String,Object> root) {
        List<Issue> issues=new ArrayList<>();
        if(!(root.get("openapi") instanceof String version)||!version.matches("3\\.0\\.\\d+"))
            issue(issues,"ERROR","openapi","Only OpenAPI 3.0.x is supported by these checks.");
        var info=map(root.get("info"));
        for(String key:List.of("title","version")) if(!(info.get(key) instanceof String s)||s.isBlank())
            issue(issues,"ERROR","info."+key,"Required nonempty string is missing.");
        if(!(root.get("paths") instanceof Map)) issue(issues,"ERROR","paths","Paths object is required.");
        Set<String> ids=new HashSet<>(),shapePaths=new HashSet<>();
        var schemes=map(map(root.get("components")).get("securitySchemes"));
        validateSecurity(root.get("security"),schemes,"security",issues);
        List<Target> targets=targets(root);
        for(var path:map(root.get("paths")).entrySet()) {
            String p=path.getKey();
            if(!p.startsWith("/")) issue(issues,"ERROR",p,"Path must start with /.");
            if(!shapePaths.add(VARIABLE.matcher(p).replaceAll("{}"))) issue(issues,"ERROR",p,"Equivalent templated path already exists.");
            Map<String,Object> pathItem=map(path.getValue());
            var matcher=VARIABLE.matcher(p); Set<String> pathVariables=new HashSet<>();
            while(matcher.find()) pathVariables.add(matcher.group(1));
            String remainder=VARIABLE.matcher(p).replaceAll("");
            if(remainder.contains("{")||remainder.contains("}")) issue(issues,"ERROR",p,"Malformed path template.");
            for(var e:pathItem.entrySet()) if(VERBS.contains(e.getKey())) {
                String loc=e.getKey().toUpperCase(Locale.ROOT)+" "+p;
                if(!(e.getValue() instanceof Map)) {issue(issues,"ERROR",loc,"Operation must be an object.");continue;}
                var op=map(e.getValue());
                Object id=op.get("operationId");
                if(id==null) issue(issues,"WARNING",loc,"Operation ID is missing.");
                else if(!(id instanceof String name)||name.isBlank()||!ids.add(name)) issue(issues,"ERROR",loc,"Invalid or duplicate operation ID.");
                var responses=map(op.get("responses"));
                if(responses.isEmpty()) issue(issues,"ERROR",loc,"Operation has no responses.");
                for(var response:responses.entrySet()) {
                    String code=response.getKey();
                    if(!code.matches("[1-5](?:[0-9]{2}|XX)|default")) issue(issues,"ERROR",loc+" "+code,"Invalid response code.");
                    var r=resolveObject(root,response.getValue());
                    if(!(r.get("description") instanceof String desc)||desc.isBlank()) issue(issues,"ERROR",loc+" "+code,"Response description required.");
                    if((e.getKey().equals("head")||Set.of("204","205","304").contains(code)||code.startsWith("1"))&&!map(r.get("content")).isEmpty())
                        issue(issues,"ERROR",loc+" "+code,"No-content response declares a body.");
                }
                Map<String,Map<String,Object>> params=new LinkedHashMap<>();
                for(Object group:new Object[]{pathItem.get("parameters"),op.get("parameters")}) {
                    if(group==null) continue;
                    if(!(group instanceof List<?> values)) {issue(issues,"ERROR",loc,"Parameters must be an array.");continue;}
                    Set<String> current=new HashSet<>();
                    for(Object item:values) {
                        var param=resolveObject(root,item);
                        String name=String.valueOf(param.get("name")),in=String.valueOf(param.get("in"));
                        String key=in+":"+name;
                        if(!current.add(key)) issue(issues,"ERROR",loc,"Duplicate parameter "+key);
                        params.put(key,param);
                        if(!Set.of("path","query","header","cookie").contains(in)||name.equals("null")||name.isBlank()) issue(issues,"ERROR",loc,"Invalid parameter name or location.");
                    }
                }
                for(String name:pathVariables) {
                    var param=params.get("path:"+name);
                    if(param==null||!Boolean.TRUE.equals(param.get("required")))
                        issue(issues,"ERROR",loc,"Missing required path parameter "+name);
                }
                for(var param:params.values()) if("path".equals(param.get("in"))&&!pathVariables.contains(String.valueOf(param.get("name"))))
                    issue(issues,"ERROR",loc,"Path parameter is not present in template: "+param.get("name"));
                if(op.containsKey("requestBody")&&Set.of("get","head").contains(e.getKey()))
                    issue(issues,"WARNING",loc,"Request body may be ignored by OpenAPI 3.0 tooling.");
                validateSecurity(op.get("security"),schemes,loc,issues);
            }
        }
        walkRefs(root,root,"#",issues,0,new int[]{0});
        for(Target target:targets) if(target.media.containsKey("example")&&!accepts(root,target,target.media.get("example")))
            issue(issues,"WARNING",target.location,"Example does not pass supported schema checks.");
        if(map(root.get("paths")).isEmpty()) issue(issues,"WARNING","paths","No operations to validate.");
        int errors=(int)issues.stream().filter(i->i.severity.equals("ERROR")).count();
        return new Report(errors==0,errors,issues.size()-errors,List.copyOf(issues));
    }
    private static void validateSecurity(Object raw,Map<String,Object> schemes,String loc,List<Issue> issues) {
        if(raw==null) return;
        if(!(raw instanceof List<?> list)) {issue(issues,"ERROR",loc,"Security must be an array.");return;}
        for(Object item:list) if(item instanceof Map<?,?>) for(var entry:map(item).entrySet()) {
            if(!schemes.containsKey(entry.getKey())) issue(issues,"ERROR",loc,"Undefined security scheme: "+entry.getKey());
            if(!(entry.getValue() instanceof List<?> scopes)) issue(issues,"ERROR",loc,"Security scopes must be an array.");
            else if(schemes.containsKey(entry.getKey())&&!Set.of("oauth2","openIdConnect").contains(String.valueOf(map(schemes.get(entry.getKey())).get("type")))&&!scopes.isEmpty())
                issue(issues,"ERROR",loc,"Non-OAuth security scheme cannot contain scopes.");
        } else issue(issues,"ERROR",loc,"Security requirement must be an object.");
    }

    private static void walkRefs(Map<String,Object> root,Object node,String loc,List<Issue> issues,int depth,int[] visited) {
        if(depth>80||++visited[0]>100_000) {if(visited[0]==100_001||depth==81) issue(issues,"ERROR",loc,"Validation complexity limit exceeded.");return;}
        if(node instanceof Map<?,?> raw) {
            var m=map(raw);
            if(m.containsKey("$ref")) {
                if(!(m.get("$ref") instanceof String ref)||!ref.startsWith("#/")||lookup(root,ref)==OMIT)
                    issue(issues,"ERROR",loc,"Unresolved or non-local reference (external references are never fetched).");
            }
            // Only schema-looking objects; examples are not themselves schemas.
            if(m.containsKey("type")) {
                String type=String.valueOf(m.get("type"));
                if(type.equals("array")&&!m.containsKey("items")&&!m.containsKey("$ref")) issue(issues,"ERROR",loc,"Array schema lacks items.");
                for(String[] pair:List.of(new String[]{"minimum","maximum"},new String[]{"minLength","maxLength"},new String[]{"minItems","maxItems"}))
                    if(m.get(pair[0]) instanceof Number a&&m.get(pair[1]) instanceof Number b&&decimal(a).compareTo(decimal(b))>0)
                        issue(issues,"ERROR",loc,"Minimum exceeds maximum: "+pair[0]+"/"+pair[1]);
            }
            m.forEach((k,v)->{if(!Set.of("example","examples","default","enum","x-security-evidence").contains(k)) walkRefs(root,v,loc+"/"+k,issues,depth+1,visited);});
        } else if(node instanceof List<?> list) for(int i=0;i<list.size();i++) walkRefs(root,list.get(i),loc+"/"+i,issues,depth+1,visited);
    }
    private static void issue(List<Issue> issues,String severity,String loc,String msg) {
        if(issues.size()<399) issues.add(new Issue(severity,loc,msg));
        else if(issues.size()==399) issues.add(new Issue("ERROR","#","Issue limit reached; validation incomplete."));
    }

    /** Only JSON media are populated; authored examples are preserved. */
    public static void addExamples(Map<String,Object> root) {
        int attempted=0;
        for(Target target:targets(root)) {
            if(++attempted>1000) break;
            if(target.media.containsKey("example")||target.media.containsKey("examples")) continue;
            Object value=generate(root,target.schema,target.request,0,new HashSet<>(),new int[]{0});
            if(value!=OMIT&&accepts(root,target,value)) {
                target.media.put("example",value);
                target.media.put("x-example-source","synthetic schema-derived draft");
            }
        }
    }
    public static List<Target> targets(Map<String,Object> root) {
        List<Target> result=new ArrayList<>();
        map(root.get("paths")).forEach((path,item)->map(item).forEach((verb,raw)->{
            if(!VERBS.contains(verb)) return;
            var op=map(raw);
            addTargets(result,resolveObject(root,op.get("requestBody")),verb+" "+path+" request",true);
            map(op.get("responses")).forEach((code,response)->addTargets(result,resolveObject(root,response),verb+" "+path+" response "+code,false));
        }));
        return result;
    }
    private static void addTargets(List<Target> result,Map<String,Object> parent,String loc,boolean request) {
        map(parent.get("content")).forEach((type,raw)->{
            var media=map(raw);
            if((type.equals("application/json")||type.endsWith("+json"))&&media.get("schema") instanceof Map) {
                result.add(new Target("example-"+(result.size()+1),loc+" "+type,request,map(media.get("schema")),media));
            }
        });
    }

    /** Schema subset for an opted-in AI call: names/types/constraints/enums, no defaults, descriptions, URLs or authored examples. */
    public static Object promptSchema(Map<String,Object> root,Target target) {
        return promptSchema(root,target.schema,target.request,0,new HashSet<>(),new int[]{0});
    }
    private static Object promptSchema(Map<String,Object> root,Map<String,Object> s,boolean request,int depth,Set<String> refs,int[] visited) {
        if(depth>8||++visited[0]>300) return Map.of("type","object","x-truncated",true);
        if(s.get("$ref") instanceof String ref) {
            if(!refs.add(ref)) return Map.of("type","object","x-truncated",true);
            return promptSchema(root,map(lookup(root,ref)),request,depth+1,new HashSet<>(refs),visited);
        }
        Map<String,Object> out=new TreeMap<>();
        for(String key:List.of("type","format","enum","minimum","maximum","exclusiveMinimum","exclusiveMaximum","minLength","maxLength","minItems","maxItems","nullable","uniqueItems","readOnly","writeOnly"))
            if(s.containsKey(key)) out.put(key,s.get(key));
        if(s.containsKey("properties")) {
            Map<String,Object> props=new TreeMap<>();
            map(s.get("properties")).forEach((k,v)->{
                if(!excluded(root,map(v),request)) props.put(k,promptSchema(root,map(v),request,depth+1,new HashSet<>(refs),visited));
            });
            out.put("properties",props);
            out.put("required",required(s).stream().filter(props::containsKey).sorted().toList());
        }
        if(s.get("items") instanceof Map) out.put("items",promptSchema(root,map(s.get("items")),request,depth+1,new HashSet<>(refs),visited));
        if(s.get("allOf") instanceof List<?> all) out.put("allOf",all.stream().map(v->promptSchema(root,map(v),request,depth+1,new HashSet<>(refs),visited)).toList());
        return out;
    }

    private static Object generate(Map<String,Object> root,Map<String,Object> s,boolean request,int depth,Set<String> refs,int[] visited) {
        if(depth>12||++visited[0]>300||s.isEmpty()) return OMIT;
        if(s.get("$ref") instanceof String ref) {
            if(!refs.add(ref)) return OMIT;
            return generate(root,map(lookup(root,ref)),request,depth+1,new HashSet<>(refs),visited);
        }
        if(s.get("allOf") instanceof List<?> all&&!all.isEmpty()) {
            // Generated schemas use allOf for $ref metadata siblings; handle one ref or merged object members.
            Object value=OMIT; Map<String,Object> combined=new LinkedHashMap<>();
            for(Object part:all) {
                Object item=generate(root,map(part),request,depth+1,new HashSet<>(refs),visited);
                if(item==OMIT) return OMIT;
                if(item instanceof Map<?,?>) combined.putAll(map(item)); else value=item;
            }
            return value==OMIT?combined:value;
        }
        if(s.get("enum") instanceof List<?> values&&!values.isEmpty()) return values.getFirst();
        String type=String.valueOf(s.getOrDefault("type","object"));
        return switch(type) {
            case "string" -> exampleString(s);
            case "integer","number" -> exampleNumber(s,type.equals("integer"));
            case "boolean" -> true;
            case "array" -> {
                int count=Math.max(1,bounded(s.get("minItems"),0));
                int max=bounded(s.get("maxItems"),10000);
                if(max==0&&bounded(s.get("minItems"),0)==0) yield List.of();
                if(count>max||count>5||Boolean.TRUE.equals(s.get("uniqueItems"))&&count>1) yield OMIT;
                Object value=generate(root,map(s.get("items")),request,depth+1,new HashSet<>(refs),visited);
                if(value==OMIT) yield bounded(s.get("minItems"),0)==0?List.of():OMIT;
                yield Collections.nCopies(count,value);
            }
            case "object" -> {
                Map<String,Object> out=new LinkedHashMap<>(); boolean failed=false;
                var props=map(s.get("properties")); Set<String> required=required(s);
                int added=0;
                for(var e:props.entrySet()) {
                    Map<String,Object> prop=map(e.getValue());
                    if(excluded(root,prop,request)) continue;
                    if(added>=30&&!required.contains(e.getKey())) continue;
                    Object value=generate(root,prop,request,depth+1,new HashSet<>(refs),visited);
                    if(value==OMIT) { if(required.contains(e.getKey())) failed=true; }
                    else {out.put(e.getKey(),value);added++;}
                }
                if(props.isEmpty()&&s.get("additionalProperties") instanceof Map) {
                    Object value=generate(root,map(s.get("additionalProperties")),request,depth+1,new HashSet<>(refs),visited);
                    if(value!=OMIT) out.put("exampleKey",value);
                }
                yield failed?OMIT:out;
            }
            default -> OMIT;
        };
    }
    private static Object exampleString(Map<String,Object> s) {
        String format=String.valueOf(s.get("format"));
        String value=switch(format) {
            case "email" -> "user@example.test"; case "uuid" -> "00000000-0000-4000-8000-000000000001";
            case "date" -> "2025-01-01"; case "date-time" -> "2025-01-01T00:00:00Z";
            case "byte" -> "ZXhhbXBsZQ=="; case "uri","url" -> "https://example.test";
            default -> "example";
        };
        if(format.equals("binary")||format.equals("password")) return OMIT;
        int min=bounded(s.get("minLength"),0),max=bounded(s.get("maxLength"),10000);
        if(min>150||max<min) return OMIT;
        if(value.length()<min) value+= "x".repeat(min-value.length());
        if(value.length()>max) value=value.substring(0,max);
        return value;
    }
    private static Object exampleNumber(Map<String,Object> s,boolean integer) {
        BigDecimal value=BigDecimal.ONE;
        BigDecimal delta=integer?BigDecimal.ONE:new BigDecimal("0.01");
        if(s.get("minimum") instanceof Number n) {
            BigDecimal min=decimal(n);
            if(value.compareTo(min)<0||value.compareTo(min)==0&&Boolean.TRUE.equals(s.get("exclusiveMinimum")))
                value=min.add(Boolean.TRUE.equals(s.get("exclusiveMinimum"))?delta:BigDecimal.ZERO);
        }
        if(s.get("maximum") instanceof Number n) {
            BigDecimal max=decimal(n);
            if(value.compareTo(max)>0||value.compareTo(max)==0&&Boolean.TRUE.equals(s.get("exclusiveMaximum")))
                value=max.subtract(Boolean.TRUE.equals(s.get("exclusiveMaximum"))?delta:BigDecimal.ZERO);
        }
        if(integer) value=value.setScale(0,RoundingMode.FLOOR);
        return value;
    }
    public static boolean accepts(Map<String,Object> root,Target target,Object example) {
        return matches(root,target.schema,example,target.request,0,new int[]{0});
    }
    private static boolean matches(Map<String,Object> root,Map<String,Object> s,Object value,boolean request,int depth,int[] count) {
        if(depth>24||++count[0]>5000||s.isEmpty()) return false;
        if(s.get("$ref") instanceof String ref) return matches(root,map(lookup(root,ref)),value,request,depth+1,count);
        if(value==null) return Boolean.TRUE.equals(s.get("nullable"));
        if(excluded(root,s,request)) return false;
        if(s.get("allOf") instanceof List<?> all) for(Object part:all) if(!matches(root,map(part),value,request,depth+1,count)) return false;
        if(s.get("oneOf") instanceof List<?>||s.get("anyOf") instanceof List<?>||s.containsKey("not")) return false;
        if(s.get("enum") instanceof List<?> en&&!en.contains(value)) return false;
        String type=String.valueOf(s.getOrDefault("type",""));
        if(type.isEmpty()) return s.containsKey("allOf");
        switch(type) {
            case "string" -> {
                if(!(value instanceof String str)||str.length()>4000||str.length()<bounded(s.get("minLength"),0)||str.length()>bounded(s.get("maxLength"),4000)) return false;
                if(s.containsKey("pattern")) return false; // don't execute untrusted regex; omit example for patterned fields
                try {
                    switch(String.valueOf(s.get("format"))) {
                        case "email" -> {if(!str.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) return false;}
                        case "uuid" -> {if(!str.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) return false;}
                        case "date" -> LocalDate.parse(str);
                        case "date-time" -> OffsetDateTime.parse(str);
                        case "byte" -> Base64.getDecoder().decode(str);
                        case "binary","password" -> {return false;}
                        default -> {}
                    }
                } catch(RuntimeException e) {return false;}
            }
            case "integer","number" -> {
                if(!(value instanceof Number n)) return false;
                BigDecimal d;
                try {d=decimal(n);} catch(NumberFormatException ex) {return false;}
                if(type.equals("integer")&&d.stripTrailingZeros().scale()>0) return false;
                if(s.get("minimum") instanceof Number min) {int c=d.compareTo(decimal(min));if(c<0||c==0&&Boolean.TRUE.equals(s.get("exclusiveMinimum"))) return false;}
                if(s.get("maximum") instanceof Number max) {int c=d.compareTo(decimal(max));if(c>0||c==0&&Boolean.TRUE.equals(s.get("exclusiveMaximum"))) return false;}
                if(s.get("multipleOf") instanceof Number multiple) {BigDecimal m=decimal(multiple);if(m.signum()<=0||d.remainder(m).signum()!=0) return false;}
            }
            case "boolean" -> {if(!(value instanceof Boolean)) return false;}
            case "array" -> {
                if(!(value instanceof List<?> list)||list.size()>100||list.size()<bounded(s.get("minItems"),0)||list.size()>bounded(s.get("maxItems"),100)) return false;
                if(Boolean.TRUE.equals(s.get("uniqueItems"))&&new HashSet<>(list).size()!=list.size()) return false;
                for(Object item:list) if(!matches(root,map(s.get("items")),item,request,depth+1,count)) return false;
            }
            case "object" -> {
                if(!(value instanceof Map<?,?> obj)||obj.size()>100||obj.size()<bounded(s.get("minProperties"),0)||obj.size()>bounded(s.get("maxProperties"),100)) return false;
                Map<String,Object> props=map(s.get("properties"));
                for(String key:required(s)) if(!excluded(root,map(props.get(key)),request)&&!obj.containsKey(key)) return false;
                for(var entry:obj.entrySet()) {
                    String name=String.valueOf(entry.getKey());
                    if(props.containsKey(name)) {
                        if(!matches(root,map(props.get(name)),entry.getValue(),request,depth+1,count)) return false;
                    } else if(s.get("additionalProperties") instanceof Map) {
                        if(!matches(root,map(s.get("additionalProperties")),entry.getValue(),request,depth+1,count)) return false;
                    } else return false; // stricter than open schemas: avoid invented extra fields
                }
            }
            default -> {return false;}
        }
        return true;
    }
    private static boolean excluded(Map<String,Object> root,Map<String,Object> schema,boolean request) {
        return excluded(root,schema,request,new HashSet<>());
    }
    private static boolean excluded(Map<String,Object> root,Map<String,Object> s,boolean request,Set<String> seen) {
        if(Boolean.TRUE.equals(s.get(request?"readOnly":"writeOnly"))) return true;
        if(s.get("$ref") instanceof String ref&&seen.add(ref)) return excluded(root,map(lookup(root,ref)),request,seen);
        return false;
    }
    private static Set<String> required(Map<String,Object> s) {
        Set<String> result=new HashSet<>();
        if(s.get("required") instanceof List<?> l) l.forEach(i->result.add(String.valueOf(i)));
        return result;
    }
    private static int bounded(Object n,int fallback) {return n instanceof Number number?Math.max(0,Math.min(number.intValue(),10000)):fallback;}
    private static BigDecimal decimal(Number n) {return new BigDecimal(n.toString());}
    @SuppressWarnings("unchecked")
    public static Map<String,Object> map(Object o) {return o instanceof Map<?,?> m?(Map<String,Object>)m:Map.of();}
    private static Object lookup(Map<String,Object> root,String ref) {
        if(!ref.startsWith("#/")||ref.length()>4096) return OMIT;
        Object current=root;
        for(String k:ref.substring(2).split("/",-1)) {
            String key=k.replace("~1","/").replace("~0","~");
            if(current instanceof Map<?,?> m&&m.containsKey(key)) current=m.get(key);
            else return OMIT;
        }
        return current;
    }
    public static Map<String,Object> resolveObject(Map<String,Object> root,Object raw) {
        Map<String,Object> m=map(raw); Set<String> seen=new HashSet<>();
        while(m.get("$ref") instanceof String ref&&seen.add(ref)&&seen.size()<40) m=map(lookup(root,ref));
        return m.containsKey("$ref")?Map.of():m;
    }
}
