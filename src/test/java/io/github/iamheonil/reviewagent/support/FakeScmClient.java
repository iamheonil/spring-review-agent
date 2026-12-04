package io.github.iamheonil.reviewagent.support;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.iamheonil.reviewagent.scm.ScmClient;

public class FakeScmClient implements ScmClient {

    public volatile String diff = "";
    public final List<String> comments = new ArrayList<>();
    public final AtomicInteger failNextPublishes = new AtomicInteger();

    @Override
    public String fetchDiff(String repository, int prNumber) {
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
