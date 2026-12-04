package io.github.iamheonil.reviewagent.eval;

import java.nio.file.Path;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;

@Configuration
@Profile("eval")
public class EvalConfig {

    @Bean
    @Primary
    LocalScmClient localScmClient(@Value("${eval.base-app:samples/demo-app}") String baseApp) {
        return new LocalScmClient(Path.of(baseApp));
    }
}
