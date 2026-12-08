package library;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ApiServer {
    private static final System.Logger LOG = System.getLogger(ApiServer.class.getName());
    private static final Gson JSON = new GsonBuilder().serializeNulls().create();
    private static final Pattern RETURN_PATH = Pattern.compile("/api/loans/([0-9]+)/return");
    private static final int MAX_BODY = 4096;

    private final LibraryService service;

    ApiServer(LibraryService service) {
        this.service = service;
    }

    public static void main(String[] args) throws IOException, SQLException {
        Database database = new Database();
        database.initialize();
        int port = Integer.parseInt(System.getenv().getOrDefault("API_PORT", "8080"));
        HttpServer server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 32);
        server.createContext("/api/", new ApiServer(new LibraryService(database))::handle);
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.start();
        LOG.log(System.Logger.Level.INFO, "Library API listening on " + port);
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            dispatch(exchange);
        } catch (LibraryService.RequestError e) {
            send(exchange, e.status, Map.of("message", e.getMessage()));
        } catch (IllegalArgumentException | JsonParseException e) {
            send(exchange, 400, Map.of("message", "请求参数格式错误。"));
        } catch (SQLException e) {
            LOG.log(System.Logger.Level.ERROR, "Database request failed", e);
            boolean unavailable = e.getSQLState() != null && e.getSQLState().startsWith("08");
            send(exchange, unavailable ? 503 : 500, Map.of("message",
                    unavailable ? "数据库暂不可用，请稍后重试。" : "数据库操作失败，请稍后重试。"));
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.ERROR, "Unexpected request failure", e);
            send(exchange, 500, Map.of("message", "服务暂时无法处理此请求。"));
        } finally {
            exchange.close();
        }
    }

    private void dispatch(HttpExchange exchange) throws IOException, SQLException {
        String path = exchange.getRequestURI().getPath();
        switch (path) {
            case "/api/health" -> {
                method(exchange, "GET");
                send(exchange, 200, Map.of("status", "ok", "databaseVersion", service.databaseVersion()));
            }
            case "/api/catalog" -> {
                method(exchange, "GET");
                Map<String, String> query = readQuery(exchange);
                String available = query.getOrDefault("available", "false");
                if (!available.equals("true") && !available.equals("false")) {
                    throw new LibraryService.RequestError(400, "库存筛选参数无效。");
                }
                send(exchange, 200, service.catalog(query.getOrDefault("q", "").strip(),
                        query.getOrDefault("category", "").strip(), available.equals("true")));
            }
            case "/api/readers" -> {
                method(exchange, "GET");
                send(exchange, 200, service.readers());
            }
            case "/api/loans" -> {
                if (exchange.getRequestMethod().equals("GET")) {
                    send(exchange, 200, service.loans(readQuery(exchange).getOrDefault("status", "all")));
                } else {
                    method(exchange, "GET, POST");
                    JsonObject body = jsonBody(exchange);
                    send(exchange, 201, service.borrow(requiredId(body, "bookId"), requiredId(body, "readerId")));
                }
            }
            default -> {
                Matcher match = RETURN_PATH.matcher(path);
                if (!match.matches()) {
                    throw new LibraryService.RequestError(404, "接口不存在。");
                }
                method(exchange, "POST");
                jsonBody(exchange);
                int loanId = Integer.parseInt(match.group(1));
                if (loanId <= 0) {
                    throw new LibraryService.RequestError(400, "借阅编号无效。");
                }
                send(exchange, 200, service.giveBack(loanId));
            }
        }
    }

    private static int requiredId(JsonObject body, String field) {
        JsonElement element = body.get(field);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw new LibraryService.RequestError(400, field + " 必须为正整数。");
        }
        try {
            int value = element.getAsBigDecimal().intValueExact();
            if (value > 0) {
                return value;
            }
        } catch (ArithmeticException | NumberFormatException ignored) {
            // The response below covers fractional and out-of-range values.
        }
        throw new LibraryService.RequestError(400, field + " 必须为正整数。");
    }

    private static void method(HttpExchange exchange, String allowed) {
        for (String method : allowed.split(", ")) {
            if (method.equals(exchange.getRequestMethod())) {
                return;
            }
        }
        exchange.getResponseHeaders().set("Allow", allowed);
        throw new LibraryService.RequestError(405, "此接口不支持该请求方法。");
    }

    private static JsonObject jsonBody(HttpExchange exchange) throws IOException {
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null || !contentType.split(";", 2)[0].strip().equalsIgnoreCase("application/json")) {
            throw new LibraryService.RequestError(415, "请求内容类型必须为 application/json。");
        }
        byte[] payload = exchange.getRequestBody().readNBytes(MAX_BODY + 1);
        if (payload.length > MAX_BODY) {
            throw new LibraryService.RequestError(413, "请求内容过大。");
        }
        JsonElement element = JsonParser.parseString(new String(payload, StandardCharsets.UTF_8));
        if (!element.isJsonObject()) {
            throw new LibraryService.RequestError(400, "请求内容必须为 JSON 对象。");
        }
        return element.getAsJsonObject();
    }

    private static Map<String, String> readQuery(HttpExchange exchange) {
        Map<String, String> result = new HashMap<>();
        String raw = exchange.getRequestURI().getRawQuery();
        if (raw == null || raw.isEmpty()) {
            return result;
        }
        for (String field : raw.split("&")) {
            String[] parts = field.split("=", 2);
            String value = parts.length == 2 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "";
            result.put(URLDecoder.decode(parts[0], StandardCharsets.UTF_8), value);
        }
        return result;
    }

    private static void send(HttpExchange exchange, int status, Object value) throws IOException {
        byte[] payload = JSON.toJson(value).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, payload.length);
        exchange.getResponseBody().write(payload);
    }
}
