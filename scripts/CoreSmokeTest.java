import com.contractbuilder.core.SourceScanner;
import com.contractbuilder.core.ContractDiff;
import java.nio.file.*;
import java.util.*;

public class CoreSmokeTest {
    @SuppressWarnings("unchecked")
    static Map<String,Object> map(Object value) {
        if (!(value instanceof Map<?,?>)) throw new AssertionError("Expected object, got "+value);
        return (Map<String,Object>)value;
    }
    static void check(boolean test,String message) { if(!test) throw new AssertionError(message); }
    static Map<String,Object> fields(Map<String,Object> schemas,String name) {
        return map(map(schemas.get(name)).get("properties"));
    }
    public static void main(String[] args) throws Exception {
        Path root=Path.of(args.length==0?"examples/sample-service":args[0]);
        SourceScanner.ScanOutput out=new SourceScanner().scan(root,"Customer API","1.0.0","http://localhost:8080");
        var spec=out.contract();
        var paths=map(spec.get("paths"));
        var schemas=map(map(spec.get("components")).get("schemas"));
        check(out.endpointCount()==5,"Expected five endpoints: "+out);
        check(spec.get("openapi").equals("3.0.3"),"OpenAPI version");
        check(paths.keySet().equals(Set.of("/api/customers","/api/customers/{id}")),"Paths");
        var post=map(map(paths.get("/api/customers")).get("post"));
        check(map(post.get("responses")).containsKey("201"),"Created response");
        var body=map(map(map(post.get("requestBody")).get("content")).get("application/json"));
        check(map(body.get("schema")).get("$ref").equals("#/components/schemas/CustomerRequest"),"Body schema");
        var customer=fields(schemas,"CustomerRequest");
        check(customer.containsKey("phone_number"),"Jackson name");
        check(map(customer.get("name")).get("maxLength").equals(100),"Size annotation");
        check(map(customer.get("email")).get("format").equals("email"),"Email validation");
        check(((List<?>)map(schemas.get("CustomerRequest")).get("required")).containsAll(List.of("name","email","status")),"Required fields");
        check(((List<?>)map(schemas.get("CustomerStatus")).get("enum")).contains("ACTIVE"),"Enum");
        check(!schemas.containsKey("CustomerEntity") && !schemas.containsKey("CustomerAuditDocument"),"Unexposed entities excluded");
        var get=map(map(paths.get("/api/customers")).get("get"));
        List<?> params=(List<?>)get.get("parameters");
        check(map(params.get(0)).get("required").equals(false),"Default query param optional");
        check(map(map(params.get(0)).get("schema")).get("default").equals(0L),"Typed default");
        var del=map(map(paths.get("/api/customers/{id}")).get("delete"));
        check(!map(map(del.get("responses")).get("204")).containsKey("content"),"No content response");

        Path tmp=Files.createTempDirectory("contract-diff-smoke");
        try {
            Path source=tmp.resolve("NewController.java");
            Files.writeString(source,"""
                    @RestController @RequestMapping("/api")
                    class NewController {
                      @GetMapping({"/one", "/other"}) String get(@RequestParam(required=false) String query) { return ""; }
                      @RequestMapping(path="/ping",method={RequestMethod.GET,RequestMethod.HEAD}) void ping() {}
                    }
                    """);
            var old=new SourceScanner().scan(tmp,"t","1","").contract();
            check(new SourceScanner().scan(tmp,"t","1","").endpointCount()==4,"Array routes and methods");
            Files.writeString(source,"""
                    @RestController @RequestMapping("/api")
                    class NewController {
                      @GetMapping("/one") String get(@RequestParam String query) { return ""; }
                    }
                    """);
            var current=new SourceScanner().scan(tmp,"t","1","").contract();
            var report=new ContractDiff().compare(old,current);
            check(report.breaking()==4,"3 removed routes and 1 required param expected: "+report);
            check(new ContractDiff().compare(current,current).changes().isEmpty(),"No change");
            Files.writeString(source,"class Broken {");
            try { new SourceScanner().scan(tmp,"t","1",""); throw new AssertionError("Invalid syntax accepted"); }
            catch(IllegalArgumentException expected) {}
        } finally {
            try(var files=Files.walk(tmp)) {
                for(Path file:files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
            }
        }
        System.out.println("PASS: 5 sample operations, DTO records, enum, validation, typed query defaults, HTTP statuses, multi-mapping, breaking diffs, and parse failure.");
        System.out.println("Sample warnings: "+out.warnings());
    }
}
