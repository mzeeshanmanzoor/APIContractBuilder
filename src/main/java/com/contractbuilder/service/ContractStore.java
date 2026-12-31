package com.contractbuilder.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public class ContractStore {
    private final JdbcTemplate jdbc;
    public ContractStore(JdbcTemplate jdbc) { this.jdbc=jdbc; }

    public record Project(String id,String path,String title,String apiVersion,String serverUrl,boolean watch,
                          String lastScannedAt,String lastError,String sourceType,String repository,String branch,
                          String modulePath,String lastCommitSha,String lastAttemptedAt,String lastEngine) {}
    public record Snapshot(String projectId,int revision,String hash,String createdAt,int endpointCount,
                           String openApiJson,String baselineJson,String diffJson,String warningsJson,String aiStatus,
                           String sourceType,String repository,String branch,String modulePath,String commitSha) {}
    public record Revision(int revision,String hash,String createdAt,int endpointCount,String aiStatus,
                           String sourceType,String commitSha) {}

    private static final RowMapper<Project> PROJECT = (r,n)->new Project(
            r.getString("project_id"),r.getString("source_path"),r.getString("title"),r.getString("api_version"),
            r.getString("server_url"),r.getBoolean("watch_enabled"),r.getString("last_scanned_at"),r.getString("last_error"),
            r.getString("source_kind"),r.getString("repository"),r.getString("git_branch"),r.getString("module_path"),
            r.getString("last_commit_sha"),r.getString("last_attempted_at"),r.getString("last_engine"));
    private static final RowMapper<Snapshot> SNAPSHOT = (r,n)->new Snapshot(
            r.getString("project_id"),r.getInt("revision"),r.getString("structural_hash"),r.getString("created_at"),
            r.getInt("endpoint_count"),r.getString("openapi_json"),r.getString("baseline_json"),r.getString("diff_json"),
            r.getString("warnings_json"),r.getString("ai_status"),r.getString("source_kind"),r.getString("repository"),
            r.getString("git_branch"),r.getString("module_path"),r.getString("commit_sha"));

    public List<Project> projects() {
        return jdbc.query("SELECT * FROM cb_project ORDER BY title, project_id",PROJECT);
    }
    public List<Project> watched() {
        return jdbc.query("SELECT * FROM cb_project WHERE watch_enabled = TRUE ORDER BY project_id",PROJECT);
    }
    public Optional<Project> project(String id) {
        return jdbc.query("SELECT * FROM cb_project WHERE project_id=?",PROJECT,id).stream().findFirst();
    }
    public void saveProject(Project p) {
        if(jdbc.update("""
                UPDATE cb_project SET source_path=?,title=?,api_version=?,server_url=?,watch_enabled=?,last_scanned_at=?,last_error=?,
                  source_kind=?,repository=?,git_branch=?,module_path=?,last_commit_sha=?,last_attempted_at=?,last_engine=?
                  WHERE project_id=?
                """,p.path,p.title,p.apiVersion,p.serverUrl,p.watch,p.lastScannedAt,p.lastError,p.sourceType,
                p.repository,p.branch,p.modulePath,p.lastCommitSha,p.lastAttemptedAt,p.lastEngine,p.id)==0) {
            jdbc.update("""
                    INSERT INTO cb_project(project_id,source_path,title,api_version,server_url,watch_enabled,last_scanned_at,last_error,
                      source_kind,repository,git_branch,module_path,last_commit_sha,last_attempted_at,last_engine)
                    VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """,p.id,p.path,p.title,p.apiVersion,p.serverUrl,p.watch,p.lastScannedAt,p.lastError,p.sourceType,
                    p.repository,p.branch,p.modulePath,p.lastCommitSha,p.lastAttemptedAt,p.lastEngine);
        }
    }
    public void setWatch(String id,boolean enabled) {
        jdbc.update("UPDATE cb_project SET watch_enabled=? WHERE project_id=?",enabled,id);
    }
    public void failure(String id,String message) {
        jdbc.update("UPDATE cb_project SET last_error=?,last_attempted_at=? WHERE project_id=?",message,Instant.now().toString(),id);
    }
    public Optional<Snapshot> latest(String id) {
        return jdbc.query("""
                SELECT * FROM cb_snapshot WHERE project_id=? ORDER BY revision DESC LIMIT 1
                """,SNAPSHOT,id).stream().findFirst();
    }
    public Optional<Snapshot> snapshot(String id,int revision) {
        return jdbc.query("SELECT * FROM cb_snapshot WHERE project_id=? AND revision=?",SNAPSHOT,id,revision).stream().findFirst();
    }
    public List<Revision> history(String id) {
        return jdbc.query("""
                SELECT revision,structural_hash,created_at,endpoint_count,ai_status,source_kind,commit_sha
                FROM cb_snapshot WHERE project_id=? ORDER BY revision DESC
                """,(r,n)->new Revision(r.getInt("revision"),r.getString("structural_hash"),
                r.getString("created_at"),r.getInt("endpoint_count"),r.getString("ai_status"),
                r.getString("source_kind"),r.getString("commit_sha")),id);
    }
    public void insert(Snapshot s) {
        jdbc.update("""
                INSERT INTO cb_snapshot(project_id,revision,structural_hash,created_at,endpoint_count,
                  openapi_json,baseline_json,diff_json,warnings_json,ai_status,source_kind,repository,git_branch,module_path,commit_sha)
                  VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,s.projectId,s.revision,s.hash,s.createdAt,s.endpointCount,s.openApiJson,s.baselineJson,
                s.diffJson,s.warningsJson,s.aiStatus,s.sourceType,s.repository,s.branch,s.modulePath,s.commitSha);
    }
}
