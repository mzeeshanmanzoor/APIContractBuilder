package com.contractbuilder.web;

import com.contractbuilder.core.GitHubCoordinates;
import com.contractbuilder.core.RepositoryArchive;
import com.contractbuilder.service.GitHubSource;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties={
        "spring.datasource.url=jdbc:h2:mem:github-test;DB_CLOSE_DELAY=-1",
        "builder.ai.enabled=false","builder.mongo.enabled=false","builder.allowed-root=",
        "builder.watch-interval-ms=99999999"
})
@AutoConfigureMockMvc
class GitHubContractApiTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @MockitoBean GitHubSource github;
    @TempDir Path local;
    static final String SHA_A="a".repeat(40),SHA_B="b".repeat(40),SHA_C="c".repeat(40);
    static final String REPO="owner/customer-service",BRANCH="feature/docs",MODULE="services/customer";

    @Test void dualSourceCommitHistoryAndUnchangedArchiveReuse() throws Exception {
        var coordinates=new GitHubCoordinates(REPO,BRANCH,MODULE);
        var refA=new GitHubSource.Resolved(coordinates,SHA_A);
        var refB=new GitHubSource.Resolved(coordinates,SHA_B);
        var refC=new GitHubSource.Resolved(coordinates,SHA_C);
        when(github.enabled()).thenReturn(true);
        when(github.resolve(REPO,BRANCH,MODULE)).thenReturn(refA,refA,refB,refC)
                .thenThrow(new IOException("GitHub rate limit reached"));
        var initial=zip("""
                @RestController @RequestMapping("/customers") class CustomerController {
                  @GetMapping("/all") String all(){return "";}
                  @GetMapping("/{id}") String one(@PathVariable long id){return "";}
                }
                """);
        var changed=zip("""
                @RestController @RequestMapping("/customers") class CustomerController {
                  @GetMapping("/all") String all(){return "";}
                }
                """);
        when(github.fetch(refA)).thenAnswer(x->RepositoryArchive.open(initial,MODULE));
        when(github.fetch(refB)).thenAnswer(x->RepositoryArchive.open(initial,MODULE));
        when(github.fetch(refC)).thenAnswer(x->RepositoryArchive.open(changed,MODULE));
        when(github.repositoryInfo(REPO)).thenReturn(new GitHubSource.RepositoryInfo(REPO,"main",List.of("main",BRANCH),false,false));

        mvc.perform(post("/api/github/repository").header("Host","localhost").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("repository",REPO))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.branches[1]").value(BRANCH));
        String request=mapper.writeValueAsString(Map.of("sourceType","GITHUB","repository",REPO,"branch",BRANCH,
                "modulePath",MODULE,"title","Customer API","watch",false,"ai",false));
        String body=mvc.perform(post("/api/scan").header("Host","localhost").contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sourceType").value("GITHUB"))
                .andExpect(jsonPath("$.revision").value(1)).andExpect(jsonPath("$.revisionCommitSha").value(SHA_A))
                .andReturn().getResponse().getContentAsString();
        String id=mapper.readTree(body).path("projectId").asText(),base="/api/projects/"+id;
        mvc.perform(post(base+"/rescan").header("Host","localhost").contentType(MediaType.APPLICATION_JSON).content("{\"ai\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.archiveDownloadSkipped").value(true))
                .andExpect(jsonPath("$.revision").value(1));
        verify(github,times(1)).fetch(refA);
        mvc.perform(post(base+"/rescan").header("Host","localhost").contentType(MediaType.APPLICATION_JSON).content("{\"ai\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.archiveDownloadSkipped").value(false))
                .andExpect(jsonPath("$.scannedCommitSha").value(SHA_B)).andExpect(jsonPath("$.revisionCommitSha").value(SHA_A))
                .andExpect(jsonPath("$.revision").value(1));
        mvc.perform(post(base+"/rescan").header("Host","localhost").contentType(MediaType.APPLICATION_JSON).content("{\"ai\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(2)).andExpect(jsonPath("$.revisionCommitSha").value(SHA_C))
                .andExpect(jsonPath("$.diff.breaking").value(1));
        mvc.perform(get(base+"/versions/1").header("Host","localhost"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.commitSha").value(SHA_A));
        mvc.perform(post(base+"/rescan").header("Host","localhost").contentType(MediaType.APPLICATION_JSON).content("{\"ai\":false}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(base).header("Host","localhost"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.lastCommitSha").value(SHA_C))
                .andExpect(jsonPath("$.lastError").value("GitHub rate limit reached"));
        mvc.perform(get(base+"/versions").header("Host","localhost"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));

        // Local source remains supported without requiring GitHub or a credential.
        Files.writeString(local.resolve("LocalController.java"),"@RestController class LocalController { @GetMapping(\"/local\") String hello(){return \"ok\";} }");
        mvc.perform(post("/api/scan").header("Host","localhost").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("sourceType","LOCAL","path",local.toString()))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sourceType").value("LOCAL"))
                .andExpect(jsonPath("$.endpointCount").value(1));
        verify(github,times(5)).resolve(REPO,BRANCH,MODULE);
    }

    private static byte[] zip(String controller)throws IOException {
        var bytes=new ByteArrayOutputStream();
        try(var out=new ZipOutputStream(bytes)){
            out.putNextEntry(new ZipEntry("owner-repo-sha/"+MODULE+"/src/main/java/CustomerController.java"));
            out.write(controller.getBytes(StandardCharsets.UTF_8));out.closeEntry();
        }
        return bytes.toByteArray();
    }
}
