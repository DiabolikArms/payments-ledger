package io.github.diabolikarms.ledger.api;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.github.diabolikarms.ledger.domain.ApiException;
import io.github.diabolikarms.ledger.domain.Models.CreateAccountRequest;
import io.github.diabolikarms.ledger.domain.Models.DepositRequest;
import io.github.diabolikarms.ledger.domain.Models.TransferRequest;
import io.github.diabolikarms.ledger.domain.Models.TransferResult;
import io.github.diabolikarms.ledger.service.AccountService;
import io.github.diabolikarms.ledger.service.TransferService;
import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.staticfiles.Location;
import io.javalin.json.JavalinJackson;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.UUID;

/** HTTP routes. Kept thin: parse input, call a service, map errors to JSON. */
public final class ApiServer {

    private static final Logger log = LoggerFactory.getLogger(ApiServer.class);

    private ApiServer() {
    }

    public static Javalin create(AccountService accounts, TransferService transfers) {
        ObjectMapper mapper = JsonMapper.builder()
                .addModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();

        Javalin app = Javalin.create(config -> {
            config.jsonMapper(new JavalinJackson(mapper, false));
            config.showJavalinBanner = false;
            // The demo page at "/" (src/main/resources/public/index.html)
            config.staticFiles.add("/public", Location.CLASSPATH);
        });

        app.get("/health", ctx -> ctx.json(Map.of("status", "UP")));

        app.post("/accounts", ctx -> {
            CreateAccountRequest body = body(ctx, CreateAccountRequest.class);
            ctx.status(201).json(accounts.create(body.ownerName(), body.currency()));
        });

        app.get("/accounts/{id}", ctx -> ctx.json(accounts.get(uuid(ctx, "id"))));

        app.post("/accounts/{id}/deposits", ctx -> {
            DepositRequest body = body(ctx, DepositRequest.class);
            ctx.json(accounts.deposit(uuid(ctx, "id"), body.amountMinor()));
        });

        app.get("/accounts/{id}/entries", ctx -> {
            ctx.json(accounts.entries(uuid(ctx, "id"), limit(ctx)));
        });

        app.post("/transfers", ctx -> {
            TransferRequest body = body(ctx, TransferRequest.class);
            TransferResult result = transfers.transfer(ctx.header("Idempotency-Key"), body);
            if (result.replayed()) {
                ctx.header("Idempotent-Replayed", "true").status(200);
            } else {
                ctx.status(201);
            }
            ctx.json(result.transfer());
        });

        app.get("/transfers/{id}", ctx -> ctx.json(transfers.get(uuid(ctx, "id"))));

        app.exception(ApiException.class, (e, ctx) ->
                ctx.status(e.status()).json(new ErrorResponse(e.code(), e.getMessage())));

        app.exception(Exception.class, (e, ctx) -> {
            log.error("Unhandled error on {} {}", ctx.method(), ctx.path(), e);
            ctx.status(500).json(new ErrorResponse("INTERNAL_ERROR", "Something went wrong"));
        });

        return app;
    }

    private static <T> T body(Context ctx, Class<T> type) {
        try {
            T value = ctx.bodyAsClass(type);
            if (value == null) {
                throw new IllegalArgumentException("empty body");
            }
            return value;
        } catch (Exception e) {
            throw ApiException.badRequest("INVALID_BODY", "Request body is missing or is not valid JSON");
        }
    }

    private static int limit(Context ctx) {
        String raw = ctx.queryParam("limit");
        if (raw == null) {
            return 50;
        }
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw ApiException.badRequest("INVALID_LIMIT", "limit must be a number");
        }
    }

    private static UUID uuid(Context ctx, String param) {
        try {
            return UUID.fromString(ctx.pathParam(param));
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("INVALID_ID", param + " must be a UUID");
        }
    }

    public record ErrorResponse(String error, String message) {
    }
}
