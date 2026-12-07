package com.example.shop.member;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record MemberRequest(
        @Email @NotBlank String email,
        @NotBlank String name,
        @NotBlank String grade) {
}
