package com.example.shop.member;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MemberServiceImplTest {

    private final MemberMapper memberMapper = mock(MemberMapper.class);
    private final MemberServiceImpl service = new MemberServiceImpl(memberMapper);

    @Test
    void createStoresRequestValues() {
        service.create(new MemberRequest("email-1", "name-1", "grade-1"));

        ArgumentCaptor<Member> saved = ArgumentCaptor.forClass(Member.class);
        verify(memberMapper).insert(saved.capture());
        assertThat(saved.getValue().getEmail()).isEqualTo("email-1");
    }

    @Test
    void findByIdThrowsWhenMissing() {
        when(memberMapper.findById(99)).thenReturn(null);
        assertThatThrownBy(() -> service.findById(99)).isInstanceOf(MemberNotFoundException.class);
    }

    @Test
    void findAllConvertsPageToOffset() {
        service.findAll(2, 20);
        verify(memberMapper).findAll(20, 40);
    }
}
