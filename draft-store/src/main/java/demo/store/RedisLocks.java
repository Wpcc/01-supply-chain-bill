package demo.store;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.context.annotation.*;
import org.springframework.beans.factory.annotation.Value;

@Configuration
@Profile("redis")
class RedisLocks {
    @Bean(destroyMethod="shutdown")
    RedissonClient redisson(@Value("${REDIS_HOST:127.0.0.1}") String host,
                            @Value("${REDIS_PORT:6379}") int port,
                            @Value("${REDIS_DATABASE:0}") int database,
                            @Value("${REDIS_PASSWORD:}") String password) {
        Config config = new Config();
        config.setThreads(2).setNettyThreads(4);
        var server = config.useSingleServer().setAddress("redis://" + host + ":" + port)
                .setDatabase(database)
                .setConnectionMinimumIdleSize(1).setConnectionPoolSize(8)
                .setRetryAttempts(0).setTimeout(500).setConnectTimeout(700);
        if (!password.isBlank()) server.setPassword(password);
        return Redisson.create(config);
    }
}