package io.github.alablan.stoneplus.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BCrypt PasswordEncoder 单测.
 *
 * @author Yanglf
 */
class PasswordEncoderTest {

    private final PasswordEncoder encoder = new PasswordEncoder();

    @Test
    void encode_produces_60_char_bcrypt_format() {
        String hash = encoder.encode("Passw0rd");
        // BCrypt strength=10 → $2a$10$ prefix, total 60 chars
        assertThat(hash).startsWith("$2a$10$");
        assertThat(hash).hasSize(60);
    }

    @Test
    void matches_returns_true_for_correct_password() {
        String hash = encoder.encode("Passw0rd");
        assertThat(encoder.matches("Passw0rd", hash)).isTrue();
    }

    @Test
    void matches_returns_false_for_wrong_password() {
        String hash = encoder.encode("Passw0rd");
        assertThat(encoder.matches("WrongPass", hash)).isFalse();
    }

    @Test
    void encode_produces_different_hash_for_same_input_due_to_random_salt() {
        String hash1 = encoder.encode("Passw0rd");
        String hash2 = encoder.encode("Passw0rd");
        assertThat(hash1).isNotEqualTo(hash2);
    }
}