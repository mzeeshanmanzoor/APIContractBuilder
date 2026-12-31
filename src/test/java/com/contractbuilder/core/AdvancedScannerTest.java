package com.contractbuilder.core;

import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.contractbuilder.core.ContractQuality.map;

class AdvancedScannerTest {
    @Test void generatesAndChecksAdvancedContract() throws Exception {
        var result=new SourceScanner().scan(Path.of("examples/advanced-service"),"Order API","1.0.0","http://localhost:8080");
        var spec=result.contract();
        assertEquals(5,result.endpointCount());
        var paths=map(spec.get("paths"));
        var find=map(map(paths.get("/api/orders/{id}")).get("get"));
        assertEquals(Set.of("200","400","403","404","409"),map(find.get("responses")).keySet());
        var schemes=map(map(spec.get("components")).get("securitySchemes"));
        assertEquals("JWT",map(schemes.get("bearerAuth")).get("bearerFormat"));
        assertEquals("oauth2",map(schemes.get("orderOAuth")).get("type"));
        assertTrue(find.containsKey("x-security-evidence"));
        assertEquals(2,map(map(spec.get("components")).get("schemas")).keySet().stream().filter(k->k.startsWith("Envelope__")).count());
        var example=ContractQuality.targets(spec).stream().filter(t->t.location().contains("post /api/orders request")).findFirst().orElseThrow();
        assertTrue(ContractQuality.accepts(spec,example,example.media().get("example")));
        assertFalse(ContractQuality.accepts(spec,example,Map.of("reference","test","customerEmail","invalid","unrecognized",true)));
        assertTrue(ContractQuality.validate(spec).valid());
    }
}
