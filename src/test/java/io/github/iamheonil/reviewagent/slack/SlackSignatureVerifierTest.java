package io.github.iamheonil.reviewagent.slack;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SlackSignatureVerifierTest {

    /** Slack 문서(Verifying requests from Slack)의 예시 값 그대로 */
    static final String SECRET = "8f742231b10e8888abcd99yyyzzz85a5";
    static final String TS = "1531420618";
    static final String BODY = "token=xyzz0WbapA4vBCDEFasx0q6G&team_id=T1DC2JH3J&team_domain=testteamnow&channel_id=G8PSS9T3V"
            + "&channel_name=foobar&user_id=U2CERLKJA&user_name=roadrunner&command=%2Fwebhook-collect&text="
            + "&response_url=https%3A%2F%2Fhooks.slack.com%2Fcommands%2FT1DC2JH3J%2F397700885554%2F96rGlfmibIGlgcZRskXaIFfN"
            + "&trigger_id=398738663015.47445629121.803a0bc887a14d10d2c447fce8b6703c";
    static final String SIGNATURE = "v0=a2114d57b48eac39b9ad189dd8316235a7b4a8d21a10bd27519666489c69b503";

    static SlackSignatureVerifier at(long epochSecond) {
        return new SlackSignatureVerifier(SECRET, Clock.fixed(Instant.ofEpochSecond(epochSecond), ZoneOffset.UTC));
    }

    @Test
    void 문서_예시_서명이_맞는다() {
        assertThat(at(1531420618L + 60).isValid(TS, BODY.getBytes(StandardCharsets.UTF_8), SIGNATURE)).isTrue();
    }

    @Test
    void 원문이_바뀌거나_5분보다_오래됐거나_형식이_틀리면_거절() {
        byte[] body = BODY.getBytes(StandardCharsets.UTF_8);
        assertThat(at(1531420618L).isValid(TS, (BODY + "x").getBytes(StandardCharsets.UTF_8), SIGNATURE)).isFalse();
        assertThat(at(1531420618L + 301).isValid(TS, body, SIGNATURE)).as("다시 보내기 막기").isFalse();
        assertThat(at(1531420618L).isValid(TS, body, "sha256=" + SIGNATURE.substring(3))).isFalse();
        assertThat(at(1531420618L).isValid("abc", body, SIGNATURE)).isFalse();
        assertThat(at(1531420618L).isValid(TS, body, "v0=zz")).isFalse();
    }
}
