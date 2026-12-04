package io.github.iamheonil.reviewagent.eval;

import java.nio.file.Path;
import java.util.List;

/**
 * samples/cases/&lt;id&gt;/ 하나. change.diff 와 expected.json 으로 이루어진다.
 *
 * @param findings  있어야 하는 지적. matches 중 하나라도 들어 있는 "추가된 줄"을 정답 줄로 본다
 *                  (예: @Autowired 필드 주입은 애너테이션 줄과 필드 줄 둘 다 정답)
 * @param testsFail 관련 테스트가 실패해야 하면 true
 * @param suspect   실패 원인으로 짚어야 하는 줄의 일부 문자열
 */
public record EvalCase(String id, Path dir, String title, List<Expected> findings, boolean testsFail, String suspect) {

    public record Expected(String ruleId, String path, java.util.List<String> matches) {
    }
}
