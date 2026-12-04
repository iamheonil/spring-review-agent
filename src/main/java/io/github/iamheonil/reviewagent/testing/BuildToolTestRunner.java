package io.github.iamheonil.reviewagent.testing;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import io.github.iamheonil.reviewagent.ReviewProperties;
import org.springframework.stereotype.Component;

/**
 * Gradle/Maven 으로 지정한 테스트 클래스만 실행하고, JUnit XML 리포트에서 실패를 읽는다.
 * docker 모드면 일회용 컨테이너 안에서 실행해서 PR 코드가 서버에 손대지 못하게 한다.
 */
@Component
public class BuildToolTestRunner implements TestRunner {

    private static final int OUTPUT_TAIL = 4000;
    private static final Pattern TESTCASE = Pattern.compile(
            "<testcase\\s+[^>]*?name=\"([^\"]*)\"[^>]*?classname=\"([^\"]*)\"[^>]*?(/>|>(.*?)</testcase>)", Pattern.DOTALL);
    private static final Pattern TESTCASE_ALT = Pattern.compile(
            "<testcase\\s+[^>]*?classname=\"([^\"]*)\"[^>]*?name=\"([^\"]*)\"[^>]*?(/>|>(.*?)</testcase>)", Pattern.DOTALL);
    private static final Pattern FAILURE = Pattern.compile("<(failure|error)\\b([^>]*)>", Pattern.DOTALL);
    private static final Pattern MESSAGE = Pattern.compile("\\bmessage=\"([^\"]*)\"");

    private final ReviewProperties.Tests config;

    public BuildToolTestRunner(ReviewProperties properties) {
        this.config = properties.tests();
    }

    @Override
    public TestRunResult run(Path workspace, List<String> testClasses) {
        Instant started = Instant.now();
        List<String> command = buildCommand(workspace, testClasses);
        StringBuilder output = new StringBuilder();
        int exit;
        try {
            Process p = new ProcessBuilder(command).directory(workspace.toFile()).redirectErrorStream(true).start();
            Thread reader = Thread.ofVirtual().start(() -> {
                try {
                    output.append(new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
                } catch (IOException ignored) {
                    // 프로세스가 강제 종료되면 스트림이 닫힌다
                }
            });
            if (!p.waitFor(config.timeout().toMillis(), TimeUnit.MILLISECONDS)) {
                p.destroyForcibly();
                reader.join(2000);
                return new TestRunResult(false, testClasses, List.of("(전체)#timeout: " + config.timeout() + " 안에 끝나지 않음"),
                        tail(output.toString()), elapsed(started));
            }
            reader.join();
            exit = p.exitValue();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }

        List<String> failures = readFailures(workspace, started);
        if (exit != 0 && failures.isEmpty()) {
            failures = List.of("(빌드)#compile: 테스트 전에 빌드가 실패했습니다");
        }
        return new TestRunResult(exit == 0 && failures.isEmpty(), testClasses, failures, tail(output.toString()), elapsed(started));
    }

    List<String> buildCommand(Path workspace, List<String> testClasses) {
        List<String> inner = new ArrayList<>();
        if (Files.exists(workspace.resolve("gradlew"))) {
            inner.addAll(List.of("sh", "gradlew", "test", "--console=plain", "--no-daemon"));
            testClasses.forEach(t -> inner.addAll(List.of("--tests", t)));
        } else if (Files.exists(workspace.resolve("build.gradle")) || Files.exists(workspace.resolve("build.gradle.kts"))) {
            inner.addAll(List.of("gradle", "test", "--console=plain", "--no-daemon"));
            testClasses.forEach(t -> inner.addAll(List.of("--tests", t)));
        } else if (Files.exists(workspace.resolve("pom.xml"))) {
            inner.add(Files.exists(workspace.resolve("mvnw")) ? "./mvnw" : "mvn");
            inner.addAll(List.of("-q", "-B", "-Dsurefire.failIfNoSpecifiedTests=false",
                    "-Dtest=" + String.join(",", testClasses), "test"));
        } else {
            throw new IllegalStateException("Gradle/Maven 프로젝트가 아닙니다");
        }
        if (!"docker".equalsIgnoreCase(config.mode())) {
            return inner;
        }
        List<String> docker = new ArrayList<>(List.of("docker", "run", "--rm",
                "--memory", "2g", "--cpus", "2", "--pids-limit", "512",
                "-v", workspace.toAbsolutePath() + ":/work", "-w", "/work", config.dockerImage()));
        docker.addAll(inner);
        return docker;
    }

    /** 이번 실행 뒤에 만들어진 JUnit XML 만 읽는다. */
    static List<String> readFailures(Path workspace, Instant since) {
        List<String> failures = new ArrayList<>();
        for (Path dir : List.of(workspace.resolve("build/test-results/test"), workspace.resolve("target/surefire-reports"))) {
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> files = Files.list(dir)) {
                for (Path xml : files.filter(f -> f.toString().endsWith(".xml")).toList()) {
                    if (Files.getLastModifiedTime(xml).toInstant().isBefore(since.minusSeconds(1))) {
                        continue;
                    }
                    failures.addAll(parseFailures(Files.readString(xml, StandardCharsets.UTF_8)));
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return failures;
    }

    static List<String> parseFailures(String xml) {
        List<String> failures = new ArrayList<>();
        Matcher m = TESTCASE.matcher(xml);
        boolean nameFirst = true;
        if (!m.find()) {
            m = TESTCASE_ALT.matcher(xml);
            nameFirst = false;
            if (!m.find()) {
                return failures;
            }
        }
        do {
            String name = nameFirst ? m.group(1) : m.group(2);
            String cls = nameFirst ? m.group(2) : m.group(1);
            String body = m.group(4);
            if (body != null) {
                Matcher f = FAILURE.matcher(body);
                if (f.find()) {
                    Matcher msg = MESSAGE.matcher(f.group(2));
                    String message = msg.find() ? unescape(msg.group(1)) : f.group(1);
                    failures.add(cls + "#" + name + ": " + message.lines().findFirst().orElse(""));
                }
            }
        } while (m.find());
        return failures;
    }

    private static String unescape(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&");
    }

    private static String tail(String s) {
        return s.length() <= OUTPUT_TAIL ? s : s.substring(s.length() - OUTPUT_TAIL);
    }

    private static long elapsed(Instant started) {
        return java.time.Duration.between(started, Instant.now()).toMillis();
    }
}
