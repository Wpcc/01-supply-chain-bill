package demo.business;

import com.alibaba.nacos.api.NacosFactory;
import com.alibaba.nacos.api.config.ConfigService;
import com.alibaba.nacos.api.config.listener.AbstractListener;
import com.alibaba.nacos.api.exception.NacosException;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.StringReader;
import java.io.IOException;
import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

@Component
class QueryPolicy {
    private static final Logger log = LoggerFactory.getLogger(QueryPolicy.class);
    private final Environment env;
    private ConfigService config;
    private volatile boolean enabled = true;

    QueryPolicy(Environment env) {
        this.env = env;
    }

    @PostConstruct
    synchronized void start() throws NacosException {
        if (!env.acceptsProfiles(Profiles.of("nacos"))) return;
        Properties client = new Properties();
        client.setProperty("serverAddr", env.getRequiredProperty("nacos.address"));
        client.setProperty("username", env.getRequiredProperty("dubbo.registry.username"));
        client.setProperty("password", env.getRequiredProperty("dubbo.registry.password"));
        config = NacosFactory.createConfigService(client);
        apply(config.getConfigAndSignListener("draft-business.properties", "DRAFT_DEMO", 5000,
            new AbstractListener() {
                @Override public void receiveConfigInfo(String content) {
                    apply(content);
                }
            }));
    }

    private synchronized void apply(String content) {
        Properties props = new Properties();
        try {
            if (content != null) props.load(new StringReader(content));
            String value = props.getProperty("ticket.query.enabled", "true").trim();
            if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) {
                log.warn("Ignoring invalid ticket.query.enabled");
                return;
            }
            enabled = Boolean.parseBoolean(value);
            log.info("ticket.query.enabled={}", enabled);
        } catch (IllegalArgumentException | IOException e) {
            log.warn("Ignoring malformed query policy");
        }
    }

    boolean enabled() { return enabled; }

    @PreDestroy
    void stop() throws NacosException {
        if (config != null) config.shutDown();
    }
}
