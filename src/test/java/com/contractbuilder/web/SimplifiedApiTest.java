package com.contractbuilder.web;

import com.contractbuilder.service.DesktopFolderPicker;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import java.nio.file.*;
import java.util.Map;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:simplified-test;DB_CLOSE_DELAY=-1",
        "builder.ai.enabled=false","builder.mongo.enabled=false","builder.allowed-root=","builder.watch-interval-ms=99999999"})
@AutoConfigureMockMvc
class SimplifiedApiTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired RequestMappingHandlerMapping requestMappingHandlerMapping;
    @MockitoBean DesktopFolderPicker picker;
    @TempDir Path local;

    @Test void browseScanReviewAndRuntimeComparisonWithoutLogin()throws Exception {
        mvc.perform(get("/api/projects").header("Host","localhost")).andExpect(status().isOk());
        when(picker.choose("")).thenReturn(new DesktopFolderPicker.Choice("SELECTED",local.toString(),"Folder selected."));
        mvc.perform(post("/api/local/browse").header("Host","localhost").contentType(MediaType.APPLICATION_JSON).content("{\"initialPath\":\"\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SELECTED")).andExpect(jsonPath("$.path").value(local.toString()));
        Files.writeString(local.resolve("LocalController.java"),"@RestController class LocalController { @GetMapping(\"/local\") String hello(){return \"ok\";} }");
        var scan=mvc.perform(post("/api/scan").header("Host","localhost").contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(Map.of("path",local.toString(),"sourceType","LOCAL"))))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String base="/api/projects/"+mapper.readTree(scan).path("projectId").asText()+"/versions/1";
        mvc.perform(post(base+"/review").header("Host","localhost").contentType(MediaType.APPLICATION_JSON).content("{\"ai\":false}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("LOCAL")).andExpect(jsonPath("$.plan.endpointCount").value(1));
        String export="""
            {"contexts":{"app":{"mappings":{"dispatcherServlets":{"dispatcherServlet":[
            {"details":{"handlerMethod":{"className":"com.example.LocalController"},"requestMappingConditions":{"methods":["GET"],"patterns":["/local"]}}}
            ]}}}}}
            """;
        mvc.perform(multipart(base+"/runtime-mappings").file(new MockMultipartFile("file","mappings.json","application/json",export.getBytes(java.nio.charset.StandardCharsets.UTF_8))).header("Host","localhost"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.matchedCount").value(1)).andExpect(jsonPath("$.status").value("MATCHED"));
        mvc.perform(multipart(base+"/runtime-mappings").file(new MockMultipartFile("file","bad.json","application/json","{".getBytes(java.nio.charset.StandardCharsets.UTF_8))).header("Host","localhost"))
            .andExpect(status().isBadRequest());
        assertFalse(requestMappingHandlerMapping.getHandlerMethods().keySet().stream()
            .flatMap(mapping->mapping.getPatternValues().stream())
            .anyMatch(route->route.contains("pr-validations")||route.contains("approval")||route.contains("governance")||route.equals("/api/session")||route.equals("/api/audit")));
    }
}
