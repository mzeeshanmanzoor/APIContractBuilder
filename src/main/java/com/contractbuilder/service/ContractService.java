package com.contractbuilder.service;

import com.contractbuilder.core.ContractDiff;
import com.contractbuilder.core.ContractQuality;
import com.contractbuilder.core.SourceScanner;
import com.contractbuilder.core.LocalFolders;
import com.contractbuilder.core.GitHubCoordinates;
import com.contractbuilder.core.RepositoryArchive;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.Duration;
import java.util.*;

@Service
public class ContractService {
    private final ContractStore store;
    private final ObjectMapper mapper;
    private final AiEnricher ai;
    private final MongoArchive mongo;
    private final TransactionTemplate tx;
    private final String allowedRoot;
    private final GitHubSource github;
    private final long githubWatchMinutes;
    private static final String ENGINE_VERSION="0.7.1";

    public record ScanRequest(String path,String title,String apiVersion,String serverUrl,Boolean watch,Boolean ai,
                              String sourceType,String repository,String branch,String modulePath) {
        public ScanRequest(String path,String title,String apiVersion,String serverUrl,Boolean watch,Boolean ai) {
            this(path,title,apiVersion,serverUrl,watch,ai,"LOCAL",null,null,null);
        }
    }
    public record ScanResult(String projectId,int revision,boolean changed,int endpointCount,
                             String createdAt,String aiStatus,String mongoStatus,ContractDiff.Report diff,
                             List<String> warnings,String openApiUrl,String swaggerUrl,String sourceType,
                             String repository,String branch,String modulePath,String scannedCommitSha,
                             String revisionCommitSha,boolean archiveDownloadSkipped) {}
    public record SnapshotDetail(String projectId,int revision,int endpointCount,String hash,
                                 String createdAt,String aiStatus,ContractDiff.Report diff,List<String> warnings,
                                 String openApiUrl,String swaggerUrl,String sourceType,String repository,
                                 String branch,String modulePath,String commitSha) {}

    public ContractService(ContractStore store,ObjectMapper mapper,AiEnricher ai,MongoArchive mongo,
                           TransactionTemplate tx,GitHubSource github,
                           @Value("$"+"{builder.allowed-root}") String allowedRoot,
                           @Value("$"+"{builder.github.watch-minutes:5}") long githubWatchMinutes) {
        this.store=store;this.mapper=mapper;this.ai=ai;this.mongo=mongo;this.tx=tx;this.github=github;
        this.allowedRoot=allowedRoot;
        this.githubWatchMinutes=Math.max(5,Math.min(1440,githubWatchMinutes));
    }

