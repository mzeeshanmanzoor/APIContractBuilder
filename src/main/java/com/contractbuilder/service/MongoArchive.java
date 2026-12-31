package com.contractbuilder.service;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.model.ReplaceOptions;
import jakarta.annotation.PreDestroy;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

import static com.mongodb.client.model.Filters.eq;

/** Optional SQL-to-Mongo snapshot mirror. SQL remains authoritative. */
@Service
public class MongoArchive {
    private final MongoClient client;
    private final String database;
    public MongoArchive(@Value("${builder.mongo.enabled}") boolean enabled,
                        @Value("${builder.mongo.uri}") String uri,
                        @Value("${builder.mongo.database}") String database) {
        this.database=database;
        client=enabled?MongoClients.create(MongoClientSettings.builder()
                .applyConnectionString(new ConnectionString(uri))
                .applyToClusterSettings(b->b.serverSelectionTimeout(3, TimeUnit.SECONDS))
                .applyToSocketSettings(b->b.connectTimeout(3,TimeUnit.SECONDS).readTimeout(5,TimeUnit.SECONDS))
                .build()):null;
    }
    public boolean enabled() { return client!=null; }
    public String mirror(ContractStore.Snapshot snapshot) {
        if(client==null) return "DISABLED";
        String id=snapshot.projectId()+":"+snapshot.revision();
        try {
            Document doc=new Document("_id",id)
                    .append("projectId",snapshot.projectId()).append("revision",snapshot.revision())
                    .append("structuralHash",snapshot.hash()).append("createdAt",snapshot.createdAt())
                     .append("endpointCount",snapshot.endpointCount()).append("aiStatus",snapshot.aiStatus())
                    .append("sourceType",snapshot.sourceType()).append("repository",snapshot.repository())
                    .append("branch",snapshot.branch()).append("modulePath",snapshot.modulePath())
                    .append("commitSha",snapshot.commitSha())
                    .append("openApiJson",snapshot.openApiJson()).append("diffJson",snapshot.diffJson())
                    .append("warningsJson",snapshot.warningsJson());
            client.getDatabase(database).getCollection("contract_snapshots")
                    .replaceOne(eq("_id",id),doc,new ReplaceOptions().upsert(true));
            return "MIRRORED";
        } catch (Exception e) { return "FAILED"; }
    }
    @PreDestroy public void close() { if(client!=null) client.close(); }
}
