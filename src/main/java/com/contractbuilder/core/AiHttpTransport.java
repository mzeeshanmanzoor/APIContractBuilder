package com.contractbuilder.core;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.Flow;

/** Dependency-free bounded HTTP transport. The deadline covers headers AND the complete body. */
public final class AiHttpTransport {
    public record Reply(int status,byte[] body){}
    public static final class Failure extends IOException {
        private final String code;
        public Failure(String code){super(code);this.code=code;}
        public String code(){return code;}
    }
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    public Reply post(URI endpoint,String key,String json,long timeoutMillis,int maxBytes)throws Failure {
        CompletableFuture<HttpResponse<byte[]>> pending=null;
        try {
            if(timeoutMillis<=0)throw new Failure("TIMEOUT");
            HttpRequest.Builder b=HttpRequest.newBuilder(endpoint).timeout(Duration.ofMillis(timeoutMillis))
                    .header("Content-Type","application/json").header("Accept","application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json));
            if(key!=null&&!key.isBlank())b.header("Authorization","Bearer "+key);
            pending=client.sendAsync(b.build(),info->new BoundedBody(maxBytes,info.headers().firstValueAsLong("Content-Length").orElse(-1)));
            HttpResponse<byte[]> response=pending.get(timeoutMillis,TimeUnit.MILLISECONDS);
            return new Reply(response.statusCode(),response.body());
        }catch(TimeoutException e){throw new Failure("TIMEOUT");}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw new Failure("INTERRUPTED");}
        catch(ExecutionException e){
            for(Throwable cause=e;cause!=null;cause=cause.getCause()){
                if(cause instanceof HttpTimeoutException)throw new Failure("TIMEOUT");
                if(cause instanceof BodyLimit)throw new Failure("RESPONSE_LIMIT");
            }
            throw new Failure("CONNECTION");
        }catch(IllegalArgumentException e){throw new Failure("CONFIGURATION");}
        finally{if(pending!=null&&!pending.isDone())pending.cancel(true);}
    }
    private static final class BodyLimit extends IOException{}
    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> body=new CompletableFuture<>();
        private final ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        private final long max,advertised;
        private Flow.Subscription subscription;
        BoundedBody(long max,long advertised){this.max=max;this.advertised=advertised;}
        public CompletionStage<byte[]> getBody(){return body;}
        public void onSubscribe(Flow.Subscription s){
            subscription=s;if(advertised>max){s.cancel();body.completeExceptionally(new BodyLimit());}else s.request(1);
        }
        public void onNext(List<ByteBuffer> buffers){
            if(body.isDone())return;
            for(ByteBuffer b:buffers){
                if((long)bytes.size()+b.remaining()>max){subscription.cancel();body.completeExceptionally(new BodyLimit());return;}
                byte[] chunk=new byte[b.remaining()];b.get(chunk);bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }
        public void onError(Throwable t){body.completeExceptionally(t);}
        public void onComplete(){if(!body.isDone())body.complete(bytes.toByteArray());}
    }
}
