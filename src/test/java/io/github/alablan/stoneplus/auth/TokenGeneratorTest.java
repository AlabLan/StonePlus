package io.github.alablan.stoneplus.auth;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * TokenGenerator 单测.
 *
 * @author Yanglf
 */
class TokenGeneratorTest {

    private final TokenGenerator generator = new TokenGenerator();

    @Test
    void token_length_is_64() {
        String token = generator.generate();
        assertThat(token).hasSize(64);
    }

    @Test
    void token_is_lowercase_hex() {
        String token = generator.generate();
        assertThat(token).matches("[0-9a-f]{64}");
    }

    @Test
    void tokens_are_unique_10000_runs() {
        Set<String> tokens = new HashSet<>();
        for (int i = 0; i < 10000; i++) {
            tokens.add(generator.generate());
        }
        assertThat(tokens).hasSize(10000);   // 无碰撞
    }
}