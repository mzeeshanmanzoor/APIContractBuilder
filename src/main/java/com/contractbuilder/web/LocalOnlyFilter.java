package com.contractbuilder.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import java.util.Set;

/** Local development only: reject unexpected Host/origin values (including DNS rebinding). */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE+10)
public class LocalOnlyFilter extends OncePerRequestFilter {
    private static final Set<String> LOCAL=Set.of("localhost","127.0.0.1","[::1]","::1");
    @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
            throws ServletException,IOException {
        try {
            String remote=req.getRemoteAddr();
            if(remote==null||!(remote.matches("127\\.[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}")||
                    Set.of("::1","0:0:0:0:0:0:0:1","::ffff:127.0.0.1").contains(remote))){
                res.sendError(403,"Loopback access only"); return;
            }
            String host=req.getHeader("Host");
            if(host==null || !LOCAL.contains(URI.create("http://"+host).getHost().toLowerCase(Locale.ROOT))) {
                res.sendError(403,"Local access only"); return;
            }
            String origin=req.getHeader("Origin");
            if(origin!=null) {
                URI uri=URI.create(origin);
                if(!LOCAL.contains(uri.getHost()==null?"":uri.getHost().toLowerCase(Locale.ROOT))
                        || !"http".equals(uri.getScheme())
                        || !origin.equals("http://"+host)) {
                    res.sendError(403,"Cross-origin access is not permitted"); return;
                }
            }
        } catch(RuntimeException e) { res.sendError(403,"Invalid host/origin"); return; }
        res.setHeader("X-Content-Type-Options","nosniff");
        res.setHeader("Referrer-Policy","no-referrer");
        chain.doFilter(req,res);
    }
}