    /** Single-process serialization prevents duplicate revisions during concurrent watch/manual scans. */
    public synchronized ScanResult scan(ScanRequest request) throws IOException {
        if(request==null) throw new IllegalArgumentException("Scan request is required.");
        String kind=request.sourceType==null||request.sourceType.isBlank()?"LOCAL":request.sourceType.strip().toUpperCase(Locale.ROOT);
        if(!Set.of("LOCAL","GITHUB").contains(kind)) throw new IllegalArgumentException("Source type must be LOCAL or GITHUB.");
        Path localRoot=null;
        GitHubSource.Resolved remote=null;
        String id,sourcePath,fallbackTitle,repository=null,branch=null,module=null,commit=null;
        if(kind.equals("LOCAL")) {
            if(request.path==null||request.path.isBlank())throw new IllegalArgumentException("Local project directory is required.");
            if(request.repository!=null&&!request.repository.isBlank())throw new IllegalArgumentException("Choose one source: local directory or GitHub repository.");
            localRoot=LocalFolders.canonicalDirectory(request.path,allowedRoot);
            id=digest(localRoot.toString()); // preserves IDs from earlier versions
            sourcePath=localRoot.toString();
            fallbackTitle=localRoot.getFileName()==null?"Local service":localRoot.getFileName().toString();
        } else {
            if(request.path!=null&&!request.path.isBlank())throw new IllegalArgumentException("Choose one source: local directory or GitHub repository.");
            remote=github.resolve(request.repository,request.branch,request.modulePath);
            GitHubCoordinates c=remote.coordinates();
            repository=c.repository();branch=c.branch();module=c.modulePath();commit=remote.commitSha();
            id=digest(c.identity()); // separate projects per repository, branch and module
            sourcePath=c.url();
            fallbackTitle=repository.substring(repository.indexOf('/')+1);
        }
        Optional<ContractStore.Project> existing=store.project(id);
        Optional<ContractStore.Snapshot> previous=store.latest(id);
        String title=value(request.title,existing.map(ContractStore.Project::title).orElse(fallbackTitle),250,"Title");
        String apiVersion=value(request.apiVersion,existing.map(ContractStore.Project::apiVersion).orElse("1.0.0"),100,"API version");
        String serverUrl=request.serverUrl==null?existing.map(ContractStore.Project::serverUrl).orElse(""):request.serverUrl.strip();
        validateServer(serverUrl);
        boolean watch=request.watch==null?existing.map(ContractStore.Project::watch).orElse(false):request.watch;
        boolean useAi=Boolean.TRUE.equals(request.ai);

        // A successful poll of the identical commit can safely reuse the previous contract if the
        // generation inputs and scanner release are unchanged, and no new AI work is requested.
        if(remote!=null&&existing.isPresent()&&previous.isPresent()) {
            ContractStore.Project old=existing.get();ContractStore.Snapshot last=previous.get();
            if(Objects.equals(commit,old.lastCommitSha())&&ENGINE_VERSION.equals(old.lastEngine())
                    &&title.equals(old.title())&&apiVersion.equals(old.apiVersion())&&serverUrl.equals(old.serverUrl())
                    &&!needsAi(last,useAi)) {
                String now=Instant.now().toString();
                ContractStore.Project project=new ContractStore.Project(id,sourcePath,title,apiVersion,serverUrl,watch,now,null,
                        kind,repository,branch,module,commit,now,ENGINE_VERSION);
                List<String> warnings=savedWarnings(last);
                if(useAi&&!ai.enabled())warnings.add("AI disabled in configuration; retained existing revision.");
                tx.executeWithoutResult(s->store.saveProject(project));
                return result(last,project,false,mongo.mirror(last),emptyDiff(),warnings,last.aiStatus(),true);
            }
        }

        SourceScanner.ScanOutput scanned;
        if(remote!=null) {
            // The archive workspace lives only during source analysis; close before persisting results.
            try(RepositoryArchive workspace=github.fetch(remote)) {
                scanned=new SourceScanner().scan(workspace.root(),title,apiVersion,serverUrl);
            }
        } else scanned=new SourceScanner().scan(localRoot,title,apiVersion,serverUrl);
        List<String> warnings=new ArrayList<>(scanned.warnings());
        ContractQuality.Report quality=ContractQuality.validate(scanned.contract());
        for(ContractQuality.Issue issue:quality.issues()) warnings.add("Contract "+issue.severity()+": "+issue.location()+" — "+issue.message());
        if(scanned.endpointCount()==0&&previous.map(ContractStore.Snapshot::endpointCount).orElse(0)>0)
            throw new IllegalArgumentException("Scan found zero operations while a previous revision had endpoints. Previous revision retained. Verify the source and annotations.");
        String baseline=json(scanned.contract());
        String hash=digest(baseline);
        String now=Instant.now().toString();
        ContractStore.Project project=new ContractStore.Project(id,sourcePath,title,apiVersion,serverUrl,watch,now,null,
                kind,repository,branch,module,commit,now,ENGINE_VERSION);
        boolean same=previous.isPresent()&&previous.get().hash().equals(hash);
        boolean refreshAi=same&&needsAi(previous.get(),useAi);
        if(same&&!refreshAi) {
            ContractStore.Snapshot last=previous.get();
            if(useAi&&!ai.enabled())warnings.add("AI disabled in configuration; retained existing revision.");
            tx.executeWithoutResult(s->store.saveProject(project));
            return result(last,project,false,mongo.mirror(last),emptyDiff(),warnings,last.aiStatus(),false);
        }
        // If retrying an unchanged partially-enriched contract, retain already accepted drafts.
        Map<String,Object> enriched=readMap(same?previous.orElseThrow().openApiJson():baseline);
        AiEnricher.Result enrichment;
        try{enrichment=ai.enrich(enriched,useAi,id,p->{});}
        catch(RuntimeException e){enrichment=new AiEnricher.Result("FAILED",List.of("AI processing failed safely ("+e.getClass().getSimpleName()+"); source-derived contract retained."),0,0,0,0);}
        warnings.addAll(enrichment.warnings());
        if(!hasDrafts(enrichment))enriched=readMap(same?previous.orElseThrow().openApiJson():baseline);
        if(same&&!hasDrafts(enrichment)) {
            ContractStore.Snapshot last=previous.orElseThrow();
            tx.executeWithoutResult(s->store.saveProject(project));
            return result(last,project,false,mongo.mirror(last),emptyDiff(),warnings,enrichment.status(),false);
        }
        ContractDiff.Report diff=new ContractDiff().compare(previous.map(s->readMap(s.baselineJson())).orElse(null),readMap(baseline));
        int revision=previous.map(s->s.revision()+1).orElse(1);
        ContractStore.Snapshot snapshot=new ContractStore.Snapshot(id,revision,hash,now,scanned.endpointCount(),
                json(enriched),baseline,json(diff),json(warnings),enrichment.status(),kind,repository,branch,module,commit);
        tx.executeWithoutResult(s->{store.saveProject(project);store.insert(snapshot);});
        return result(snapshot,project,true,mongo.mirror(snapshot),diff,warnings,snapshot.aiStatus(),false);
    }

