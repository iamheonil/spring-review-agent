package io.github.iamheonil.reviewagent.ai;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecretCipherTest {

    @TempDir
    Path dir;

    @Test
    void 암호화한_값을_다시_풀_수_있고_매번_다른_암호문이_나온다() {
        SecretCipher cipher = new SecretCipher("master-key", dir.toString());
        String a = cipher.encrypt("sk-ant-secret-1234");
        String b = cipher.encrypt("sk-ant-secret-1234");
        assertThat(a).startsWith("v1:").doesNotContain("secret").isNotEqualTo(b);
        assertThat(cipher.decrypt(a)).isEqualTo("sk-ant-secret-1234");
    }

    @Test
    void 다른_키로는_풀_수_없다() {
        String enc = new SecretCipher("key-a", dir.toString()).encrypt("value");
        assertThatThrownBy(() -> new SecretCipher("key-b", dir.toString()).decrypt(enc))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 키가_없으면_키_파일을_만들고_다음에도_같은_키를_쓴다() {
        String enc = new SecretCipher("", dir.toString()).encrypt("value");
        assertThat(dir.resolve("secret.key")).exists();
        assertThat(new SecretCipher("", dir.toString()).decrypt(enc)).isEqualTo("value");
    }

    @Test
    void 화면에는_앞뒤_4자리만_보인다() {
        assertThat(SecretCipher.mask("sk-ant-api03-abcdefghijklmnop")).isEqualTo("sk-a…mnop");
        assertThat(SecretCipher.mask("short")).isEqualTo("****");
        assertThat(SecretCipher.mask("")).isEmpty();
    }
}
