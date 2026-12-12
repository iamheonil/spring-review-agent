package io.github.iamheonil.reviewagent.slack;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PrReferenceTest {

    @Test
    void 여러_모양으로_PR_을_읽는다() {
        assertThat(PrReference.parse("acme/shop#12")).contains(new PrReference("acme/shop", 12));
        assertThat(PrReference.parse(" acme/shop 12 ")).contains(new PrReference("acme/shop", 12));
        assertThat(PrReference.parse("https://github.com/acme/shop-api/pull/7")).contains(new PrReference("acme/shop-api", 7));
        assertThat(PrReference.parse("<https://github.com/acme/shop/pull/7|acme/shop#7>")).contains(new PrReference("acme/shop", 7));
        assertThat(PrReference.parse("https://gitea.local/team/app.web/pulls/3")).contains(new PrReference("team/app.web", 3));
    }

    @Test
    void 못_읽으면_비어_있다() {
        assertThat(PrReference.parse("")).isEmpty();
        assertThat(PrReference.parse("help")).isEmpty();
        assertThat(PrReference.parse("acme/shop")).isEmpty();
        assertThat(PrReference.parse("acme/shop#0")).isEmpty();
        assertThat(PrReference.parse(null)).isEmpty();
    }
}
