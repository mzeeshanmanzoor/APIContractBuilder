import com.contractbuilder.core.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.io.*;
import java.util.*;
import java.util.zip.*;

public class GitHubSmokeTest {
    private static final String COMMIT="0123456789abcdef0123456789abcdef01234567";
    public static void main(String[] args) throws Exception {
        var ref=new GitHubCoordinates("https://github.com/MyOrg/My-Repo.git/","feature/api-v4","services/customer-api/");
        check(ref.repository().equals("myorg/my-repo"),"Repository normalized");
        check(ref.branchApi().toASCIIString().endsWith("/branches/feature%2Fapi-v4"),"Slash in branch encoded");
        check(ref.archiveApi(COMMIT).toString().endsWith("/zipball/"+COMMIT),"Archive pinned to exact commit");
        check(!ref.identity().equals(new GitHubCoordinates("myorg/my-repo","main","services/customer-api").identity()),"Branches have distinct identities");
        check(!ref.identity().equals(new GitHubCoordinates("myorg/my-repo","feature/api-v4","").identity()),"Modules have distinct identities");
        check(ref.identity().equals(new GitHubCoordinates("MYORG/MY-REPO","feature/api-v4","services/customer-api").identity()),"Stable case-normalized repo identity");
        for(String bad:List.of("https://evil.test/a/b","https://github.com.evil.test/a/b","https://token@github.com/a/b","https://github.com/a/b/tree/main","https://github.com/a/b?token=x","file:///tmp/repo","a/../b","https://github.com/a/%2e%2e","git@github.com:a/b.git"))
            reject(()->GitHubCoordinates.normalizeRepository(bad),"Reject bad repo coordinate");
        for(String bad:List.of("../main","feature//api","-main","main.lock","feat@{x","refs\\heads\\main","a*b","a b"))
            reject(()->GitHubCoordinates.normalizeBranch(bad),"Reject invalid branch");
        for(String bad:List.of("../x","/etc","C:/Projects","a\\b","module/../main","module//src","CON"))
            reject(()->GitHubCoordinates.normalizeModule(bad),"Reject unsafe module");
        GitHubCoordinates.checkedArchiveRedirect("https://codeload.github.com/myorg/my-repo/legacy.zip/"+COMMIT+"?signed=temporary");
        for(String url:List.of("http://codeload.github.com/a","https://codeload.github.com.evil.test/a","https://user@codeload.github.com/a","https://localhost/a","https://codeload.github.com:8443/a",nullString()))
            reject(()->GitHubCoordinates.checkedArchiveRedirect(url),"Reject unexpected archive redirect");
        // Construct a GitHub-shaped archive locally; neither GitHub nor an access token is required.
        var entries=new LinkedHashMap<String,String>();
        entries.put("org-repo-abc/","");
        entries.put("org-repo-abc/services/customer-api/","");
        entries.put("org-repo-abc/services/customer-api/src/main/java/CustomerController.java","@RestController @RequestMapping(\"/customers\") class CustomerController { @GetMapping String list(){return \"ok\";} }");
        entries.put("org-repo-abc/services/orders/src/main/java/OrdersController.java","@RestController @RequestMapping(\"/orders\") class OrdersController { @GetMapping String list(){return \"ok\";} }");
        entries.put("org-repo-abc/.env","EXAMPLE_SECRET_NOT_EXTRACTED");
        entries.put("org-repo-abc/README.md","sample");
        entries.put("org-repo-abc/services/customer-api/Dockerfile","RUN echo never");
        byte[] zip=zip(entries);
        Path removed;
        try(RepositoryArchive workspace=RepositoryArchive.open(zip,ref.modulePath())){
            removed=workspace.root().getParent();
            try(var paths=Files.walk(workspace.root())) {
                check(paths.filter(Files::isRegularFile).count()==1,"Extract only selected Java module");
            }
            var result=new SourceScanner().scan(workspace.root(),"Customer API","1","http://localhost:8080");
            check(result.endpointCount()==1&&ContractQuality.map(result.contract().get("paths")).containsKey("/customers"),"Existing scanner works with remote archive adapter");
            check(ContractQuality.validate(result.contract()).valid(),"Generated GitHub contract validates");
        }
        check(!Files.exists(removed),"Workspace and archive cleaned up after scan");
        try(RepositoryArchive workspace=RepositoryArchive.open(zip,"")){
            check(new SourceScanner().scan(workspace.root(),"All APIs","1","").endpointCount()==2,"Whole repository source");
        }
        reject(()->RepositoryArchive.open(zip,"missing"),"Missing module rejected");
        for(String bad:List.of("../escape.java","root/../../escape.java","/root/escape.java","root/C:/escape.java","root\\evil.java","root/a/../evil.java"))
            reject(()->RepositoryArchive.open(zip(Map.of(bad,"class Bad{}")),""),"Unsafe archive path rejected");
        reject(()->RepositoryArchive.open(zip(Map.of("root/Foo.java","class Foo{}","root/foo.java","class foo{}")),""),"Case collision rejected");
        reject(()->RepositoryArchive.open(zip(Map.of("root/A.java","a".repeat(2_000_001))),""),"Java entry limit enforced");
        reject(()->RepositoryArchive.open(Arrays.copyOf(zip,zip.length-22),""),"Truncated central directory rejected");
        System.out.println("PASS: GitHub URL/branch/subdirectory validation, pinned SHA URI, branch/module identity, redirect allowlist, Java-only module extraction, shared AST scanner, workspace cleanup, traversal/collision/truncation/size guards.");
    }
    private static String nullString(){return "";}
    static byte[] zip(Map<String,String> entries) throws IOException {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(ZipOutputStream output=new ZipOutputStream(bytes)){
            for(var entry:entries.entrySet()){output.putNextEntry(new ZipEntry(entry.getKey()));output.write(entry.getValue().getBytes(StandardCharsets.UTF_8));output.closeEntry();}
        }
        return bytes.toByteArray();
    }
    static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    interface Checked {void run() throws Exception;}
    static void reject(Checked action,String message) throws Exception {
        try{action.run();}catch(IllegalArgumentException|IOException expected){return;}throw new AssertionError(message);
    }
}
