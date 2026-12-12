package io.github.iamheonil.reviewagent.web;

import java.security.SecureRandom;
import java.util.HexFormat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;

/**
 * 화면과 화면용 API 는 로그인한 관리자만. 웹훅은 GitHub 이 부르므로 로그인 대신 서명(HMAC)으로 확인한다.
 */
@ConditionalOnWebApplication
@Configuration
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/webhooks/**", "/slack/commands", "/internal/tools/**", "/actuator/health").permitAll()
                        .requestMatchers("/api/auth/login", "/api/auth/me").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().permitAll())   // React 정적 파일. 데이터는 전부 /api 뒤에 있다
                // React 가 XSRF-TOKEN 쿠키를 읽어 X-XSRF-TOKEN 헤더로 돌려준다.
                // 웹훅은 서명으로, 도구 API(LangGraph 워커용)는 X-Agent-Token 으로 확인하므로 제외
                .csrf(csrf -> csrf.spa().ignoringRequestMatchers("/webhooks/**", "/slack/commands", "/internal/tools/**"))
                .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .securityContext(c -> c.securityContextRepository(securityContextRepository()))
                // 화면은 같은 서버의 정적 파일만 쓴다. 그래프 라이브러리가 style 속성을 써서 style 만 inline 허용
                .headers(h -> h
                        .contentSecurityPolicy(csp -> csp.policyDirectives(
                                "default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; "
                                        + "connect-src 'self'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'"))
                        .referrerPolicy(r -> r.policy(
                                org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy.SAME_ORIGIN)))
                .formLogin(f -> f.disable())
                .httpBasic(b -> b.disable())
                .logout(l -> l.logoutUrl("/api/auth/logout")
                        .logoutSuccessHandler((req, res, a) -> res.setStatus(204)));
        return http.build();
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    UserDetailsService users(@Value("${review.admin.username:admin}") String username,
                             @Value("${review.admin.password:}") String password,
                             PasswordEncoder encoder) {
        String pw = password;
        if (pw.isBlank()) {
            byte[] b = new byte[9];
            new SecureRandom().nextBytes(b);
            pw = HexFormat.of().formatHex(b);
            log.warn("ADMIN_PASSWORD 가 없어 임시 비밀번호를 만들었습니다. 계정 {} / 비밀번호 {} (재시작하면 바뀜)", username, pw);
        }
        return new InMemoryUserDetailsManager(User.withUsername(username).password(encoder.encode(pw)).roles("ADMIN").build());
    }

    @Bean
    AuthenticationManager authenticationManager(UserDetailsService users, PasswordEncoder encoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(users);
        provider.setPasswordEncoder(encoder);
        return new ProviderManager(provider);
    }
}
