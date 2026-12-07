package com.example.shop.member;

import java.util.List;

public interface MemberService {

    Member create(MemberRequest request);

    Member findById(long id);

    List<Member> findAll(int page, int size);
}
