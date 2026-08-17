package com.pathayam.identity.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PasswordPolicyValidatorTest {

    @Test
    void acceptsValidPassword() {
        assertThat(PasswordPolicyValidator.isValid("Str0ng!Passw0rd")).isTrue();
    }

    @Test
    void rejectsTooShort() {
        assertThat(PasswordPolicyValidator.isValid("Str0ng!1")).isFalse();
    }

    @Test
    void rejectsNoDigit() {
        assertThat(PasswordPolicyValidator.isValid("Strong!Password")).isFalse();
    }

    @Test
    void rejectsNoSymbol() {
        assertThat(PasswordPolicyValidator.isValid("Str0ng1Passw0rd1234")).isFalse();
    }

    @Test
    void rejectsNoUpper() {
        assertThat(PasswordPolicyValidator.isValid("str0ng!passw0rd")).isFalse();
    }

    @Test
    void rejectsNoLower() {
        assertThat(PasswordPolicyValidator.isValid("STR0NG!PASSW0RD")).isFalse();
    }

    @Test
    void rejects73Chars() {
        StringBuilder sb = new StringBuilder("A1!a");
        while (sb.length() < 73) {
            sb.append('x');
        }
        assertThat(PasswordPolicyValidator.isValid(sb.toString())).isFalse();
    }

    @Test
    void acceptsExactly72Chars() {
        StringBuilder sb = new StringBuilder("A1!a");
        while (sb.length() < 72) {
            sb.append('x');
        }
        assertThat(PasswordPolicyValidator.isValid(sb.toString())).isTrue();
    }
}
