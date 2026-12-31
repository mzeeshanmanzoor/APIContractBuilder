package com.contractbuilder.service;

import com.contractbuilder.core.GitHubCoordinates;
import com.contractbuilder.core.GitHubTransport;
import com.contractbuilder.core.RepositoryArchive;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.util.*;

/** Read-only GitHub.com source adapter. PATs are configuration, not request or persistence fields. */
@Service
public class GitHubSource {
    private final ObjectMapper mapper;
    private final GitHubTransport transport;
    private final boolean enabled;
    private final Set<String> allowedRepositories;
    public record RepositoryInfo(String repository,String defaultBranch,List<String> branches,
                                 boolean moreBranchesMayExist,boolean privateRepository) {}
    public record Resolved(GitHubCoordinates coordinates,String commitSha) {
        public Resolved {
            Objects.requireNonNull(coordinates);
            if(coordinates.branch().isEmpty())throw new IllegalArgumentException("GitHub branch is required.");
            commitSha=GitHubCoordinates.requireSha(commitSha);
        }
    }

    @Autowired
    public GitHubSource(ObjectMapper mapper,@Value("$"+"{builder.github.enabled:true}") boolean enabled,
                        @Value("$"+"{builder.github.token:}") String token,
                        @Value("$"+"{builder.github.api-version:2026-03-10}") String apiVersion,
                        @Value("$"+"{builder.github.allowed-repositories:}") String allowedRepositories) {
        this(mapper,enabled,new GitHubTransport(enabled?token:"",apiVersion),allowedRepositories);
    }

    // Package-private constructor permits deterministic transport mocks without any network calls.
    GitHubSource(ObjectMapper mapper,boolean enabled,GitHubTransport transport,String allowedRepositories) {
        this.mapper=mapper;this.enabled=enabled;this.transport=transport;
        Set<String> repositories=new HashSet<>();
        if(!allowedRepositories.isBlank()) for(String item:allowedRepositories.split(","))
            if(!item.isBlank())repositories.add(GitHubCoordinates.normalizeRepository(item));
        this.allowedRepositories=Set.copyOf(repositories);
    }
    public boolean enabled(){return enabled;}
    public boolean tokenConfigured(){return enabled&&transport.tokenConfigured();}

    /** Explicit user-requested branch picker. First 100 choices plus manual branch entry in the UI. */
    public RepositoryInfo repositoryInfo(String repository) throws IOException {
        GitHubCoordinates coordinates=checked(repository,"","");
        JsonNode metadata=json(coordinates.repositoryApi(),"read repository metadata");
        String primary=requiredDefaultBranch(metadata);
        JsonNode branches=json(coordinates.branchesApi(),"list branches");
        if(!branches.isArray())throw new IOException("GitHub returned an unexpected branch listing.");
        Set<String> names=new LinkedHashSet<>();
        names.add(primary);
        int seen=0;
        for(JsonNode branch:branches) {
            if(++seen>100)break;
            String name=GitHubCoordinates.normalizeBranch(branch.path("name").asText(""));
            if(!name.isEmpty())names.add(name);
        }
        return new RepositoryInfo(coordinates.repository(),primary,List.copyOf(names),branches.size()>=100,metadata.path("private").asBoolean(false));
    }

    /** Resolve branch before downloading. A later branch update cannot change the pinned archive SHA. */
    public Resolved resolve(String repository,String branch,String modulePath) throws IOException {
        GitHubCoordinates coordinates=checked(repository,branch,modulePath);
        if(coordinates.branch().isEmpty()) {
            String primary=requiredDefaultBranch(json(coordinates.repositoryApi(),"read default branch"));
            coordinates=new GitHubCoordinates(coordinates.repository(),primary,coordinates.modulePath());
        }
        JsonNode response=json(coordinates.branchApi(),"resolve branch commit");
        String sha=response.path("commit").path("sha").asText("");
        return new Resolved(coordinates,sha);
    }

    public RepositoryArchive fetch(Resolved ref) throws IOException {
        GitHubCoordinates coordinates=checked(ref.coordinates().repository(),ref.coordinates().branch(),ref.coordinates().modulePath());
        byte[] bytes=transport.archive(coordinates.archiveApi(ref.commitSha()));
        return RepositoryArchive.open(bytes,coordinates.modulePath());
    }

    private GitHubCoordinates checked(String repository,String branch,String modulePath) {
        if(!enabled)throw new IllegalArgumentException("GitHub repository scanning is disabled in configuration.");
        GitHubCoordinates coordinates=new GitHubCoordinates(repository,branch,modulePath);
        if(!allowedRepositories.isEmpty()&&!allowedRepositories.contains(coordinates.repository()))
            throw new IllegalArgumentException("GitHub repository is outside the configured repository allowlist.");
        return coordinates;
    }
    private String requiredDefaultBranch(JsonNode metadata) throws IOException {
        String branch=GitHubCoordinates.normalizeBranch(metadata.path("default_branch").asText(""));
        if(branch.isEmpty())throw new IOException("GitHub did not return a default branch. The repository may be empty.");
        return branch;
    }
    private JsonNode json(URI uri,String operation) throws IOException {
        GitHubTransport.Reply reply=transport.api(uri);
        if(reply.status()!=200)throw GitHubTransport.statusError(reply,operation);
        try {
            JsonNode result=mapper.readTree(reply.bytes());
            if(result==null||result.isNull())throw new IOException("Empty response");
            return result;
        }catch(IOException|RuntimeException e){throw new IOException("GitHub returned an invalid metadata response.");}
    }
}
