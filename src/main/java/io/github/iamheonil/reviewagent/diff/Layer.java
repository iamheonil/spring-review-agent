package io.github.iamheonil.reviewagent.diff;

import java.util.Locale;

/** 파일 경로로 추정한 계층. 규칙의 "적용" 대상과 맞춰 보는 데 쓴다. */
public enum Layer {
    CONTROLLER, SERVICE, REPOSITORY, MAPPER_XML, DTO, CONFIG, TEST,
    /** 위에 해당하지 않는 Java 클래스 (@Component, 유틸 등) */
    COMPONENT,
    /** Java 가 아닌 파일 */
    OTHER;

    public static Layer of(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        String name = p.substring(p.lastIndexOf('/') + 1);
        if (p.contains("/src/test/") || p.startsWith("src/test/") || name.endsWith("test.java")) {
            return TEST;
        }
        if (name.endsWith(".xml") && (p.contains("mapper") || p.contains("sqlmap"))) {
            return MAPPER_XML;
        }
        if (!name.endsWith(".java")) {
            return OTHER;
        }
        if (name.endsWith("controller.java")) {
            return CONTROLLER;
        }
        if (name.endsWith("service.java") || name.endsWith("serviceimpl.java")) {
            return SERVICE;
        }
        if (name.endsWith("mapper.java") || name.endsWith("repository.java") || name.endsWith("dao.java")) {
            return REPOSITORY;
        }
        if (name.endsWith("dto.java") || name.endsWith("vo.java") || name.endsWith("request.java") || name.endsWith("response.java")) {
            return DTO;
        }
        if (name.endsWith("config.java") || name.endsWith("configuration.java")) {
            return CONFIG;
        }
        return COMPONENT;
    }

    public String key() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
