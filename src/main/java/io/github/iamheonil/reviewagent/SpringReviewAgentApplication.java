package io.github.iamheonil.reviewagent;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class SpringReviewAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(SpringReviewAgentApplication.class, args);
    }
}
