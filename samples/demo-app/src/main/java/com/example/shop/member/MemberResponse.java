package com.example.shop.member;

public record MemberResponse(Long id, String email, String name, String grade) {

    public static MemberResponse from(Member m) {
        return new MemberResponse(m.getId(), m.getEmail(), m.getName(), m.getGrade());
    }
}
