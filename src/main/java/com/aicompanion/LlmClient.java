package com.aicompanion;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Тонкий клиент Anthropic Messages API. Запрос идёт асинхронно, игру не подвешивает. */
public final class LlmClient {
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private LlmClient() {}

    /** messages: пары {role, content}, роли чередуются user/assistant, первая user. */
    public static CompletableFuture<String> ask(String system, List<String[]> messages) {
        try {
            JsonObject body = new JsonObject();
            body.addProperty("model", Config.MODEL.get());
            body.addProperty("max_tokens", 400);
            body.addProperty("system", system);
            JsonArray arr = new JsonArray();
            for (String[] m : messages) {
                JsonObject o = new JsonObject();
                o.addProperty("role", m[0]);
                o.addProperty("content", m[1]);
                arr.add(o);
            }
            body.add("messages", arr);

            HttpRequest req = HttpRequest.newBuilder(URI.create(Config.API_URL.get()))
                    .timeout(Duration.ofSeconds(40))
                    .header("content-type", "application/json")
                    .header("x-api-key", Config.API_KEY.get())
                    .header("anthropic-version", "2023-06-01")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                    .build();

            return HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                    .thenApply(LlmClient::parse);
        } catch (Exception e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private static String parse(HttpResponse<String> r) {
        JsonObject o;
        try {
            o = JsonParser.parseString(r.body()).getAsJsonObject();
        } catch (Exception e) {
            throw new RuntimeException("HTTP " + r.statusCode());
        }
        if (r.statusCode() / 100 != 2) {
            String msg = "HTTP " + r.statusCode();
            if (o.has("error") && o.get("error").isJsonObject()) {
                JsonObject err = o.getAsJsonObject("error");
                if (err.has("message")) msg = err.get("message").getAsString();
            }
            throw new RuntimeException(msg);
        }
        StringBuilder sb = new StringBuilder();
        JsonArray content = o.getAsJsonArray("content");
        if (content != null) {
            for (JsonElement el : content) {
                JsonObject block = el.getAsJsonObject();
                if (block.has("type") && "text".equals(block.get("type").getAsString()) && block.has("text")) {
                    sb.append(block.get("text").getAsString());
                }
            }
        }
        return sb.toString();
    }
}
