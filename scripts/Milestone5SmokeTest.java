import com.contractbuilder.core.*;
import java.nio.file.*;
import java.util.*;

public class Milestone5SmokeTest {
    static void check(boolean b,String message){if(!b)throw new AssertionError(message);}
    public static void main(String[] args)throws Exception {
        Path root=Files.createTempDirectory("folder-test");
        Path allowed=Files.createDirectory(root.resolve("allowed"));
        Path child=Files.createDirectory(allowed.resolve("project"));
        Path file=Files.writeString(root.resolve("not-folder.txt"),"file");
        try {
            check(LocalFolders.canonicalDirectory(child.toString(),allowed.toString()).equals(child.toRealPath()),"canonical directory");
            reject(()->LocalFolders.canonicalDirectory(root.toString(),allowed.toString()));
            reject(()->LocalFolders.canonicalDirectory(file.toString(),""));
            reject(()->LocalFolders.canonicalDirectory("",allowed.toString()));
        }finally{Files.delete(file);Files.delete(child);Files.delete(allowed);Files.delete(root);}
        var base=new SourceScanner().scan(Path.of("examples/sample-service"),"Service","1.0.0","");
        var quality=ContractQuality.validate(base.contract());
        check(quality.valid(),"sample quality");
        int count=base.endpointCount();
        var remove=new ContractDiff.Report(1,0,0,List.of(new ContractDiff.Change("BREAKING","OPERATION_REMOVED","GET /customers","removed")));
        var plan=ReviewPlanner.build(base.contract(),remove,quality,1);
        check(plan.endpointCount()==count&&plan.breaking()==1,"review counts match deterministic data");
        check(plan.findings().getFirst().category().equals("OPERATION_REMOVED"),"breaking risk first");
        check(plan.findings().stream().anyMatch(f->f.category().equals("OPERATION_TEST")&&f.testIdea().contains("response")),"operation test ideas");
        check(plan.findings().stream().anyMatch(f->f.category().equals("SOURCE_INFERENCE")),"source warning");
        check(plan.findings().stream().map(ReviewPlanner.Finding::id).distinct().count()==plan.findings().size(),"stable distinct finding IDs");
        System.out.println("PASS: local folder checks, evidence-linked review and regression test ideas.");
    }
    @FunctionalInterface interface Checked {void run()throws Exception;}
    static void reject(Checked r)throws Exception {try{r.run();throw new AssertionError("expected rejection");}catch(IllegalArgumentException expected){}}
}
