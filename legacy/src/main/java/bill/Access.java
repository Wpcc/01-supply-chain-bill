package bill;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
class Access extends OncePerRequestFilter {
    static final Logger LOG=LoggerFactory.getLogger(Access.class);
    private final Map<String,String> accounts=new HashMap<>();

    Access(@Value("${demo.accounts}") String config) {
        for(String entry:config.split(",")){
            String[] pair=entry.split(":",2);
            if(pair.length!=2 || !pair[0].matches("[A-Z0-9]{1,32}-(maker|reviewer|gateway)")
                    || pair[1].isBlank() || accounts.containsValue(pair[1]) || accounts.put(pair[0],pair[1])!=null)
                throw new IllegalArgumentException("Invalid account configuration");
        }
    }

    @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
            throws ServletException,IOException {
        String id=UUID.randomUUID().toString();
        MDC.put("rid",id);
        res.setHeader("X-Request-Id",id);
        res.setHeader("Cache-Control","no-store");
        long start=System.nanoTime();
        try {
            if(req.getServletPath().startsWith("/api/")){
                byte[] key=req.getHeader("Authorization")==null ? new byte[0] :
                        req.getHeader("Authorization").getBytes(StandardCharsets.UTF_8);
                String actor=null;
                for(var account:accounts.entrySet()){
                    if(MessageDigest.isEqual(key,("Bearer "+account.getValue()).getBytes(StandardCharsets.UTF_8)))
                        actor=account.getKey();
                }
                if(actor==null){res.setStatus(401);return;}
                MDC.put("actor",actor);
                MDC.put("tenant",actor.split("-")[0]);
            }
            chain.doFilter(req,res);
        } catch(Exception ex){
            LOG.error("request failed",ex);
            throw ex;
        } finally {
            LOG.info("{} status={} ms={}",req.getMethod(),res.getStatus(),(System.nanoTime()-start)/1000000);
            MDC.clear();
        }
    }
}