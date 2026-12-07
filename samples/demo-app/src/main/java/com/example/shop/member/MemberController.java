package com.example.shop.member;

import java.util.List;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/members")
public class MemberController {

    private final MemberService memberService;

    public MemberController(MemberService memberService) {
        this.memberService = memberService;
    }

    @PostMapping
    public MemberResponse create(@Valid @RequestBody MemberRequest request) {
        return MemberResponse.from(memberService.create(request));
    }

    @GetMapping("/{id}")
    public MemberResponse get(@PathVariable long id) {
        return MemberResponse.from(memberService.findById(id));
    }

    @GetMapping
    public List<MemberResponse> list(@RequestParam(defaultValue = "0") int page,
                                  @RequestParam(defaultValue = "20") int size) {
        return memberService.findAll(page, size).stream().map(MemberResponse::from).toList();
    }
}
