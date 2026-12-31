import com.contractbuilder.core.*;
import java.nio.file.*;
import java.util.*;

public class AdvancedSmokeTest {
    static Map<String,Object> m(Object value) {return ContractQuality.map(value);}
    static void check(boolean pass,String message){if(!pass)throw new AssertionError(message);}
    static Map<String,Object> schemas(Map<String,Object> spec){return m(m(spec.get("components")).get("schemas"));}
    public static void main(String[] args) throws Exception {
        var out=new SourceScanner().scan(Path.of("examples/advanced-service"),"Order API","1.0.0","http://localhost:8080");
        var contract=out.contract();
        var paths=m(contract.get("paths"));
        check(out.endpointCount()==5,"Five advanced endpoints: "+out.endpointCount());
        var find=m(m(paths.get("/api/orders/{id}")).get("get"));
        var responses=m(find.get("responses"));
        check(responses.keySet().equals(Set.of("200","400","403","404","409")),"Status evidence: "+responses.keySet());
        check(!m(responses.get("404")).containsKey("content"),"404 build no body");
        check(m(responses.get("409")).get("x-response-source").equals("exception handler"),"Advice evidence");
        var del=m(m(paths.get("/api/orders/{id}")).get("delete"));
        check(m(del.get("responses")).containsKey("204")&&!m(m(del.get("responses")).get("204")).containsKey("content"),"204 no body");
        var post=m(m(paths.get("/api/orders")).get("post"));
        check(m(post.get("responses")).keySet().equals(Set.of("201","400")),"Explicit @ApiResponses");
        var created=m(m(post.get("responses")).get("201"));
        check(created.get("description").equals("Order created"),"Explicit description");
        check(!m(m(post.get("responses")).get("400")).containsKey("content"),"Explicit no content");
        var security=m(m(contract.get("components")).get("securitySchemes"));
        check(m(security.get("bearerAuth")).get("bearerFormat").equals("JWT"),"JWT scheme");
        check(m(security.get("orderOAuth")).get("type").equals("oauth2"),"OAuth2");
        check(find.get("security") instanceof List<?> l&&!l.isEmpty(),"Inherited explicit requirement");
        check(find.get("x-security-evidence") instanceof List<?> l&&!l.isEmpty(),"Authorization evidence");
        check(m(m(paths.get("/api/orders/health")).get("get")).get("security").equals(List.of()),"Explicit public override");
        var schemaMap=schemas(contract);
        var envelopes=schemaMap.entrySet().stream().filter(e->e.getKey().startsWith("Envelope__")).toList();
        check(envelopes.size()==2,"Two specializations: "+schemaMap.keySet());
        check(envelopes.stream().anyMatch(e->m(m(m(e.getValue()).get("properties")).get("data")).containsKey("$ref")),"Resolved generic DTO");
        check(envelopes.stream().anyMatch(e->"array".equals(m(m(m(e.getValue()).get("properties")).get("data")).get("type"))),"Resolved generic array DTO");
        var orderReq=m(m(schemaMap.get("OrderRequest")).get("properties"));
        check(m(orderReq.get("amount")).get("minimum").toString().equals("0.01"),"DecimalMin");
        var target=ContractQuality.targets(contract).stream().filter(t->t.location().contains("post /api/orders request")).findFirst().orElseThrow();
        check(target.media().containsKey("example"),"Generated request example");
        check(ContractQuality.accepts(contract,target,target.media().get("example")),"Example matches subset");
        check(!ContractQuality.accepts(contract,target,Map.of("reference","x","customerEmail","bad","unknown",1)),"Invalid AI sample rejected");
        var responseTarget=ContractQuality.targets(contract).stream().filter(t->t.location().contains("post /api/orders response 201")).findFirst().orElseThrow();
        check(!m(responseTarget.media().get("example")).containsKey("privateNote"),"Write-only response field excluded");
        var report=ContractQuality.validate(contract);
        check(report.valid(),"Generated validation: "+report.issues());
        var invalid=SourceScanner.obj("openapi","3.0.3","info",SourceScanner.obj("title","Bad","version","1"),"paths",SourceScanner.obj("/bad/{id}",SourceScanner.obj("get",SourceScanner.obj("operationId","bad","responses",SourceScanner.obj("200",SourceScanner.obj("description","ok","content",SourceScanner.obj("application/json",SourceScanner.obj("schema",SourceScanner.obj("$ref","https://example.test/bad")))))))));
        check(ContractQuality.validate(invalid).errors()>=2,"Missing path params and external references rejected");
        var defaultSecurity=find.get("security");find.put("security",List.of()); // compare with independently rescanned original
        var original=new SourceScanner().scan(Path.of("examples/advanced-service"),"Order API","1.0.0","http://localhost:8080").contract();
        check(new ContractDiff().compare(original,contract).changes().stream().anyMatch(c->c.category().equals("SECURITY_REQUIREMENTS_CHANGED")),"Security diff");
        find.put("security",defaultSecurity);
        // Example text is documentation, not a structural media-contract change.
        var originalTarget=ContractQuality.targets(original).stream().filter(t->t.location().equals(target.location())).findFirst().orElseThrow();
        originalTarget.media().put("example",Map.of("reference","changed","customerEmail","user@example.test","amount",1));
        check(new ContractDiff().compare(original,contract).changes().stream().noneMatch(c->c.category().equals("REQUEST_CONTENT_CHANGED")),"Example-only changes not request schema changes");
        System.out.println("PASS: literal statuses, direct exceptions and scoped evidence, @ApiResponse, JWT/OAuth2 definitions, role evidence, generic DTOs, synthetic examples, validator and security diff.");
        System.out.println("Validation: "+report.errors()+" errors; "+report.warnings()+" warnings. Scanner warnings: "+out.warnings());
    }
}
