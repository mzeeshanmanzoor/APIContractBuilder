package com.contractbuilder.core;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.Flow;

/** Bounded HTTP client. Credentials are sent only to api.github.com, never to archive redirects. */
public final class GitHubTransport {
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final String token,apiVersion;
    public record Reply(int status,String location,boolean rateLimited,byte[] bytes) {}
    public GitHubTransport(String token,String apiVersion) {
        this.token=token==null?"":token.strip();
        this.apiVersion=apiVersion;
        if(!this.token.isEmpty()&&!this.token.matches("[A-Za-z0-9_\\-]{10,500}"))
            throw new IllegalArgumentException("Configured GitHub token has an invalid format. Set BUILDER_GITHUB_TOKEN securely.");
        if(apiVersion==null||!apiVersion.matches("\\d{4}-\\d{2}-\\d{2}")) throw new IllegalArgumentException("Invalid GitHub API version configuration.");
    }
    public boolean tokenConfigured(){return !token.isEmpty();}

    public Reply api(URI uri) throws IOException {
        if(!"https".equals(uri.getScheme())||!"api.github.com".equals(uri.getHost())||uri.getUserInfo()!=null||
                uri.getPort()!=-1||uri.getFragment()!=null||uri.getPath()==null||!uri.getPath().startsWith("/repos/"))
            throw new IllegalArgumentException("Unexpected GitHub API URL.");
        HttpRequest.Builder request=HttpRequest.newBuilder(uri).GET()
                .header("User-Agent","Local-API-Contract-Builder/0.7.1")
                .header("Accept","application/vnd.github+json").header("X-GitHub-Api-Version",apiVersion);
        if(tokenConfigured()) request.header("Authorization","Bearer "+token);
        return send(request,1_500_000,25);
    }

    public byte[] archive(URI apiUri) throws IOException {
        Reply reply=api(apiUri);
        if(reply.status()!=302) throw statusError(reply,"request repository archive");
        URI redirect=GitHubCoordinates.checkedArchiveRedirect(reply.location());
        // Do not pass the PAT or other API headers to the archive service.
        Reply bytes=send(HttpRequest.newBuilder(redirect).GET().header("User-Agent","Local-API-Contract-Builder/0.7.1")
                .header("Accept","application/zip"),40_000_000,90);
        if(bytes.status()!=200) throw statusError(bytes,"download pinned repository archive");
        return bytes.bytes();
    }

    public static IOException statusError(Reply reply,String action) {
        String message=switch(reply.status()) {
            case 401 -> "GitHub authentication failed. Check the configured read-only credential.";
            case 403,429 -> reply.rateLimited()||reply.status()==429?"GitHub rate limit reached; wait and retry or configure an approved token.":"GitHub denied access; check repository permissions, organization approval and SSO.";
            case 404 -> "GitHub repository, branch or commit was not found or is not accessible to this credential.";
            case 301,302,307,308 -> "Unexpected GitHub redirect; verify the canonical repository name and try again.";
            case 409 -> "GitHub repository is empty or the requested ref is unavailable.";
            default -> "GitHub could not "+action+" (HTTP "+reply.status()+").";
        };
        return new IOException(message);
    }

    private Reply send(HttpRequest.Builder builder,int maxBytes,int seconds) throws IOException {
        CompletableFuture<HttpResponse<byte[]>> future=null;
        try {
            var request=builder.timeout(Duration.ofSeconds(seconds)).build();
            future=http.sendAsync(request,info->new LimitedBody(maxBytes,info.headers().firstValueAsLong("Content-Length").orElse(-1)));
            HttpResponse<byte[]> response=future.get(seconds,TimeUnit.SECONDS);
            boolean limited=response.headers().firstValue("X-RateLimit-Remaining").map("0"::equals).orElse(false)
                    ||response.headers().firstValue("Retry-After").isPresent();
            return new Reply(response.statusCode(),response.headers().firstValue("Location").orElse(null),limited,response.body());
        } catch(TimeoutException e) {
            if(future!=null) future.cancel(true);
            throw new IOException("GitHub request timed out. Check network access and retry.");
        } catch(InterruptedException e) {
            if(future!=null) future.cancel(true);
            Thread.currentThread().interrupt();throw new IOException("GitHub request was interrupted.");
        } catch(ExecutionException e) {
            Throwable cause=e;
            while(cause!=null) {
                if(cause instanceof LimitExceeded) throw new IOException("GitHub response/archive exceeds configured safety limit (40 MB compressed archive).");
                cause=cause.getCause();
            }
            // Do not log exceptions that can include a signed redirect URL.
            throw new IOException("GitHub connection failed. Check internet/proxy/TLS settings and GitHub availability.");
        } catch(RuntimeException e) {
            throw new IOException("GitHub request could not be completed.");
        }
    }
    private static final class LimitExceeded extends IOException {}
    /** Enforces a streaming cap before allocating a large untrusted response. */
    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> body=new CompletableFuture<>();
        private final ByteArrayOutputStream out=new ByteArrayOutputStream();
        private final long max,advertised;
        private Flow.Subscription subscription;
        LimitedBody(long max,long advertised){this.max=max;this.advertised=advertised;}
        public CompletionStage<byte[]> getBody(){return body;}
        public void onSubscribe(Flow.Subscription subscription){
            this.subscription=subscription;
            if(advertised>max){subscription.cancel();body.completeExceptionally(new LimitExceeded());}
            else subscription.request(1);
        }
        public void onNext(List<ByteBuffer> items){
            if(body.isDone())return;
            try {
                for(ByteBuffer part:items) {
                    if((long)out.size()+part.remaining()>max){subscription.cancel();body.completeExceptionally(new LimitExceeded());return;}
                    byte[] chunk=new byte[part.remaining()];part.get(chunk);out.write(chunk);
                }
                subscription.request(1);
            }catch(RuntimeException|IOException e){subscription.cancel();body.completeExceptionally(e);}
        }
        public void onError(Throwable error){body.completeExceptionally(error);}
        public void onComplete(){if(!body.isDone())body.complete(out.toByteArray());}
    }
}
