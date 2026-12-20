package com.jlshell.program.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

class WorkspaceRpcCatalogTest {
    @Test
    void readRangeReportsOptionalIntegralByteCountsAndHostLimits() {
        var read = WorkspaceRpcCatalog.workbenchDefinitions().stream()
                .filter(method -> method.method().equals("file.readRange"))
                .findFirst().orElseThrow();
        assertThat(read.requiresSession()).isTrue();
        assertThat(read.inputSchema().getAsJsonArray("required").asList())
                .extracting(value -> value.getAsString())
                .containsExactlyInAnyOrder("sessionId", "path");
        var properties = read.inputSchema().getAsJsonObject("properties");
        var offset = properties.getAsJsonObject("offset");
        var length = properties.getAsJsonObject("length");
        var example = JsonParser.parseString(read.paramsExample()).getAsJsonObject();
        for (String key : java.util.List.of("offset", "length")) {
            var field = properties.getAsJsonObject(key);
            assertThat(field.get("type").getAsString()).isEqualTo("integer");
            assertThat(field.get("minimum").getAsInt()).isZero();
            assertThat(field.get("default")).isEqualTo(example.get(key));
        }
        assertThat(offset.get("default").getAsLong()).isZero();
        assertThat(length.get("default").getAsInt()).isEqualTo(65536);
        assertThat(length.get("maximum").getAsInt()).isEqualTo(4 * 1024 * 1024);
    }
}
