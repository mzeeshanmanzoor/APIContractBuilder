package com.contractbuilder.service;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import static org.junit.jupiter.api.Assertions.*;

class SchemaMigrationTest {
    @Test void existingLocalProjectsSurviveIdempotentUpgrade() {
        var ds=new DriverManagerDataSource("jdbc:h2:mem:migration-"+java.util.UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");
        var jdbc=new JdbcTemplate(ds);
        jdbc.execute("""
                CREATE TABLE cb_project (
                project_id VARCHAR(64) PRIMARY KEY,source_path TEXT NOT NULL,title VARCHAR(250) NOT NULL,
                api_version VARCHAR(100) NOT NULL,server_url VARCHAR(1000) NOT NULL,watch_enabled BOOLEAN NOT NULL DEFAULT FALSE,
                last_scanned_at VARCHAR(50),last_error TEXT)
                """);
        jdbc.execute("""
                CREATE TABLE cb_snapshot (
                project_id VARCHAR(64) NOT NULL,revision INTEGER NOT NULL,structural_hash VARCHAR(64) NOT NULL,
                created_at VARCHAR(50) NOT NULL,endpoint_count INTEGER NOT NULL,openapi_json TEXT NOT NULL,
                baseline_json TEXT NOT NULL,diff_json TEXT NOT NULL,warnings_json TEXT NOT NULL,ai_status VARCHAR(100) NOT NULL,
                PRIMARY KEY(project_id,revision),FOREIGN KEY(project_id) REFERENCES cb_project(project_id))
                """);
        jdbc.update("INSERT INTO cb_project(project_id,source_path,title,api_version,server_url) VALUES(?,?,?,?,?)","old","C:/Projects/old","Old","1","");
        jdbc.update("INSERT INTO cb_snapshot(project_id,revision,structural_hash,created_at,endpoint_count,openapi_json,baseline_json,diff_json,warnings_json,ai_status) VALUES(?,?,?,?,?,?,?,?,?,?)",
                "old",1,"hash","2025-01-01T00:00:00Z",1,"{}","{}","{}","[]","NOT_REQUESTED");
        var migrate=new ResourceDatabasePopulator(new ClassPathResource("schema.sql"));
        migrate.execute(ds);migrate.execute(ds);
        var store=new ContractStore(jdbc);
        assertEquals("LOCAL",store.project("old").orElseThrow().sourceType());
        assertEquals("C:/Projects/old",store.project("old").orElseThrow().path());
        assertEquals("LOCAL",store.latest("old").orElseThrow().sourceType());
        assertEquals(1,store.history("old").size());
        assertNull(store.latest("old").orElseThrow().commitSha());
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
        var cache=new AiCache(jdbc,mapper,true,100,30);
        var data=mapper.createObjectNode().put("operationId","op").put("summary","draft");
        cache.put("cache-key",data);
        assertEquals("draft",cache.get("cache-key").orElseThrow().path("summary").asText());
        cache.put("cache-key",mapper.createObjectNode().put("summary","new draft"));
        assertEquals("new draft",cache.get("cache-key").orElseThrow().path("summary").asText());
        jdbc.update("UPDATE cb_ai_cache SET stored_at=0 WHERE cache_key=?","cache-key");
        assertTrue(cache.get("cache-key").isEmpty());
    }
}
