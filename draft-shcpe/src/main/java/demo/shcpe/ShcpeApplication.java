package demo.shcpe;

import org.apache.dubbo.config.spring.context.annotation.EnableDubbo;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@EnableDubbo
@SpringBootApplication
public class ShcpeApplication {
    public static void main(String[] args) {
        SpringApplication.run(ShcpeApplication.class, args);
    }
}