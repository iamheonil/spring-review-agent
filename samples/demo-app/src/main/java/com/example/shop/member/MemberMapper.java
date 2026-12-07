package com.example.shop.member;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface MemberMapper {

    void insert(Member member);

    Member findById(@Param("id") long id);

    List<Member> findAll(@Param("limit") int limit, @Param("offset") int offset);
}
