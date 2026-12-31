package com.contractbuilder.service;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

/** One bounded background worker, session-scoped job history. Contracts/cache remain persistent in SQL. */
@Service
public class AiJobService {
    private static final Logger LOG=LoggerFactory.getLogger(AiJobService.class);
    public record Job(String id,String projectId,int sourceRevision,String state,Integer resultRevision,
                      String createdAt,String updatedAt,AiEnricher.Progress progress,List<String> warnings){}
    private static final class Entry {volatile Job view;Entry(Job view){this.view=view;}}
    private final Map<String,Entry> jobs=new ConcurrentHashMap<>();
    private final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(8),r->{
        Thread t=new Thread(r,"contract-ai-worker");t.setDaemon(true);return t;
    });
    private final ContractService contracts;
    private final AiEnricher ai;
    public AiJobService(ContractService contracts,AiEnricher ai){this.contracts=contracts;this.ai=ai;}
    public synchronized Job submit(String projectId,int revision){
        if(!ai.enabled())throw new IllegalArgumentException("AI is disabled. Set BUILDER_AI_ENABLED=true and restart.");
        contracts.getSnapshot(projectId,revision);
        if(contracts.latest(projectId).revision()!=revision)throw new IllegalArgumentException("Select the latest revision before requesting AI documentation.");
        for(Entry entry:jobs.values()){
            Job j=entry.view;if(j.projectId().equals(projectId)&&j.sourceRevision()==revision&&active(j))return j;
        }
        prune();
        String id=UUID.randomUUID().toString(),now=Instant.now().toString();
        Entry entry=new Entry(new Job(id,projectId,revision,"QUEUED",null,now,now,
                new AiEnricher.Progress("QUEUED",0,0,0,0,"Waiting for the AI worker…"),List.of()));
        jobs.put(id,entry);
        try{worker.execute(()->run(entry));}
        catch(RejectedExecutionException e){jobs.remove(id);throw new IllegalArgumentException("AI job queue is full (one active, eight waiting). Retry later.");}
        return entry.view;
    }
    public Job get(String id){
        Entry entry=jobs.get(id);if(entry==null)throw new NoSuchElementException("AI job not found (jobs are retained during this builder session).");
        return entry.view;
    }
    public List<Job> list(){
        return jobs.values().stream().map(e->e.view).sorted(Comparator.comparing(Job::createdAt).reversed()).limit(60).toList();
    }
    private void run(Entry entry){
        Job initial=entry.view;
        update(entry,"RUNNING",null,new AiEnricher.Progress("STARTING",0,0,0,0,"Preparing saved contract…"),List.of());
        try{
            var outcome=contracts.enrichSaved(initial.projectId(),initial.sourceRevision(),p->update(entry,"RUNNING",null,p,List.of()));
            update(entry,outcome.status(),outcome.revision(),entry.view.progress(),outcome.warnings());
        }catch(Exception e){
            LOG.warn("AI job failed safely: job={}, errorType={}",initial.id(),e.getClass().getSimpleName());
            update(entry,"FAILED",null,entry.view.progress(),List.of("AI job could not complete. Saved SQL contract retained. Check application logs for the error type."));
        }
    }
    private static void update(Entry e,String state,Integer revision,AiEnricher.Progress p,List<String> warnings){
        Job old=e.view;e.view=new Job(old.id(),old.projectId(),old.sourceRevision(),state,revision,old.createdAt(),Instant.now().toString(),p,List.copyOf(warnings));
    }
    private static boolean active(Job j){return "QUEUED".equals(j.state())||"RUNNING".equals(j.state());}
    private void prune(){
        var completed=jobs.values().stream().map(e->e.view).filter(j->!active(j)).sorted(Comparator.comparing(Job::createdAt).reversed()).toList();
        for(int i=40;i<completed.size();i++)jobs.remove(completed.get(i).id());
    }
    @PreDestroy public void stop(){worker.shutdownNow();}
}
