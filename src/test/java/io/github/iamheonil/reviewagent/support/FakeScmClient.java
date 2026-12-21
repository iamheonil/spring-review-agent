package io.github.iamheonil.reviewagent.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.stream.Stream;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.iamheonil.reviewagent.scm.ScmClient;

public class FakeScmClient implements ScmClient {

    public volatile String diff = "";
    public final List<String> comments = new ArrayList<>();
    public final AtomicInteger failNextPublishes = new AtomicInteger();

    /** checkout 할 때 복사할 폴더 (실제 git clone 대신) */
    public volatile Path sourceDir;
    public final AtomicInteger checkouts = new AtomicInteger();

    @Override
    public void checkout(String repository, String headSha, Path dir) {
        checkouts.incrementAndGet();
        if (sourceDir == null) {
            throw new IllegalStateException("저장소 접근 불가 (테스트)");
        }
        copyTree(sourceDir, dir);
        // 실제 checkout 처럼 PR 이 적용된 코드를 만든다
        try {
            Path patch = Files.createTempFile("pr", ".diff");
            Files.writeString(patch, diff);
            for (String[] cmd : new String[][]{{"git", "init", "-q"}, {"git", "apply", "--whitespace=nowarn", patch.toString()}}) {
                Process p = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).start();
                String out = new String(p.getInputStream().readAllBytes());
                if (p.waitFor() != 0) {
                    throw new IllegalStateException(String.join(" ", cmd) + ": " + out);
                }
            }
            Files.delete(patch);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** PR 번호로 직접 리뷰할 때 돌려줄 head 커밋 */
    public volatile String headSha = "feedbee";

    @Override
    public String headSha(String repository, int prNumber) {
        return headSha;
    }

    @Override
    public String pullRequestUrl(String repository, int prNumber) {
        return "https://github.com/" + repository + "/pull/" + prNumber;
    }

    public static void copyTree(Path from, Path to) {
        try (Stream<Path> walk = Files.walk(from)) {
            for (Path src : walk.toList()) {
                String rel = from.relativize(src).toString();
                if (rel.startsWith("build") || rel.startsWith(".gradle")) {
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

    /** 리뷰 중에 올라온 새 커밋을 흉내 낸다. null 이면 확인하지 않는다 */
    public volatile String latestHead;

    @Override
    public java.util.Optional<String> latestHeadSha(String repository, int prNumber) {
        return java.util.Optional.ofNullable(latestHead);
    }

    @Override
    public String fetchDiff(String repository, int prNumber, String headSha) {
        return diff;
    }

    @Override
    public synchronized String upsertComment(String repository, int prNumber, String marker, String body) {
        if (failNextPublishes.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
            throw new IllegalStateException("GitHub 503 (테스트)");
        }
        comments.add(body);
        return "https://github.com/" + repository + "/pull/" + prNumber + "#comment-" + comments.size();
    }
}
