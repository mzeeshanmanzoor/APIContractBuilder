package com.contractbuilder.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
        "spring.datasource.url=jdbc:h2:mem:contract-test;DB_CLOSE_DELAY=-1",
        "builder.ai.enabled=false","builder.mongo.enabled=false","builder.allowed-root=",
        "builder.watch-interval-ms=99999999"
})
@AutoConfigureMockMvc
class ContractApiTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @TempDir Path source;

    @Test void scansPersistsAndComparesWithoutDuplicateRevisions() throws Exception {
        Path controller=source.resolve("ProductController.java");
        Files.writeString(controller,"""
            @RestController @RequestMapping("/products")
            class ProductController {
                @GetMapping("/all") String all() { return ""; }
                @GetMapping("/{id}") String one(@PathVariable long id) { return ""; }
            }""");
        String request=mapper.writeValueAsString(Map.of("path",source.toString(),"title","Product API","apiVersion","1.0","ai",false));
        String body=mvc.perform(post("/api/scan").header("Host","localhost")
                        .contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.endpointCount").value(2)).andReturn().getResponse().getContentAsString();
        String id=mapper.readTree(body).path("projectId").asText();
        String base="/api/projects/"+id;
        String saved=mvc.perform(get(base+"/versions/1/openapi.json").header("Host","localhost"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.openapi").value("3.0.3"))
                .andReturn().getResponse().getContentAsString();
        mvc.perform(get(base+"/versions/1/validation").header("Host","localhost"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.valid").value(true));
        String yaml=mvc.perform(get(base+"/versions/1/openapi.yaml").header("Host","localhost"))
                .andExpect(status().isOk()).andExpect(header().exists("Content-Disposition"))
                .andReturn().getResponse().getContentAsString();
        mvc.perform(multipart(base+"/versions/1/compare-baseline")
                        .file(new MockMultipartFile("file","baseline.yaml","application/yaml",yaml.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                        .header("Host","localhost"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.baselineValidation.valid").value(true))
                .andExpect(jsonPath("$.diff.breaking").value(0));
        mvc.perform(post(base+"/rescan").header("Host","localhost").contentType(MediaType.APPLICATION_JSON).content("{\"ai\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1)).andExpect(jsonPath("$.changed").value(false));
        Files.writeString(controller,"""
            @RestController @RequestMapping("/products")
            class ProductController {
                @GetMapping("/all") String all() { return ""; }
            }""");
        mvc.perform(post(base+"/rescan").header("Host","localhost").contentType(MediaType.APPLICATION_JSON).content("{\"ai\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(2)).andExpect(jsonPath("$.diff.breaking").value(1));
        mvc.perform(get(base+"/versions").header("Host","localhost"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get(base+"/compare?from=1&to=2").header("Host","localhost"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.breaking").value(1));
        mvc.perform(multipart(base+"/versions/2/compare-baseline")
                        .file(new MockMultipartFile("file","baseline.json","application/json",saved.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                        .header("Host","localhost"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.diff.breaking").value(1));
        String unsupported="{\"openapi\":\"3.1.0\",\"info\":{\"title\":\"old\",\"version\":\"1\"},\"paths\":{}}";
        mvc.perform(multipart(base+"/versions/2/compare-baseline")
                        .file(new MockMultipartFile("file","unsupported.json","application/json",unsupported.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                        .header("Host","localhost"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.baselineValidation.valid").value(false));
        mvc.perform(put(base+"/watch").header("Host","localhost").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.watch").value(true));
        Files.writeString(controller,"class Broken {");
        mvc.perform(post(base+"/rescan").header("Host","localhost").contentType(MediaType.APPLICATION_JSON).content("{\"ai\":false}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(base+"/versions").header("Host","localhost"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get(base+"/openapi.json").header("Host","localhost")).andExpect(status().isOk());
    }

    @Test void rejectsNonLocalHost() throws Exception {
        mvc.perform(get("/api/projects").header("Host","untrusted.example"))
                .andExpect(status().isForbidden());
    }
}
