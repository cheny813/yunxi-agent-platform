package io.yunxi.example.nutritionist.bff;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "yunxi.bff.appId=app-a",
                "yunxi.bff.keyId=primary",
                "yunxi.bff.secret=unit-test-secret"
        })
class SessionDirectoryIntegrationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @LocalServerPort
    private int port;

    @Test
    void sessionDirectorySupportsCreateListUpdateAndDeletePerUser() throws Exception {
        WebClient client = WebClient.builder().baseUrl("http://127.0.0.1:" + port).build();

        create(client, "sess-1", "早餐建议", "u-1");
        create(client, "sess-2", "午餐建议", "u-2");

        JsonNode firstUser = MAPPER.readTree(list(client, "u-1"));
        assertThat(firstUser).hasSize(1);
        assertThat(firstUser.get(0).get("id").asText()).isEqualTo("sess-1");
        assertThat(firstUser.get(0).get("title").asText()).isEqualTo("早餐建议");
        assertThat(firstUser.get(0).has("createdAt")).isTrue();
        assertThat(firstUser.get(0).has("updatedAt")).isTrue();

        JsonNode secondUser = MAPPER.readTree(list(client, "u-2"));
        assertThat(secondUser).hasSize(1);
        assertThat(secondUser.get(0).get("id").asText()).isEqualTo("sess-2");

        create(client, "sess-1", "早餐建议（更新）", "u-1");
        JsonNode updated = MAPPER.readTree(list(client, "u-1"));
        assertThat(updated).hasSize(1);
        assertThat(updated.get(0).get("title").asText()).isEqualTo("早餐建议（更新）");

        String deleted = client.delete()
                .uri(uriBuilder -> uriBuilder.path("/bff/sessions/sess-1").queryParam("userId", "u-1").build())
                .header("X-End-User", "u-1")
                .retrieve()
                .bodyToMono(String.class)
                .defaultIfEmpty("")
                .block();
        assertThat(deleted).isNotNull();
        assertThat(MAPPER.readTree(list(client, "u-1"))).isEmpty();
        assertThat(MAPPER.readTree(list(client, "u-2"))).hasSize(1);
    }

    @Test
    void sessionDirectoryScopesByTrustedHeaderNotBrowserSuppliedUserId() throws Exception {
        WebClient client = WebClient.builder().baseUrl("http://127.0.0.1:" + port).build();
        String body = "{\"sessionId\":\"sess-header\",\"title\":\"可信用户\",\"userId\":\"spoofed-user\"}";

        client.post()
                .uri("/bff/sessions")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .header("X-End-User", "trusted-user")
                .bodyValue(body)
                .retrieve()
                .bodyToMono(String.class)
                .defaultIfEmpty("")
                .block();

        JsonNode trusted = MAPPER.readTree(listWithHeader(client, "attacker", "trusted-user"));
        assertThat(trusted).hasSize(1);
        assertThat(trusted.get(0).get("id").asText()).isEqualTo("sess-header");

        client.delete()
                .uri(uriBuilder -> uriBuilder.path("/bff/sessions/sess-header")
                        .queryParam("userId", "attacker").build())
                .header("X-End-User", "trusted-user")
                .retrieve()
                .bodyToMono(String.class)
                .defaultIfEmpty("")
                .block();
        assertThat(MAPPER.readTree(listWithHeader(client, "attacker", "trusted-user"))).isEmpty();
    }

    private String listWithHeader(WebClient client, String queryUserId, String headerUserId) {
        String result = client.get()
                .uri(uriBuilder -> uriBuilder.path("/bff/sessions")
                        .queryParam("userId", queryUserId).build())
                .header("X-End-User", headerUserId)
                .retrieve()
                .bodyToMono(String.class)
                .block();
        assertThat(result).isNotNull();
        return result;
    }

    private void create(WebClient client, String sessionId, String title, String userId) {
        String body = "{\"sessionId\":\"" + sessionId + "\",\"title\":\"" + title + "\"}";
        String result = client.post()
                .uri("/bff/sessions")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .header("X-End-User", userId)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(String.class)
                .defaultIfEmpty("")
                .block();
        assertThat(result).isNotNull();
    }

    private String list(WebClient client, String userId) {
        String result = client.get()
                .uri(uriBuilder -> uriBuilder.path("/bff/sessions").queryParam("userId", userId).build())
                .header("X-End-User", userId)
                .retrieve()
                .bodyToMono(String.class)
                .block();
        assertThat(result).isNotNull();
        return result;
    }
}
