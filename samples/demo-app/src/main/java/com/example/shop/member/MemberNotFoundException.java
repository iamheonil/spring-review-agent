package com.example.shop.member;

public class MemberNotFoundException extends RuntimeException {

    public MemberNotFoundException(long id) {
        super("member not found: " + id);
    }
}
