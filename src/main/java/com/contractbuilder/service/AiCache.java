package com.contractbuilder.service;

import com.fasterxml.jackson.databind.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.time.Duration;
import java.util.Optional;

/** Best-effort SQL cache. Accepted AI draft entries are always revalidated on reuse. */
@Repository
public class AiCache {
    private static final Logger LOG=LoggerFactory.getLogger(AiCache.class);
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final boolean enabled;
    private final int maxEntries;
    private final long ttlMillis;
    public AiCache(JdbcTemplate jdbc,ObjectMapper mapper,
                   @Value("$"+"{builder.ai.cache-enabled:true}") boolean enabled,
                   @Value("$"+"{builder.ai.cache-max-entries:5000}") int maxEntries,
                   @Value("$"+"{builder.ai.cache-ttl-days:30}") int ttlDays){
        this.jdbc=jdbc;this.mapper=mapper;this.enabled=enabled;
        this.maxEntries=Math.max(100,Math.min(50_000,maxEntries));
        this.ttlMillis=Duration.ofDays(Math.max(1,Math.min(365,ttlDays))).toMillis();
    }
    public boolean enabled(){return enabled;}
    public Optional<JsonNode> get(String hash){
        if(!enabled)return Optional.empty();
        try{
            String raw=jdbc.query("SELECT draft_json FROM cb_ai_cache WHERE cache_key=? AND stored_at>=?",
                    (r,n)->r.getString(1),hash,System.currentTimeMillis()-ttlMillis).stream().findFirst().orElse(null);
            return raw==null?Optional.empty():Optional.ofNullable(mapper.readTree(raw));
        }catch(Exception e){LOG.warn("AI draft cache could not be read; model or deterministic fallback will be used.");return Optional.empty();}
    }
    public synchronized void put(String hash,JsonNode value){
        if(!enabled)return;
        try{
            String raw=mapper.writeValueAsString(value);
            if(raw.length()>32_000)return;
            long now=System.currentTimeMillis();
            if(jdbc.update("UPDATE cb_ai_cache SET stored_at=?,draft_json=? WHERE cache_key=?",now,raw,hash)==0)
                jdbc.update("INSERT INTO cb_ai_cache(cache_key,stored_at,draft_json) VALUES(?,?,?)",hash,now,raw);
            jdbc.update("DELETE FROM cb_ai_cache WHERE stored_at<?",now-ttlMillis);
            Integer count=jdbc.queryForObject("SELECT COUNT(*) FROM cb_ai_cache",Integer.class);
            if(count!=null&&count>maxEntries)
                jdbc.update("DELETE FROM cb_ai_cache WHERE cache_key IN (SELECT cache_key FROM cb_ai_cache ORDER BY stored_at,cache_key LIMIT ?)",count-maxEntries);
        }catch(Exception e){LOG.warn("AI draft cache could not be written; the generated contract is unaffected.");}
    }
}
