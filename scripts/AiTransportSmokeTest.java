import com.contractbuilder.core.*;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

public class AiTransportSmokeTest {
    public static void main(String[] args)throws Exception {
        String fence=String.valueOf((char)96).repeat(3),json="{\"operations\":[]}";
        check(AiResponseText.normalize("  "+json+" ").equals(json),"plain JSON normalized");
        check(AiResponseText.normalize(fence+"json\r\n"+json+"\r\n"+fence).equals(json),"complete markdown fence removed");
        check(AiResponseText.normalize(fence+"JSON\n"+json+"\n"+fence).equals(json),"case insensitive JSON fence");
        check(AiResponseText.normalize("Explanation "+fence+"json\n"+json+"\n"+fence).startsWith("Explanation"),"prose not stripped");
        check(AiResponseText.normalize(fence+"json\n"+json).startsWith(fence),"incomplete fence not stripped");
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var executor=Executors.newCachedThreadPool();server.setExecutor(executor);
        server.createContext("/ok",x->{
            byte[] payload=x.getRequestBody().readAllBytes();
            if(!new String(payload,StandardCharsets.UTF_8).equals(json)||!"Bearer test-secret".equals(x.getRequestHeaders().getFirst("Authorization"))) {
                x.sendResponseHeaders(400,-1);x.close();return;
            }
            byte[] data=json.getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(200,data.length);
            try(var out=x.getResponseBody()){out.write(data);}
        });
        server.createContext("/slow",x->{try{x.sendResponseHeaders(200,0);x.getResponseBody().write('a');x.getResponseBody().flush();Thread.sleep(1600);x.getResponseBody().write('b');}
            catch(IOException ignored){}catch(InterruptedException e){Thread.currentThread().interrupt();}finally{x.close();}});
        server.createContext("/big",x->{byte[] data=new byte[8192];x.sendResponseHeaders(200,0);try(var out=x.getResponseBody()){out.write(data);}catch(IOException ignored){}});
        server.createContext("/redirect",x->{x.getResponseHeaders().set("Location","/ok");x.sendResponseHeaders(302,-1);x.close();});
        server.start();
        try {
            String base="http://127.0.0.1:"+server.getAddress().getPort();
            var t=new AiHttpTransport();
            var response=t.post(URI.create(base+"/ok"),"test-secret",json,3000,1024);
            check(response.status()==200&&new String(response.body(),StandardCharsets.UTF_8).equals(json),"success transport");
            check(t.post(URI.create(base+"/redirect"),"",json,3000,1024).status()==302,"no redirects");
            reject(()->t.post(URI.create(base+"/big"),"",json,3000,1024),"RESPONSE_LIMIT");
            reject(()->t.post(URI.create(base+"/slow"),"",json,500,1024),"TIMEOUT");
            System.out.println("PASS: AI fenced JSON normalization, safe HTTP request, no redirect, streamed response cap and complete-body timeout.");
        }finally{server.stop(0);executor.shutdownNow();}
    }
    interface Call {void run()throws Exception;}
    static void reject(Call call,String code)throws Exception{
        try{call.run();throw new AssertionError("Expected "+code);}catch(AiHttpTransport.Failure e){check(e.code().equals(code),"Expected "+code+", got "+e.code());}
    }
    static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
}
