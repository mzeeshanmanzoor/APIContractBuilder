package com.contractbuilder.core;

import java.util.*;

/** Advisory reconciliation of static OpenAPI routes with a user-supplied Actuator mappings export. */
public final class RuntimeMappingCompare {
    private RuntimeMappingCompare(){}
    private static final Set<String> METHODS=Set.of("GET","POST","PUT","PATCH","DELETE","HEAD","OPTIONS","TRACE");
    private static final int ROW_LIMIT=200;
    public record Result(String status,int matchedCount,int staticOnlyCount,int runtimeOnlyCount,
                         List<String> matched,List<String> staticOnly,List<String> runtimeOnly,List<String> warnings){}
    public static Result compare(Map<String,Object> contract,Map<String,Object> export,String packagePrefix){
        String prefix=packagePrefix==null?"":packagePrefix.strip();
        if(!prefix.isEmpty()&&!prefix.matches("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)*"))
            throw new IllegalArgumentException("Controller package prefix must be a Java package name.");
        var contexts=map(export.get("contexts"));
        if(contexts.isEmpty())throw new IllegalArgumentException("Expected a Spring Boot Actuator mappings JSON export with contexts.");
        Set<String> statics=new TreeSet<>(),runtime=new TreeSet<>();
        map(contract.get("paths")).forEach((path,operations)->map(operations).forEach((method,operation)->{
            String upper=method.toUpperCase(Locale.ROOT);
            if(METHODS.contains(upper))statics.add(upper+" "+path);
        }));
        int skipped=0,servletGroups=0;
        for(Object ctx:contexts.values()){
            var servlets=map(map(map(ctx).get("mappings")).get("dispatcherServlets"));
            for(Object handlers:servlets.values()){
                servletGroups++;
                for(Object handler:list(handlers)){
                    var details=map(map(handler).get("details"));
                    String className=String.valueOf(map(details.get("handlerMethod")).getOrDefault("className",""));
                    if(className.isBlank()||className.startsWith("org.springframework."))continue;
                    if(!prefix.isEmpty()&&!className.startsWith(prefix+"."))continue;
                    var conditions=map(details.get("requestMappingConditions"));
                    var methods=list(conditions.get("methods"));var paths=list(conditions.get("patterns"));
                    if(methods.isEmpty()||paths.isEmpty()){skipped++;continue;}
                    for(Object method:methods)for(Object path:paths){
                        String m=String.valueOf(method).toUpperCase(Locale.ROOT),p=String.valueOf(path);
                        if(!METHODS.contains(m)||!p.startsWith("/")||p.contains("*")||p.contains("?")){skipped++;continue;}
                        runtime.add(m+" "+p);
                    }
                }
            }
        }
        var matched=new TreeSet<>(statics);matched.retainAll(runtime);
        var staticOnly=new TreeSet<>(statics);staticOnly.removeAll(runtime);
        var runtimeOnly=new TreeSet<>(runtime);runtimeOnly.removeAll(statics);
        List<String> warnings=new ArrayList<>();
        warnings.add("Advisory exact method/path comparison only. Context paths, servlet prefixes, aliases, security, parameter conditions and implicit HTTP methods are not verified.");
        warnings.add("Runtime-only handlers may be MVC pages rather than REST endpoints. If a package filter is used, static routes still represent the full selected contract.");
        if(servletGroups>1)warnings.add("Multiple dispatcher servlet groups found; their routes are combined.");
        if(skipped>0)warnings.add(skipped+" unspecified or unsupported method/path mapping(s) skipped.");
        if(runtime.isEmpty())warnings.add("No comparable MVC controller mappings were found. Verify the export, package filter, and application context.");
        if(matched.size()>ROW_LIMIT||staticOnly.size()>ROW_LIMIT||runtimeOnly.size()>ROW_LIMIT)warnings.add("Each route list is limited to the first "+ROW_LIMIT+" entries; counts include all comparable routes.");
        String status=runtime.isEmpty()||statics.isEmpty()?"INCONCLUSIVE":staticOnly.isEmpty()&&runtimeOnly.isEmpty()&&skipped==0?"MATCHED":"DIFFERENCES";
        return new Result(status,matched.size(),staticOnly.size(),runtimeOnly.size(),bounded(matched),bounded(staticOnly),bounded(runtimeOnly),List.copyOf(warnings));
    }
    private static List<String> bounded(Set<String> values){return values.stream().limit(ROW_LIMIT).toList();}
    @SuppressWarnings("unchecked") private static Map<String,Object> map(Object value){return value instanceof Map<?,?> m?(Map<String,Object>)m:Map.of();}
    private static List<?> list(Object value){return value instanceof List<?> l?l:List.of();}
}
