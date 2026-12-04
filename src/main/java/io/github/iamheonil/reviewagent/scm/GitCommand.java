package io.github.iamheonil.reviewagent.scm;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** git 명령 실행. 토큰은 URL 에 넣지 않고 http.extraHeader 로 넘겨서 프로세스 목록·로그에 남지 않게 한다. */
final class GitCommand {

    private GitCommand() {
    }

    static void run(Path dir, String authHeader, String... args) {
        List<String> cmd = new ArrayList<>(List.of("git"));
        if (authHeader != null) {
            cmd.add("-c");
            cmd.add("http.extraHeader=" + authHeader);
        }
        cmd.addAll(List.of(args));
        try {
            Process p = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!p.waitFor(5, TimeUnit.MINUTES)) {
                p.destroyForcibly();
                throw new IllegalStateException("git " + args[0] + " 시간 초과");
            }
            if (p.exitValue() != 0) {
                throw new IllegalStateException("git " + args[0] + " 실패: " + out.strip());
            }
        } catch (IOException e) {
            throw new IllegalStateException("git 실행 실패", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
