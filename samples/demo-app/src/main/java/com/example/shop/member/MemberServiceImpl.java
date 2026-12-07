package com.example.shop.member;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MemberServiceImpl implements MemberService {

    private static final Logger log = LoggerFactory.getLogger(MemberServiceImpl.class);

    private final MemberMapper memberMapper;

    public MemberServiceImpl(MemberMapper memberMapper) {
        this.memberMapper = memberMapper;
    }

    @Override
    @Transactional
    public Member create(MemberRequest request) {
        Member member = new Member();
        member.setEmail(request.email());
        member.setName(request.name());
        member.setGrade(request.grade());
        memberMapper.insert(member);
        log.info("member created id={}", member.getId());
        return member;
    }

    @Override
    @Transactional(readOnly = true)
    public Member findById(long id) {
        Member member = memberMapper.findById(id);
        if (member == null) {
            throw new MemberNotFoundException(id);
        }
        return member;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Member> findAll(int page, int size) {
        return memberMapper.findAll(size, page * size);
    }
}
