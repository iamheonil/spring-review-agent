package io.github.iamheonil.reviewagent.eval;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import io.github.iamheonil.reviewagent.scm.ScmClient;

/**
 * 측정용 가짜 저장소. PR 번호마다 케이스 하나를 대응시켜,
 * diff 는 케이스 파일에서 읽고 checkout 은 샘플 앱을 복사한 뒤 diff 를 적용한다. 코멘트는 메모리에 모아 둔다.
 */
public class LocalScmClient implements ScmClient {

    private final Path baseApp;
    private final Map<Integer, EvalCase> cases = new ConcurrentHashMap<>();
    private final Map<Integer, String> comments = new ConcurrentHashMap<>();

    public LocalScmClient(Path baseApp) {
        this.baseApp = baseApp;
    }

    public void register(int prNumber, EvalCase evalCase) {
        cases.put(prNumber, evalCase);
    }

    public String commentOf(int prNumber) {
        return comments.get(prNumber);
    }

    @Override
    public String fetchDiff(String repository, int prNumber, String headSha) {
        try {
            return Files.readString(caseOf(prNumber).dir().resolve("change.diff"), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public String upsertComment(String repository, int prNumber, String marker, String body) {
        comments.put(prNumber, body);
        return "local://" + repository + "/pull/" + prNumber;
    }

    @Override
    public void checkout(String repository, String headSha, Path dir) {
        Path after = caseOf(prNumberFor(headSha)).dir().resolve("after");
        if (Files.isDirectory(after)) {
            // 실제 공개 저장소 케이스는 변경이 끝난 뒤의 소스를 통째로 들고 있다 (samples/tools/fetch_real_bugs.py)
            copyTree(after, dir);
            run(dir, "git", "init", "-q");
            return;
        }
        copyTree(baseApp, dir);
        run(dir, "git", "init", "-q");
        run(dir, "git", "apply", "--whitespace=nowarn", caseOf(prNumberFor(headSha)).dir().resolve("change.diff").toAbsolutePath().toString());
    }

    @Override
    public String pullRequestUrl(String repository, int prNumber) {
        return "local://" + repository + "/pull/" + prNumber;
    }

    /** 측정에서는 headSha 를 "PR 번호를 16진수로 쓴 값"으로 만든다. */
    public static String headShaFor(int prNumber) {
        return "%07x".formatted(prNumber);
    }

    private static int prNumberFor(String headSha) {
        return Integer.parseInt(headSha, 16);
    }

    private EvalCase caseOf(int prNumber) {
        EvalCase c = cases.get(prNumber);
        if (c == null) {
            throw new IllegalArgumentException("등록되지 않은 케이스: " + prNumber);
        }
        return c;
    }

    static void copyTree(Path from, Path to) {
        try (Stream<Path> walk = Files.walk(from)) {
            for (Path src : walk.toList()) {
                String rel = from.relativize(src).toString().replace('\\', '/');
                if (rel.equals("build") || rel.startsWith("build/") || rel.startsWith(".gradle")) {
                    continue;
                }
                Path dst = to.resolve(rel);
                if (Files.isDirectory(src)) {
                    Files.createDirectories(dst);
                } else {
                    Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void run(Path dir, String... cmd) {
        try {
            Process p = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!p.waitFor(1, TimeUnit.MINUTES) || p.exitValue() != 0) {
                throw new IllegalStateException(String.join(" ", cmd) + " 실패: " + out);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