    private static boolean hasDrafts(AiEnricher.Result result){
        return "ENRICHED".equals(result.status())||"PARTIAL".equals(result.status());
    }
    public record EnrichmentOutcome(String status,Integer revision,List<String> warnings){}
    /**
     * Background AI operates on an immutable saved revision. Do not hold the scan monitor during model I/O;
     * a newer scan must win, and no stale AI result may overwrite or become the latest contract.
     */
    public EnrichmentOutcome enrichSaved(String id,int revision,java.util.function.Consumer<AiEnricher.Progress> progress){
        ContractStore.Snapshot original=getSnapshot(id,revision);
        if(latest(id).revision()!=revision)return new EnrichmentOutcome("STALE",null,List.of("AI job skipped: a newer revision is already saved."));
        Map<String,Object> draft=readMap(original.openApiJson());
        AiEnricher.Result result=ai.enrich(draft,true,id,progress);
        if(Thread.currentThread().isInterrupted())return new EnrichmentOutcome("FAILED",revision,List.of("AI job interrupted; saved contract retained."));
        ContractStore.Snapshot committed;
        synchronized(this){
            ContractStore.Snapshot current=latest(id);
            if(current.revision()!=revision||!current.hash().equals(original.hash()))
                return new EnrichmentOutcome("STALE",null,List.of("AI result ignored: the selected revision is no longer latest. Run AI on the new revision."));
            if(!hasDrafts(result))return new EnrichmentOutcome(result.status(),revision,result.warnings());
            String enriched=json(draft);
            if(enriched.equals(original.openApiJson()))return new EnrichmentOutcome("NO_WORK",revision,List.of("AI produced no new validated documentation; existing revision retained."));
            List<String> warnings=savedWarnings(original);
            // Replace earlier AI diagnostics, while preserving source/parser/contract warnings.
            warnings.removeIf(w->w.startsWith("AI "));
            warnings.addAll(result.warnings());
            committed=new ContractStore.Snapshot(id,revision+1,original.hash(),Instant.now().toString(),original.endpointCount(),
                    enriched,original.baselineJson(),original.diffJson(),json(warnings),result.status(),
                    original.sourceType(),original.repository(),original.branch(),original.modulePath(),original.commitSha());
            tx.executeWithoutResult(x->store.insert(committed));
        }
        String mirrored=mongo.mirror(committed);
        List<String> notes=new ArrayList<>(result.warnings());
        if("FAILED".equals(mirrored))notes.add("Mongo mirror failed; the SQL revision is safe.");
        return new EnrichmentOutcome(result.status(),committed.revision(),List.copyOf(notes));
    }
    private boolean needsAi(ContractStore.Snapshot snapshot,boolean requested) {
        return requested&&ai.enabled()&&(!snapshot.aiStatus().equals("ENRICHED")
                ||ai.examplesEnabled()&&!snapshot.openApiJson().contains("AI draft; supported schema checks passed"));
    }
    private List<String> savedWarnings(ContractStore.Snapshot snapshot) {
        try {return new ArrayList<>(mapper.readValue(snapshot.warningsJson(),new TypeReference<List<String>>(){}));}
        catch(Exception e){return new ArrayList<>(List.of("Previous warning details could not be read."));}
    }
    private static ContractDiff.Report emptyDiff(){return new ContractDiff.Report(0,0,0,List.of());}

