package io.github.diabolikarms.ledger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.diabolikarms.ledger.api.ApiServer;
import io.github.diabolikarms.ledger.service.AccountService;
import io.github.diabolikarms.ledger.service.TransferService;
import io.javalin.Javalin;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/** End-to-end checks over real HTTP: status codes, headers and error bodies. */
class ApiTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static Javalin app;
    private static String baseUrl;

    @BeforeAll
    static void start() {
        app = ApiServer.create(new AccountService(TestDatabase.get()), new TransferService(TestDatabase.get()))
                .start(0);
        baseUrl = "http://localhost:" + app.port();
    }

    @AfterAll
    static void stop() {
        app.stop();
    }

    @BeforeEach
    void reset() {
        TestDatabase.reset();
    }

    @Test
    void fullTransferFlow() throws Exception {
        String alice = createAccount("Alice");
        String bob = createAccount("Bob");
        assertThat(post("/accounts/" + alice + "/deposits", "{\"amountMinor\":5000}", null).statusCode())
                .isEqualTo(200);

        String body = transferBody(alice, bob, 1200);
        HttpResponse<String> created = post("/transfers", body, "order-42");
        assertThat(created.statusCode()).isEqualTo(201);

        HttpResponse<String> replay = post("/transfers", body, "order-42");
        assertThat(replay.statusCode()).isEqualTo(200);
        assertThat(replay.headers().firstValue("Idempotent-Replayed")).hasValue("true");
        assertThat(json(replay).get("id")).isEqualTo(json(created).get("id"));

        assertThat(json(get("/accounts/" + alice)).get("balanceMinor").asLong()).isEqualTo(3800);
        assertThat(json(get("/accounts/" + bob + "/entries")).size()).isEqualTo(1);
    }

    @Test
    void errorsComeBackAsJsonWithTheRightStatus() throws Exception {
        String alice = createAccount("Alice");
        String bob = createAccount("Bob");

        HttpResponse<String> broke = post("/transfers", transferBody(alice, bob, 100), "k1");
        assertThat(broke.statusCode()).isEqualTo(422);
        assertThat(json(broke).get("error").asText()).isEqualTo("INSUFFICIENT_FUNDS");

        assertThat(post("/transfers", transferBody(alice, bob, 100), null).statusCode()).isEqualTo(400);
        assertThat(post("/transfers", "not json", "k2").statusCode()).isEqualTo(400);
        assertThat(get("/accounts/not-a-uuid").statusCode()).isEqualTo(400);
        assertThat(get("/accounts/00000000-0000-0000-0000-000000000000").statusCode()).isEqualTo(404);
    }

    @Test
    void servesTheDemoPageAndHealthCheck() throws Exception {
        HttpResponse<String> page = get("/");
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.body()).contains("payments-ledger");
        assertThat(get("/health").statusCode()).isEqualTo(200);
    }

    private String createAccount(String owner) throws Exception {
        HttpResponse<String> res = post("/accounts",
                "{\"ownerName\":\"" + owner + "\",\"currency\":\"EUR\"}", null);
        assertThat(res.statusCode()).isEqualTo(201);
        return json(res).get("id").asText();
    }

    private static String transferBody(String from, String to, long amount) {
        return "{\"fromAccountId\":\"" + from + "\",\"toAccountId\":\"" + to
                + "\",\"amountMinor\":" + amount + ",\"currency\":\"EUR\"}";
    }

    private HttpResponse<String> post(String path, String body, String idempotencyKey) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (idempotencyKey != null) {
            req.header("Idempotency-Key", idempotencyKey);
        }
        return HTTP.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create(baseUrl + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static JsonNode json(HttpResponse<String> res) throws Exception {
        return JSON.readTree(res.body());
    }
}
