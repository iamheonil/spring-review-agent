package io.github.iamheonil.reviewagent.impact;

/**
 * 호출 그래프의 노드 하나. 오버로드는 이름으로 합친다 (MVP 단순화).
 *
 * @param key      "클래스#메서드" (Mapper XML 문장은 "Mapper인터페이스#SQL ID")
 * @param path     소스 파일 경로 (저장소 기준)
 * @param endpoint 컨트롤러 메서드면 "POST /orders" 같은 HTTP 진입점, 아니면 null
 */
public record MethodNode(String key, String path, int beginLine, int endLine, String endpoint) {

    public String className() {
        return key.substring(0, key.indexOf('#'));
    }
}