    public synchronized ScanResult rescan(String id,boolean useAi) throws IOException {
        ContractStore.Project p=getProject(id);
        try {
            if("GITHUB".equals(p.sourceType()))
                return scan(new ScanRequest(null,p.title(),p.apiVersion(),p.serverUrl(),p.watch(),useAi,"GITHUB",p.repository(),p.branch(),p.modulePath()));
            return scan(new ScanRequest(p.path(),p.title(),p.apiVersion(),p.serverUrl(),p.watch(),useAi));
        }
        catch(IOException | RuntimeException e) { store.failure(id,safeError(e)); throw e; }
    }

    public synchronized void watch(String id,boolean enabled) {
        ContractStore.Project p=getProject(id);
        if(enabled&&"GITHUB".equals(p.sourceType())&&!github.enabled())throw new IllegalArgumentException("GitHub scanning is disabled.");
        store.setWatch(id,enabled);
    }

    @Scheduled(fixedDelayString="${builder.watch-interval-ms}",initialDelayString="${builder.watch-interval-ms}")
    public void autoScan() {
        for(ContractStore.Project p:store.watched()) {
            try {
                synchronized(this) {
                    ContractStore.Project latest=getProject(p.id());
                    if(latest.watch()&&watchDue(latest)) rescan(p.id(),false);
                }
            } catch (Exception ignored) {
                // rescan records failures; a malformed/removed project cannot stop other watches.
            }
        }
    }

    private boolean watchDue(ContractStore.Project project) {
        if(!"GITHUB".equals(project.sourceType()))return true;
        if(!github.enabled())return false;
        if(project.lastAttemptedAt()==null)return true;
        try{return !Instant.parse(project.lastAttemptedAt()).plus(Duration.ofMinutes(githubWatchMinutes)).isAfter(Instant.now());}
        catch(java.time.format.DateTimeParseException e){return true;}
    }

