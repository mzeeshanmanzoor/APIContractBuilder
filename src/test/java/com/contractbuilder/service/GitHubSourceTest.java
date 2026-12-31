package com.contractbuilder.service;

import com.contractbuilder.core.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GitHubSourceTest {
    static final String SHA="0123456789abcdef0123456789abcdef01234567";
    static GitHubTransport.Reply json(String value){return new GitHubTransport.Reply(200,null,false,value.getBytes(StandardCharsets.UTF_8));}
    @Test void resolvesDefaultAndBranchAndDownloadsPinnedArchive() throws Exception {
        var http=mock(GitHubTransport.class);
        var source=new GitHubSource(new ObjectMapper(),true,http,"owner/repo");
        var unresolved=new GitHubCoordinates("owner/repo","","");
        var ref=new GitHubCoordinates("owner/repo","feature/customer","service");
        when(http.api(unresolved.repositoryApi())).thenReturn(json("{\"default_branch\":\"feature/customer\",\"private\":true}"));
        when(http.api(unresolved.branchesApi())).thenReturn(json("[{\"name\":\"main\"},{\"name\":\"feature/customer\"}]"));
        when(http.api(ref.branchApi())).thenReturn(json("{\"commit\":{\"sha\":\""+SHA+"\"}}"));
        when(http.archive(ref.archiveApi(SHA))).thenReturn(zip(Map.of(
                "owner-repo-sha/service/src/main/java/C.java","@RestController class C { @GetMapping(\"/hello\") String hello(){return \"ok\";} }")));
        var info=source.repositoryInfo("https://github.com/Owner/Repo");
        assertTrue(info.privateRepository());
        assertEquals("feature/customer",info.defaultBranch());
        assertTrue(info.branches().contains("main"));
        var resolved=source.resolve("owner/repo",null,"service");
        assertEquals(SHA,resolved.commitSha());
        assertEquals("feature/customer",resolved.coordinates().branch());
        try(var workspace=source.fetch(resolved)){
            assertEquals(1,new SourceScanner().scan(workspace.root(),"Test","1","").endpointCount());
        }
        verify(http).archive(ref.archiveApi(SHA));
    }
    @Test void allowlistAndRateErrorsDoNotLeakCredentials() throws Exception {
        var http=mock(GitHubTransport.class);
        var source=new GitHubSource(new ObjectMapper(),true,http,"owner/repo");
        assertThrows(IllegalArgumentException.class,()->source.resolve("other/repo","main",""));
        verifyNoInteractions(http);
        var ref=new GitHubCoordinates("owner/repo","main","");
        when(http.api(ref.branchApi())).thenReturn(new GitHubTransport.Reply(403,null,true,new byte[0]));
        assertTrue(assertThrows(IOException.class,()->source.resolve("owner/repo","main","")).getMessage().contains("rate limit"));
    }
    static byte[] zip(Map<String,String> entries)throws IOException {
        var bytes=new ByteArrayOutputStream();
        try(var out=new ZipOutputStream(bytes)){
            for(var e:entries.entrySet()){
                out.putNextEntry(new ZipEntry(e.getKey()));out.write(e.getValue().getBytes(StandardCharsets.UTF_8));out.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
