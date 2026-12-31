package com.contractbuilder.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SourceScannerTest {
    @TempDir Path dir;

    @SuppressWarnings("unchecked")
    private static Map<String,Object> map(Object value) { return (Map<String,Object>)value; }

    @Test void extractsSampleControllersAndSchemas() throws Exception {
        var output = new SourceScanner().scan(Path.of("examples/sample-service"),"Customers","1.0.0","http://localhost:8080");
        assertEquals(5,output.endpointCount());
        var paths=map(output.contract().get("paths"));
        assertTrue(paths.containsKey("/api/customers/{id}"));
        var post=map(map(paths.get("/api/customers")).get("post"));
        assertTrue(map(post.get("responses")).containsKey("201"));
        var schemas=map(map(output.contract().get("components")).get("schemas"));
        var dto=map(schemas.get("CustomerRequest"));
        assertTrue(((List<?>)dto.get("required")).containsAll(List.of("name","email","status")));
        var props=map(dto.get("properties"));
        assertTrue(props.containsKey("phone_number"));
        assertEquals("email",map(props.get("email")).get("format"));
        assertFalse(schemas.containsKey("CustomerEntity"));
        assertFalse(schemas.containsKey("CustomerAuditDocument"));
    }

    @Test void handlesConstantsMultipleMethodsInheritanceAndGenericCollections() throws Exception {
        Files.writeString(dir.resolve("Routes.java"),"""
            @RestController @RequestMapping(Routes.BASE)
            class Routes {
                static final String BASE="/api";
                @RequestMapping(value={"/one","/two"}, method={RequestMethod.GET,RequestMethod.HEAD})
                ResponseEntity<List<Child>> fetch() { return null; }
            }
            class Parent { @NotNull String name; }
            class Child extends Parent { long id; }
            """);
        var output=new SourceScanner().scan(dir,"Test","1","");
        assertEquals(4,output.endpointCount());
        var schemas=map(map(output.contract().get("components")).get("schemas"));
        var child=map(schemas.get("Child"));
        assertTrue(map(child.get("properties")).containsKey("name"));
        assertEquals(List.of("name"),child.get("required"));
    }

    @Test void detectsRemovedRoutesAndRequiredParameter() throws Exception {
        Path file=dir.resolve("Controller.java");
        Files.writeString(file,"""
            @RestController class Controller {
              @GetMapping("/one") void get(@RequestParam(required=false) String x) {}
              @GetMapping("/two") void second() {}
            }""");
        SourceScanner scanner=new SourceScanner();
        var before=scanner.scan(dir,"Test","1","").contract();
        Files.writeString(file,"""
            @RestController class Controller {
              @GetMapping("/one") void get(@RequestParam String x) {}
            }""");
        var after=scanner.scan(dir,"Test","1","").contract();
        var diff=new ContractDiff().compare(before,after);
        assertEquals(2,diff.breaking());
        assertTrue(diff.changes().stream().anyMatch(c->c.category().equals("OPERATION_REMOVED")));
        assertTrue(diff.changes().stream().anyMatch(c->c.category().equals("PARAMETER_REQUIRED")));
        assertTrue(new ContractDiff().compare(after,after).changes().isEmpty());
    }

    @Test void syntaxErrorDoesNotGenerateFalseContract() throws Exception {
        Files.writeString(dir.resolve("Broken.java"),"class Broken {");
        assertThrows(IllegalArgumentException.class,()->new SourceScanner().scan(dir,"Broken","1",""));
    }
}
