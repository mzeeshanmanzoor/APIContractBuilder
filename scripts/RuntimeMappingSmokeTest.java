import com.contractbuilder.core.RuntimeMappingCompare;
import java.util.*;

public class RuntimeMappingSmokeTest {
    static void check(boolean condition,String message){if(!condition)throw new AssertionError(message);}
    public static void main(String[] args){
        Map<String,Object> contract=Map.of("paths",Map.of("/a",Map.of("get",Map.of()),"/b",Map.of("post",Map.of())));
        var export=export(List.of(mapping("com.app.Api",List.of("GET"),"/a"),
                mapping("com.app.Api",List.of("DELETE"),"/c"),mapping("org.springframework.boot.actuate.Endpoint",List.of("GET"),"/actuator"),
                mapping("com.other.Other",List.of("GET"),"/other")));
        var result=RuntimeMappingCompare.compare(contract,export,"com.app");
        check(result.status().equals("DIFFERENCES")&&result.matchedCount()==1&&result.staticOnly().equals(List.of("POST /b"))&&result.runtimeOnly().equals(List.of("DELETE /c")),"difference classification and controller filtering");
        check(RuntimeMappingCompare.compare(contract,export,"no.matches").status().equals("INCONCLUSIVE"),"no runtime mappings is not a pass");
        var clean=export(List.of(mapping("com.app.Api",List.of("GET"),"/a"),mapping("com.app.Api",List.of("POST"),"/b")));
        check(RuntimeMappingCompare.compare(contract,clean,"").status().equals("MATCHED"),"complete match");
        check(RuntimeMappingCompare.compare(contract,export(List.of(mapping("com.app.Api",List.of(),"/a"))),"").status().equals("INCONCLUSIVE"),"implicit methods inconclusive");
        reject(()->RuntimeMappingCompare.compare(contract,Map.of(),""));
        reject(()->RuntimeMappingCompare.compare(contract,export,"../invalid"));
        System.out.println("PASS: runtime mapping exact match, static/runtime-only differences, package filters, unsupported and invalid mapping inputs.");
    }
    static Map<String,Object> export(List<Map<String,Object>> handlers){
        return Map.of("contexts",Map.of("app",Map.of("mappings",Map.of("dispatcherServlets",Map.of("dispatcherServlet",handlers)))));
    }
    static Map<String,Object> mapping(String className,List<String> methods,String path){
        return Map.of("details",Map.of("handlerMethod",Map.of("className",className),"requestMappingConditions",Map.of("methods",methods,"patterns",List.of(path))));
    }
    static void reject(Runnable r){try{r.run();throw new AssertionError("Expected invalid input");}catch(IllegalArgumentException expected){}}
}
