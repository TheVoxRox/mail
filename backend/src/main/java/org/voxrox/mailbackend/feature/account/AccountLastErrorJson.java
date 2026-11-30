package org.voxrox.mailbackend.feature.account;

import java.util.Map;

import org.jspecify.annotations.Nullable;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Jackson 3 ({@code tools.jackson}), like the rest of the application. Jackson
 * 2 is not shipped. It used to reach the compile classpath through springdoc,
 * which the fat jar drops, so a Jackson 2 import here compiled and every test
 * passed — and then the packaged sidecar died on the first account it mapped.
 * Since springdoc 3.2.1 nothing brings it in, apart from the annotations
 * Jackson 3 uses itself. See
 * {@code ArchitectureTest.productionCodeDoesNotUseJackson2}.
 */
public final class AccountLastErrorJson {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() {
    };

    private AccountLastErrorJson() {
    }

    public static @Nullable String write(@Nullable Map<String, String> args) {
        if (args == null || args.isEmpty()) {
            return null;
        }
        try {
            return MAPPER.writeValueAsString(args);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("Failed to serialize last_error_args", e);
        }
    }

    public static Map<String, String> read(@Nullable String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return MAPPER.readValue(json, STRING_MAP);
        } catch (JacksonException e) {
            return Map.of();
        }
    }
}