    public GitHubSource.RepositoryInfo githubRepository(String repository) throws IOException {
        return github.repositoryInfo(repository);
    }
    public List<ContractStore.Project> projects() { return store.projects(); }
    public ContractStore.Project getProject(String id) {
        return store.project(id).orElseThrow(()->new NoSuchElementException("Project not found."));
    }
    public List<ContractStore.Revision> history(String id) { getProject(id); return store.history(id); }
    public ContractStore.Snapshot getSnapshot(String id,int revision) {
        return store.snapshot(id,revision).orElseThrow(()->new NoSuchElementException("Revision not found."));
    }
    public ContractStore.Snapshot latest(String id) {
        return store.latest(id).orElseThrow(()->new NoSuchElementException("Contract not found."));
    }
    public SnapshotDetail detail(String id,int revision) {
        ContractStore.Snapshot s=getSnapshot(id,revision);
        try {
            return new SnapshotDetail(id,revision,s.endpointCount(),s.hash(),s.createdAt(),s.aiStatus(),
                    mapper.readValue(s.diffJson(),ContractDiff.Report.class),mapper.readValue(s.warningsJson(),new TypeReference<List<String>>(){}),
                    url(id,revision),swagger(id,revision),s.sourceType(),s.repository(),s.branch(),s.modulePath(),s.commitSha());
        } catch(Exception e) { throw new IllegalStateException("Stored revision is invalid.",e); }
    }
    public ContractDiff.Report compare(String id,int from,int to) {
        return new ContractDiff().compare(readMap(getSnapshot(id,from).baselineJson()),readMap(getSnapshot(id,to).baselineJson()));
    }
    public Map<String,Object> settings() {
        return Map.of("aiEnabled",ai.enabled(),"aiExamplesEnabled",ai.examplesEnabled(),"mongoEnabled",mongo.enabled(),"rootRestricted",!allowedRoot.isBlank(),
                "githubEnabled",github.enabled(),"githubTokenConfigured",github.tokenConfigured(),"githubWatchMinutes",githubWatchMinutes);
    }
    private ScanResult result(ContractStore.Snapshot s,ContractStore.Project project,boolean changed,String mongoStatus,
                              ContractDiff.Report diff,List<String> warnings,String aiStatus,boolean downloadSkipped) {
        List<String> notes=new ArrayList<>(warnings);
        if(mongoStatus.equals("FAILED")) notes.add("MongoDB mirror failed; SQL revision is safe. Rescan to retry the latest snapshot.");
        return new ScanResult(s.projectId(),s.revision(),changed,s.endpointCount(),s.createdAt(),aiStatus,mongoStatus,diff,
                notes,url(s.projectId(),s.revision()),swagger(s.projectId(),s.revision()),project.sourceType(),
                project.repository(),project.branch(),project.modulePath(),project.lastCommitSha(),s.commitSha(),downloadSkipped);
    }
    private static String url(String id,int revision) { return "/api/projects/"+id+"/versions/"+revision+"/openapi.json"; }
    private static String swagger(String id,int revision) {
        return "/viewer.html?project="+id+"&revision="+revision;
    }
    private String json(Object item) {
        try { return mapper.writeValueAsString(item); }
        catch(Exception e) { throw new IllegalStateException("Cannot serialize contract.",e); }
    }
    private Map<String,Object> readMap(String json) {
        try { return mapper.readValue(json,new TypeReference<Map<String,Object>>(){}); }
        catch(Exception e) { throw new IllegalStateException("Cannot read stored contract.",e); }
    }
    private static String digest(String input) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8))); }
        catch(Exception e) { throw new IllegalStateException(e); }
    }
    private static String value(String v,String fallback,int max,String label) {
        String normalized=v==null||v.isBlank()?fallback:v.strip();
        if(normalized.length()>max) throw new IllegalArgumentException(label+" is too long.");
        return normalized;
    }
    private static void validateServer(String url) {
        if(url.isBlank()) return;
        if(url.length()>1000) throw new IllegalArgumentException("Server URL is too long.");
        URI parsed;
        try { parsed=URI.create(url); }
        catch(IllegalArgumentException e) { throw new IllegalArgumentException("Invalid server URL."); }
        if((!"http".equals(parsed.getScheme()) && !"https".equals(parsed.getScheme())) || parsed.getHost()==null
                || parsed.getUserInfo()!=null || parsed.getFragment()!=null || parsed.getQuery()!=null)
            throw new IllegalArgumentException("Server URL must be a valid HTTP(S) base URL without credentials, query or fragment.");
    }
    public static String safeError(Exception e) {
        if(e instanceof NoSuchFileException) return "Directory not found. Check the absolute path on the machine running the builder.";
        if(e instanceof AccessDeniedException) return "Source directory cannot be accessed.";
        if(e instanceof IOException || e instanceof IllegalArgumentException || e instanceof NoSuchElementException) {
            String m=e.getMessage();
            return m==null?"Scan failed.":m.substring(0,Math.min(m.length(),1500));
        }
        return "Unexpected server error. Check application logs.";
    }
}
